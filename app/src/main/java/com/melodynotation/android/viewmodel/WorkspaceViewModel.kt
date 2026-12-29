package com.melodynotation.android.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melodynotation.android.audio.AndroidMidiInputManager
import com.melodynotation.android.audio.LiveNoteAudioEngine
import com.melodynotation.android.audio.MicrophoneRecorder
import com.melodynotation.android.audio.MidiInputStatus
import com.melodynotation.android.audio.PlaybackState
import com.melodynotation.android.audio.PreviewAudioPlayer
import com.melodynotation.android.bridge.ArrangementDocument
import com.melodynotation.android.bridge.AudioTranscribeResult
import com.melodynotation.android.bridge.DrumDocument
import com.melodynotation.android.bridge.DrumKitInfo
import com.melodynotation.android.bridge.DrumVoiceInfo
import com.melodynotation.android.bridge.HarmonyTopic
import com.melodynotation.android.bridge.ImageTranscribeResult
import com.melodynotation.android.bridge.InstrumentInfo
import com.melodynotation.android.bridge.ProjectInfo
import com.melodynotation.android.bridge.PythonBridge
import com.melodynotation.android.bridge.ScoreDocument
import com.melodynotation.android.bridge.StaffDocument
import com.melodynotation.android.bridge.TrashItemModel
import com.melodynotation.android.bridge.TreeNode
import com.melodynotation.android.sync.ProjectSyncService
import com.melodynotation.android.sync.SafSyncFolder
import com.melodynotation.android.ui.theme.MelodyThemeDefaults
import com.melodynotation.android.ui.theme.MelodyThemeId
import com.melodynotation.android.ui.theme.UiLanguage
import com.melodynotation.android.ui.theme.VisionConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.round

sealed interface UndoSnapshot {
    data class Staff(val document: StaffDocument) : UndoSnapshot
    data class Score(val document: ScoreDocument) : UndoSnapshot
    data class Drum(val document: DrumDocument) : UndoSnapshot
    data class Arrangement(val document: ArrangementDocument) : UndoSnapshot
}

data class OpenDocumentTab(
    val filePath: String,
    val relativePath: String,
    val name: String,
    val kind: String, // "jianpu" | "staff" | "drum" | "mtrack"
    val dirty: Boolean = false,
    val undoStack: List<UndoSnapshot> = emptyList(),
    val redoStack: List<UndoSnapshot> = emptyList(),
    val staffState: StaffEditorState? = null,
    val scoreState: ScoreEditorState? = null,
    val drumState: DrumEditorState? = null,
    val arrangementState: ArrangementEditorState? = null,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

data class ShareFileEvent(
    val filePath: String,
    val mimeType: String,
    val chooserTitle: String,
)

data class SaveToDeviceEvent(
    val suggestedName: String,
    val mimeType: String,
    val sourceFilePath: String,
)

data class HarmonyReaderState(
    val topics: List<HarmonyTopic> = emptyList(),
    val selectedTopicId: String? = null,
    val selectedTitle: String = "",
    val content: String = "",
    val isLoading: Boolean = false,
)

data class AudioTranscribeUiState(
    val isRecording: Boolean = false,
    val isProcessing: Boolean = false,
    val amplitude: Float = 0f,
    val elapsedMs: Long = 0L,
    val lastResult: AudioTranscribeResult? = null,
    val errorMessage: String? = null,
)

data class ImageTranscribeUiState(
    val selectedImagePath: String? = null,
    val selectedImageName: String? = null,
    val isProcessing: Boolean = false,
    val lastResult: ImageTranscribeResult? = null,
    val errorMessage: String? = null,
)

data class WorkspaceUiState(
    val isInitializing: Boolean = true,
    val draftPrompt: DraftPrompt? = null,
    val sync: ProjectSyncUi = ProjectSyncUi(),
    val bundlePrompt: BundlePrompt? = null,
    val changingWorkspace: Boolean = false,
    val recordingFailure: String? = null,
    val themeId: MelodyThemeId = MelodyThemeId.LIGHT,
    val language: UiLanguage = UiLanguage.ZH,
    val defaultBarsPerRow: Int = 0,
    val visionConfig: VisionConfig = VisionConfig(),
    val projects: List<ProjectInfo> = emptyList(),
    val activeProject: ProjectInfo? = null,
    val treeItems: List<TreeNode> = emptyList(),
    val searchQuery: String = "",
    val openTabs: List<OpenDocumentTab> = emptyList(),
    val activeTabPath: String? = null,
    val instruments: List<InstrumentInfo> = defaultInstruments(),
    val drumKits: List<DrumKitInfo> = defaultDrumKits(),
    val drumVoices: List<DrumVoiceInfo> = defaultDrumVoices(),
    val ornaments: List<String> = defaultOrnaments(),
    val playbackState: PlaybackState = PlaybackState(),
    val playbackInstrument: String = "piano",
    val playbackSpeed: Double = 1.0,
    val midiStatus: MidiInputStatus = MidiInputStatus(),
    val showHelpSheet: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showTrashDialog: Boolean = false,
    val trashItems: List<TrashItemModel> = emptyList(),
    val isLoadingTrash: Boolean = false,
    val showAudioTranscribeSheet: Boolean = false,
    val audioTranscribeState: AudioTranscribeUiState = AudioTranscribeUiState(),
    val imageTranscribeState: ImageTranscribeUiState = ImageTranscribeUiState(),
    val harmonyState: HarmonyReaderState = HarmonyReaderState(),
    val statusMessage: String? = null,
) {
    val activeTab: OpenDocumentTab?
        get() = openTabs.firstOrNull { it.filePath == activeTabPath }

    val filteredTreeItems: List<TreeNode>
        get() {
            val q = searchQuery.trim()
            if (q.isEmpty()) return treeItems
            return treeItems.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.relativePath.contains(q, ignoreCase = true)
            }
        }

    val projectAssets: List<TreeNode>
        get() = treeItems.filter { it.kind == "jianpu" || it.kind == "staff" || it.kind == "drum" }
}

private fun defaultInstruments(): List<InstrumentInfo> = listOf(
    InstrumentInfo("piano", "钢琴 Piano", 0),
    InstrumentInfo("music_box", "八音盒 Music Box", 10),
    InstrumentInfo("guitar", "吉他 Guitar", 24),
    InstrumentInfo("violin", "小提琴 Violin", 40),
    InstrumentInfo("strings", "弦乐合奏 Strings", 48),
    InstrumentInfo("flute", "长笛 Flute", 73),
    InstrumentInfo("clarinet", "单簧管 Clarinet", 71),
    InstrumentInfo("gameboy", "Game Boy 8-bit", 80),
)

private fun defaultDrumKits(): List<DrumKitInfo> = listOf(
    DrumKitInfo("acoustic", "原声鼓"),
    DrumKitInfo("electronic", "电子鼓 / 808"),
    DrumKitInfo("gameboy", "8-bit 芯片鼓"),
)

private fun defaultDrumVoices(): List<DrumVoiceInfo> = listOf(
    DrumVoiceInfo("kick", "底鼓 Kick", 36),
    DrumVoiceInfo("snare", "军鼓 Snare", 38),
    DrumVoiceInfo("hihat", "踩镲 Hi-hat", 42),
)

private fun defaultOrnaments(): List<String> = listOf(
    "", "tr", "mordent", "lower_mordent", "turn",
    "staccato", "accent", "tenuto", "tremolo",
)

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private const val MAX_UNDO_DEPTH = 50
        private const val DEFAULT_SCORE_RENDER_WIDTH = 1280
        val PLAYBACK_SPEEDS = listOf(1.0, 1.25, 1.5, 1.75, 2.0)
    }

    private val appContext = application.applicationContext
    private val projectsRoot = File(appContext.filesDir, "projects").apply { mkdirs() }
    private val previewCacheDir = File(appContext.cacheDir, "preview").apply { mkdirs() }
    private val exportCacheDir = File(appContext.cacheDir, "exports").apply { mkdirs() }

    private val previewPlayer = PreviewAudioPlayer()
    private val liveAudioEngine = LiveNoteAudioEngine()
    private val microphoneRecorder = MicrophoneRecorder()
    private val midiInputManager = AndroidMidiInputManager(appContext)
    private var micObserveJob: Job? = null

    private val _uiState = MutableStateFlow(
        WorkspaceUiState(
            themeId = MelodyThemeDefaults.loadTheme(appContext),
            language = MelodyThemeDefaults.loadLanguage(appContext),
            defaultBarsPerRow = MelodyThemeDefaults.loadBarsPerRow(appContext),
            visionConfig = MelodyThemeDefaults.loadVisionConfig(appContext),
        )
    )
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val _shareEvents = MutableSharedFlow<ShareFileEvent>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val shareEvents: SharedFlow<ShareFileEvent> = _shareEvents.asSharedFlow()

    private val _saveToDeviceEvents = MutableSharedFlow<SaveToDeviceEvent>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val saveToDeviceEvents: SharedFlow<SaveToDeviceEvent> = _saveToDeviceEvents.asSharedFlow()

    private val renderJobs = mutableMapOf<String, Job>()
    private val mutationMutex = Mutex()
    private var draftDecision: CompletableDeferred<DraftDecision>? = null
    private var playbackDirty = true
    private var activeRecordingTabPath: String? = null
    private var preRecordingSnapshot: ScoreDocument? = null
    private var lastRecordedSessionId: String? = null
    private var lastRecordedTabPath: String? = null

    internal val projectSync = ProjectSyncController(
        state = _uiState,
        scope = viewModelScope,
        service = ProjectSyncService(
            privateRoot = File(appContext.noBackupFilesDir, "melody-shared-v1").canonicalFile,
            cache = appContext.cacheDir,
            open = { tree -> SafSyncFolder(appContext.contentResolver, Uri.parse(tree)) },
            persist = { tree ->
                val resolver = appContext.contentResolver
                val uri = Uri.parse(tree)
                resolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                check(resolver.persistedUriPermissions.any {
                    it.uri == uri && it.isReadPermission && it.isWritePermission
                }) { "未获得持续读写权限，请选择可授权的共享目录" }
            },
        ) { root, action, options ->
            // apply already holds mutationMutex across the guard, write and reload.
            if (action == "apply" || action == "discover") {
                PythonBridge.projectSyncCommand(root, action, options).getOrThrow()
            } else mutationMutex.withLock {
                PythonBridge.projectSyncCommand(root, action, options).getOrThrow()
            }
        },
        mutations = mutationMutex,
        projectsRoot = projectsRoot,
        recording = { activeRecordingTabPath != null },
        afterApply = ::reloadAfterSync,
        afterCopy = ::refreshProjectsListOnly,
        notify = ::notify,
    )

    init {
        viewModelScope.launch {
            previewPlayer.state.collect { playback ->
                _uiState.update { it.copy(playbackState = playback) }
                if (playback.error != null) {
                    notify(playback.error)
                }
            }
        }

        midiInputManager.start()
        viewModelScope.launch {
            midiInputManager.status.collect { status ->
                _uiState.update { state ->
                    state.copy(
                        midiStatus = status,
                        openTabs = state.openTabs.map { tab ->
                            tab.withPiano { it.copy(midiStatus = status) }
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            midiInputManager.events.collect { event ->
                val active = _uiState.value.activeTab
                if (active?.piano != null) {
                    if (event.isNoteOn) {
                        onPianoNoteOn(event.pitch, event.velocity, source = "midi")
                    } else {
                        onPianoNoteOff(event.pitch, source = "midi")
                    }
                }
            }
        }

        bootstrapWorkspace()
    }

    private fun notify(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
        _snackbarMessages.tryEmit(message)
    }

    private fun invalidatePlayback() {
        playbackDirty = true
        if (previewPlayer.state.value.isPlaying || previewPlayer.state.value.isPaused) {
            previewPlayer.stop()
        }
    }

    private fun bootstrapWorkspace() {
        viewModelScope.launch {
            val syncHome = File(appContext.noBackupFilesDir, "melody-sync-private")
            PythonBridge.configureSyncHome(syncHome.absolutePath).getOrElse { error ->
                _uiState.update { it.copy(isInitializing = false) }
                notify("无法校验本地同步记录，请重新打开应用：${error.message}")
                return@launch
            }
            // 1. Load instrument catalog & harmony topics
            PythonBridge.listInstruments().onSuccess { catalog ->
                _uiState.update {
                    it.copy(
                        instruments = catalog.instruments.ifEmpty { it.instruments },
                        drumKits = catalog.drumKits.ifEmpty { it.drumKits },
                        drumVoices = catalog.drumVoices.ifEmpty { it.drumVoices },
                        ornaments = catalog.ornaments.ifEmpty { it.ornaments },
                    )
                }
            }

            PythonBridge.listHarmonyTopics().onSuccess { topicsResult ->
                _uiState.update {
                    it.copy(
                        harmonyState = it.harmonyState.copy(topics = topicsResult.topics)
                    )
                }
            }

            // 2. Ensure default starter project exists
            val ensured = PythonBridge.ensureDefaultProject(projectsRoot.absolutePath)
            ensured.onSuccess { res ->
                val lastSavedRoot = MelodyThemeDefaults.loadLastProject(appContext)
                val chosen = res.projects.firstOrNull { it.path == lastSavedRoot } ?: res.project
                _uiState.update {
                    it.copy(
                        projects = res.projects,
                        activeProject = chosen,
                        isInitializing = false,
                    )
                }
                MelodyThemeDefaults.saveLastProject(appContext, chosen.path)
                loadProjectTreeAndAutoOpen(chosen.path, autoOpenFirst = true)
            }.onFailure { err ->
                _uiState.update { it.copy(isInitializing = false) }
                notify("初始化工作区失败：${err.message}")
            }
        }
    }

    private suspend fun loadProjectTreeAndAutoOpen(projectRoot: String, autoOpenFirst: Boolean) {
        // Invoked after file creation, import, rename, deletion, trash recovery and on startup.
        projectSync.saved(projectRoot)
        PythonBridge.listProjectTree(projectRoot).onSuccess { tree ->
            if (_uiState.value.activeProject?.path != projectRoot) return
            _uiState.update { state ->
                val assets = tree.items.filter { it.kind == "jianpu" || it.kind == "staff" || it.kind == "drum" }
                state.copy(
                    treeItems = tree.items,
                    openTabs = state.openTabs.map { tab ->
                        val arr = tab.arrangementState ?: return@map tab
                        tab.copy(arrangementState = arr.copy(availableAssets = assets))
                    },
                )
            }
            if (autoOpenFirst && _uiState.value.openTabs.isEmpty()) {
                val firstDoc = tree.items.firstOrNull { it.kind == "jianpu" }
                    ?: tree.items.firstOrNull { it.kind != "folder" }
                if (firstDoc != null) {
                    openDocument(firstDoc)
                }
            }
        }.onFailure { err ->
            notify("读取项目文件树失败：${err.message}")
        }
    }

    // =========================================================================
    // Theme & Settings
    // =========================================================================

    fun openSettings() {
        _uiState.update { it.copy(showSettingsDialog = true) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettingsDialog = false) }
    }

    fun setTheme(themeId: MelodyThemeId) {
        MelodyThemeDefaults.saveTheme(appContext, themeId)
        _uiState.update { it.copy(themeId = themeId) }
        // Re-render all open score tabs in the new paper palette
        _uiState.value.openTabs.filter { it.piano != null }.forEach { tab ->
            scheduleScoreRender(tab.filePath)
        }
    }

    fun setDefaultBarsPerRow(barsPerRow: Int) {
        val clamped = barsPerRow.coerceIn(0, 8)
        MelodyThemeDefaults.saveBarsPerRow(appContext, clamped)
        _uiState.update { it.copy(defaultBarsPerRow = clamped) }
    }

    fun setLanguage(language: UiLanguage) {
        MelodyThemeDefaults.saveLanguage(appContext, language)
        _uiState.update { it.copy(language = language) }
    }

    fun updateVisionConfig(config: VisionConfig) {
        MelodyThemeDefaults.saveVisionConfig(appContext, config)
        val reloaded = MelodyThemeDefaults.loadVisionConfig(appContext)
        _uiState.update { it.copy(visionConfig = reloaded) }
    }

    // =========================================================================
    // Trash Management (.trash/)
    // =========================================================================

    fun openTrashDialog() {
        _uiState.update { it.copy(showTrashDialog = true, showSettingsDialog = false) }
        refreshTrash()
    }

    fun closeTrashDialog() {
        _uiState.update { it.copy(showTrashDialog = false) }
    }

    fun refreshTrash() {
        _uiState.update { it.copy(isLoadingTrash = true) }
        viewModelScope.launch {
            PythonBridge.listTrash(projectsRoot.absolutePath)
                .onSuccess { res ->
                    _uiState.update { it.copy(trashItems = res.items, isLoadingTrash = false) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoadingTrash = false) }
                    notify("读取回收站失败：${err.message}")
                }
        }
    }

    fun restoreTrashItem(item: TrashItemModel) {
        val targetProject = _uiState.value.activeProject?.path ?: ""
        changeWorkspace(affected = { false }) {
            PythonBridge.restoreTrashItem(projectsRoot.absolutePath, item.trashName, targetProject)
                .onSuccess { restored ->
                    refreshTrash()
                    refreshProjectsListOnly()
                    if (targetProject.isNotBlank()) {
                        loadProjectTreeAndAutoOpen(targetProject, autoOpenFirst = false)
                    }
                    notify("已还原：${restored.name}")
                }
                .onFailure { err ->
                    notify("还原失败：${err.message}")
                }
        }
    }

    fun deleteTrashItem(item: TrashItemModel) {
        viewModelScope.launch {
            PythonBridge.deleteTrashItem(projectsRoot.absolutePath, item.trashName)
                .onSuccess {
                    refreshTrash()
                    notify("已永久删除：${item.originalName}")
                }
                .onFailure { err ->
                    notify("永久删除失败：${err.message}")
                }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            PythonBridge.emptyTrash(projectsRoot.absolutePath)
                .onSuccess { res ->
                    _uiState.update { it.copy(trashItems = emptyList()) }
                    notify("已清空回收站（共删除 ${res.removedCount} 项）")
                }
                .onFailure { err ->
                    notify("清空回收站失败：${err.message}")
                }
        }
    }

    // =========================================================================
    // External File Import & Local Device Save (Android SAF)
    // =========================================================================

    fun inspectBundleFromUri(uri: Uri) {
        changeWorkspace(affected = { false }) {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { stageBundle(it, exportCacheDir) }
                        ?: error("无法读取所选工程包")
                }
            }.getOrElse {
                notify("读取工程包失败：${it.message}")
                return@changeWorkspace
            }
            PythonBridge.inspectProjectBundle(file.absolutePath).onSuccess { preview ->
                _uiState.update { it.copy(bundlePrompt = BundlePrompt(preview, file, exporting = false)) }
            }.onFailure {
                file.delete()
                notify("检查工程包失败：${it.message}")
            }
        }
    }

    fun exportProjectBundle() = prepareBundleExport(includeAttachments = false)

    fun includeBundleAttachments() {
        val prompt = _uiState.value.bundlePrompt ?: return
        if (!prompt.exporting || prompt.includedAttachments || prompt.preview.excludedAttachments.isEmpty()) return
        dismissBundlePrompt()
        prepareBundleExport(includeAttachments = true)
    }

    private fun prepareBundleExport(includeAttachments: Boolean) {
        val root = _uiState.value.activeProject?.path ?: return
        changeWorkspace(keepsTabs = true, affected = { !includeAttachments }) {
            val file = File(exportCacheDir, "bundle-${java.util.UUID.randomUUID()}.melodypack")
            PythonBridge.exportProjectBundle(root, file.absolutePath, includeAttachments).onSuccess { preview ->
                val prompt = BundlePrompt(preview, file, exporting = true, includedAttachments = includeAttachments)
                _uiState.update { it.copy(bundlePrompt = prompt) }
            }.onFailure {
                file.delete()
                notify("导出工程包失败：${it.message}")
            }
        }
    }

    fun dismissBundlePrompt() {
        val prompt = _uiState.value.bundlePrompt ?: return
        _uiState.update { it.copy(bundlePrompt = null) }
        prompt.staged.delete()
    }

    fun confirmBundlePrompt() {
        val prompt = _uiState.value.bundlePrompt ?: return
        if (!prompt.preview.canTransfer || _uiState.value.changingWorkspace) return
        _uiState.update { it.copy(bundlePrompt = null) }
        val file = prompt.staged
        if (prompt.exporting || !prompt.preview.editable) {
            // A future-version project must be passed through byte-for-byte, never reserialized.
            val name = prompt.preview.name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "Melody" }
            val sent = _saveToDeviceEvents.tryEmit(
                SaveToDeviceEvent("$name.melodypack", "application/zip", file.absolutePath)
            )
            if (!sent) {
                file.delete()
                notify("无法打开系统文件选择器，请重试")
            }
            return
        }
        changeWorkspace(onFinished = { file.delete() }) {
            val destination = withContext(Dispatchers.IO) {
                runCatching { newProjectDestination(projectsRoot, prompt.preview.name) }
            }.getOrElse {
                notify("无法创建工程副本：${it.message}")
                return@changeWorkspace
            }
            PythonBridge.importProjectBundle(file.absolutePath, destination.absolutePath)
                .onSuccess { project ->
                    refreshProjectsListOnly()
                    activateProject(project)
                }.onFailure { notify("导入工程包失败：${it.message}") }
        }
    }

    fun cancelDeviceSave(sourceFilePath: String) {
        deleteStagedBundle(exportCacheDir, File(sourceFilePath))
    }

    fun importDocumentFromUri(uri: Uri) {
        val projectRoot = _uiState.value.activeProject?.path
        if (projectRoot == null) {
            notify("请先打开或创建一个项目")
            return
        }
        changeWorkspace(keepsTabs = true) {
            val readResult = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = resolveUriDisplayName(uri) ?: "imported.jianpu"
                    val text = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        readMusicDocument(input, fileName)
                    } ?: throw IllegalStateException("无法读取所选文件内容")
                    fileName to text
                }
            }
            readResult.onSuccess { (fileName, contentText) ->
                PythonBridge.importExternalDocument(projectRoot, fileName, contentText)
                    .onSuccess { created ->
                        refreshProjectsListOnly()
                        loadProjectTreeAndAutoOpen(projectRoot, autoOpenFirst = false)
                        openDocument(
                            TreeNode(
                                relativePath = created.relativePath,
                                name = created.name,
                                kind = created.kind,
                                fullPath = created.fullPath,
                            )
                        )
                        notify(created.warning ?: "已导入文件：${created.name}")
                    }
                    .onFailure { err ->
                        notify("导入失败：${err.message}")
                    }
            }.onFailure { err ->
                notify("读取外部文件失败：${err.message}")
            }
        }
    }

    fun saveActiveCopyToDevice() {
        val tab = _uiState.value.activeTab
        if (tab == null) {
            notify("请先打开一个音乐文件")
            return
        }
        val payload = currentPayloadFor(tab) ?: return
        viewModelScope.launch {
            val writeRes = withContext(Dispatchers.IO) {
                runCatching {
                    val tempFile = File(exportCacheDir, "copy_${tab.name}")
                    tempFile.writeText(payload, Charsets.UTF_8)
                    tempFile
                }
            }
            writeRes.onSuccess { tempFile ->
                val mime = when (tab.kind) {
                    "drum", "mtrack", "staff" -> "application/json"
                    else -> "text/plain"
                }
                _saveToDeviceEvents.tryEmit(
                    SaveToDeviceEvent(
                        suggestedName = tab.name,
                        mimeType = mime,
                        sourceFilePath = tempFile.absolutePath,
                    )
                )
            }.onFailure { err ->
                notify("准备另存为文件失败：${err.message}")
            }
        }
    }

    fun writeFileToUri(sourceFilePath: String, targetUri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val src = File(sourceFilePath)
                    require(src.isFile) { "源文件不存在" }
                    val out = appContext.contentResolver.openOutputStream(targetUri)
                        ?: throw IllegalStateException("无法打开目标保存位置")
                    out.use { output ->
                        src.inputStream().use { input -> input.copyTo(output) }
                    }
                    resolveUriDisplayName(targetUri) ?: src.name
                }
            }
            cancelDeviceSave(sourceFilePath)
            result.onSuccess { savedName ->
                notify("已保存到本地：$savedName")
            }.onFailure { err ->
                notify("保存到本地失败：${err.message}")
            }
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else {
                        null
                    }
                } ?: uri.lastPathSegment?.substringAfterLast('/')
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }

    // =========================================================================
    // Help & Harmony Guide
    // =========================================================================

    fun openHelpSheet() {
        _uiState.update { it.copy(showHelpSheet = true) }
        val state = _uiState.value.harmonyState
        if (state.selectedTopicId == null && state.topics.isNotEmpty()) {
            selectHarmonyTopic(state.topics.first().id)
        }
    }

    fun closeHelpSheet() {
        _uiState.update { it.copy(showHelpSheet = false) }
    }

    // =========================================================================
    // Audio-to-Score (听音识谱)
    // =========================================================================

    fun openAudioTranscribeSheet() {
        _uiState.update {
            it.copy(
                showAudioTranscribeSheet = true,
                audioTranscribeState = AudioTranscribeUiState(),
                imageTranscribeState = ImageTranscribeUiState(),
            )
        }
        startObservingMicRecorder()
    }

    fun closeAudioTranscribeSheet() {
        microphoneRecorder.cancel()
        _uiState.update {
            it.copy(
                showAudioTranscribeSheet = false,
                audioTranscribeState = AudioTranscribeUiState(),
                imageTranscribeState = ImageTranscribeUiState(),
            )
        }
    }

    fun onVisionImageSelected(uri: Uri) {
        viewModelScope.launch {
            val copyResult = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = resolveUriDisplayName(uri) ?: "score_image.png"
                    val ext = displayName.substringAfterLast('.', "png")
                        .lowercase()
                        .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "gif") }
                        ?: "png"
                    val dst = File(previewCacheDir, "vision_omr_input_${System.currentTimeMillis()}.$ext")
                    val input = appContext.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("无法读取所选图片")
                    input.use { stream ->
                        dst.outputStream().use { out -> stream.copyTo(out) }
                    }
                    dst.absolutePath to displayName
                }
            }
            copyResult.onSuccess { (path, name) ->
                _uiState.update {
                    it.copy(
                        imageTranscribeState = ImageTranscribeUiState(
                            selectedImagePath = path,
                            selectedImageName = name,
                        )
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        imageTranscribeState = it.imageTranscribeState.copy(
                            errorMessage = "读取图片失败：${err.message}",
                        )
                    )
                }
            }
        }
    }

    fun runImageTranscription() {
        val state = _uiState.value
        val imagePath = state.imageTranscribeState.selectedImagePath
        val config = state.visionConfig
        if (imagePath.isNullOrBlank()) {
            _uiState.update {
                it.copy(imageTranscribeState = it.imageTranscribeState.copy(errorMessage = "请先选择一张乐谱图片"))
            }
            return
        }
        if (!config.isConfigured) {
            _uiState.update {
                it.copy(imageTranscribeState = it.imageTranscribeState.copy(errorMessage = "请先在设置中配置视觉 API Key"))
            }
            return
        }
        _uiState.update {
            it.copy(
                imageTranscribeState = it.imageTranscribeState.copy(
                    isProcessing = true,
                    errorMessage = null,
                    lastResult = null,
                )
            )
        }
        viewModelScope.launch {
            PythonBridge.transcribeImageToJianpu(
                imagePath = imagePath,
                apiKey = config.apiKey,
                baseUrl = config.baseUrl,
                model = config.model,
            ).onSuccess { result ->
                _uiState.update {
                    it.copy(
                        imageTranscribeState = it.imageTranscribeState.copy(
                            isProcessing = false,
                            lastResult = result,
                            errorMessage = null,
                        )
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        imageTranscribeState = it.imageTranscribeState.copy(
                            isProcessing = false,
                            errorMessage = err.message ?: "图片识谱失败",
                        )
                    )
                }
            }
        }
    }

    fun clearImageTranscribeResult() {
        _uiState.update {
            it.copy(
                imageTranscribeState = it.imageTranscribeState.copy(
                    lastResult = null,
                    errorMessage = null,
                )
            )
        }
    }

    fun applyImageTranscribedAsNewScore() {
        val result = _uiState.value.imageTranscribeState.lastResult ?: return
        val project = _uiState.value.activeProject ?: return
        val baseTitle = result.title.trim().ifBlank {
            "图片识谱_${java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date())}"
        }
        val fileName = "$baseTitle.jianpu"
        changeWorkspace(affected = { false }) {
            PythonBridge.importExternalDocument(project.path, fileName, result.sourceText)
                .onSuccess { created ->
                    refreshProjectsListOnly()
                    loadProjectTreeAndAutoOpen(project.path, autoOpenFirst = false)
                    openDocument(
                        TreeNode(
                            relativePath = created.relativePath,
                            name = created.name,
                            kind = "jianpu",
                            fullPath = created.fullPath,
                        )
                    )
                    closeAudioTranscribeSheet()
                    notify("已生成图片识谱草稿：${created.name}（${result.noteCount} 音符）")
                }
                .onFailure { notify("保存图片识谱草稿失败：${it.message}") }
        }
    }

    fun applyImageTranscribedToActiveScore() {
        val result = _uiState.value.imageTranscribeState.lastResult ?: return
        val active = _uiState.value.activeTab ?: return
        if (active.kind != "jianpu") return
        scoreActionsFor(active.filePath).onApplySourceText(result.sourceText)
        closeAudioTranscribeSheet()
        notify("已将图片识谱结果写入当前简谱（可撤销）")
    }

    fun clearAudioTranscribeResult() {
        _uiState.update {
            it.copy(audioTranscribeState = AudioTranscribeUiState())
        }
    }

    private fun startObservingMicRecorder() {
        if (micObserveJob?.isActive == true) return
        micObserveJob = viewModelScope.launch {
            launch {
                microphoneRecorder.isRecording.collect { rec ->
                    _uiState.update {
                        it.copy(audioTranscribeState = it.audioTranscribeState.copy(isRecording = rec))
                    }
                }
            }
            launch {
                microphoneRecorder.amplitude.collect { amp ->
                    _uiState.update {
                        it.copy(audioTranscribeState = it.audioTranscribeState.copy(amplitude = amp))
                    }
                }
            }
            launch {
                microphoneRecorder.elapsedMs.collect { ms ->
                    _uiState.update {
                        it.copy(audioTranscribeState = it.audioTranscribeState.copy(elapsedMs = ms))
                    }
                }
            }
            launch {
                microphoneRecorder.error.collect { err ->
                    if (err != null) {
                        _uiState.update {
                            it.copy(audioTranscribeState = it.audioTranscribeState.copy(errorMessage = err))
                        }
                    }
                }
            }
        }
    }

    fun startMicTranscribeRecording() {
        startObservingMicRecorder()
        val wavFile = File(previewCacheDir, "mic_transcribe_input.wav")
        _uiState.update {
            it.copy(
                audioTranscribeState = it.audioTranscribeState.copy(
                    errorMessage = null,
                    lastResult = null,
                    elapsedMs = 0L,
                )
            )
        }
        microphoneRecorder.start(wavFile)
    }

    fun cancelMicTranscribeRecording() {
        microphoneRecorder.cancel()
    }

    fun stopAndTranscribeMicRecording(
        key: String,
        bpm: Int,
        numerator: Int,
        denominator: Int,
        quantum: Double = 0.5,
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    audioTranscribeState = it.audioTranscribeState.copy(
                        isRecording = false,
                        isProcessing = true,
                        errorMessage = null,
                    )
                )
            }
            val wavFile = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                microphoneRecorder.stopAndAwaitFile()
            }
            if (wavFile == null) {
                _uiState.update {
                    it.copy(
                        audioTranscribeState = it.audioTranscribeState.copy(
                            isProcessing = false,
                            errorMessage = microphoneRecorder.error.value ?: "未捕获到有效录音，请重试。",
                        )
                    )
                }
                return@launch
            }
            transcribeWav(wavFile, key, bpm, numerator, denominator, quantum)
        }
    }

    fun transcribeLocalWav(uri: Uri, key: String, bpm: Int, numerator: Int, denominator: Int, quantum: Double) {
        val state = _uiState.value.audioTranscribeState
        if (state.isRecording || state.isProcessing) return
        _uiState.update { it.copy(audioTranscribeState = AudioTranscribeUiState(isProcessing = true)) }
        viewModelScope.launch {
            val wav = File(previewCacheDir, "input-${java.util.UUID.randomUUID()}.wav")
            try {
                withContext(Dispatchers.IO) {
                    val stream = appContext.contentResolver.openInputStream(uri) ?: error("无法读取所选 WAV")
                    stream.use { input -> wav.outputStream().use { output -> input.copyBounded(output, 64L * 1024 * 1024) } }
                }
                transcribeWav(wav, key, bpm, numerator, denominator, quantum)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _uiState.update {
                    it.copy(audioTranscribeState = AudioTranscribeUiState(errorMessage = err.message ?: "读取 WAV 失败"))
                }
            } finally {
                wav.delete()
            }
        }
    }

    private suspend fun transcribeWav(
        wavFile: File, key: String, bpm: Int, numerator: Int, denominator: Int, quantum: Double,
    ) {
        val title = "听音识谱_${java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date())}"
        PythonBridge.transcribeAudioToJianpu(
            wavPath = wavFile.absolutePath,
            title = title,
            key = key,
            bpm = bpm,
            numerator = numerator,
            denominator = denominator,
            quantum = quantum,
        ).onSuccess { result ->
            _uiState.update {
                it.copy(
                    audioTranscribeState = it.audioTranscribeState.copy(
                        isProcessing = false,
                        lastResult = result,
                        errorMessage = null,
                    )
                )
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    audioTranscribeState = it.audioTranscribeState.copy(
                        isProcessing = false,
                        errorMessage = err.message ?: "听音识谱失败",
                    )
                )
            }
        }
    }

    fun applyTranscribedAsNewScore() {
        val result = _uiState.value.audioTranscribeState.lastResult ?: return
        val project = _uiState.value.activeProject ?: return
        val relPath = "${result.title}.jianpu"
        changeWorkspace(affected = { false }) {
            PythonBridge.createDocument(project.path, relPath, "jianpu")
                .onSuccess { created ->
                    PythonBridge.saveScore(created.fullPath, result.sourceText)
                        .onSuccess {
                            refreshProjectsListOnly()
                            loadProjectTreeAndAutoOpen(project.path, autoOpenFirst = false)
                            openDocument(
                                TreeNode(
                                    relativePath = created.relativePath,
                                    name = created.name,
                                    kind = "jianpu",
                                    fullPath = created.fullPath,
                                )
                            )
                            closeAudioTranscribeSheet()
                            notify("已生成简谱：${created.name}（${result.noteCount} 音符）")
                        }
                        .onFailure { notify("写入简谱失败：${it.message}") }
                }
                .onFailure { notify("创建简谱失败：${it.message}") }
        }
    }

    fun applyTranscribedToActiveScore() {
        val result = _uiState.value.audioTranscribeState.lastResult ?: return
        val active = _uiState.value.activeTab ?: return
        if (active.kind != "jianpu") return
        scoreActionsFor(active.filePath).onApplySourceText(result.sourceText)
        closeAudioTranscribeSheet()
        notify("已将 ${result.noteCount} 个识别音符写入当前简谱（可撤销）")
    }

    fun selectHarmonyTopic(topicId: String) {
        _uiState.update {
            it.copy(
                harmonyState = it.harmonyState.copy(
                    selectedTopicId = topicId,
                    isLoading = true,
                )
            )
        }
        viewModelScope.launch {
            PythonBridge.readHarmonyGuide(topicId).onSuccess { guide ->
                _uiState.update {
                    it.copy(
                        harmonyState = it.harmonyState.copy(
                            selectedTopicId = guide.topic,
                            selectedTitle = guide.title,
                            content = guide.content,
                            isLoading = false,
                        )
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        harmonyState = it.harmonyState.copy(
                            isLoading = false,
                            content = "加载和声指南失败：${err.message}",
                        )
                    )
                }
            }
        }
    }

    // =========================================================================
    // Project & File Tree Operations
    // =========================================================================

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun resolveDrafts(decision: DraftDecision) {
        draftDecision?.complete(decision)
    }

    /** Serializes project changes with edits, recording callbacks, and save operations. */
    private fun changeWorkspace(
        keepsTabs: Boolean = false,
        affected: (OpenDocumentTab) -> Boolean = { true },
        onFinished: () -> Unit = {},
        change: suspend () -> Unit,
    ) {
        val state = _uiState.value
        if (state.changingWorkspace) {
            onFinished()
            return
        }
        if (state.audioTranscribeState.isRecording || state.audioTranscribeState.isProcessing ||
            state.imageTranscribeState.isProcessing
        ) {
            onFinished()
            notify("请先结束录音或等识谱完成")
            return
        }
        _uiState.update { it.copy(changingWorkspace = true) }
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val pendingSource = _uiState.value.openTabs.firstOrNull { affected(it) && it.hasRawDraft }
                    if (pendingSource != null) {
                        notify("请先应用或还原 ${pendingSource.relativePath} 的简谱源码")
                        return@withLock
                    }
                    if (!prepareWorkspaceChange(
                            finishRecording = { finishRecordingLocked() },
                            drafts = { _uiState.value.openTabs.filter { it.dirty && affected(it) } },
                            choose = { tabs ->
                                val response = CompletableDeferred<DraftDecision>()
                                draftDecision = response
                                val prompt = DraftPrompt(tabs.map { it.relativePath }, keepsTabs)
                                _uiState.update { it.copy(draftPrompt = prompt) }
                                val decision = response.await()
                                _uiState.update { it.copy(draftPrompt = null) }
                                decision
                            },
                            save = { saveTabLocked(it) },
                        )
                    ) return@withLock
                    change()
                }
            } finally {
                draftDecision = null
                onFinished()
                _uiState.update { it.copy(changingWorkspace = false, draftPrompt = null) }
            }
        }
    }

    private suspend fun activateProject(project: ProjectInfo) {
        // Resolve the target first. A missing folder must not close the previous project's tabs.
        PythonBridge.listProjectTree(project.path).onSuccess { tree ->
            invalidatePlayback()
            renderJobs.values.forEach { it.cancel() }
            renderJobs.clear()
            MelodyThemeDefaults.saveLastProject(appContext, project.path)
            _uiState.update {
                it.copy(
                    activeProject = project,
                    sync = ProjectSyncUi(),
                    openTabs = emptyList(),
                    activeTabPath = null,
                    searchQuery = "",
                    treeItems = tree.items,
                )
            }
            val first = tree.items.firstOrNull { it.kind == "jianpu" }
                ?: tree.items.firstOrNull { it.kind != "folder" }
            if (first != null) openDocument(first)
            projectSync.saved(project.path)
        }.onFailure { notify("打开项目失败：${it.message}") }
    }

    private suspend fun reloadAfterSync(root: String) {
        // The engine has already committed the validated snapshot. Old tabs and undo stacks
        // must never write pre-sync data back, even if reloading the tree subsequently fails.
        invalidatePlayback()
        renderJobs.values.forEach { it.cancel() }
        renderJobs.clear()
        val previous = _uiState.value.activeTabPath
        _uiState.update { it.copy(openTabs = emptyList(), activeTabPath = null, treeItems = emptyList()) }
        refreshProjectsListOnly()
        val tree = PythonBridge.listProjectTree(root).getOrThrow()
        _uiState.update { it.copy(treeItems = tree.items) }
        val choice = tree.items.firstOrNull { it.fullPath == previous && it.kind != "folder" }
            ?: tree.items.firstOrNull { it.kind != "folder" }
        if (choice != null) openDocument(choice)
    }

    fun selectProject(project: ProjectInfo) {
        if (_uiState.value.activeProject?.path == project.path) return
        changeWorkspace { activateProject(project) }
    }

    fun createProject(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) {
            notify("请输入项目名称")
            return
        }
        changeWorkspace {
            PythonBridge.createProject(projectsRoot.absolutePath, clean).onSuccess { created ->
                refreshProjectsListOnly()
                activateProject(created)
            }.onFailure { err ->
                notify("创建项目失败：${err.message}")
            }
        }
    }

    fun deleteProject(project: ProjectInfo) {
        changeWorkspace(affected = { _uiState.value.activeProject?.path == project.path }) {
            if (_uiState.value.activeProject?.path == project.path) {
                invalidatePlayback()
            }
            PythonBridge.deleteProject(project.path).onSuccess {
                val ensured = PythonBridge.ensureDefaultProject(projectsRoot.absolutePath)
                ensured.onSuccess { res ->
                    val nextActive = res.projects.firstOrNull { it.path == _uiState.value.activeProject?.path }
                        ?: res.project
                    val switching = nextActive.path != _uiState.value.activeProject?.path
                    _uiState.update {
                        it.copy(
                            projects = res.projects,
                            activeProject = nextActive,
                            sync = if (switching) ProjectSyncUi() else it.sync,
                            openTabs = if (switching) emptyList() else it.openTabs,
                            activeTabPath = if (switching) null else it.activeTabPath,
                        )
                    }
                    MelodyThemeDefaults.saveLastProject(appContext, nextActive.path)
                    if (switching) {
                        loadProjectTreeAndAutoOpen(nextActive.path, autoOpenFirst = true)
                    }
                    notify("已将项目移入回收站：${project.name}")
                }
            }.onFailure { err ->
                notify("删除项目失败：${err.message}")
            }
        }
    }

    fun createDocument(relativePath: String, kind: String) {
        val projectRoot = _uiState.value.activeProject?.path ?: return
        val clean = relativePath.trim()
        if (clean.isEmpty()) {
            notify("请输入文件名")
            return
        }
        changeWorkspace(affected = { false }) {
            PythonBridge.createDocument(projectRoot, clean, kind).onSuccess { created ->
                refreshProjectsListOnly()
                loadProjectTreeAndAutoOpen(projectRoot, autoOpenFirst = false)
                val node = TreeNode(
                    relativePath = created.relativePath,
                    name = created.name,
                    kind = created.kind,
                    fullPath = created.fullPath,
                )
                openDocument(node)
                notify("已新建：${created.name}")
            }.onFailure { err ->
                notify("新建文件失败：${err.message}")
            }
        }
    }

    fun createFolder(relativePath: String) {
        val projectRoot = _uiState.value.activeProject?.path ?: return
        val clean = relativePath.trim()
        if (clean.isEmpty()) {
            notify("请输入文件夹名称")
            return
        }
        changeWorkspace(affected = { false }) {
            PythonBridge.createFolder(projectRoot, clean).onSuccess { created ->
                loadProjectTreeAndAutoOpen(projectRoot, autoOpenFirst = false)
                notify("已新建文件夹：${created.name}")
            }.onFailure { err ->
                notify("新建文件夹失败：${err.message}")
            }
        }
    }

    fun renameItem(node: TreeNode, newName: String) {
        val projectRoot = _uiState.value.activeProject?.path ?: return
        val clean = newName.trim()
        if (clean.isEmpty()) {
            notify("新名称不能为空")
            return
        }
        changeWorkspace(affected = { false }) {
            PythonBridge.renameItem(projectRoot, node.relativePath, clean).onSuccess { renamed ->
                invalidatePlayback()
                val tabs = _uiState.value.openTabs
                val updated = tabs.map { it.afterRename(renamed) }
                val paths = tabs.indices.associate { tabs[it].filePath to updated[it].filePath }
                _uiState.update { state ->
                    state.copy(openTabs = updated, activeTabPath = paths[state.activeTabPath])
                }
                lastRecordedTabPath = paths[lastRecordedTabPath]
                paths.forEach { (old, current) ->
                    if (old != current) {
                        renderJobs.remove(old)?.cancel()
                        scheduleScoreRender(current)
                    }
                }
                loadProjectTreeAndAutoOpen(projectRoot, autoOpenFirst = false)
                notify("已重命名为：${renamed.name}")
            }.onFailure { err ->
                notify("重命名失败：${err.message}")
            }
        }
    }

    fun deleteItem(node: TreeNode) {
        val projectRoot = _uiState.value.activeProject?.path ?: return
        changeWorkspace(affected = { tab ->
            tab.filePath == node.fullPath ||
                (node.kind == "folder" && tab.relativePath.startsWith("${node.relativePath}/"))
        }) {
            PythonBridge.deleteItem(projectRoot, node.relativePath).onSuccess {
                _uiState.update { state ->
                    val remaining = state.openTabs.filterNot { tab ->
                        tab.filePath == node.fullPath ||
                            (node.kind == "folder" && tab.relativePath.startsWith("${node.relativePath}/"))
                    }
                    val nextActive = if (remaining.any { it.filePath == state.activeTabPath }) {
                        state.activeTabPath
                    } else {
                        remaining.lastOrNull()?.filePath
                    }
                    state.copy(openTabs = remaining, activeTabPath = nextActive)
                }
                refreshProjectsListOnly()
                loadProjectTreeAndAutoOpen(projectRoot, autoOpenFirst = false)
                notify("已移入回收站：${node.name}")
            }.onFailure { err ->
                notify("删除失败：${err.message}")
            }
        }
    }

    private suspend fun refreshProjectsListOnly() {
        PythonBridge.listProjects(projectsRoot.absolutePath).onSuccess { res ->
            _uiState.update { state ->
                val updatedActive = res.projects.firstOrNull { it.path == state.activeProject?.path }
                    ?: state.activeProject
                state.copy(projects = res.projects, activeProject = updatedActive)
            }
        }
    }

    // =========================================================================
    // Document Tabs & Save / Undo / Redo
    // =========================================================================

    fun openDocument(node: TreeNode) {
        if (node.kind == "folder") return
        val existing = _uiState.value.openTabs.firstOrNull { it.filePath == node.fullPath }
        if (existing != null) {
            selectTab(existing.filePath)
            return
        }

        viewModelScope.launch {
            mutationMutex.withLock {
                val root = _uiState.value.activeProject?.path ?: return@withLock
                if (File(root, node.relativePath).absolutePath != node.fullPath) return@withLock
                if (!finishRecordingLocked()) return@withLock
                if (_uiState.value.openTabs.any { it.filePath == node.fullPath }) {
                    selectTab(node.fullPath)
                    return@withLock
                }
                when (node.kind) {
                    "jianpu" -> {
                        PythonBridge.loadScore(node.fullPath).onSuccess { doc ->
                            val state = _uiState.value
                            val tab = OpenDocumentTab(
                                filePath = node.fullPath,
                                relativePath = node.relativePath,
                                name = node.name,
                                kind = "jianpu",
                                scoreState = ScoreEditorState(
                                    document = doc,
                                    barsPerRow = state.defaultBarsPerRow,
                                    ornaments = state.ornaments,
                                    pianoState = PianoPanelState(
                                        instruments = state.instruments,
                                        midiStatus = state.midiStatus,
                                    ),
                                ),
                            )
                            addOrActivateTab(tab)
                            scheduleScoreRender(tab.filePath)
                        }.onFailure { err ->
                            notify("打开简谱失败：${err.message}")
                        }
                    }
                    "staff" -> {
                        PythonBridge.loadStaff(node.fullPath).onSuccess { doc ->
                            val state = _uiState.value
                            val piano = PianoPanelState(instruments = state.instruments, midiStatus = state.midiStatus)
                            val tab = OpenDocumentTab(
                                filePath = node.fullPath,
                                relativePath = node.relativePath,
                                name = node.name,
                                kind = "staff",
                                staffState = StaffEditorState(document = doc, pianoState = piano),
                            )
                            addOrActivateTab(tab)
                            scheduleScoreRender(tab.filePath)
                        }.onFailure { notify("打开五线谱失败：${it.message}") }
                    }
                    "drum" -> {
                        PythonBridge.loadDrum(node.fullPath).onSuccess { doc ->
                            val state = _uiState.value
                            val tab = OpenDocumentTab(
                                filePath = node.fullPath,
                                relativePath = node.relativePath,
                                name = node.name,
                                kind = "drum",
                                drumState = DrumEditorState(
                                    document = doc,
                                    drumKits = state.drumKits,
                                    drumVoices = state.drumVoices,
                                ),
                            )
                            addOrActivateTab(tab)
                        }.onFailure { err ->
                            notify("打开鼓点失败：${err.message}")
                        }
                    }
                    "mtrack" -> {
                        PythonBridge.loadArrangement(node.fullPath).onSuccess { doc ->
                            val state = _uiState.value
                            val tab = OpenDocumentTab(
                                filePath = node.fullPath,
                                relativePath = node.relativePath,
                                name = node.name,
                                kind = "mtrack",
                                arrangementState = ArrangementEditorState(
                                    document = doc,
                                    instruments = state.instruments,
                                    availableAssets = state.projectAssets,
                                    selectedTrackIndex = if (doc.tracks.isNotEmpty()) 0 else null,
                                ),
                            )
                            addOrActivateTab(tab)
                        }.onFailure { err ->
                            notify("打开多轨工程失败：${err.message}")
                        }
                    }
                }
            }
        }
    }

    private fun addOrActivateTab(tab: OpenDocumentTab) {
        invalidatePlayback()
        _uiState.update { state ->
            val exists = state.openTabs.any { it.filePath == tab.filePath }
            val list = if (exists) {
                state.openTabs.map { if (it.filePath == tab.filePath) tab else it }
            } else {
                state.openTabs + tab
            }
            state.copy(openTabs = list, activeTabPath = tab.filePath)
        }
    }

    fun selectTab(filePath: String) {
        if (_uiState.value.activeTabPath == filePath) return
        if (activeRecordingTabPath != null) {
            viewModelScope.launch {
                mutationMutex.withLock {
                    if (finishRecordingLocked()) selectTab(filePath)
                }
            }
            return
        }
        invalidatePlayback()
        _uiState.update { it.copy(activeTabPath = filePath) }
        val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath }
        if ((tab?.kind == "jianpu" && tab.scoreState?.renderResult == null) ||
            (tab?.kind == "staff" && tab.staffState?.preview == null)
        ) {
            scheduleScoreRender(filePath)
        }
    }

    fun closeTab(filePath: String) {
        changeWorkspace(affected = { it.filePath == filePath }) {
            closeTabLocked(filePath)
        }
    }

    private fun closeTabLocked(filePath: String) {
        if (_uiState.value.activeTabPath == filePath) {
            invalidatePlayback()
        }
        renderJobs.remove(filePath)?.cancel()
        _uiState.update { state ->
            val idx = state.openTabs.indexOfFirst { it.filePath == filePath }
            if (idx < 0) return@update state
            val nextTabs = state.openTabs.filterNot { it.filePath == filePath }
            val nextActive = if (state.activeTabPath == filePath) {
                nextTabs.getOrNull((idx - 1).coerceAtLeast(0))?.filePath
            } else {
                state.activeTabPath
            }
            state.copy(openTabs = nextTabs, activeTabPath = nextActive)
        }
    }

    fun saveActiveTab(onSaved: (() -> Unit)? = null) {
        val tab = _uiState.value.activeTab ?: return
        saveTab(tab.filePath, onSaved)
    }

    fun saveTab(filePath: String, onSaved: (() -> Unit)? = null) {
        viewModelScope.launch {
            mutationMutex.withLock {
                if (activeRecordingTabPath == filePath && !finishRecordingLocked()) return@withLock
                val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return@withLock
                if (saveTabLocked(tab)) {
                    notify("已保存：${tab.name}")
                    onSaved?.invoke()
                }
            }
        }
    }

    private suspend fun saveTabLocked(tab: OpenDocumentTab): Boolean {
        if (tab.hasRawDraft) {
            notify("请先应用或还原 ${tab.relativePath} 的简谱源码")
            return false
        }
        val payload = currentPayloadFor(tab)
        if (payload == null) {
            notify("无法保存文档：${tab.relativePath}")
            return false
        }
        val result = when (tab.kind) {
            "jianpu" -> PythonBridge.saveScore(tab.filePath, payload).onSuccess { saved ->
                updateTab(tab.filePath) { it.copy(dirty = false, scoreState = it.scoreState?.copy(document = saved)) }
            }
            "staff" -> PythonBridge.saveStaff(tab.filePath, payload).onSuccess { saved ->
                updateTab(tab.filePath) { it.copy(dirty = false, staffState = it.staffState?.copy(document = saved)) }
            }
            "drum" -> PythonBridge.saveDrum(tab.filePath, payload).onSuccess { saved ->
                updateTab(tab.filePath) { it.copy(dirty = false, drumState = it.drumState?.copy(document = saved)) }
            }
            "mtrack" -> PythonBridge.saveArrangement(tab.filePath, payload).onSuccess { saved ->
                updateTab(tab.filePath) {
                    it.copy(dirty = false, arrangementState = it.arrangementState?.copy(document = saved))
                }
            }
            else -> {
                notify("暂不支持保存此类型：${tab.name}")
                return false
            }
        }
        result.onFailure { notify("保存 ${tab.relativePath} 失败：${it.message}") }
        if (result.isSuccess) _uiState.value.activeProject?.path?.let(projectSync::saved)
        return result.isSuccess
    }

    fun undoActiveTab() {
        viewModelScope.launch {
            mutationMutex.withLock {
                if (!finishRecordingLocked()) return@withLock
                val tab = _uiState.value.activeTab ?: return@withLock
                val previous = tab.undoStack.lastOrNull() ?: return@withLock
                invalidatePlayback()
                when (previous) {
                    is UndoSnapshot.Score -> {
                        val currentDoc = tab.scoreState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = t.undoStack.dropLast(1),
                                redoStack = (t.redoStack + UndoSnapshot.Score(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                scoreState = t.scoreState?.copy(
                                    document = previous.document,
                                    selectedBar = null,
                                    selectedNote = null,
                                    slurAnchor = null,
                                ),
                            )
                        }
                        scheduleScoreRender(tab.filePath)
                    }
                    is UndoSnapshot.Staff -> {
                        val currentDoc = tab.staffState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = t.undoStack.dropLast(1),
                                redoStack = (t.redoStack + UndoSnapshot.Staff(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                staffState = t.staffState?.copy(document = previous.document),
                            )
                        }
                        scheduleScoreRender(tab.filePath)
                    }
                    is UndoSnapshot.Drum -> {
                        val currentDoc = tab.drumState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = t.undoStack.dropLast(1),
                                redoStack = (t.redoStack + UndoSnapshot.Drum(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                drumState = t.drumState?.copy(document = previous.document),
                            )
                        }
                    }
                    is UndoSnapshot.Arrangement -> {
                        val currentDoc = tab.arrangementState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = t.undoStack.dropLast(1),
                                redoStack = (t.redoStack + UndoSnapshot.Arrangement(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                arrangementState = t.arrangementState?.copy(
                                    document = previous.document,
                                    selectedClipIndex = null,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    fun redoActiveTab() {
        viewModelScope.launch {
            mutationMutex.withLock {
                if (!finishRecordingLocked()) return@withLock
                val tab = _uiState.value.activeTab ?: return@withLock
                val next = tab.redoStack.lastOrNull() ?: return@withLock
                invalidatePlayback()
                when (next) {
                    is UndoSnapshot.Score -> {
                        val currentDoc = tab.scoreState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = (t.undoStack + UndoSnapshot.Score(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                redoStack = t.redoStack.dropLast(1),
                                scoreState = t.scoreState?.copy(
                                    document = next.document,
                                    selectedBar = null,
                                    selectedNote = null,
                                    slurAnchor = null,
                                ),
                            )
                        }
                        scheduleScoreRender(tab.filePath)
                    }
                    is UndoSnapshot.Staff -> {
                        val currentDoc = tab.staffState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = (t.undoStack + UndoSnapshot.Staff(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                redoStack = t.redoStack.dropLast(1),
                                staffState = t.staffState?.copy(document = next.document),
                            )
                        }
                        scheduleScoreRender(tab.filePath)
                    }
                    is UndoSnapshot.Drum -> {
                        val currentDoc = tab.drumState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = (t.undoStack + UndoSnapshot.Drum(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                redoStack = t.redoStack.dropLast(1),
                                drumState = t.drumState?.copy(document = next.document),
                            )
                        }
                    }
                    is UndoSnapshot.Arrangement -> {
                        val currentDoc = tab.arrangementState?.document ?: return@withLock
                        updateTab(tab.filePath) { t ->
                            t.copy(
                                dirty = true,
                                undoStack = (t.undoStack + UndoSnapshot.Arrangement(currentDoc)).takeLast(MAX_UNDO_DEPTH),
                                redoStack = t.redoStack.dropLast(1),
                                arrangementState = t.arrangementState?.copy(
                                    document = next.document,
                                    selectedClipIndex = null,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun updateTab(filePath: String, transform: (OpenDocumentTab) -> OpenDocumentTab) {
        _uiState.update { state ->
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.filePath == filePath) transform(tab) else tab
                }
            )
        }
    }

    private fun commitScoreMutation(
        filePath: String,
        newDoc: ScoreDocument,
        selectedBar: Int? = null,
        selectedNote: Int? = null,
        clearSlurAnchor: Boolean = false,
        recordUndo: Boolean = true,
    ) {
        invalidatePlayback()
        updateTab(filePath) { tab ->
            val currentState = tab.scoreState ?: return@updateTab tab
            val nextUndo = if (recordUndo) {
                (tab.undoStack + UndoSnapshot.Score(currentState.document)).takeLast(MAX_UNDO_DEPTH)
            } else {
                tab.undoStack
            }
            tab.copy(
                dirty = true,
                undoStack = nextUndo,
                redoStack = if (recordUndo) emptyList() else tab.redoStack,
                scoreState = currentState.copy(
                    document = newDoc,
                    selectedBar = selectedBar,
                    selectedNote = selectedNote,
                    slurAnchor = if (clearSlurAnchor) null else currentState.slurAnchor,
                ),
            )
        }
        scheduleScoreRender(filePath)
    }

    private suspend fun renderStaff(tab: OpenDocumentTab, editor: StaffEditorState) {
        val path = tab.filePath
        val ui = _uiState.value
        val output = File(previewCacheDir, "staff_${java.util.UUID.randomUUID()}.png")
        updateTab(path) { it.copy(staffState = it.staffState?.copy(rendering = true, error = null)) }
        PythonBridge.renderStaffPreview(
            editor.document.staffJson, output.absolutePath, ui.themeId.key, ui.defaultBarsPerRow,
            DEFAULT_SCORE_RENDER_WIDTH,
        ).onSuccess { preview ->
            updateTab(path) { it.copy(staffState = it.staffState?.copy(preview = preview, rendering = false)) }
            editor.preview?.let { File(it.pngPath).delete() }
        }.onFailure { err ->
            output.delete()
            updateTab(path) {
                it.copy(staffState = it.staffState?.copy(rendering = false, error = err.message ?: "五线谱渲染失败"))
            }
            notify("五线谱渲染失败：${err.message}")
        }
    }

    fun convertActiveToStaff() {
        val sourcePath = _uiState.value.activeTabPath ?: return
        changeWorkspace(affected = { false }) {
            val state = _uiState.value
            val project = state.activeProject ?: return@changeWorkspace
            val tab = state.openTabs.firstOrNull { it.filePath == sourcePath } ?: return@changeWorkspace
            val source = tab.scoreState?.document?.sourceText ?: return@changeWorkspace
            val converted = PythonBridge.convertToStaff(source).getOrElse {
                notify("转换失败：${it.message}")
                return@changeWorkspace
            }
            val target = File(tab.name).nameWithoutExtension + ".staff"
            // Import-exclusive creation selects a new name if that project file already exists.
            PythonBridge.importExternalDocument(project.path, target, converted.staffJson)
                .onSuccess { created ->
                    refreshProjectsListOnly()
                    loadProjectTreeAndAutoOpen(project.path, autoOpenFirst = false)
                    openDocument(TreeNode(created.relativePath, created.name, "staff", fullPath = created.fullPath))
                    notify("已转换为新五线谱：${created.name}")
                }.onFailure { notify("保存五线谱失败：${it.message}") }
        }
    }

    fun editStaff(filePath: String, operation: String) {
        viewModelScope.launch {
            mutationMutex.withLock {
                val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return@withLock
                val editor = tab.staffState ?: return@withLock
                if (editor.pianoState.isRecording) return@withLock
                PythonBridge.editStaff(editor.document.staffJson, operation)
                    .onSuccess { commitStaff(filePath, it) }
                    .onFailure { notify("编辑五线谱失败：${it.message}") }
            }
        }
    }

    private fun commitStaff(filePath: String, next: StaffDocument) {
        invalidatePlayback()
        updateTab(filePath) { tab ->
            val editor = tab.staffState ?: return@updateTab tab
            tab.copy(
                dirty = true,
                staffState = editor.copy(document = next.copy(filePath = filePath)),
                undoStack = (tab.undoStack + UndoSnapshot.Staff(editor.document)).takeLast(MAX_UNDO_DEPTH),
                redoStack = emptyList(),
            )
        }
        scheduleScoreRender(filePath)
    }

    private fun scheduleScoreRender(filePath: String) {
        renderJobs[filePath]?.cancel()
        renderJobs[filePath] = viewModelScope.launch {
            val state = _uiState.value
            val tab = state.openTabs.firstOrNull { it.filePath == filePath } ?: return@launch
            if (tab.staffState != null) {
                renderStaff(tab, tab.staffState)
                return@launch
            }
            val scoreState = tab.scoreState ?: return@launch
            updateTab(filePath) { t ->
                t.copy(scoreState = t.scoreState?.copy(isRendering = true))
            }
            val pngFile = File(previewCacheDir, "score_${filePath.hashCode().toUInt()}.png")
            val result = PythonBridge.renderScorePng(
                sourceText = scoreState.document.sourceText,
                outputPng = pngFile.absolutePath,
                theme = state.themeId.key,
                barsPerRow = scoreState.barsPerRow,
                width = DEFAULT_SCORE_RENDER_WIDTH,
                selectedBar = scoreState.selectedBar ?: -1,
                selectedNote = scoreState.selectedNote ?: -1,
            )
            result.onSuccess { renderRes ->
                updateTab(filePath) { t ->
                    val s = t.scoreState ?: return@updateTab t
                    t.copy(
                        scoreState = s.copy(
                            renderResult = renderRes,
                            renderVersion = s.renderVersion + 1L,
                            isRendering = false,
                        )
                    )
                }
            }.onFailure { err ->
                updateTab(filePath) { t ->
                    t.copy(scoreState = t.scoreState?.copy(isRendering = false))
                }
                notify("渲染谱面失败：${err.message}")
            }
        }
    }

    // =========================================================================
    // Score Editor Actions Factory
    // =========================================================================

    fun scoreActionsFor(filePath: String): ScoreEditorActions = ScoreEditorActions(
        onSelectNote = { bar, index ->
            val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath }
            val note = if (bar != null && index != null) tab?.scoreState?.document?.findNote(bar, index) else null
            if (note?.midiPitch != null) {
                liveAudioEngine.playNote(note.midiPitch, _uiState.value.playbackInstrument, 92)
            }
            updateTab(filePath) { t ->
                t.copy(
                    scoreState = t.scoreState?.copy(
                        selectedBar = bar,
                        selectedNote = index,
                    )
                )
            }
            scheduleScoreRender(filePath)
        },
        onEditNote = { bar, index, degree, octave, beats, accidental, ornament ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.editScoreNote(src, bar, index, degree, octave, beats, accidental, ornament)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = bar,
                                selectedNote = index,
                            )
                            updated.findNote(bar, index)?.midiPitch?.let { pitch ->
                                liveAudioEngine.playNote(pitch, _uiState.value.playbackInstrument, 95)
                            }
                        }
                        .onFailure { notify("修改音符失败：${it.message}") }
                }
            }
        },
        onInsertNote = { bar, index, degree, octave, beats, accidental ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.insertScoreNote(src, bar, index, degree, octave, beats, accidental)
                        .onSuccess { updated ->
                            val insBar = updated.insertedBar ?: bar.takeIf { it > 0 }
                            val insIdx = updated.insertedIndex ?: index.takeIf { it > 0 }
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = insBar,
                                selectedNote = insIdx,
                            )
                            if (insBar != null && insIdx != null) {
                                updated.findNote(insBar, insIdx)?.midiPitch?.let { pitch ->
                                    liveAudioEngine.playNote(pitch, _uiState.value.playbackInstrument, 95)
                                }
                            }
                        }
                        .onFailure { notify("插入音符失败：${it.message}") }
                }
            }
        },
        onDeleteNote = { bar, index ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.deleteScoreNote(src, bar, index)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = null,
                                selectedNote = null,
                                clearSlurAnchor = true,
                            )
                        }
                        .onFailure { notify("删除音符失败：${it.message}") }
                }
            }
        },
        onAddBar = {
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.addScoreBar(src)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = updated.barCount.takeIf { it > 0 },
                                selectedNote = 1,
                            )
                        }
                        .onFailure { notify("新增小节失败：${it.message}") }
                }
            }
        },
        onReflowMeasures = {
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.reflowScore(src)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = null,
                                selectedNote = null,
                                clearSlurAnchor = true,
                            )
                            notify("已整理小节并补齐拍数（可撤销）")
                        }
                        .onFailure { notify("整理小节失败：${it.message}") }
                }
            }
        },
        onSmartAddNote = { degree, octave, beats, accidental ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.smartAddScoreNote(src, degree, octave, beats, accidental)
                        .onSuccess { updated ->
                            val insBar = updated.insertedBar
                            val insIdx = updated.insertedIndex
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = insBar,
                                selectedNote = insIdx,
                            )
                            if (insBar != null && insIdx != null) {
                                updated.findNote(insBar, insIdx)?.midiPitch?.let { pitch ->
                                    liveAudioEngine.playNote(pitch, _uiState.value.playbackInstrument, 95)
                                }
                            }
                        }
                        .onFailure { notify("添加音符失败：${it.message}") }
                }
            }
        },
        onSetSlurAnchor = { anchor ->
            updateTab(filePath) { t ->
                t.copy(scoreState = t.scoreState?.copy(slurAnchor = anchor))
            }
        },
        onToggleSlur = { startBar, startNote, endBar, endNote ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.toggleScoreSlur(src, startBar, startNote, endBar, endNote)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = endBar,
                                selectedNote = endNote,
                                clearSlurAnchor = true,
                            )
                        }
                        .onFailure { notify("连音线设置失败：${it.message}") }
                }
            }
        },
        onRemoveSlur = { bar, index ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.removeScoreSlur(src, bar, index)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = bar,
                                selectedNote = index,
                                clearSlurAnchor = true,
                            )
                        }
                        .onFailure { notify("移除连音线失败：${it.message}") }
                }
            }
        },
        onUpdateMeta = { title, key, bpm, numerator, denominator ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val src = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.scoreState?.document?.sourceText ?: return@withLock
                    PythonBridge.updateScoreMeta(src, title, key, bpm, numerator, denominator)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = null,
                                selectedNote = null,
                            )
                        }
                        .onFailure { notify("更新乐谱设置失败：${it.message}") }
                }
            }
        },
        onSetKeyChange = { bar, newKey ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return@withLock
                    val scoreState = tab.scoreState ?: return@withLock
                    PythonBridge.setScoreKeyChange(scoreState.document.sourceText, bar, newKey)
                        .onSuccess { updated ->
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = updated,
                                selectedBar = scoreState.selectedBar,
                                selectedNote = scoreState.selectedNote,
                            )
                            val label = newKey.trim()
                            notify(
                                if (label.isEmpty()) "已清除第 ${bar} 小节转调"
                                else "已设置第 ${bar} 小节转调 1=$label"
                            )
                        }
                        .onFailure { notify("设置转调失败：${it.message}") }
                }
            }
        },
        onChangeBarsPerRow = { bars ->
            val clamped = bars.coerceIn(0, 8)
            updateTab(filePath) { t ->
                t.copy(scoreState = t.scoreState?.copy(barsPerRow = clamped))
            }
            scheduleScoreRender(filePath)
        },
        onToggleSourceEditor = {
            updateTab(filePath) { t ->
                val s = t.scoreState ?: return@updateTab t
                t.copy(scoreState = s.copy(showSourceEditor = !s.showSourceEditor))
            }
        },
        onSourceDraftChanged = { text ->
            updateTab(filePath) { tab ->
                val score = tab.scoreState ?: return@updateTab tab
                tab.copy(scoreState = score.copy(sourceDraft = text.takeUnless { it == score.document.sourceText }))
            }
        },
        onApplySourceText = { newSourceText ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return@withLock
                    val tempDoc = tab.scoreState?.document ?: return@withLock
                    val scratchFile = File(previewCacheDir, "parse_${filePath.hashCode().toUInt()}.jianpu")
                    val parseResult = PythonBridge.saveScore(scratchFile.absolutePath, newSourceText)
                    scratchFile.delete()
                    parseResult
                        .onSuccess { parsed ->
                            updateTab(filePath) { current ->
                                val state = current.scoreState ?: return@updateTab current
                                if (state.sourceDraft != newSourceText) current
                                else current.copy(scoreState = state.copy(sourceDraft = null))
                            }
                            commitScoreMutation(
                                filePath = filePath,
                                newDoc = parsed.copy(filePath = tempDoc.filePath),
                                selectedBar = null,
                                selectedNote = null,
                                clearSlurAnchor = true,
                            )
                            notify("已从源码更新乐谱")
                        }
                        .onFailure { notify("源码解析失败：${it.message}") }
                }
            }
        },
        pianoActions = pianoActionsFor(filePath),
    )

    fun pianoActionsFor(filePath: String) = PianoPanelActions(
        onToggleExpanded = {
            updateTab(filePath) { tab ->
                tab.withPiano { piano ->
                    if (!piano.expanded) {
                        liveAudioEngine.prewarmPianoRange(piano.startOctave, piano.keyboardInstrument)
                    }
                    piano.copy(expanded = !piano.expanded)
                }
            }
        },
        onSelectKeyboardInstrument = { instrument ->
            updateTab(filePath) { tab ->
                tab.withPiano { piano ->
                    liveAudioEngine.prewarmPianoRange(piano.startOctave, instrument)
                    piano.copy(keyboardInstrument = instrument)
                }
            }
        },
        onChangeStartOctave = { octave ->
            val clamped = octave.coerceIn(2, 5)
            updateTab(filePath) { tab ->
                tab.withPiano { piano ->
                    liveAudioEngine.prewarmPianoRange(clamped, piano.keyboardInstrument)
                    piano.copy(startOctave = clamped, heldPitches = emptySet())
                }
            }
        },
        onChangeRecordingQuantum = { quantum ->
            val valid = if (quantum == 0.25 || quantum == 0.125) quantum else 0.5
            updateTab(filePath) { tab -> tab.withPiano { it.copy(recordingQuantum = valid) } }
        },
        onRefreshMidi = {
            midiInputManager.refreshDevices()
            notify(midiInputManager.status.value.statusText)
        },
        onNoteOn = { pitch, velocity -> onPianoNoteOn(pitch, velocity, source = "touch") },
        onNoteOff = { pitch -> onPianoNoteOff(pitch, source = "touch") },
        onStartRecording = { startRecording(filePath) },
        onFinishRecording = { finishRecording(filePath) },
        onExportRecordedMidi = { exportRecordedMidi(filePath) },
    )

    fun onPianoNoteOn(pitch: Int, velocity: Int = 100, source: String = "touch") {
        if (_uiState.value.recordingFailure != null) return
        val tab = _uiState.value.activeTab ?: return
        val piano = tab.piano ?: return
        liveAudioEngine.playNote(pitch, piano.keyboardInstrument, velocity)
        updateTab(tab.filePath) { t -> t.withPiano { it.copy(heldPitches = it.heldPitches + pitch) } }
        if (piano.isRecording) recordKey(tab, pitch, velocity, source)
    }

    fun onPianoNoteOff(pitch: Int, source: String = "touch") {
        if (_uiState.value.recordingFailure != null) return
        val tab = _uiState.value.activeTab ?: return
        val piano = tab.piano ?: return
        updateTab(tab.filePath) { t -> t.withPiano { it.copy(heldPitches = it.heldPitches - pitch) } }
        if (piano.isRecording) recordKey(tab, pitch, null, source)
    }

    private fun recordKey(tab: OpenDocumentTab, pitch: Int, velocity: Int?, source: String) {
        val path = tab.filePath
        viewModelScope.launch {
            mutationMutex.withLock {
                if (activeRecordingTabPath != path) return@withLock
                val sessionId = sessionIdFor(path)
                val result = if (velocity == null) PythonBridge.recordNoteOff(sessionId, pitch, source)
                    else PythonBridge.recordNoteOn(sessionId, pitch, velocity, source)
                result.onSuccess { step ->
                    updateTab(path) { current ->
                        val counted = current.withPiano { it.copy(recordedNoteCount = step.noteCount) }
                        val score = counted.scoreState ?: return@updateTab counted
                        counted.copy(scoreState = score.copy(document = score.document.copy(sourceText = step.sourceText)))
                    }
                    if (tab.kind == "jianpu") scheduleScoreRender(path)
                }.onFailure { notify("录制音符失败：${it.message}") }
            }
        }
    }

    private fun startRecording(filePath: String) {
        viewModelScope.launch {
            mutationMutex.withLock {
                val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return@withLock
                val piano = tab.piano ?: return@withLock
                if (activeRecordingTabPath != null || _uiState.value.activeTabPath != filePath) return@withLock

                val sessionId = sessionIdFor(filePath)
                preRecordingSnapshot = tab.scoreState?.document
                activeRecordingTabPath = filePath
                lastRecordedSessionId = sessionId
                lastRecordedTabPath = filePath

                val result = if (tab.staffState != null) {
                    PythonBridge.startStaffRecording(sessionId, tab.staffState.document.staffJson, piano.recordingQuantum)
                } else {
                    PythonBridge.startRecording(sessionId, requireNotNull(tab.scoreState).document.sourceText, piano.recordingQuantum)
                }
                result.onSuccess {
                    updateTab(filePath) { t -> t.withPiano { it.copy(isRecording = true, recordedNoteCount = 0) } }
                    notify("开始录制：请弹奏触屏钢琴或外接 MIDI 键盘")
                }.onFailure { err ->
                    activeRecordingTabPath = null
                    preRecordingSnapshot = null
                    notify("启动录制失败：${err.message}")
                }
            }
        }
    }

    private fun finishRecording(filePath: String) {
        viewModelScope.launch {
            mutationMutex.withLock {
                if (activeRecordingTabPath == filePath) finishRecordingLocked()
            }
        }
    }

    fun resolveFailedRecording(discard: Boolean) {
        if (_uiState.value.recordingFailure == null) return
        _uiState.update { it.copy(recordingFailure = null) }
        viewModelScope.launch {
            mutationMutex.withLock {
                val path = activeRecordingTabPath ?: return@withLock
                if (discard) {
                    updateTab(path) { it.discardTake(preRecordingSnapshot) }
                    activeRecordingTabPath = null
                    preRecordingSnapshot = null
                    lastRecordedSessionId = null
                    lastRecordedTabPath = null
                    scheduleScoreRender(path)
                } else {
                    finishRecordingLocked()
                }
            }
        }
    }

    private suspend fun finishRecordingLocked(): Boolean {
        val filePath = activeRecordingTabPath ?: return true
        val sessionId = sessionIdFor(filePath)
        if (_uiState.value.openTabs.any { it.filePath == filePath && it.staffState != null }) {
            val staff = PythonBridge.finishStaffRecording(sessionId).getOrElse {
                val message = it.message ?: "结束五线谱录制失败"
                _uiState.update { state -> state.copy(recordingFailure = message) }
                return false
            }
            activeRecordingTabPath = null
            preRecordingSnapshot = null
            if (staff.noteCount > 0) commitStaff(filePath, staff)
            updateTab(filePath) { tab ->
                tab.withPiano {
                    it.copy(
                        isRecording = false, heldPitches = emptySet(), recordedNoteCount = staff.noteCount,
                        hasRecordingToExport = staff.noteCount > 0,
                    )
                }
            }
            notify("五线谱录制完成，已写入 ${staff.noteCount} 个音符")
            return true
        }
        val snapshotBefore = preRecordingSnapshot
        val finished = PythonBridge.finishRecording(sessionId).getOrElse {
            val message = it.message ?: "结束录制失败"
            _uiState.update { state -> state.copy(recordingFailure = message) }
            return false
        }
        activeRecordingTabPath = null
        preRecordingSnapshot = null
        invalidatePlayback()
        updateTab(filePath) { t ->
            val s = t.scoreState ?: return@updateTab t
            val nextUndo = if (snapshotBefore != null && finished.noteCount > 0) {
                (t.undoStack + UndoSnapshot.Score(snapshotBefore)).takeLast(MAX_UNDO_DEPTH)
            } else {
                t.undoStack
            }
            t.copy(
                dirty = if (finished.noteCount > 0) true else t.dirty,
                undoStack = nextUndo,
                redoStack = if (finished.noteCount > 0) emptyList() else t.redoStack,
                scoreState = s.copy(
                    document = finished.score.copy(filePath = s.document.filePath),
                    selectedBar = null,
                    selectedNote = null,
                    pianoState = s.pianoState.copy(
                        isRecording = false,
                        heldPitches = emptySet(),
                        recordedNoteCount = finished.noteCount,
                        hasRecordingToExport = finished.noteCount > 0,
                    ),
                ),
            )
        }
        scheduleScoreRender(filePath)
        notify(
            if (finished.noteCount > 0) {
                "录制完成：已量化写入 ${finished.noteCount} 个音符（可撤销）"
            } else {
                "录制结束（未录到音符）"
            }
        )
        return true
    }

    private fun exportRecordedMidi(filePath: String) {
        val tab = _uiState.value.openTabs.firstOrNull { it.filePath == filePath } ?: return
        val piano = tab.piano ?: return
        val sessionId = if (lastRecordedTabPath == filePath && lastRecordedSessionId != null) {
            lastRecordedSessionId!!
        } else {
            sessionIdFor(filePath)
        }
        val baseName = File(tab.name).nameWithoutExtension.ifBlank { "performance" }
        val outFile = File(exportCacheDir, "${baseName}_take.mid")

        viewModelScope.launch {
            PythonBridge.exportRecordedMidi(
                sessionId = sessionId,
                instrument = piano.keyboardInstrument,
                outputMid = outFile.absolutePath,
            ).onSuccess { res ->
                notify("已导出录制 MIDI：${outFile.name}")
                _shareEvents.tryEmit(
                    ShareFileEvent(
                        filePath = res.outputPath,
                        mimeType = "audio/midi",
                        chooserTitle = "分享录制 MIDI",
                    )
                )
            }.onFailure { err ->
                notify("导出录制 MIDI 失败：${err.message}")
            }
        }
    }

    private fun sessionIdFor(filePath: String): String = "rec_${filePath.hashCode().toUInt()}"

    // =========================================================================
    // Drum Editor Actions Factory
    // =========================================================================

    private fun commitDrumMutation(filePath: String, newDoc: DrumDocument) {
        invalidatePlayback()
        updateTab(filePath) { tab ->
            val current = tab.drumState ?: return@updateTab tab
            tab.copy(
                dirty = true,
                undoStack = (tab.undoStack + UndoSnapshot.Drum(current.document)).takeLast(MAX_UNDO_DEPTH),
                redoStack = emptyList(),
                drumState = current.copy(document = newDoc.copy(filePath = current.document.filePath)),
            )
        }
    }

    fun drumActionsFor(filePath: String): DrumEditorActions = DrumEditorActions(
        onToggleStep = { trackId, step ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    val wasActive = doc.hits[trackId]?.contains(step) == true
                    val trackSound = doc.tracks.firstOrNull { it.id == trackId }?.sound ?: "kick"
                    if (!wasActive) {
                        liveAudioEngine.playDrumHit(trackSound, doc.kit)
                    }
                    PythonBridge.toggleDrumStep(doc.drumJson, trackId, step)
                        .onSuccess { commitDrumMutation(filePath, it) }
                        .onFailure { notify("切换鼓点失败：${it.message}") }
                }
            }
        },
        onPreviewSound = { sound ->
            val kit = _uiState.value.openTabs
                .firstOrNull { it.filePath == filePath }
                ?.drumState?.document?.kit ?: "acoustic"
            liveAudioEngine.playDrumHit(sound, kit)
        },
        onAddTrack = { sound ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    liveAudioEngine.playDrumHit(sound, doc.kit)
                    PythonBridge.addDrumTrack(doc.drumJson, sound)
                        .onSuccess { updated ->
                            commitDrumMutation(filePath, updated)
                            updated.addedTrack?.let { notify("已新增鼓轨：${it.name}") }
                        }
                        .onFailure { notify("新增鼓轨失败：${it.message}") }
                }
            }
        },
        onRenameTrack = { trackId, newName ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    PythonBridge.renameDrumTrack(doc.drumJson, trackId, newName)
                        .onSuccess { commitDrumMutation(filePath, it) }
                        .onFailure { notify("重命名鼓轨失败：${it.message}") }
                }
            }
        },
        onSetTrackSound = { trackId, sound ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    liveAudioEngine.playDrumHit(sound, doc.kit)
                    PythonBridge.setDrumTrackSound(doc.drumJson, trackId, sound)
                        .onSuccess { commitDrumMutation(filePath, it) }
                        .onFailure { notify("更改鼓声失败：${it.message}") }
                }
            }
        },
        onRemoveTrack = { trackId ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    PythonBridge.removeDrumTrack(doc.drumJson, trackId)
                        .onSuccess { commitDrumMutation(filePath, it) }
                        .onFailure { notify("删除鼓轨失败：${it.message}") }
                }
            }
        },
        onUpdateMeta = { title, bpm, bars, kit ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.drumState?.document ?: return@withLock
                    PythonBridge.updateDrumMeta(doc.drumJson, title, bpm, bars, kit)
                        .onSuccess { commitDrumMutation(filePath, it) }
                        .onFailure { notify("更新鼓点设置失败：${it.message}") }
                }
            }
        },
    )

    // =========================================================================
    // Arrangement (.mtrack) Editor Actions Factory
    // =========================================================================

    private fun mergeArrangementMetrics(
        previous: ArrangementDocument,
        updated: ArrangementDocument,
        hasAccurateSourceLengths: Boolean,
    ): ArrangementDocument {
        if (hasAccurateSourceLengths) {
            return updated.copy(filePath = previous.filePath)
        }
        val knownLengths = mutableMapOf<String, Pair<Double, Boolean>>()
        previous.tracks.forEach { t ->
            t.clips.forEach { c ->
                knownLengths[c.source] = Pair(c.sourceBeats, c.missing)
            }
        }
        var totalBeats = 0.0
        val tracks = updated.tracks.map { track ->
            val clips = track.clips.map { clip ->
                val known = knownLengths[clip.source]
                val srcLen = known?.first ?: clip.sourceBeats
                val missing = known?.second ?: clip.missing
                val endBeat = clip.trimEnd ?: srcLen
                val effective = max(0.0, round((endBeat - clip.trimStart) * 10000.0) / 10000.0)
                totalBeats = max(totalBeats, round((clip.startBeat + effective) * 10000.0) / 10000.0)
                clip.copy(
                    sourceBeats = srcLen,
                    effectiveBeats = effective,
                    missing = missing,
                )
            }
            track.copy(clips = clips)
        }
        return updated.copy(
            filePath = previous.filePath,
            tracks = tracks,
            totalBeats = totalBeats,
        )
    }

    private fun commitArrangementMutation(
        filePath: String,
        updated: ArrangementDocument,
        hasAccurateSourceLengths: Boolean,
        selectedTrackIndex: Int? = null,
        selectedClipIndex: Int? = null,
    ) {
        invalidatePlayback()
        updateTab(filePath) { tab ->
            val current = tab.arrangementState ?: return@updateTab tab
            val merged = mergeArrangementMetrics(current.document, updated, hasAccurateSourceLengths)
            val safeTrackIdx = selectedTrackIndex?.takeIf { it in merged.tracks.indices }
                ?: current.selectedTrackIndex?.takeIf { it in merged.tracks.indices }
            val safeClipIdx = if (safeTrackIdx != null && selectedClipIndex != null) {
                selectedClipIndex.takeIf { it in merged.tracks[safeTrackIdx].clips.indices }
            } else {
                null
            }
            tab.copy(
                dirty = true,
                undoStack = (tab.undoStack + UndoSnapshot.Arrangement(current.document)).takeLast(MAX_UNDO_DEPTH),
                redoStack = emptyList(),
                arrangementState = current.copy(
                    document = merged,
                    selectedTrackIndex = safeTrackIdx,
                    selectedClipIndex = safeClipIdx,
                ),
            )
        }
    }

    fun arrangementActionsFor(filePath: String): ArrangementEditorActions = ArrangementEditorActions(
        onUpdateMeta = { title, bpm ->
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty()) {
                notify("工程名称不能为空")
                return@ArrangementEditorActions
            }
            val clampedBpm = bpm.coerceIn(20, 400)
            viewModelScope.launch {
                mutationMutex.withLock {
                    val currentDoc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val draft = currentDoc.copy(title = cleanTitle, bpm = clampedBpm)
                    val updated = draft.copy(arrJson = buildCanonicalArrangementJson(draft))
                    commitArrangementMutation(filePath, updated, hasAccurateSourceLengths = true)
                }
            }
        },
        onSelectTrack = { trackIndex ->
            updateTab(filePath) { t ->
                t.copy(
                    arrangementState = t.arrangementState?.copy(
                        selectedTrackIndex = trackIndex,
                        selectedClipIndex = null,
                    )
                )
            }
        },
        onSelectClip = { trackIndex, clipIndex ->
            updateTab(filePath) { t ->
                t.copy(
                    arrangementState = t.arrangementState?.copy(
                        selectedTrackIndex = trackIndex,
                        selectedClipIndex = clipIndex,
                    )
                )
            }
        },
        onClearClipSelection = {
            updateTab(filePath) { t ->
                t.copy(arrangementState = t.arrangementState?.copy(selectedClipIndex = null))
            }
        },
        onAddClip = { sourceRelPath, trackIndex, startBeat ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.addArrangementClip(payload, filePath, sourceRelPath, trackIndex, startBeat)
                        .onSuccess { updated ->
                            val targetTrack = updated.trackIndex ?: trackIndex.takeIf { it >= 0 }
                            val clipIdx = targetTrack?.let { updated.tracks.getOrNull(it)?.clips?.lastIndex }
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = true,
                                selectedTrackIndex = targetTrack,
                                selectedClipIndex = clipIdx,
                            )
                            notify("已添加片段：$sourceRelPath")
                        }
                        .onFailure { notify("添加片段失败：${it.message}") }
                }
            }
        },
        onUpdateTrack = { trackIndex, name, instrument, muted, solo ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.updateArrangementTrack(payload, trackIndex, name, instrument, muted, solo)
                        .onSuccess { updated ->
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = false,
                                selectedTrackIndex = trackIndex,
                            )
                        }
                        .onFailure { notify("更新音轨失败：${it.message}") }
                }
            }
        },
        onMoveTrack = { trackIndex, delta ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.moveArrangementTrack(payload, trackIndex, delta)
                        .onSuccess { updated ->
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = false,
                                selectedTrackIndex = (trackIndex + delta).coerceIn(0, (updated.tracks.size - 1).coerceAtLeast(0)),
                            )
                        }
                        .onFailure { notify("移动音轨失败：${it.message}") }
                }
            }
        },
        onDeleteTrack = { trackIndex ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.deleteArrangementTrack(payload, trackIndex)
                        .onSuccess { updated ->
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = false,
                                selectedTrackIndex = null,
                                selectedClipIndex = null,
                            )
                        }
                        .onFailure { notify("删除音轨失败：${it.message}") }
                }
            }
        },
        onEditClip = { trackIndex, clipIndex, startBeat, trimStart, trimEnd, reversed, gain ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    val encodedTrimEnd = trimEnd ?: -1.0
                    PythonBridge.editArrangementClip(
                        payload,
                        trackIndex,
                        clipIndex,
                        startBeat,
                        trimStart,
                        encodedTrimEnd,
                        reversed,
                        gain,
                    ).onSuccess { updated ->
                        commitArrangementMutation(
                            filePath = filePath,
                            updated = updated,
                            hasAccurateSourceLengths = false,
                            selectedTrackIndex = trackIndex,
                            selectedClipIndex = clipIndex,
                        )
                    }.onFailure { notify("编辑片段失败：${it.message}") }
                }
            }
        },
        onSplitClip = { trackIndex, clipIndex, positionBeat ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.splitArrangementClip(payload, filePath, trackIndex, clipIndex, positionBeat)
                        .onSuccess { updated ->
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = true,
                                selectedTrackIndex = trackIndex,
                                selectedClipIndex = clipIndex,
                            )
                            notify("已拆分片段（非破坏性）")
                        }
                        .onFailure { notify("拆分片段失败：${it.message}") }
                }
            }
        },
        onDeleteClip = { trackIndex, clipIndex ->
            viewModelScope.launch {
                mutationMutex.withLock {
                    val doc = _uiState.value.openTabs
                        .firstOrNull { it.filePath == filePath }
                        ?.arrangementState?.document ?: return@withLock
                    val payload = doc.arrJson.ifBlank { buildCanonicalArrangementJson(doc) }
                    PythonBridge.deleteArrangementClip(payload, trackIndex, clipIndex)
                        .onSuccess { updated ->
                            commitArrangementMutation(
                                filePath = filePath,
                                updated = updated,
                                hasAccurateSourceLengths = false,
                                selectedTrackIndex = trackIndex,
                                selectedClipIndex = null,
                            )
                        }
                        .onFailure { notify("删除片段失败：${it.message}") }
                }
            }
        },
    )

    // =========================================================================
    // Playback Transport
    // =========================================================================

    fun setPlaybackInstrument(instrument: String) {
        if (_uiState.value.playbackInstrument == instrument) return
        _uiState.update { it.copy(playbackInstrument = instrument) }
        invalidatePlayback()
    }

    fun setPlaybackSpeed(speed: Double) {
        if (_uiState.value.playbackSpeed == speed) return
        _uiState.update { it.copy(playbackSpeed = speed) }
        invalidatePlayback()
    }

    fun togglePlayPause() {
        val pb = previewPlayer.state.value
        if (pb.isPreparing) return
        if (pb.isPlaying) {
            previewPlayer.pause()
            return
        }
        if (pb.isPaused && !playbackDirty && pb.loadedFilePath != null) {
            previewPlayer.resume()
            return
        }

        val tab = _uiState.value.activeTab
        if (tab == null) {
            notify("请先打开一个乐谱、鼓点或多轨文件")
            return
        }
        val payload = currentPayloadFor(tab) ?: return
        val outWav = File(previewCacheDir, "preview_active.wav")

        previewPlayer.setPreparing(true)
        viewModelScope.launch {
            PythonBridge.renderPreviewWav(
                kind = tab.kind,
                payload = payload,
                filePath = tab.filePath,
                instrument = _uiState.value.playbackInstrument,
                speed = _uiState.value.playbackSpeed,
                outputWav = outWav.absolutePath,
            ).onSuccess { res ->
                playbackDirty = false
                previewPlayer.playFile(res.wavPath)
            }.onFailure { err ->
                previewPlayer.setPreparing(false)
                notify("试听合成失败：${err.message}")
            }
        }
    }

    fun stopPlayback() {
        previewPlayer.stop()
    }

    fun seekPlayback(positionMs: Int) {
        previewPlayer.seekTo(positionMs)
    }

    // =========================================================================
    // Export & Share Sheet
    // =========================================================================

    fun exportActiveDocument(format: String, saveToDevice: Boolean = false) {
        val tab = _uiState.value.activeTab
        if (tab == null) {
            notify("请先打开一个音乐文件再导出")
            return
        }
        val ext = format.lowercase().removePrefix(".")
        if (ext == "png" && tab.kind != "jianpu" && tab.kind != "staff") {
            notify("仅简谱和五线谱支持导出 PNG 图片")
            return
        }
        val payload = currentPayloadFor(tab) ?: return
        val baseName = File(tab.name).nameWithoutExtension.ifBlank { "melody_export" }
        val outFile = File(exportCacheDir, "$baseName.$ext")
        val barsPerRow = tab.scoreState?.barsPerRow ?: _uiState.value.defaultBarsPerRow

        viewModelScope.launch {
            // Ensure .mtrack exists on disk before exporting
            if (tab.kind == "mtrack" && !File(tab.filePath).isFile) {
                PythonBridge.saveArrangement(tab.filePath, payload)
            }
            PythonBridge.exportDocument(
                kind = tab.kind,
                payload = payload,
                filePath = tab.filePath,
                instrument = _uiState.value.playbackInstrument,
                outputPath = outFile.absolutePath,
                barsPerRow = barsPerRow,
            ).onSuccess { res ->
                val mime = when (ext) {
                    "wav" -> "audio/wav"
                    "mid", "midi" -> "audio/midi"
                    "png" -> "image/png"
                    else -> "*/*"
                }
                if (saveToDevice) {
                    _saveToDeviceEvents.tryEmit(
                        SaveToDeviceEvent(
                            suggestedName = outFile.name,
                            mimeType = mime,
                            sourceFilePath = res.outputPath,
                        )
                    )
                } else {
                    notify("导出成功：${outFile.name}")
                    _shareEvents.tryEmit(
                        ShareFileEvent(
                            filePath = res.outputPath,
                            mimeType = mime,
                            chooserTitle = "分享导出文件 (${ext.uppercase()})",
                        )
                    )
                }
            }.onFailure { err ->
                notify("导出失败：${err.message}")
            }
        }
    }

    private fun currentPayloadFor(tab: OpenDocumentTab): String? = when (tab.kind) {
        "jianpu" -> tab.scoreState?.document?.sourceText
        "staff" -> tab.staffState?.document?.staffJson
        "drum" -> tab.drumState?.document?.drumJson
        "mtrack" -> tab.arrangementState?.document?.let {
            it.arrJson.ifBlank { buildCanonicalArrangementJson(it) }
        }
        else -> null
    }

    override fun onCleared() {
        super.onCleared()
        _uiState.value.bundlePrompt?.staged?.delete()
        renderJobs.values.forEach { it.cancel() }
        renderJobs.clear()
        micObserveJob?.cancel()
        microphoneRecorder.cancel()
        previewPlayer.release()
        liveAudioEngine.release()
        midiInputManager.release()
    }
}
