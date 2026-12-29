package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ProjectBundlePreview
import com.melodynotation.android.bridge.ProjectInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

// An imported copy intentionally keeps its manifest. Differentiate it by the actual directory.
internal val ProjectInfo.displayName: String
    get() {
        val folder = File(path).name
        return if (folder == name || folder.isEmpty()) name else "$name · $folder"
    }

data class BundlePrompt(
    val preview: ProjectBundlePreview,
    val staged: File,
    val exporting: Boolean,
    val includedAttachments: Boolean = false,
)

private const val PACK_LIMIT = 64L * 1024 * 1024
private const val DOCUMENT_LIMIT = 8L * 1024 * 1024

internal fun InputStream.copyBounded(output: OutputStream, limit: Long) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        require(total <= limit) { "文件超过允许大小（${limit / 1024 / 1024} MiB）" }
        output.write(buffer, 0, read)
    }
}

/** A provider may omit size metadata or report an inaccurate length. Limit actual bytes. */
internal fun stageBundle(input: InputStream, cache: File, limit: Long = PACK_LIMIT): File {
    val staged = File.createTempFile("bundle-", ".melodypack", cache)
    try {
        staged.outputStream().use { input.copyBounded(it, limit) }
        return staged
    } catch (failure: Exception) {
        staged.delete()
        throw failure
    }
}

internal fun deleteStagedBundle(cache: File, file: File) {
    if (file.parentFile == cache && file.name.startsWith("bundle-") && file.extension == "melodypack") {
        file.delete()
    }
}

internal fun readMusicDocument(input: InputStream, name: String): String {
    val message = "工程包请从项目菜单选择“导入工程包”"
    require(!name.endsWith(".melodypack", ignoreCase = true)) { message }
    val buffered = input.buffered()
    buffered.mark(2)
    require(buffered.read() != 0x50 || buffered.read() != 0x4b) { message }
    buffered.reset()
    val bytes = ByteArrayOutputStream()
    buffered.copyBounded(bytes, DOCUMENT_LIMIT)
    return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

/** The bridge also rejects an existing target during the final commit. */
internal fun newProjectDestination(root: File, name: String): File {
    val stem = name.trim()
    require(stem.isNotBlank() && stem != "." && stem != ".." &&
        stem.none { it in "/\\:*?\"<>|" || it.isISOControl() }) { "工程名称无效" }
    var count = 0
    var target = File(root, stem)
    while (target.exists()) {
        count++
        target = File(root, "$stem ($count)")
    }
    return target
}
