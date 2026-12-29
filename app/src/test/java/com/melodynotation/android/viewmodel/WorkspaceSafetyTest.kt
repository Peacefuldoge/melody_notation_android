package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ArrangementClipModel
import com.melodynotation.android.bridge.ArrangementDocument
import com.melodynotation.android.bridge.ArrangementTrackModel
import com.melodynotation.android.bridge.RenamedItemResult
import com.melodynotation.android.bridge.ScoreDocument
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class WorkspaceSafetyTest {
    private val moved = RenamedItemResult("甲", "新甲", "新甲", "folder", "/root/新甲")
    private val score = OpenDocumentTab(
        "/root/甲/a.jianpu", "甲/a.jianpu", "a.jianpu", "jianpu", dirty = true,
        scoreState = ScoreEditorState(ScoreDocument(sourceText = "draft")),
    )

    @Test fun renameThenUndoSave() {
        val doc = ArrangementDocument(
            filePath = "/root/甲/mix.mtrack",
            tracks = listOf(ArrangementTrackModel("Track", clips = listOf(
                ArrangementClipModel("甲/a.jianpu", gain = 0.75),
                ArrangementClipModel("甲二/a.jianpu"),
            ))),
            arrJson = """{"tracks":[{"clips":[{"source":"甲/a.jianpu"}]}]}""",
        )
        val tab = OpenDocumentTab(
            doc.filePath!!, "甲/mix.mtrack", "mix.mtrack", "mtrack", dirty = true,
            arrangementState = ArrangementEditorState(doc),
            undoStack = listOf(UndoSnapshot.Arrangement(doc.copy(bpm = 100))),
            redoStack = listOf(UndoSnapshot.Arrangement(doc.copy(bpm = 140))),
        ).afterRename(moved)
        assertTrue(tab.dirty)
        assertEquals("/root/新甲/mix.mtrack", tab.filePath)
        val states = listOf(
            tab.arrangementState!!.document,
            (tab.undoStack.single() as UndoSnapshot.Arrangement).document,
            (tab.redoStack.single() as UndoSnapshot.Arrangement).document,
        )
        assertEquals(listOf(120, 100, 140), states.map { it.bpm })
        for (state in states) {
            assertEquals(tab.filePath, state.filePath)
            assertEquals(listOf("新甲/a.jianpu", "甲二/a.jianpu"), state.tracks.single().clips.map { it.source })
            val clips = Json.parseToJsonElement(state.arrJson).jsonObject
                .getValue("tracks").jsonArray.single().jsonObject.getValue("clips").jsonArray
            assertEquals("新甲/a.jianpu", clips[0].jsonObject.getValue("source").jsonPrimitive.content)
            assertEquals("0.75", clips[0].jsonObject.getValue("gain").jsonPrimitive.content)
        }
    }

    @Test fun fileRenamePreservesDraftAndHistory() {
        val tab = score.copy(undoStack = listOf(UndoSnapshot.Score(ScoreDocument(sourceText = "prev"))))
        val changed = tab.afterRename(RenamedItemResult("甲/a.jianpu", "甲/b.jianpu", "b.jianpu", "jianpu", "/root/甲/b.jianpu"))
        assertEquals("b.jianpu", changed.name)
        assertEquals("draft", changed.scoreState!!.document.sourceText)
        assertEquals(changed.filePath, (changed.undoStack.single() as UndoSnapshot.Score).document.filePath)
        assertTrue(changed.dirty)
    }

    @Test fun finishRecordingBeforePromptAndStopOnFailedSave() = runBlocking {
        var recorded = false
        val saved = mutableListOf<String>()
        val ok = prepareWorkspaceChange(
            finishRecording = { recorded = true; true },
            drafts = {
                check(recorded)
                listOf(score, score.copy(name = "b"), score.copy(name = "c"))
            },
            choose = { DraftDecision.SAVE },
            save = { saved.add(it.name); it.name != "b" },
        )
        assertFalse(ok)
        assertEquals(listOf("a.jianpu", "b"), saved)
    }

    @Test fun cancelAndFailedRecordingNeverProceed() = runBlocking {
        for (finish in listOf(true, false)) {
            assertFalse(prepareWorkspaceChange(
                finishRecording = { finish }, drafts = { check(finish); listOf(score) },
                choose = { DraftDecision.CANCEL }, save = { error("Unexpected write") },
            ))
        }
        assertTrue(prepareWorkspaceChange(
            finishRecording = { true }, drafts = { listOf(score) },
            choose = { DraftDecision.CONTINUE_WITHOUT_SAVING }, save = { error("Unexpected write") },
        ))
    }
}
