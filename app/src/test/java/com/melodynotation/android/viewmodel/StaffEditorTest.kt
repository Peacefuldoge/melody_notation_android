package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.RenamedItemResult
import com.melodynotation.android.bridge.ScoreDocument
import com.melodynotation.android.bridge.StaffDocument
import com.melodynotation.android.bridge.StaffHit
import com.melodynotation.android.bridge.StaffRenderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class StaffEditorTest {
    private val hit = StaffHit(
        staff = 1, measure = 2, event = 3, beat = 1.5, beats = 0.5,
        pitches = listOf(50, 60), x0 = 35.0, y0 = 215.0, x1 = 57.0, y1 = 245.0,
    )

    @Test fun selectsLowerStaffAndMapsScaledCoordinates() {
        val preview = StaffRenderResult("/preview.png", 800, 400, listOf(hit))
        assertEquals(hit, preview.hitAt(22.5, 115.0, 400, 200))
        assertNull(preview.hitAt(22.5, 30.0, 400, 200))
        val command = Json.parseToJsonElement(hit.operation("toggle", pitch = 52)).jsonObject
        assertEquals("1", command.getValue("staff").jsonPrimitive.content)
        assertEquals("2", command.getValue("measure").jsonPrimitive.content)
        assertEquals("3", command.getValue("event").jsonPrimitive.content)
        assertEquals("[52]", command.getValue("pitches").toString())
        assertEquals("1.5", command.getValue("beat").jsonPrimitive.content)
    }

    @Test fun renameKeepsStaffDraftAndSnapshots() {
        val doc = StaffDocument(staffJson = "draft")
        val tab = OpenDocumentTab(
            "/p/A/t.staff", "A/t.staff", "t.staff", "staff", dirty = true,
            staffState = StaffEditorState(doc),
            undoStack = listOf(UndoSnapshot.Staff(doc.copy(staffJson = "before"))),
        ).afterRename(RenamedItemResult("A", "B", "B", "folder", "/p/B"))
        assertEquals("/p/B/t.staff", tab.staffState!!.document.filePath)
        assertEquals("draft", tab.staffState!!.document.staffJson)
        assertEquals("before", (tab.undoStack.first() as UndoSnapshot.Staff).document.staffJson)
        assertEquals(tab.filePath, (tab.undoStack.first() as UndoSnapshot.Staff).document.filePath)
        assertTrue(tab.dirty)
    }

    @Test fun discardFailedTakePreservesExistingDraft() {
        val original = ScoreDocument(sourceText = "draft")
        val tab = OpenDocumentTab(
            "/p/t.jianpu", "t.jianpu", "t.jianpu", "jianpu", dirty = true,
            scoreState = ScoreEditorState(
                original.copy(sourceText = "partial recording"),
                pianoState = PianoPanelState(isRecording = true, heldPitches = setOf(62)),
            ),
        )
        val restored = tab.discardTake(original)
        assertTrue(restored.dirty)
        assertEquals(original, restored.scoreState!!.document)
        assertFalse(restored.piano!!.isRecording)
        assertTrue(restored.piano!!.heldPitches.isEmpty())
    }

    @Test fun pianoStateIsIndependentOfNotationType() {
        val tab = OpenDocumentTab(
            "/p/t.staff", "t.staff", "t.staff", "staff",
            staffState = StaffEditorState(StaffDocument(staffJson = "draft")),
        )
        val playing = tab.withPiano { it.copy(isRecording = true, heldPitches = setOf(48, 52)) }
        assertTrue(playing.piano!!.isRecording)
        assertEquals(setOf(48, 52), playing.piano!!.heldPitches)
        assertFalse(tab.piano!!.isRecording)
    }
}
