package com.melodynotation.android.sync

import com.melodynotation.android.bridge.SyncProject
import com.melodynotation.android.bridge.SyncReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files

data class SyncCatalog(
    val tree: String,
    val projects: List<SyncProject>,
    val issues: List<String>,
)

internal data class SyncResult(val report: SyncReport, val problem: String = "")

/**
 * The synchronization engine owns revisions and local transactions. A distinct, persistent
 * mirror per (project path, tree URI) decouples those transactions from fallible SAF calls.
 */
internal class ProjectSyncService(
    private val privateRoot: File,
    private val cache: File,
    private val open: (String) -> SyncFolder,
    private val persist: (String) -> Unit,
    val command: suspend (String, String, JsonObject) -> SyncReport,
) {
    suspend fun catalog(root: String, tree: String) = withContext(Dispatchers.IO) {
        val tmp = Files.createTempDirectory(cache.toPath(), "sync-list-").toFile()
        try {
            val issues = stageSyncCatalog(open(tree), tmp)
            val found = command(root, "discover", buildJsonObject { put("folder", tmp.absolutePath) })
            SyncCatalog(tree, found.projects, issues)
        } finally {
            tmp.deleteRecursively()
        }
    }

    suspend fun status(root: String) = command(root, "status", buildJsonObject {})

    suspend fun disable(root: String) = command(root, "disable", buildJsonObject {})

    suspend fun bind(root: String, tree: String, project: String): SyncResult = withContext(Dispatchers.IO) {
        val previous = status(root)
        check(!previous.enabled) { "请先停用当前同步，再选择其他目录" }
        val mirror = syncMirror(privateRoot, root, tree)
        check(mirror.isDirectory || mirror.mkdirs()) { "无法创建私有同步目录" }
        persist(tree)
        val owner = File(mirror, ".tree")
        if (!owner.exists()) {
            val tmp = File.createTempFile("binding-", ".part", mirror)
            try {
                tmp.writeText(tree)
                Files.move(tmp.toPath(), owner.toPath())
            } finally {
                tmp.delete()
            }
        }
        check(owner.readText() == tree) { "共享目录授权不匹配，请重新选择" }
        if (project.isNotEmpty()) {
            val issues = ProjectSyncStore(mirror).download(open(tree), project)
            check(issues.isEmpty() || mirror.list().orEmpty().any {
                it.startsWith("melody-$project-") && it.endsWith(".ready")
            }) { "未找到可验证的共享版本，请稍后重试" }
        }
        val bound = command(root, "bind", buildJsonObject {
            put("folder", mirror.absolutePath)
            put("project_id", project)
        })
        check(bound.enabled && bound.folder == mirror.absolutePath) { "目录绑定失败，请重新检查" }
        exchange(root, tree, bound)
    }

    suspend fun reauthorize(root: String, tree: String): SyncResult = withContext(Dispatchers.IO) {
        val bound = status(root)
        check(bound.enabled && syncMirror(privateRoot, root, tree).absolutePath == bound.folder) {
            "请选择原共享目录。切换目录前，请先停用同步"
        }
        persist(tree)
        refresh(root)
    }

    suspend fun refresh(root: String): SyncResult = withContext(Dispatchers.IO) {
        val state = status(root)
        if (!state.enabled) return@withContext SyncResult(state)
        val mirror = File(state.folder)
        check(mirror.parentFile == privateRoot && mirror.canonicalFile == mirror) { "同步暂存区已变更，请重新绑定" }
        val owner = File(mirror, ".tree")
        check(owner.isFile && owner.length() <= 65536) { "缺少共享目录授权记录，请停用后重新绑定" }
        val tree = owner.readText()
        check(syncMirror(privateRoot, root, tree) == mirror) { "工程与共享目录不匹配，请重新绑定" }
        // Always queue the saved project before touching SAF, including while offline.
        val queued = command(root, "refresh", buildJsonObject {})
        check(queued.enabled && queued.folder == state.folder && queued.projectId == state.projectId) {
            "同步绑定已变化，未访问共享目录"
        }
        exchange(root, tree, queued)
    }

    private suspend fun exchange(root: String, tree: String, queued: SyncReport): SyncResult {
        val store = ProjectSyncStore(File(queued.folder))
        var report = queued
        var issues: List<String> = emptyList()
        val error = try {
            val remote = open(tree)
            remote.requirePersistentAccess()
            store.upload(remote, queued.projectId)
            issues = store.download(remote, queued.projectId)
            report = command(root, "refresh", buildJsonObject {})
            if (report.enabled && report.projectId == queued.projectId && report.folder == queued.folder) {
                store.upload(remote, queued.projectId)
                store.ensureHead(remote, queued.projectId, report.revisionId, allowPrivate = report.status == "conflict")
            }
            ""
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: SecurityException) {
            "共享目录权限已失效。请重新授权，待发送的工程包已保留"
        } catch (failure: Exception) {
            val full = generateSequence<Throwable>(failure) { it.cause }.take(8).any {
                val reason = it.message.orEmpty()
                reason.contains("ENOSPC") || reason.contains("EDQUOT") ||
                    reason.contains("no space left", ignoreCase = true) ||
                    reason.contains("quota exceeded", ignoreCase = true)
            }
            if (full) "存储空间不足，已保留本地队列。请检查手机和云盘的剩余空间后重试。"
            else "同步未完成，已保留本地队列。请重试。\n${failure.message.orEmpty().take(180)}"
        }
        val problems = mutableListOf<String>()
        if (error.isNotBlank()) problems += error
        if (issues.isNotEmpty()) problems += "已忽略 ${issues.size} 个未通过检查的文件。\n${issues.first().take(180)}"
        val pending = try {
            report.pending + store.pending(queued.projectId)
        } catch (failure: Exception) {
            problems += "无法检查本地待发队列，请重试。\n${failure.message.orEmpty().take(180)}"
            report.pending
        }
        val problem = problems.joinToString("\n")
        if (problem.isNotEmpty() && report.status == "idle") {
            report = report.copy(status = if (pending > 0) "queued" else "warning", message = problem)
        }
        return SyncResult(report.copy(pending = pending), problem)
    }
}
