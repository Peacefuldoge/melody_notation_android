package com.melodynotation.android.viewmodel

internal val OpenDocumentTab.hasRawDraft: Boolean
    get() = scoreState?.let { it.sourceDraft != null && it.sourceDraft != it.document.sourceText } == true

internal data class SyncGuard(
    val drafts: List<String>,
    val recording: Boolean,
    val busy: Boolean,
) {
    val allowed get() = !busy && !recording && drafts.isEmpty()
}

internal fun WorkspaceUiState.syncGuard(root: String, activeRecording: Boolean = false) = SyncGuard(
    drafts = openTabs.filter { it.dirty || it.hasRawDraft }.map { it.relativePath },
    recording = activeRecording || recordingFailure != null || audioTranscribeState.isRecording ||
        openTabs.any { it.piano?.isRecording == true },
    busy = activeProject?.path != root || changingWorkspace || isInitializing ||
        audioTranscribeState.isProcessing || imageTranscribeState.isProcessing,
)
