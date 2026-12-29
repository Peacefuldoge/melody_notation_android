package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ProjectBundlePreview
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BundleTransferTest {
    @get:Rule val storage = TemporaryFolder()

    @Test fun duplicateNamesCreateOnlyFreshCopies() {
        val root = storage.root
        storage.newFolder("甲")
        storage.newFolder("甲 (1)")
        val copy = newProjectDestination(root, "甲")
        assertEquals(File(root, "甲 (2)"), copy)
        assertFalse(copy.exists())
        assertThrows(IllegalArgumentException::class.java) { newProjectDestination(root, "../other") }
        assertThrows(IllegalArgumentException::class.java) { newProjectDestination(root, "..") }
        assertThrows(IllegalArgumentException::class.java) { newProjectDestination(root, "C:\\Music") }
    }

    @Test fun oversizedAndInterruptedImportsCleanOnlyStagedFile() {
        val source = storage.newFile("original").apply { writeText("existing") }
        val tooLarge = ByteArrayInputStream(ByteArray(25))
        assertThrows(IllegalArgumentException::class.java) { stageBundle(tooLarge, storage.root, 24) }
        val interrupted = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("interrupted")
        }
        assertThrows(java.io.IOException::class.java) { stageBundle(interrupted, storage.root) }
        assertEquals(listOf(source), storage.root.listFiles()!!.toList())
    }

    @Test fun binaryPackageIsNotATextDocument() {
        val bytes = byteArrayOf(80, 75, 3, 4, 0, -1, 32, 0)
        val file = stageBundle(ByteArrayInputStream(bytes), storage.root, bytes.size.toLong())
        assertArrayEquals(bytes, file.readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            readMusicDocument(ByteArrayInputStream(bytes), "误选.jianpu")
        }
        assertThrows(IllegalArgumentException::class.java) {
            readMusicDocument(ByteArrayInputStream(ByteArray(1)), "误选.melodypack")
        }
    }

    @Test fun previewIncludesTheNamesOfOmittedAttachments() {
        val preview = kotlinx.serialization.json.Json.decodeFromString(
            ProjectBundlePreview.serializer(),
            """{"status":"ready","excluded_attachments":["录音/take.wav","说明.txt"]}""",
        )
        assertEquals(listOf("录音/take.wav", "说明.txt"), preview.excludedAttachments)
    }

    @Test fun unknownCapabilitiesCannotBeOpenedForEditing() {
        val preview = ProjectBundlePreview(status = "read_only", name = "A")
        assertFalse(preview.editable)
        assertTrue(preview.canTransfer)
        assertFalse(preview.copy(status = "blocked").canTransfer)
        assertFalse(preview.copy(status = "future").canTransfer)
        assertTrue(preview.copy(status = "ready").editable)
    }
}
