package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.StaffDocument
import com.melodynotation.android.bridge.ScoreDocument
import com.melodynotation.android.bridge.StaffHit
import com.melodynotation.android.bridge.StaffRenderResult
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

data class StaffEditorState(
    val document: StaffDocument,
    val pianoState: PianoPanelState = PianoPanelState(),
    val preview: StaffRenderResult? = null,
    val rendering: Boolean = false,
    val error: String? = null,
)

internal val OpenDocumentTab.piano: PianoPanelState?
    get() = staffState?.pianoState ?: scoreState?.pianoState

internal fun OpenDocumentTab.withPiano(update: (PianoPanelState) -> PianoPanelState): OpenDocumentTab = when {
    staffState != null -> copy(staffState = staffState.copy(pianoState = update(staffState.pianoState)))
    scoreState != null -> copy(scoreState = scoreState.copy(pianoState = update(scoreState.pianoState)))
    else -> this
}

internal fun OpenDocumentTab.discardTake(original: ScoreDocument?): OpenDocumentTab {
    val cleared = withPiano {
        it.copy(isRecording = false, heldPitches = emptySet(), recordedNoteCount = 0, hasRecordingToExport = false)
    }
    val score = cleared.scoreState ?: return cleared
    return if (original == null) cleared else cleared.copy(scoreState = score.copy(document = original))
}

internal fun StaffRenderResult.hitAt(x: Double, y: Double, viewWidth: Int, viewHeight: Int): StaffHit? {
    if (viewWidth <= 0 || viewHeight <= 0) return null
    val px = x * width / viewWidth
    val py = y * height / viewHeight
    return hits.firstOrNull { px in it.x0..it.x1 && py in it.y0..it.y1 }
}

internal fun StaffHit.operation(
    op: String,
    pitch: Int = 60,
    duration: Double = beats,
    steps: Int = 0,
    quality: String = "maj",
    atBeat: Double = beat,
): String = buildJsonObject {
    put("op", op)
    put("staff", staff)
    put("measure", measure)
    put("event", event)
    put("beat", atBeat)
    put("beats", duration)
    put("steps", steps)
    putJsonArray("pitches") { add(JsonPrimitive(pitch)) }
    if (op == "chord") {
        put("root", PITCH_NAMES[pitch % 12])
        put("octave", pitch / 12 - 1)
        put("quality", quality)
        put("inversion", 0)
    }
}.toString()

private val PITCH_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

internal fun pitchLabel(midi: Int): String = PITCH_NAMES[midi % 12] + (midi / 12 - 1)
