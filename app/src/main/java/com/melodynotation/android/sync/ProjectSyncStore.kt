package com.melodynotation.android.sync

import com.melodynotation.android.viewmodel.copyBounded
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** SAF is not a filesystem: a failed create may leave a visible, incomplete document. */
internal interface SyncFolder {
    /** The picker may display a catalog with a temporary grant, but syncing needs durable access. */
    fun requirePersistentAccess()
    fun names(): Set<String>
    fun read(name: String): InputStream
    /** Return a newly created document or fail. Never open an existing document for write. */
    fun create(name: String): OutputStream
}

private const val MAX_PACK = 64L * 1024 * 1024
private const val MAX_MARKER = 4096L
private const val ID = "[0-9a-f]{32}"
private val markerName = Regex("melody-($ID)-($ID)-$ID[.]ready")
private val hashPattern = Regex("[0-9a-f]{64}")

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

internal fun syncMirror(privateRoot: File, root: String, treeUri: String): File {
    val key = MessageDigest.getInstance("SHA-256").digest("$root\u0000$treeUri".toByteArray()).hex()
    return File(privateRoot, key)
}

@Serializable
private data class Marker(val name: String, val size: Long, val sha256: String)

private data class Transfer(
    val stem: String,
    val project: String,
    val revision: String,
    val bytes: ByteArray,
    val marker: Marker,
) {
    val key = "$project-$revision-${marker.sha256}"

    fun verify(input: InputStream, target: OutputStream? = null) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var length = 0L
        input.use {
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                length += read
                require(length <= marker.size) { "共享文件超出声明大小" }
                digest.update(buffer, 0, read)
                target?.write(buffer, 0, read)
            }
        }
        require(length == marker.size && digest.digest().hex() == marker.sha256) {
            "共享工程包传输不完整，已保留本地文件"
        }
    }
}

private fun pairs(
    names: Set<String>,
    project: String? = null,
    issues: MutableList<String>? = null,
): List<MatchResult> =
    names.mapNotNull { markerName.matchEntire(it) }.filter {
        if (project != null && it.groupValues[1] != project) return@filter false
        // A provider may list the completion marker first. Never report an idle sync
        // while a newly announced payload is still unavailable.
        val complete = it.value.removeSuffix(".ready") + ".melodypack" in names
        if (!complete) issues?.add("已收到完成标记，工程包尚未到达，请稍后重试")
        complete
    }

private fun transfer(match: MatchResult, input: InputStream): Transfer {
    val buffer = ByteArrayOutputStream()
    input.use { it.copyBounded(buffer, MAX_MARKER) }
    val bytes = buffer.toByteArray()
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (invalid: CharacterCodingException) {
        throw IllegalArgumentException("共享工程完成标记被截断", invalid)
    }
    val marker = Json.decodeFromString<Marker>(text)
    require(marker.size in 1..MAX_PACK && hashPattern.matches(marker.sha256) &&
        marker.name.length in 1..255 && marker.name.none { it.code < 32 }) {
        "共享工程完成标记无效"
    }
    return Transfer(match.value.removeSuffix(".ready"), match.groupValues[1], match.groupValues[2], bytes, marker)
}

/** Cache only markers for the chooser. Never download other projects' payloads. */
internal fun stageSyncCatalog(remote: SyncFolder, staging: File): List<String> {
    val issues = mutableListOf<String>()
    for (pair in pairs(remote.names(), issues = issues)) {
        try {
            val item = transfer(pair, remote.read(pair.value))
            File(staging, pair.value).writeBytes(item.bytes)
        } catch (error: IllegalArgumentException) {
            issues += error.message ?: "无效的完成标记"
        }
    }
    return issues
}

/**
 * Archive and journal semantics belong to the portable engine. This adapter only copies
 * sealed transport pairs between an app-private persistent mirror and an explicitly
 * selected tree. Called serially off the main thread, including on permission retries.
 */
internal class ProjectSyncStore(private val mirror: File) {
    private fun receipt(item: Transfer) = File(mirror, ".receipts/${item.key}")

    private fun acknowledge(item: Transfer, sent: Boolean = false) {
        val record = receipt(item)
        val folder = requireNotNull(record.parentFile)
        check(folder.isDirectory || folder.mkdirs()) { "无法记录传输结果" }
        // A missing/legacy direction never grants permission to re-publish a received version.
        if (!record.isFile) stage(record) { it.write((if (sent) "sent" else "received").toByteArray()) }
    }

    private fun local(project: String, issues: MutableList<String>? = null): List<Transfer> {
        val names = checkNotNull(mirror.list()) { "无法读取同步暂存区" }.toSet()
        return pairs(names, project, issues).mapNotNull { match ->
            try {
                transfer(match, File(mirror, match.value).inputStream())
            } catch (_: IllegalArgumentException) {
                // The engine may have been killed mid-marker. A retry uses a fresh transfer ID.
                issues?.add("本机存在未完成的同步标记，已跳过并保留文件")
                null
            }
        }
    }

    fun pending(project: String): Int = local(project).distinctBy { it.key }.count { !receipt(it).isFile }

    private fun receipts(project: String): Set<String> {
        val receiptFolder = File(mirror, ".receipts")
        if (!receiptFolder.exists()) return emptySet()
        return checkNotNull(receiptFolder.list()) { "无法核对同步回执" }
            .filter { it.startsWith("$project-") }.toSet()
    }

    private fun hasVerifiedPair(remote: SyncFolder, entries: List<MatchResult>, keys: Set<String>): Boolean =
        entries.any { match ->
            try {
                val item = transfer(match, remote.read(match.value))
                if (item.key !in keys) false else {
                    item.verify(remote.read("${item.stem}.melodypack"))
                    true
                }
            } catch (_: IllegalArgumentException) {
                // A damaged pair doesn't count, but a later attempt may still be valid.
                false
            }
        }

    /** A provider may remap a persisted tree URI to another (possibly empty) directory. */
    private fun verifyHistory(remote: SyncFolder, project: String, entries: List<MatchResult>) {
        val previous = receipts(project)
        check(previous.isEmpty() || hasVerifiedPair(remote, entries, previous)) {
            "未找到已核验的历史版本，同步已暂停。请确认共享目录未被替换"
        }
    }

    /** Missing, malformed or truncated pairs never become visible to the Python engine. */
    fun download(remote: SyncFolder, project: String): List<String> {
        val issues = mutableListOf<String>()
        val known = local(project, issues).associateBy { it.key }.toMutableMap()
        val entries = pairs(remote.names(), project, issues)
        var verified = false
        for (match in entries) {
            try {
                val item = transfer(match, remote.read(match.value))
                if (item.key in known && receipt(item).isFile) continue
                if (!verified) {
                    verifyHistory(remote, project, entries)
                    verified = true
                }
                val packName = "${item.stem}.melodypack"
                val marker = File(mirror, match.value)
                val pack = File(mirror, packName)
                if (item.key in known) {
                    // A previous process may have stopped after publishing the marker.
                    item.verify(remote.read(packName))
                    acknowledge(item)
                    continue
                }
                check(!marker.exists()) { "发现重名但内容不同的完成标记，已停止接收" }
                if (pack.exists()) {
                    // Recovery after an interruption between the two moves.
                    item.verify(pack.inputStream())
                } else {
                    stage(pack) { item.verify(remote.read(packName), it) }
                }
                // Never echo a received revision into a second transport, even after restart.
                acknowledge(item)
                stage(marker) { it.write(item.bytes) }
                known[item.key] = item
            } catch (error: IllegalArgumentException) {
                issues += error.message ?: "收到的共享文件无效"
            }
        }
        return issues
    }

    /** Each failed attempt is abandoned in place. Never truncate an old provider document. */
    fun upload(remote: SyncFolder, project: String) {
        val queued = local(project).distinctBy { it.key }.filterNot { receipt(it).isFile }
        if (queued.isEmpty()) return
        val entries = pairs(remote.names(), project)
        verifyHistory(remote, project, entries)
        val published = entries.groupBy { it.groupValues[2] }
        for (item in queued) {
            val complete = hasVerifiedPair(remote, published[item.revision].orEmpty(), setOf(item.key))
            if (!complete) publish(remote, item)
            // The outbox contains locally authored versions. A download records its
            // receipt before exposing a marker. A verified retry after interruption
            // must retain authorship even when the previous upload reached SAF.
            acknowledge(item, sent = true)
        }
    }

    /** A receipt proves a past transfer, not that the current snapshot still exists on SAF. */
    fun ensureHead(remote: SyncFolder, project: String, revision: String, allowPrivate: Boolean) {
        if (revision.isEmpty()) return
        val keys = receipts(project).filter { it.startsWith("$project-$revision-") }.toSet()
        if (keys.isEmpty()) {
            // The local version stays private while the user resolves an initial join conflict.
            check(allowPrivate) { "未找到当前版本的传输回执，请重新检查共享目录" }
            return
        }
        val entries = pairs(remote.names(), project)
        if (hasVerifiedPair(remote, entries.filter { it.groupValues[2] == revision }, keys)) return
        verifyHistory(remote, project, entries)
        val sent = local(project).firstOrNull { it.key in keys && receipt(it).readText() == "sent" }
        checkNotNull(sent) { "共享目录缺少当前版本，已保留本机副本，请让原发布设备重新同步" }
        publish(remote, sent)
    }

    private fun publish(remote: SyncFolder, item: Transfer) {
        val pack = File(mirror, "${item.stem}.melodypack")
        item.verify(pack.inputStream())
        val attempt = UUID.randomUUID().toString().replace("-", "")
        val stem = "melody-${item.project}-${item.revision}-$attempt"
        val packName = "$stem.melodypack"
        remote.create(packName).use { output -> item.verify(pack.inputStream(), output) }
        item.verify(remote.read(packName))
        val ready = "$stem.ready"
        remote.create(ready).use { it.write(item.bytes) }
        val result = transfer(requireNotNull(markerName.matchEntire(ready)), remote.read(ready))
        check(result.marker == item.marker) { "完成标记未写入，稍后重试" }
    }

    private fun stage(target: File, write: (OutputStream) -> Unit) {
        val tmp = File.createTempFile("receive-", ".part", mirror)
        try {
            tmp.outputStream().use {
                write(it)
                it.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath())
        } finally {
            tmp.delete()
        }
    }
}
