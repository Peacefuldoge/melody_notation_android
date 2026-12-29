package com.melodynotation.android.sync

import com.melodynotation.android.bridge.SyncReport
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

class ProjectSyncServiceTest {
    @get:Rule val temp = TemporaryFolder()

    private val tree = "content://provider/tree/chosen"
    private val root = "/projects/local"
    private val project = "a".repeat(32)
    private val head = "c".repeat(32)
    private val old = "e".repeat(32)
    private val bytes = "current snapshot".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val marker = """{"sha256":"$digest","size":${bytes.size},"name":"合奏"}""".toByteArray()
    private fun stem(revision: String) = "melody-$project-$revision-${"b".repeat(32)}"

    private val folder = object : SyncFolder {
        var denied = false
        var writable = false
        val files = mutableMapOf<String, ByteArray>()
        override fun names(): Set<String> {
            if (denied) throw SecurityException("revoked")
            return files.keys
        }
        override fun read(name: String): InputStream = files.getValue(name).inputStream()
        override fun create(name: String): OutputStream {
            check(writable && name !in files) { "Unexpected transfer" }
            return object : ByteArrayOutputStream() {
                override fun close() { files[name] = toByteArray() }
            }
        }
    }

    @Test fun disabledDoesNotAccessTreeAndOfflineCapturesBeforeRetry() = runBlocking {
        val commands = mutableListOf<String>()
        var state = SyncReport()
        var accessCount = 0
        val service = ProjectSyncService(
            temp.newFolder(), temp.newFolder(),
            open = { accessCount++; folder },
            persist = { assertEquals(tree, it) },
        ) { _, action, options ->
            commands += action
            when (action) {
                "bind" -> state = SyncReport(
                    enabled = true, projectId = project, status = "idle",
                    folder = options.getValue("folder").jsonPrimitive.content,
                )
                "disable" -> state = state.copy(enabled = false, status = "disabled")
            }
            state
        }
        service.refresh(root)
        assertEquals(listOf("status"), commands)
        assertEquals(0, accessCount)
        service.bind(root, tree, "")
        commands.clear()
        folder.denied = true
        val offline = service.refresh(root)
        assertEquals(listOf("status", "refresh"), commands)
        assertTrue(offline.problem.isNotEmpty())
        folder.denied = false
        assertTrue(service.refresh(root).problem.isEmpty())
        val count = accessCount
        service.disable(root)
        service.refresh(root)
        assertEquals(count, accessCount)
    }

    @Test fun copiedBindingAndDifferentUriCannotPublishOnBehalfOfAnotherProject() = runBlocking {
        val commands = mutableListOf<String>()
        var state = SyncReport()
        val service = ProjectSyncService(
            temp.newFolder(), temp.newFolder(), open = { folder }, persist = {},
        ) { _, action, options ->
            commands += action
            if (action == "bind") state = SyncReport(
                enabled = true, projectId = project, status = "idle",
                folder = options.getValue("folder").jsonPrimitive.content,
            )
            state
        }
        service.bind(root, tree, "")
        commands.clear()
        assertTrue(runCatching { service.refresh("/projects/other") }.isFailure)
        assertTrue(runCatching { service.reauthorize(root, "content://provider/tree/other") }.isFailure)
        assertFalse("refresh" in commands)
    }

    @Test fun discoveryReadsOnlyBoundedMarkersAndDoesNotUploadOrCollectPacks() = runBlocking {
        val cache = temp.newFolder()
        val stem = "melody-$project-${"c".repeat(32)}-${"b".repeat(32)}"
        folder.files["$stem.melodypack"] = byteArrayOf(1)
        folder.files["$stem.ready"] =
            """{"sha256":"${"f".repeat(64)}","size":1,"name":"音乐"}""".toByteArray()
        val service = ProjectSyncService(
            temp.newFolder(), cache, open = { folder }, persist = { error("Not confirmed") },
        ) { _, action, options ->
            assertEquals("discover", action)
            val staged = File(options.getValue("folder").jsonPrimitive.content)
            assertEquals(listOf("$stem.ready"), staged.list()?.toList())
            SyncReport()
        }
        service.catalog(root, tree)
        assertTrue(cache.list().isNullOrEmpty())
    }

    private suspend fun boundService(received: Boolean, current: () -> String = { head }): ProjectSyncService {
        val privateDir = temp.newFolder()
        val mirror = syncMirror(privateDir, root, tree).also { it.mkdirs() }
        File(mirror, ".tree").writeText(tree)
        val service = ProjectSyncService(privateDir, temp.newFolder(), open = { folder }, persist = {}) { _, _, _ ->
            SyncReport(enabled = true, projectId = project, revisionId = current(),
                status = "idle", message = "已同步", folder = mirror.absolutePath)
        }
        folder.writable = true
        for (revision in listOf(old, head)) {
            if (received) {
                folder.files["${stem(revision)}.ready"] = marker
                folder.files["${stem(revision)}.melodypack"] = bytes
            } else {
                File(mirror, "${stem(revision)}.melodypack").writeBytes(bytes)
                File(mirror, "${stem(revision)}.ready").writeBytes(marker)
            }
        }
        val first = service.refresh(root)
        assertTrue(first.problem, first.problem.isEmpty())
        assertEquals(4, folder.files.size)
        return service
    }

    @Test fun missingOwnHeadIsPublishedUnderANewNameAfterHistoryCheck() = runBlocking {
        val service = boundService(received = false)
        val lost = folder.files.keys.single { head in it && it.endsWith(".ready") }
        folder.files.remove(lost)
        val retried = service.refresh(root)
        assertTrue(retried.problem, retried.problem.isEmpty())
        val retry = folder.files.keys.single { head in it && it.endsWith(".ready") }
        assertNotEquals(lost, retry)
        assertArrayEquals(bytes, folder.files[retry.removeSuffix(".ready") + ".melodypack"])
        assertEquals(5, folder.files.size)
        service.refresh(root)
        assertEquals(5, folder.files.size)
    }

    @Test fun missingReceivedHeadPausesWithoutEchoEvenWithAnOlderValidRevision() = runBlocking {
        val service = boundService(received = true)
        folder.files.remove("${stem(head)}.ready")
        val result = service.refresh(root)
        assertTrue(result.problem.contains("当前版本"))
        assertEquals(0, result.report.pending)
        assertEquals("warning", result.report.status)
        assertNotEquals("已同步", result.report.message)
        assertEquals(3, folder.files.size)
        folder.files["${stem(head)}.ready"] = marker
        assertTrue(service.refresh(root).problem.isEmpty())
    }

    @Test fun missingEveryRevisionCannotCauseRepairIntoAnEmptyTree() = runBlocking {
        val service = boundService(received = false)
        folder.files.clear()
        val result = service.refresh(root)
        assertTrue(result.problem.contains("历史版本"))
        assertNotEquals("idle", result.report.status)
        assertTrue(folder.files.isEmpty())
    }

    @Test fun interruptedRepairLeavesTruncatedAttemptIntactAndRetriesOnce() = runBlocking {
        val service = boundService(received = false)
        val damaged = folder.files.keys.single { head in it && it.endsWith(".ready") }
        folder.files[damaged] = "{".toByteArray()
        folder.writable = false
        val interrupted = service.refresh(root)
        assertNotEquals("idle", interrupted.report.status)
        assertTrue(interrupted.problem.contains("同步未完成"))
        assertEquals(4, folder.files.size)
        folder.writable = true
        service.refresh(root)
        val repaired = folder.files.keys.single { head in it && it.endsWith(".ready") && it != damaged }
        assertArrayEquals(marker, folder.files[repaired])
        assertArrayEquals("{".toByteArray(), folder.files[damaged])
        service.refresh(root)
        assertEquals(6, folder.files.size)
    }

    @Test fun receivedHeadWithCorruptPayloadCannotCountAsSyncedOrBeRepublished() = runBlocking {
        val service = boundService(received = true)
        val damaged = "${stem(head)}.melodypack"
        folder.files[damaged] = ByteArray(bytes.size)
        val result = service.refresh(root)
        assertTrue(result.problem.contains("当前版本"))
        assertNotEquals("idle", result.report.status)
        assertArrayEquals(ByteArray(bytes.size), folder.files[damaged])
        assertEquals(4, folder.files.size)
    }

    @Test fun idleReportRequiresEvidenceOfTheCurrentHead() = runBlocking {
        var current = head
        val service = boundService(received = true) { current }
        current = "f".repeat(32)
        val result = service.refresh(root)
        assertTrue(result.problem.contains("当前版本"))
        assertNotEquals("idle", result.report.status)
        assertEquals(4, folder.files.size)
    }
}
