package com.melodynotation.android.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BridgeEnvelope<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: String? = null,
)

// =============================================================================
// 1. Project & Workspace
// =============================================================================

@Serializable
data class BundleEntry(
    val path: String,
    val size: Long = 0,
    val sha256: String = "",
)

@Serializable
data class ProjectBundlePreview(
    val status: String,
    val name: String = "",
    val issues: List<String> = emptyList(),
    val files: List<BundleEntry> = emptyList(),
    @SerialName("required_features") val requiredFeatures: List<String> = emptyList(),
    @SerialName("excluded_attachments") val excludedAttachments: List<String> = emptyList(),
) {
    val editable: Boolean get() = status == "ready"
    val canTransfer: Boolean get() = editable || status == "read_only"
}

@Serializable
data class ProjectInfo(
    val name: String,
    val path: String,
    @SerialName("doc_count") val docCount: Int = 0,
)

@Serializable
data class EnsureDefaultProjectResult(
    val created: Boolean = false,
    val project: ProjectInfo,
    val projects: List<ProjectInfo> = emptyList(),
)

@Serializable
data class ProjectListResult(
    val projects: List<ProjectInfo> = emptyList(),
)

@Serializable
data class TreeNode(
    @SerialName("relative_path") val relativePath: String,
    val name: String,
    val kind: String, // "folder" | "jianpu" | "drum" | "mtrack"
    @SerialName("parent_path") val parentPath: String = "",
    val depth: Int = 0,
    @SerialName("full_path") val fullPath: String,
)

@Serializable
data class ProjectTreeResult(
    @SerialName("project_name") val projectName: String,
    @SerialName("project_root") val projectRoot: String,
    val items: List<TreeNode> = emptyList(),
)

@Serializable
data class CreatedItemResult(
    val warning: String? = null,
    @SerialName("relative_path") val relativePath: String,
    val name: String,
    val kind: String,
    @SerialName("full_path") val fullPath: String,
)

@Serializable
data class RenamedItemResult(
    @SerialName("old_relative_path") val oldRelativePath: String,
    @SerialName("relative_path") val relativePath: String,
    val name: String,
    val kind: String,
    @SerialName("full_path") val fullPath: String,
)

@Serializable
data class DeletedItemResult(
    @SerialName("deleted_relative_path") val deletedRelativePath: String,
    @SerialName("deleted_full_path") val deletedFullPath: String,
)

@Serializable
data class DeletedProjectResult(
    @SerialName("deleted_path") val deletedPath: String,
)

// =============================================================================
// 2. Score (.jianpu)
// =============================================================================

@Serializable
data class NoteModel(
    val bar: Int,
    val index: Int,
    val degree: Int,
    val octave: Int = 0,
    val beats: Double = 1.0,
    val accidental: Int = 0,
    val dotted: Int = 0,
    val token: String = "",
    @SerialName("slur_start") val slurStart: Boolean = false,
    @SerialName("slur_end") val slurEnd: Boolean = false,
    val ornament: String = "",
    @SerialName("midi_pitch") val midiPitch: Int? = null,
)

@Serializable
data class ScoreDocument(
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("source_text") val sourceText: String,
    val title: String = "未命名",
    val key: String = "C",
    val bpm: Int = 120,
    val numerator: Int = 4,
    val denominator: Int = 4,
    @SerialName("beats_per_bar") val beatsPerBar: Double = 4.0,
    @SerialName("key_changes") val keyChanges: Map<String, String> = emptyMap(),
    val measures: List<List<NoteModel>> = emptyList(),
    @SerialName("invalid_bars") val invalidBars: List<Int> = emptyList(),
    @SerialName("bar_beats") val barBeats: List<Double> = emptyList(),
    val issues: List<String> = emptyList(),
    @SerialName("note_count") val noteCount: Int = 0,
    @SerialName("bar_count") val barCount: Int = 0,
    @SerialName("inserted_bar") val insertedBar: Int? = null,
    @SerialName("inserted_index") val insertedIndex: Int? = null,
) {
    fun findNote(bar: Int, index: Int): NoteModel? {
        val barList = measures.getOrNull(bar - 1) ?: return null
        return barList.getOrNull(index - 1)
    }
}

@Serializable
data class NoteHitbox(
    val bar: Int,
    val index: Int,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
)

@Serializable
data class ScoreRenderResult(
    @SerialName("png_path") val pngPath: String,
    val width: Int,
    val height: Int,
    val hitboxes: List<NoteHitbox> = emptyList(),
    @SerialName("invalid_bars") val invalidBars: List<Int> = emptyList(),
    @SerialName("note_count") val noteCount: Int = 0,
)

@Serializable
data class InstrumentInfo(
    val id: String,
    val name: String,
    @SerialName("gm_program") val gmProgram: Int = 0,
)

@Serializable
data class DrumKitInfo(
    val id: String,
    val name: String,
)

@Serializable
data class DrumVoiceInfo(
    val id: String,
    val name: String,
    @SerialName("midi_note") val midiNote: Int = 36,
)

@Serializable
data class InstrumentCatalog(
    val instruments: List<InstrumentInfo> = emptyList(),
    @SerialName("drum_kits") val drumKits: List<DrumKitInfo> = emptyList(),
    @SerialName("drum_voices") val drumVoices: List<DrumVoiceInfo> = emptyList(),
    val ornaments: List<String> = emptyList(),
)

// =============================================================================
// 3. Drum (.drum v1/v2)
// =============================================================================

@Serializable
data class DrumTrackModel(
    val id: String,
    val name: String,
    val sound: String, // "kick" | "snare" | "hihat"
)

@Serializable
data class DrumDocument(
    @SerialName("file_path") val filePath: String? = null,
    val format: String = "melody-drum",
    val version: Int = 2,
    val title: String = "新鼓点",
    val bpm: Int = 120,
    val bars: Int = 2,
    val kit: String = "acoustic",
    val hits: Map<String, List<Int>> = emptyMap(),
    val tracks: List<DrumTrackModel> = emptyList(),
    @SerialName("next_track_number") val nextTrackNumber: Int = 4,
    val steps: Int = 32,
    val beats: Double = 8.0,
    @SerialName("drum_json") val drumJson: String = "",
    @SerialName("added_track") val addedTrack: DrumTrackModel? = null,
)

// =============================================================================
// 4. Multitrack (.mtrack)
// =============================================================================

@Serializable
data class ArrangementClipModel(
    val source: String,
    @SerialName("start_beat") val startBeat: Double = 0.0,
    @SerialName("trim_start") val trimStart: Double = 0.0,
    @SerialName("trim_end") val trimEnd: Double? = null,
    val reversed: Boolean = false,
    val gain: Double = 1.0,
    @SerialName("source_beats") val sourceBeats: Double = 4.0,
    @SerialName("effective_beats") val effectiveBeats: Double = 4.0,
    val missing: Boolean = false,
)

@Serializable
data class ArrangementTrackModel(
    val name: String,
    val kind: String = "melody", // "melody" | "drum"
    val instrument: String = "piano",
    val muted: Boolean = false,
    val solo: Boolean = false,
    val clips: List<ArrangementClipModel> = emptyList(),
)

@Serializable
data class ArrangementDocument(
    @SerialName("file_path") val filePath: String? = null,
    val format: String = "melody-mtrack",
    val version: Int = 1,
    val title: String = "新音轨工程",
    val bpm: Int = 120,
    val tracks: List<ArrangementTrackModel> = emptyList(),
    @SerialName("total_beats") val totalBeats: Double = 0.0,
    @SerialName("arr_json") val arrJson: String = "",
    @SerialName("track_index") val trackIndex: Int? = null,
)

// =============================================================================
// 5. Preview & Export
// =============================================================================

@Serializable
data class PreviewWavResult(
    @SerialName("wav_path") val wavPath: String,
    @SerialName("duration_sec") val durationSec: Double = 0.0,
    @SerialName("sample_rate") val sampleRate: Int = 22050,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
)

@Serializable
data class ExportResult(
    @SerialName("output_path") val outputPath: String,
    val format: String,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
)

// =============================================================================
// 6. Recording (PerformanceSession)
// =============================================================================

@Serializable
data class RecordingStartResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("source_text") val sourceText: String,
    @SerialName("note_count") val noteCount: Int = 0,
)

@Serializable
data class RecordingStepResult(
    @SerialName("session_id") val sessionId: String,
    val accepted: Boolean = false,
    @SerialName("source_text") val sourceText: String,
    @SerialName("note_count") val noteCount: Int = 0,
)

@Serializable
data class RecordingFinishResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("source_text") val sourceText: String,
    @SerialName("note_count") val noteCount: Int = 0,
    val score: ScoreDocument,
)

@Serializable
data class RecordingExportResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("output_path") val outputPath: String,
    @SerialName("note_count") val noteCount: Int = 0,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
)

// =============================================================================
// 8. Audio-to-Score & Vision OMR (听音识谱 / 图片识谱)
// =============================================================================

@Serializable
data class AudioTranscribeResult(
    @SerialName("source_text") val sourceText: String,
    val title: String = "听音识谱草稿",
    val key: String = "C",
    val bpm: Int = 120,
    val numerator: Int = 4,
    val denominator: Int = 4,
    @SerialName("note_count") val noteCount: Int = 0,
    @SerialName("bar_count") val barCount: Int = 0,
    @SerialName("duration_sec") val durationSec: Double = 0.0,
    @SerialName("pitch_min") val pitchMin: Int? = null,
    @SerialName("pitch_max") val pitchMax: Int? = null,
    val confidence: Double = 0.0,
)

@Serializable
data class ImageTranscribeResult(
    @SerialName("source_text") val sourceText: String,
    val title: String = "图片识谱草稿",
    val key: String = "C",
    val bpm: Int = 120,
    val numerator: Int = 4,
    val denominator: Int = 4,
    @SerialName("note_count") val noteCount: Int = 0,
    @SerialName("bar_count") val barCount: Int = 0,
    val uncertainty: String = "",
    @SerialName("invalid_bars") val invalidBars: List<Int> = emptyList(),
)

// =============================================================================
// 9. Trash Management (.trash/)
// =============================================================================

@Serializable
data class TrashItemModel(
    @SerialName("trash_name") val trashName: String,
    @SerialName("original_name") val originalName: String,
    val kind: String, // "project" | "folder" | "jianpu" | "drum" | "mtrack"
    @SerialName("deleted_at") val deletedAt: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
    @SerialName("full_path") val fullPath: String = "",
)

@Serializable
data class TrashListResult(
    val items: List<TrashItemModel> = emptyList(),
)

@Serializable
data class RestoreTrashResult(
    @SerialName("restored_path") val restoredPath: String,
    val kind: String,
    val name: String,
)

@Serializable
data class DeleteTrashItemResult(
    @SerialName("deleted_trash_name") val deletedTrashName: String,
)

@Serializable
data class EmptyTrashResult(
    @SerialName("removed_count") val removedCount: Int = 0,
)

// =============================================================================
// 7. Harmony & Help
// =============================================================================

@Serializable
data class HarmonyTopic(
    val id: String,
    val title: String,
)

@Serializable
data class HarmonyTopicListResult(
    val topics: List<HarmonyTopic> = emptyList(),
)

@Serializable
data class HarmonyGuideResult(
    val topic: String,
    val title: String,
    val content: String,
)
