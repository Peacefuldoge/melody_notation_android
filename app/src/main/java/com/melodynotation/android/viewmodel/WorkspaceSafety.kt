package com.melodynotation.android.viewmodel

import com.melodynotation.android.bridge.ArrangementDocument
import com.melodynotation.android.bridge.RenamedItemResult
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class DraftDecision { SAVE, CONTINUE_WITHOUT_SAVING, CANCEL }

data class DraftPrompt(val paths: List<String>, val keepsTabs: Boolean)

/** Read drafts after recording has flushed its final notes. Never discard before the operation succeeds. */
internal suspend fun prepareWorkspaceChange(
    finishRecording: suspend () -> Boolean,
    drafts: () -> List<OpenDocumentTab>,
    choose: suspend (List<OpenDocumentTab>) -> DraftDecision,
    save: suspend (OpenDocumentTab) -> Boolean,
): Boolean {
    if (!finishRecording()) return false
    val pending = drafts()
    if (pending.isEmpty()) return true
    return when (choose(pending)) {
        DraftDecision.CANCEL -> false
        DraftDecision.CONTINUE_WITHOUT_SAVING -> true
        DraftDecision.SAVE -> pending.all { save(it) }
    }
}

/** Rename only complete path components. Unrelated names sharing a prefix must stay intact. */
internal fun OpenDocumentTab.afterRename(change: RenamedItemResult): OpenDocumentTab {
    fun remap(path: String): String {
        val old = change.oldRelativePath
        val canonical = java.io.File(path.replace('\\', '/')).normalize().invariantSeparatorsPath
        return when {
            canonical == old -> change.relativePath
            change.kind == "folder" && canonical.startsWith("$old/") ->
                change.relativePath + canonical.removePrefix(old)
            else -> path
        }
    }
    val relative = remap(relativePath)
    val full = if (relative == relativePath) filePath else
        change.fullPath + relative.removePrefix(change.relativePath)
    fun remapDocument(document: ArrangementDocument): ArrangementDocument {
        val updated = document.copy(
            filePath = full,
            tracks = document.tracks.map { track ->
                track.copy(clips = track.clips.map { it.copy(source = remap(it.source)) })
            },
        )
        // The bridge consumes arrJson on save, playback and all following mutations.
        return updated.copy(arrJson = buildCanonicalArrangementJson(updated))
    }
    fun remapSnapshot(snapshot: UndoSnapshot): UndoSnapshot = when (snapshot) {
        is UndoSnapshot.Staff -> UndoSnapshot.Staff(snapshot.document.copy(filePath = full))
        is UndoSnapshot.Score -> UndoSnapshot.Score(snapshot.document.copy(filePath = full))
        is UndoSnapshot.Drum -> UndoSnapshot.Drum(snapshot.document.copy(filePath = full))
        is UndoSnapshot.Arrangement -> UndoSnapshot.Arrangement(remapDocument(snapshot.document))
    }
    return copy(
        filePath = full,
        relativePath = relative,
        name = relative.substringAfterLast('/'),
        staffState = staffState?.copy(document = staffState.document.copy(filePath = full)),
        scoreState = scoreState?.copy(document = scoreState.document.copy(filePath = full)),
        drumState = drumState?.copy(document = drumState.document.copy(filePath = full)),
        arrangementState = arrangementState?.copy(document = remapDocument(arrangementState.document)),
        undoStack = undoStack.map(::remapSnapshot),
        redoStack = redoStack.map(::remapSnapshot),
    )
}

internal fun buildCanonicalArrangementJson(doc: ArrangementDocument): String {
    val root = buildJsonObject {
        put("format", doc.format)
        put("version", doc.version)
        put("title", doc.title)
        put("bpm", doc.bpm)
        putJsonArray("tracks") {
            doc.tracks.forEach { track ->
                addJsonObject {
                    put("name", track.name)
                    put("kind", track.kind)
                    put("instrument", track.instrument)
                    put("muted", track.muted)
                    put("solo", track.solo)
                    putJsonArray("clips") {
                        track.clips.forEach { clip ->
                            addJsonObject {
                                put("source", clip.source)
                                put("start_beat", clip.startBeat)
                                put("trim_start", clip.trimStart)
                                if (clip.trimEnd == null) {
                                    put("trim_end", JsonNull)
                                } else {
                                    put("trim_end", clip.trimEnd)
                                }
                                put("reversed", clip.reversed)
                                put("gain", clip.gain)
                            }
                        }
                    }
                }
            }
        }
    }
    return root.toString()
}
