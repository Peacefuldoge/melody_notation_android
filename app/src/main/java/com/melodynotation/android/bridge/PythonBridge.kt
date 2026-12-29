package com.melodynotation.android.bridge

import com.chaquo.python.PyObject
import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class BridgeException(message: String, cause: Throwable? = null) : Exception(message, cause)

object PythonBridge {
    private const val MODULE_NAME = "melody_notation.android_bridge"

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private fun module(): PyObject = Python.getInstance().getModule(MODULE_NAME)

    private suspend inline fun <reified T> callJson(
        fnName: String,
        vararg args: Any,
    ): Result<T> = withContext(Dispatchers.IO) {
        try {
            val raw = module().callAttr(fnName, *args).toString()
            val envelope = json.decodeFromString<BridgeEnvelope<T>>(raw)
            if (envelope.ok && envelope.data != null) {
                Result.success(envelope.data)
            } else {
                Result.failure(BridgeException(envelope.error ?: "Python bridge 调用失败：$fnName"))
            }
        } catch (t: Throwable) {
            Result.failure(BridgeException(t.message ?: "Python bridge 异常：$fnName", t))
        }
    }

    // =========================================================================
    // 1. Project & Workspace
    // =========================================================================

    suspend fun ensureDefaultProject(storageRoot: String): Result<EnsureDefaultProjectResult> =
        callJson("ensure_default_project", storageRoot)

    suspend fun configureSyncHome(path: String): Result<JsonObject> =
        callJson("configure_sync_home", path)

    suspend fun projectSyncCommand(root: String, action: String, options: JsonObject): Result<SyncReport> =
        callJson("project_sync_command", root, action, options.toString())

    suspend fun listProjects(storageRoot: String): Result<ProjectListResult> =
        callJson("list_projects", storageRoot)

    suspend fun createProject(storageRoot: String, name: String): Result<ProjectInfo> =
        callJson("create_project", storageRoot, name)

    suspend fun listProjectTree(projectRoot: String): Result<ProjectTreeResult> =
        callJson("list_project_tree", projectRoot)

    suspend fun createDocument(
        projectRoot: String,
        relativePath: String,
        kind: String,
    ): Result<CreatedItemResult> =
        callJson("create_document", projectRoot, relativePath, kind)

    suspend fun createFolder(
        projectRoot: String,
        relativePath: String,
    ): Result<CreatedItemResult> =
        callJson("create_folder", projectRoot, relativePath)

    suspend fun renameItem(
        projectRoot: String,
        relativePath: String,
        newName: String,
    ): Result<RenamedItemResult> =
        callJson("rename_item", projectRoot, relativePath, newName)

    suspend fun deleteItem(
        projectRoot: String,
        relativePath: String,
    ): Result<DeletedItemResult> =
        callJson("delete_item", projectRoot, relativePath)

    suspend fun deleteProject(projectRoot: String): Result<DeletedProjectResult> =
        callJson("delete_project", projectRoot)

    suspend fun inspectProjectBundle(path: String): Result<ProjectBundlePreview> =
        callJson("inspect_project_bundle", path)

    suspend fun exportProjectBundle(
        root: String, output: String, includeAttachments: Boolean = false,
    ): Result<ProjectBundlePreview> = callJson("export_project_bundle", root, output, includeAttachments)

    suspend fun importProjectBundle(path: String, destination: String): Result<ProjectInfo> =
        callJson("import_project_bundle", path, destination)

    suspend fun loadStaff(filePath: String): Result<StaffDocument> =
        callJson("load_staff", filePath)

    suspend fun saveStaff(filePath: String, staffJson: String): Result<StaffDocument> =
        callJson("save_staff", filePath, staffJson)

    suspend fun editStaff(staffJson: String, operation: String): Result<StaffDocument> =
        callJson("edit_staff", staffJson, operation)

    suspend fun convertToStaff(sourceText: String): Result<StaffDocument> =
        callJson("convert_to_staff", sourceText)

    suspend fun renderStaffPreview(
        staffJson: String, outputPng: String, theme: String, barsPerRow: Int, width: Int,
    ): Result<StaffRenderResult> =
        callJson("render_staff_preview", staffJson, outputPng, theme, barsPerRow, width)

    suspend fun startStaffRecording(
        sessionId: String, staffJson: String, quantum: Double,
    ): Result<RecordingStartResult> = callJson("start_staff_recording", sessionId, staffJson, quantum)

    suspend fun finishStaffRecording(sessionId: String): Result<StaffDocument> =
        callJson("finish_staff_recording", sessionId)

    suspend fun importExternalDocument(
        projectRoot: String,
        filename: String,
        contentText: String,
    ): Result<CreatedItemResult> =
        callJson("import_external_document", projectRoot, filename, contentText)

    suspend fun listTrash(storageRoot: String): Result<TrashListResult> =
        callJson("list_trash", storageRoot)

    suspend fun restoreTrashItem(
        storageRoot: String,
        trashName: String,
        targetProjectRoot: String,
    ): Result<RestoreTrashResult> =
        callJson("restore_trash_item", storageRoot, trashName, targetProjectRoot)

    suspend fun deleteTrashItem(
        storageRoot: String,
        trashName: String,
    ): Result<DeleteTrashItemResult> =
        callJson("delete_trash_item", storageRoot, trashName)

    suspend fun emptyTrash(storageRoot: String): Result<EmptyTrashResult> =
        callJson("empty_trash", storageRoot)

    // =========================================================================
    // 2. Score (.jianpu)
    // =========================================================================

    suspend fun loadScore(filePath: String): Result<ScoreDocument> =
        callJson("load_score", filePath)

    suspend fun saveScore(filePath: String, sourceText: String): Result<ScoreDocument> =
        callJson("save_score", filePath, sourceText)

    suspend fun renderScorePng(
        sourceText: String,
        outputPng: String,
        theme: String,
        barsPerRow: Int,
        width: Int,
        selectedBar: Int = -1,
        selectedNote: Int = -1,
    ): Result<ScoreRenderResult> =
        callJson(
            "render_score_png",
            sourceText,
            outputPng,
            theme,
            barsPerRow,
            width,
            selectedBar,
            selectedNote,
        )

    suspend fun editScoreNote(
        sourceText: String,
        bar: Int,
        index: Int,
        degree: Int,
        octave: Int,
        beats: Double,
        accidental: Int,
        ornament: String,
    ): Result<ScoreDocument> =
        callJson(
            "edit_score_note",
            sourceText,
            bar,
            index,
            degree,
            octave,
            beats,
            accidental,
            ornament,
        )

    suspend fun insertScoreNote(
        sourceText: String,
        bar: Int,
        index: Int,
        degree: Int,
        octave: Int,
        beats: Double,
        accidental: Int,
    ): Result<ScoreDocument> =
        callJson(
            "insert_score_note",
            sourceText,
            bar,
            index,
            degree,
            octave,
            beats,
            accidental,
        )

    suspend fun deleteScoreNote(
        sourceText: String,
        bar: Int,
        index: Int,
    ): Result<ScoreDocument> =
        callJson("delete_score_note", sourceText, bar, index)

    suspend fun addScoreBar(sourceText: String): Result<ScoreDocument> =
        callJson("add_score_bar", sourceText)

    suspend fun reflowScore(sourceText: String): Result<ScoreDocument> =
        callJson("reflow_score", sourceText)

    suspend fun smartAddScoreNote(
        sourceText: String,
        degree: Int,
        octave: Int,
        beats: Double,
        accidental: Int,
    ): Result<ScoreDocument> =
        callJson("smart_add_score_note", sourceText, degree, octave, beats, accidental)

    suspend fun toggleScoreSlur(
        sourceText: String,
        startBar: Int,
        startNote: Int,
        endBar: Int,
        endNote: Int,
    ): Result<ScoreDocument> =
        callJson("toggle_score_slur", sourceText, startBar, startNote, endBar, endNote)

    suspend fun removeScoreSlur(
        sourceText: String,
        bar: Int,
        index: Int,
    ): Result<ScoreDocument> =
        callJson("remove_score_slur", sourceText, bar, index)

    suspend fun updateScoreMeta(
        sourceText: String,
        title: String,
        key: String,
        bpm: Int,
        numerator: Int,
        denominator: Int,
    ): Result<ScoreDocument> =
        callJson("update_score_meta", sourceText, title, key, bpm, numerator, denominator)

    suspend fun setScoreKeyChange(
        sourceText: String,
        bar: Int,
        newKey: String,
    ): Result<ScoreDocument> =
        callJson("set_score_key_change", sourceText, bar, newKey)

    suspend fun listInstruments(): Result<InstrumentCatalog> =
        callJson("list_instruments")

    // =========================================================================
    // 3. Drum (.drum)
    // =========================================================================

    suspend fun loadDrum(filePath: String): Result<DrumDocument> =
        callJson("load_drum", filePath)

    suspend fun saveDrum(filePath: String, drumJson: String): Result<DrumDocument> =
        callJson("save_drum", filePath, drumJson)

    suspend fun toggleDrumStep(
        drumJson: String,
        trackId: String,
        step: Int,
    ): Result<DrumDocument> =
        callJson("toggle_drum_step", drumJson, trackId, step)

    suspend fun addDrumTrack(drumJson: String, sound: String): Result<DrumDocument> =
        callJson("add_drum_track", drumJson, sound)

    suspend fun renameDrumTrack(
        drumJson: String,
        trackId: String,
        name: String,
    ): Result<DrumDocument> =
        callJson("rename_drum_track", drumJson, trackId, name)

    suspend fun setDrumTrackSound(
        drumJson: String,
        trackId: String,
        sound: String,
    ): Result<DrumDocument> =
        callJson("set_drum_track_sound", drumJson, trackId, sound)

    suspend fun removeDrumTrack(drumJson: String, trackId: String): Result<DrumDocument> =
        callJson("remove_drum_track", drumJson, trackId)

    suspend fun updateDrumMeta(
        drumJson: String,
        title: String,
        bpm: Int,
        bars: Int,
        kit: String,
    ): Result<DrumDocument> =
        callJson("update_drum_meta", drumJson, title, bpm, bars, kit)

    // =========================================================================
    // 4. Multitrack (.mtrack)
    // =========================================================================

    suspend fun loadArrangement(filePath: String): Result<ArrangementDocument> =
        callJson("load_arrangement", filePath)

    suspend fun saveArrangement(filePath: String, arrJson: String): Result<ArrangementDocument> =
        callJson("save_arrangement", filePath, arrJson)

    suspend fun addArrangementClip(
        arrJson: String,
        arrPath: String,
        sourceRelPath: String,
        trackIndex: Int,
        startBeat: Double,
    ): Result<ArrangementDocument> =
        callJson("add_arrangement_clip", arrJson, arrPath, sourceRelPath, trackIndex, startBeat)

    suspend fun updateArrangementTrack(
        arrJson: String,
        trackIndex: Int,
        name: String,
        instrument: String,
        muted: Boolean,
        solo: Boolean,
    ): Result<ArrangementDocument> =
        callJson("update_arrangement_track", arrJson, trackIndex, name, instrument, muted, solo)

    suspend fun moveArrangementTrack(
        arrJson: String,
        trackIndex: Int,
        delta: Int,
    ): Result<ArrangementDocument> =
        callJson("move_arrangement_track", arrJson, trackIndex, delta)

    suspend fun deleteArrangementTrack(
        arrJson: String,
        trackIndex: Int,
    ): Result<ArrangementDocument> =
        callJson("delete_arrangement_track", arrJson, trackIndex)

    suspend fun editArrangementClip(
        arrJson: String,
        trackIndex: Int,
        clipIndex: Int,
        startBeat: Double,
        trimStart: Double,
        trimEnd: Double,
        reversedFlag: Boolean,
        gain: Double,
    ): Result<ArrangementDocument> =
        callJson(
            "edit_arrangement_clip",
            arrJson,
            trackIndex,
            clipIndex,
            startBeat,
            trimStart,
            trimEnd,
            reversedFlag,
            gain,
        )

    suspend fun splitArrangementClip(
        arrJson: String,
        arrPath: String,
        trackIndex: Int,
        clipIndex: Int,
        positionBeat: Double,
    ): Result<ArrangementDocument> =
        callJson("split_arrangement_clip", arrJson, arrPath, trackIndex, clipIndex, positionBeat)

    suspend fun deleteArrangementClip(
        arrJson: String,
        trackIndex: Int,
        clipIndex: Int,
    ): Result<ArrangementDocument> =
        callJson("delete_arrangement_clip", arrJson, trackIndex, clipIndex)

    // =========================================================================
    // 5. Preview, Export & Live Audio
    // =========================================================================

    suspend fun renderPreviewWav(
        kind: String,
        payload: String,
        filePath: String,
        instrument: String,
        speed: Double,
        outputWav: String,
    ): Result<PreviewWavResult> =
        callJson("render_preview_wav", kind, payload, filePath, instrument, speed, outputWav)

    suspend fun exportDocument(
        kind: String,
        payload: String,
        filePath: String,
        instrument: String,
        outputPath: String,
        barsPerRow: Int,
    ): Result<ExportResult> =
        callJson("export_document", kind, payload, filePath, instrument, outputPath, barsPerRow)

    suspend fun renderSingleNotePcm(
        pitch: Int,
        instrument: String,
        duration: Double = 0.75,
    ): ByteArray = withContext(Dispatchers.IO) {
        try {
            module()
                .callAttr("render_single_note_pcm", pitch, instrument, duration)
                .toJava(ByteArray::class.java)
        } catch (t: Throwable) {
            android.util.Log.e("PythonBridge", "Live note PCM rendering failed", t)
            ByteArray(0)
        }
    }

    suspend fun renderDrumHitPcm(
        sound: String,
        kit: String,
    ): ByteArray = withContext(Dispatchers.IO) {
        try {
            module()
                .callAttr("render_drum_hit_pcm", sound, kit)
                .toJava(ByteArray::class.java)
        } catch (t: Throwable) {
            android.util.Log.e("PythonBridge", "Drum PCM rendering failed", t)
            ByteArray(0)
        }
    }

    // =========================================================================
    // 6. Recording (PerformanceSession)
    // =========================================================================

    suspend fun startRecording(
        sessionId: String,
        sourceText: String,
        quantum: Double = 0.5,
    ): Result<RecordingStartResult> =
        callJson("start_recording", sessionId, sourceText, quantum)

    suspend fun recordNoteOn(
        sessionId: String,
        pitch: Int,
        velocity: Int,
        source: String,
    ): Result<RecordingStepResult> =
        callJson("record_note_on", sessionId, pitch, velocity, source)

    suspend fun recordNoteOff(
        sessionId: String,
        pitch: Int,
        source: String,
    ): Result<RecordingStepResult> =
        callJson("record_note_off", sessionId, pitch, source)

    suspend fun finishRecording(sessionId: String): Result<RecordingFinishResult> =
        callJson("finish_recording", sessionId)

    suspend fun exportRecordedMidi(
        sessionId: String,
        instrument: String,
        outputMid: String,
    ): Result<RecordingExportResult> =
        callJson("export_recorded_midi", sessionId, instrument, outputMid)

    // =========================================================================
    // 8. Audio-to-Score (听音识谱)
    // =========================================================================

    suspend fun transcribeAudioToJianpu(
        wavPath: String,
        title: String,
        key: String,
        bpm: Int,
        numerator: Int,
        denominator: Int,
        quantum: Double = 0.5,
    ): Result<AudioTranscribeResult> =
        callJson("transcribe_audio_to_jianpu", wavPath, title, key, bpm, numerator, denominator, quantum)

    suspend fun transcribeImageToJianpu(
        imagePath: String,
        apiKey: String,
        baseUrl: String,
        model: String,
    ): Result<ImageTranscribeResult> =
        callJson("transcribe_image_to_jianpu", imagePath, apiKey, baseUrl, model)

    // =========================================================================
    // 7. Harmony & Help
    // =========================================================================

    suspend fun listHarmonyTopics(): Result<HarmonyTopicListResult> =
        callJson("list_harmony_topics")

    suspend fun readHarmonyGuide(topic: String): Result<HarmonyGuideResult> =
        callJson("read_harmony_guide", topic)
}
