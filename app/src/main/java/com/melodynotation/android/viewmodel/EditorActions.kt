package com.melodynotation.android.viewmodel

import com.melodynotation.android.audio.MidiInputStatus
import com.melodynotation.android.bridge.ArrangementDocument
import com.melodynotation.android.bridge.DrumDocument
import com.melodynotation.android.bridge.DrumKitInfo
import com.melodynotation.android.bridge.DrumVoiceInfo
import com.melodynotation.android.bridge.InstrumentInfo
import com.melodynotation.android.bridge.ScoreDocument
import com.melodynotation.android.bridge.ScoreRenderResult
import com.melodynotation.android.bridge.TreeNode

// =============================================================================
// Shared Contracts between App Shell (WorkspaceViewModel) and Editor Screens
// =============================================================================

data class PianoPanelState(
    val expanded: Boolean = false,
    val keyboardInstrument: String = "piano",
    val instruments: List<InstrumentInfo> = emptyList(),
    val startOctave: Int = 3, // Visible window starts at C{startOctave}, valid 2..5
    val heldPitches: Set<Int> = emptySet(),
    val isRecording: Boolean = false,
    val recordingQuantum: Double = 0.5, // 0.5 (1/2 beat), 0.25 (1/4 beat), 0.125 (1/8 beat)
    val recordedNoteCount: Int = 0,
    val hasRecordingToExport: Boolean = false,
    val midiStatus: MidiInputStatus = MidiInputStatus(),
)

data class PianoPanelActions(
    val onToggleExpanded: () -> Unit,
    val onSelectKeyboardInstrument: (String) -> Unit,
    val onChangeStartOctave: (Int) -> Unit,
    val onChangeRecordingQuantum: (Double) -> Unit,
    val onRefreshMidi: () -> Unit,
    val onNoteOn: (pitch: Int, velocity: Int) -> Unit,
    val onNoteOff: (pitch: Int) -> Unit,
    val onStartRecording: () -> Unit,
    val onFinishRecording: () -> Unit,
    val onExportRecordedMidi: () -> Unit,
)

data class ScoreEditorState(
    val document: ScoreDocument,
    val renderResult: ScoreRenderResult? = null,
    val renderVersion: Long = 0L, // Incremented every time PNG file is rewritten so Compose reloads bitmap
    val isRendering: Boolean = false,
    val barsPerRow: Int = 0, // 0 = Auto Wrap by density, 1..8 = fixed bars per row
    val selectedBar: Int? = null,
    val selectedNote: Int? = null,
    val slurAnchor: Pair<Int, Int>? = null,
    val showSourceEditor: Boolean = false,
    val sourceDraft: String? = null,
    val ornaments: List<String> = listOf(
        "", "tr", "mordent", "lower_mordent", "turn",
        "staccato", "accent", "tenuto", "tremolo",
    ),
    val pianoState: PianoPanelState = PianoPanelState(),
)

data class ScoreEditorActions(
    val onSelectNote: (bar: Int?, index: Int?) -> Unit,
    val onEditNote: (
        bar: Int,
        index: Int,
        degree: Int,
        octave: Int,
        beats: Double,
        accidental: Int,
        ornament: String,
    ) -> Unit,
    val onInsertNote: (
        bar: Int,
        index: Int,
        degree: Int,
        octave: Int,
        beats: Double,
        accidental: Int,
    ) -> Unit,
    val onDeleteNote: (bar: Int, index: Int) -> Unit,
    val onAddBar: () -> Unit,
    val onReflowMeasures: () -> Unit,
    val onSmartAddNote: (degree: Int, octave: Int, beats: Double, accidental: Int) -> Unit,
    val onSetSlurAnchor: (Pair<Int, Int>?) -> Unit,
    val onToggleSlur: (startBar: Int, startNote: Int, endBar: Int, endNote: Int) -> Unit,
    val onRemoveSlur: (bar: Int, index: Int) -> Unit,
    val onUpdateMeta: (
        title: String,
        key: String,
        bpm: Int,
        numerator: Int,
        denominator: Int,
    ) -> Unit,
    val onSetKeyChange: (bar: Int, key: String) -> Unit,
    val onChangeBarsPerRow: (Int) -> Unit,
    val onToggleSourceEditor: () -> Unit,
    val onSourceDraftChanged: (String) -> Unit,
    val onApplySourceText: (String) -> Unit,
    val pianoActions: PianoPanelActions,
)

data class DrumEditorState(
    val document: DrumDocument,
    val drumKits: List<DrumKitInfo> = emptyList(),
    val drumVoices: List<DrumVoiceInfo> = emptyList(),
)

data class DrumEditorActions(
    val onToggleStep: (trackId: String, step: Int) -> Unit,
    val onPreviewSound: (sound: String) -> Unit,
    val onAddTrack: (sound: String) -> Unit,
    val onRenameTrack: (trackId: String, newName: String) -> Unit,
    val onSetTrackSound: (trackId: String, sound: String) -> Unit,
    val onRemoveTrack: (trackId: String) -> Unit,
    val onUpdateMeta: (title: String, bpm: Int, bars: Int, kit: String) -> Unit,
)

data class ArrangementEditorState(
    val document: ArrangementDocument,
    val instruments: List<InstrumentInfo> = emptyList(),
    val availableAssets: List<TreeNode> = emptyList(), // .jianpu and .drum files in active project
    val selectedTrackIndex: Int? = null,
    val selectedClipIndex: Int? = null,
)

data class ArrangementEditorActions(
    val onUpdateMeta: (title: String, bpm: Int) -> Unit,
    val onSelectTrack: (trackIndex: Int?) -> Unit,
    val onSelectClip: (trackIndex: Int, clipIndex: Int) -> Unit,
    val onClearClipSelection: () -> Unit,
    val onAddClip: (sourceRelPath: String, trackIndex: Int, startBeat: Double) -> Unit,
    val onUpdateTrack: (
        trackIndex: Int,
        name: String,
        instrument: String,
        muted: Boolean,
        solo: Boolean,
    ) -> Unit,
    val onMoveTrack: (trackIndex: Int, delta: Int) -> Unit,
    val onDeleteTrack: (trackIndex: Int) -> Unit,
    val onEditClip: (
        trackIndex: Int,
        clipIndex: Int,
        startBeat: Double,
        trimStart: Double,
        trimEnd: Double?,
        reversed: Boolean,
        gain: Double,
    ) -> Unit,
    val onSplitClip: (trackIndex: Int, clipIndex: Int, positionBeat: Double) -> Unit,
    val onDeleteClip: (trackIndex: Int, clipIndex: Int) -> Unit,
)
