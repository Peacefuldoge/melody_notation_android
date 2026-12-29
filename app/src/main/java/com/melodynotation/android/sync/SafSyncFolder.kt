package com.melodynotation.android.sync

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.InputStream
import java.io.OutputStream

internal fun requireCompleteListing(loading: Boolean, hasError: Boolean) {
    check(!hasError) { "无法读取共享目录，请检查网络或云盘状态后重试" }
    check(!loading) { "目录仍在加载，请稍后重试" }
}

/** Access only direct children of the tree chosen in the system picker. */
internal class SafSyncFolder(
    private val resolver: ContentResolver,
    private val tree: Uri,
) : SyncFolder {
    private val parentId = DocumentsContract.getTreeDocumentId(tree)
    private val children = mutableMapOf<String, Uri>()
    private val ids = mutableSetOf<String>()

    override fun requirePersistentAccess() {
        val allowed = resolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && it.isWritePermission
        }
        if (!allowed) throw SecurityException("共享目录缺少持久读写权限")
    }

    override fun names(): Set<String> {
        val listing = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(listing, columns, null, null, null) ?: error("无法打开共享目录，请重新授权")
        children.clear()
        ids.clear()
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: continue
                ids += id
                val name = it.getString(1) ?: continue
                if (!name.startsWith("melody-") || it.getString(2) == Document.MIME_TYPE_DIR) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                check(children.put(name, uri) == null) { "共享目录有重名的同步文件，请先核对" }
            }
            val extras = it.extras
            requireCompleteListing(
                loading = extras.getBoolean(DocumentsContract.EXTRA_LOADING),
                hasError = extras.containsKey(DocumentsContract.EXTRA_ERROR),
            )
        }
        return children.keys.toSet()
    }

    override fun read(name: String): InputStream {
        val document = children[name] ?: error("未找到共享文件 $name")
        return resolver.openInputStream(document) ?: error("无法读取共享文件 $name")
    }

    override fun create(name: String): OutputStream {
        requirePersistentAccess()
        check(name !in children) { "共享文件已存在，已阻止覆盖" }
        val directory = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val uri = DocumentsContract.createDocument(resolver, directory, "application/octet-stream", name)
            ?: error("无法在所选目录新建文件")
        check(ids.add(DocumentsContract.getDocumentId(uri))) { "提供器返回已有文件，已阻止覆盖" }
        val actualName = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        check(actualName == name) { "文件提供器更改了文件名，请选择保留文件名的目录" }
        children[name] = uri
        return resolver.openOutputStream(uri, "w") ?: error("无法写入新建的共享文件")
    }
}
