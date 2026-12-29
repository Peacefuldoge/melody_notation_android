package com.melodynotation.android.sync

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

class ProjectSyncStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val project = "a".repeat(32)
    private val other = "b".repeat(32)
    private val revision = "c".repeat(32)
    private val transfer = "d".repeat(32)
    private val name = "melody-$project-$revision-$transfer"
    private val unrelated = name.replace(project, other)
    private val bytes = "saved snapshot".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val ready = """{"sha256":"$sha","size":${bytes.size},"name":"合奏"}""".toByteArray()

    private class FakeTree : SyncFolder {
        val files = linkedMapOf<String, ByteArray>()
        val reads = mutableListOf<String>()
        val writes = mutableListOf<String>()
        var revoked = false
        var corruptUpload = false
        var failMarker = false
        var revokeOnMarkerRead = false
        var fullAfterPack = false
        override fun requirePersistentAccess() {
            if (revoked) throw SecurityException("permission lost")
        }
        override fun names(): Set<String> {
            if (revoked) throw SecurityException("permission lost")
            return files.keys.toSet()
        }
        override fun read(name: String): InputStream {
            reads += name
            if (revokeOnMarkerRead && name.endsWith(".ready")) throw SecurityException("revoked during verification")
            return files.getValue(name).inputStream()
        }
        override fun create(name: String): OutputStream {
            check(!files.containsKey(name)) { "An existing document was overwritten" }
            writes += name
            files[name] = byteArrayOf()
            if (name.endsWith(".ready") && failMarker) throw IOException("provider disconnected")
            if (name.endsWith(".ready") && fullAfterPack) throw IOException("ENOSPC")
            return object : ByteArrayOutputStream() {
                override fun close() {
                    files[name] = if (name.endsWith(".melodypack") && corruptUpload) byteArrayOf(0)
                        else toByteArray()
                }
            }
        }
    }

    private fun save(mirror: File, stem: String = name) {
        File(mirror, "$stem.melodypack").writeBytes(bytes)
        File(mirror, "$stem.ready").writeBytes(ready)
    }

    @Test fun publishIsVerifiedMarkerLastExclusiveAndIdempotentAfterRestart() {
        val local = temp.newFolder()
        save(local)
        save(local, unrelated)
        val remote = FakeTree()
        ProjectSyncStore(local).upload(remote, project)
        assertEquals(listOf("melodypack", "ready"), remote.writes.map { it.substringAfterLast('.') })
        assertTrue(remote.writes.first().startsWith("melody-$project-$revision-"))
        assertArrayEquals(bytes, remote.files.getValue(remote.writes.first()))
        assertArrayEquals(ready, remote.files.getValue(remote.writes.last()))
        assertTrue(remote.reads.contains(remote.writes.first()))
        ProjectSyncStore(local).upload(remote, project)
        assertEquals(2, remote.writes.size)
    }

    @Test fun interruptedAndCorruptUploadsKeepQueueAndUseFreshNamesOnRetry() {
        val local = temp.newFolder()
        save(local)
        val remote = FakeTree()
        val store = ProjectSyncStore(local)
        remote.revoked = true
        assertThrows(SecurityException::class.java) { store.upload(remote, project) }
        remote.revoked = false
        remote.corruptUpload = true
        assertThrows(Exception::class.java) { store.upload(remote, project) }
        assertTrue(remote.files.none { it.key.endsWith(".ready") })
        remote.corruptUpload = false
        remote.failMarker = true
        assertThrows(IOException::class.java) { store.upload(remote, project) }
        assertArrayEquals(bytes, File(local, "$name.melodypack").readBytes())
        assertEquals(1, ProjectSyncStore(local).pending(project))
        remote.failMarker = false
        ProjectSyncStore(local).upload(remote, project)
        assertEquals(0, ProjectSyncStore(local).pending(project))
        assertEquals(1, remote.files.count { it.key.endsWith(".ready") && it.value.contentEquals(ready) })
    }

    @Test fun wrongDigestNeverPublishesEvenIfSizeIsUnchanged() {
        val local = temp.newFolder()
        save(local)
        File(local, "$name.melodypack").writeBytes(ByteArray(bytes.size))
        val remote = FakeTree()
        assertThrows(Exception::class.java) { ProjectSyncStore(local).upload(remote, project) }
        assertTrue(remote.writes.isEmpty())
    }

    @Test fun offlineOrLoadingEmptyCloudListingBlocksEvenFirstPublication() {
        val local = temp.newFolder()
        save(local)
        val remote = FakeTree()
        var offline = true
        var loading = false
        val cloud = object : SyncFolder by remote {
            override fun names(): Set<String> {
                requireCompleteListing(loading, offline)
                return remote.names()
            }
        }
        val store = ProjectSyncStore(local)
        assertThrows(IllegalStateException::class.java) { store.upload(cloud, project) }
        loading = true
        offline = false
        assertThrows(IllegalStateException::class.java) { store.upload(cloud, project) }
        assertTrue(remote.writes.isEmpty())
        assertEquals(1, store.pending(project))
        loading = false
        store.upload(cloud, project)
        assertEquals(2, remote.writes.size)
        assertEquals(0, store.pending(project))
    }

    @Test fun remoteReusingAnExistingNameWithDifferentContentCannotReplaceTheMirror() {
        val local = temp.newFolder()
        val remote = FakeTree()
        val store = ProjectSyncStore(local)
        for (stem in listOf(name, name.replace(revision, "e".repeat(32)))) {
            remote.files["$stem.melodypack"] = bytes
            remote.files["$stem.ready"] = ready
        }
        store.download(remote, project)
        val changed = ByteArray(bytes.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(changed).joinToString("") { "%02x".format(it) }
        remote.files["$name.melodypack"] = changed
        remote.files["$name.ready"] = String(ready).replace(sha, digest).toByteArray()
        assertThrows(IllegalStateException::class.java) { store.download(remote, project) }
        assertArrayEquals(bytes, File(local, "$name.melodypack").readBytes())
        assertArrayEquals(ready, File(local, "$name.ready").readBytes())
        assertEquals(0, store.pending(project))
        assertTrue(remote.writes.isEmpty())
    }

    @Test fun revokedAfterReadyCloseCanRetryWithoutLosingAuthorshipOfTheHead() {
        val local = temp.newFolder()
        val remote = FakeTree()
        val old = name.replace(revision, "e".repeat(32))
        save(local)
        remote.revokeOnMarkerRead = true
        // The provider accepted both files before revoking access on verification.
        assertThrows(SecurityException::class.java) { ProjectSyncStore(local).upload(remote, project) }
        assertEquals(1, ProjectSyncStore(local).pending(project))
        assertEquals(2, remote.files.size)
        remote.revokeOnMarkerRead = false
        val resumed = ProjectSyncStore(local)
        resumed.upload(remote, project)
        assertEquals(0, resumed.pending(project))
        assertEquals(2, remote.files.size)
        remote.files["$old.melodypack"] = bytes
        remote.files["$old.ready"] = ready
        resumed.download(remote, project)
        assertEquals(4, remote.files.size)
        val lost = remote.files.keys.single { revision in it && it.endsWith(".ready") }
        remote.files.remove(lost)
        resumed.ensureHead(remote, project, revision, allowPrivate = false)
        assertEquals(5, remote.files.size)
        assertTrue(remote.files.any { revision in it.key && it.key.endsWith(".ready") && it.value.contentEquals(ready) })
    }

    @Test fun insufficientCloudSpaceKeepsQueueAndPartialFileIntact() {
        val local = temp.newFolder()
        save(local)
        val remote = FakeTree()
        remote.fullAfterPack = true
        assertThrows(IOException::class.java) { ProjectSyncStore(local).upload(remote, project) }
        assertEquals(1, ProjectSyncStore(local).pending(project))
        val failed = remote.files.toMap()
        remote.fullAfterPack = false
        ProjectSyncStore(local).upload(remote, project)
        assertEquals(0, ProjectSyncStore(local).pending(project))
        assertArrayEquals(bytes, File(local, "$name.melodypack").readBytes())
        failed.forEach { (path, data) -> assertArrayEquals(data, remote.files[path]) }
        assertEquals(1, remote.files.count { it.key.endsWith(".ready") && it.value.contentEquals(ready) })
    }

    @Test fun lateMarkerDownloadIsValidatedOnceAndNeverRepublished() {
        val local = temp.newFolder()
        val remote = FakeTree()
        remote.files["$name.melodypack"] = bytes
        remote.files["$unrelated.melodypack"] = bytes
        remote.files["$unrelated.ready"] = ready
        remote.files["../$name.ready"] = ready
        remote.files["../$name.melodypack"] = bytes
        val store = ProjectSyncStore(local)
        store.download(remote, project)
        assertTrue(remote.reads.isEmpty())
        remote.files["$name.ready"] = ready
        store.download(remote, project)
        assertArrayEquals(bytes, File(local, "$name.melodypack").readBytes())
        assertArrayEquals(ready, File(local, "$name.ready").readBytes())
        assertTrue(remote.reads.all { it.startsWith(name) })
        store.download(remote, project)
        assertEquals(1, remote.reads.count { it == "$name.melodypack" })
        remote.files.clear()
        ProjectSyncStore(local).upload(remote, project)
        assertTrue(remote.writes.isEmpty())
    }

    @Test fun markerAloneDamagedOrOversizedPayloadCannotEnterMirror() {
        val local = temp.newFolder()
        val store = ProjectSyncStore(local)
        val remote = FakeTree()
        remote.files["$name.ready"] = ready
        store.download(remote, project)
        assertTrue(remote.reads.isEmpty())
        remote.files["$name.melodypack"] = bytes + 0
        assertTrue(store.download(remote, project).isNotEmpty())
        assertFalse(File(local, "$name.ready").exists())
        remote.files["$name.melodypack"] = ByteArray(bytes.size)
        assertTrue(store.download(remote, project).isNotEmpty())
        assertFalse(File(local, "$name.ready").exists())
        remote.files["$name.ready"] = ByteArray(4097)
        assertTrue(store.download(remote, project).isNotEmpty())
        assertFalse(File(local, "$name.ready").exists())
        remote.files["$name.ready"] = ready
        remote.files["$name.melodypack"] = bytes
        store.download(remote, project)
        assertArrayEquals(bytes, File(local, "$name.melodypack").readBytes())
    }

    @Test fun duplicateTransfersDeduplicateByProjectRevisionAndDigest() {
        val local = temp.newFolder()
        save(local)
        val remote = FakeTree()
        val duplicate = name.replace(transfer, "e".repeat(32))
        remote.files["$duplicate.melodypack"] = bytes
        remote.files["$duplicate.ready"] = ready
        val store = ProjectSyncStore(local)
        store.upload(remote, project)
        assertTrue(remote.writes.isEmpty())
        assertEquals(0, store.pending(project))
    }

    @Test fun killedLocalMarkerWriteDoesNotBlockLaterTransferOrRetry() {
        val local = temp.newFolder()
        save(local)
        File(local, "$name.ready").writeBytes("{".toByteArray())
        save(local, name.replace(transfer, "f".repeat(32)))
        val store = ProjectSyncStore(local)
        val remote = FakeTree()
        assertEquals(1, store.pending(project))
        store.upload(remote, project)
        assertEquals(2, remote.writes.size)
        assertTrue(store.download(remote, project).isNotEmpty())
        assertEquals(0, store.pending(project))
        assertEquals("{", File(local, "$name.ready").readText())
    }

    @Test fun mirrorBindingSeparatesUrisAndDifferentLocalProjectsEvenWhenNamesMatch() {
        val root = temp.newFolder()
        val a = syncMirror(root, "/projects/one", "content://tree/1")
        assertEquals(a, syncMirror(root, "/projects/one", "content://tree/1"))
        assertNotEquals(a, syncMirror(root, "/projects/two", "content://tree/1"))
        assertNotEquals(a, syncMirror(root, "/projects/one", "content://tree/2"))
        assertTrue(a.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
    }

    @Test fun replacedDirectoryMustContainAVerifiedPreviousRevisionBeforeExchange() {
        val local = temp.newFolder()
        save(local)
        val original = FakeTree()
        ProjectSyncStore(local).upload(original, project)
        val replacement = FakeTree()
        val store = ProjectSyncStore(local)
        save(local, name.replace(revision, "e".repeat(32)))
        assertThrows(IllegalStateException::class.java) { store.upload(replacement, project) }
        assertTrue(replacement.writes.isEmpty())
        val replaced = name.replace(revision, "f".repeat(32))
        replacement.files["$replaced.ready"] = ready
        replacement.files["$replaced.melodypack"] = bytes
        assertThrows(IllegalStateException::class.java) { store.download(replacement, project) }
        assertFalse(File(local, "$replaced.ready").exists())
        replacement.files["$name.ready"] = ready
        replacement.files["$name.melodypack"] = ByteArray(bytes.size)
        assertThrows(IllegalStateException::class.java) { store.upload(replacement, project) }
        assertTrue(replacement.writes.isEmpty())
        assertEquals(1, store.pending(project))
        store.upload(original, project)
        assertEquals(4, original.writes.size)
        assertEquals(0, store.pending(project))
    }
}
