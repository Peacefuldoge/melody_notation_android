package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ProjectInfo
import com.melodynotation.android.bridge.ScoreDocument
import org.junit.Assert.*
import org.junit.Test

class ProjectSyncSafetyTest {
    private val root = "/root"
    private val tab = OpenDocumentTab(
        "/root/草稿.jianpu", "草稿.jianpu", "草稿.jianpu", "jianpu",
        scoreState = ScoreEditorState(ScoreDocument(sourceText = "on disk")),
    )
    private val state = WorkspaceUiState(
        isInitializing = false,
        activeProject = ProjectInfo("work", root),
        openTabs = listOf(tab),
    )

    @Test fun applyingRequiresCurrentProjectAndNoUncommittedContent() {
        assertTrue(state.syncGuard(root).allowed)
        assertFalse(state.syncGuard("/other").allowed)
        assertFalse(state.copy(changingWorkspace = true).syncGuard(root).allowed)
        assertFalse(state.copy(isInitializing = true).syncGuard(root).allowed)
        val dirty = state.copy(openTabs = listOf(tab.copy(dirty = true))).syncGuard(root)
        assertFalse(dirty.allowed)
        assertEquals(listOf("草稿.jianpu"), dirty.drafts)
        val raw = tab.copy(scoreState = tab.scoreState!!.copy(sourceDraft = "new raw text"))
        assertFalse(state.copy(openTabs = listOf(raw)).syncGuard(root).allowed)
    }

    @Test fun ongoingOrFailedRecordingAndTranscriptionRemainIntact() {
        val armed = tab.withPiano { it.copy(isRecording = true) }
        val cases = listOf(
            state.copy(openTabs = listOf(armed)),
            state.copy(recordingFailure = "retry"),
            state.copy(audioTranscribeState = AudioTranscribeUiState(isRecording = true)),
            state.copy(audioTranscribeState = AudioTranscribeUiState(isProcessing = true)),
            state.copy(imageTranscribeState = ImageTranscribeUiState(isProcessing = true)),
        )
        for (busy in cases) assertFalse(busy.syncGuard(root).allowed)
        assertFalse(state.syncGuard(root, activeRecording = true).allowed)
    }
}
