package com.melodynotation.android.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melodynotation.android.audio.PlaybackState
import com.melodynotation.android.bridge.InstrumentInfo
import com.melodynotation.android.bridge.ProjectInfo
import com.melodynotation.android.bridge.TreeNode
import com.melodynotation.android.ui.editors.ArrangementEditorScreen
import com.melodynotation.android.ui.editors.DrumEditorScreen
import com.melodynotation.android.ui.editors.ScoreEditorScreen
import com.melodynotation.android.ui.editors.StaffEditorScreen
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.LocalUiLanguage
import com.melodynotation.android.ui.theme.UiLanguage
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.DraftDecision
import com.melodynotation.android.viewmodel.displayName
import com.melodynotation.android.viewmodel.OpenDocumentTab
import com.melodynotation.android.viewmodel.WorkspaceUiState
import com.melodynotation.android.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.launch
import java.util.Locale

private enum class NewFileDialogKind(val kindKey: String, val labelZh: String, val labelEn: String, val ext: String) {
    SCORE("jianpu", "简谱", "Score", ".jianpu"),
    STAFF("staff", "五线谱", "Staff", ".staff"),
    DRUM("drum", "鼓点", "Drums", ".drum"),
    ARRANGEMENT("mtrack", "多轨工程", "Multitrack", ".mtrack"),
}

@Composable
fun MelodyWorkstationScreen(
    viewModel: WorkspaceViewModel,
    onRequestImportFile: () -> Unit = {},
    onRequestImportBundle: () -> Unit = {},
    onRequestSyncTree: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalMelodyPalette.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Dialog states
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var projectToDelete by remember { mutableStateOf<ProjectInfo?>(null) }
    var newFileDialogKind by remember { mutableStateOf<NewFileDialogKind?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var itemToRename by remember { mutableStateOf<TreeNode?>(null) }
    var itemToDelete by remember { mutableStateOf<TreeNode?>(null) }

    var wideSidebarVisible by remember { mutableStateOf(true) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val requestCloseTab: (OpenDocumentTab) -> Unit = { tab ->
        viewModel.closeTab(tab.filePath)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(palette.window),
    ) {
        val isWideLayout = maxWidth >= 900.dp && maxHeight >= 500.dp
        val isCompactHeight = maxHeight < 500.dp

        if (isWideLayout) {
            Row(modifier = Modifier.fillMaxSize()) {
                // Codex-style permanent 54dp icon rail (Help & Settings stacked at bottom)
                DesktopIconRail(
                    sidebarVisible = wideSidebarVisible,
                    onToggleSidebar = { wideSidebarVisible = !wideSidebarVisible },
                    onOpenTranscribe = viewModel::openAudioTranscribeSheet,
                    onOpenHelp = viewModel::openHelpSheet,
                    onOpenSettings = viewModel::openSettings,
                )

                if (wideSidebarVisible) {
                    ProjectSidebarPanel(
                        uiState = uiState,
                        showFooterActions = false,
                        onSelectProject = viewModel::selectProject,
                        onRequestNewProject = { showNewProjectDialog = true },
                        onRequestDeleteProject = { projectToDelete = uiState.activeProject },
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onRequestNewFile = { kind -> newFileDialogKind = kind },
                        onRequestImportFile = onRequestImportFile,
                        onRequestImportBundle = onRequestImportBundle,
                        onRequestExportBundle = viewModel::exportProjectBundle,
                        onProjectSync = viewModel.projectSync::open,
                        onRequestNewFolder = { showNewFolderDialog = true },
                        onOpenTrash = viewModel::openTrashDialog,
                        onOpenNode = viewModel::openDocument,
                        onRequestRenameNode = { itemToRename = it },
                        onRequestDeleteNode = { itemToDelete = it },
                        onOpenHelp = viewModel::openHelpSheet,
                        onOpenSettings = viewModel::openSettings,
                        modifier = Modifier
                            .width(272.dp)
                            .fillMaxHeight(),
                    )
                    VerticalDivider(color = palette.line)
                }

                WorkstationMainColumn(
                    uiState = uiState,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    showDrawerToggle = false,
                    isCompactHeight = isCompactHeight,
                    onOpenDrawer = {},
                    onRequestCloseTab = requestCloseTab,
                    onRequestNewFile = { newFileDialogKind = it },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = palette.window,
                        drawerContentColor = palette.ink,
                        modifier = Modifier.widthIn(min = 272.dp, max = 320.dp),
                    ) {
                        ProjectSidebarPanel(
                            uiState = uiState,
                            showFooterActions = true,
                            onSelectProject = {
                                viewModel.selectProject(it)
                                scope.launch { drawerState.close() }
                            },
                            onRequestNewProject = {
                                scope.launch { drawerState.close() }
                                showNewProjectDialog = true
                            },
                            onRequestDeleteProject = {
                                scope.launch { drawerState.close() }
                                projectToDelete = uiState.activeProject
                            },
                            onSearchQueryChange = viewModel::updateSearchQuery,
                            onRequestNewFile = { kind ->
                                scope.launch { drawerState.close() }
                                newFileDialogKind = kind
                            },
                            onRequestImportBundle = {
                                scope.launch { drawerState.close() }
                                onRequestImportBundle()
                            },
                            onRequestExportBundle = {
                                scope.launch { drawerState.close() }
                                viewModel.exportProjectBundle()
                            },
                            onProjectSync = {
                                scope.launch { drawerState.close() }
                                viewModel.projectSync.open()
                            },
                            onRequestImportFile = {
                                scope.launch { drawerState.close() }
                                onRequestImportFile()
                            },
                            onRequestNewFolder = {
                                scope.launch { drawerState.close() }
                                showNewFolderDialog = true
                            },
                            onOpenTrash = {
                                scope.launch { drawerState.close() }
                                viewModel.openTrashDialog()
                            },
                            onOpenNode = { node ->
                                viewModel.openDocument(node)
                                scope.launch { drawerState.close() }
                            },
                            onRequestRenameNode = { itemToRename = it },
                            onRequestDeleteNode = { itemToDelete = it },
                            onOpenHelp = {
                                scope.launch { drawerState.close() }
                                viewModel.openHelpSheet()
                            },
                            onOpenSettings = {
                                scope.launch { drawerState.close() }
                                viewModel.openSettings()
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
            ) {
                WorkstationMainColumn(
                    uiState = uiState,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    showDrawerToggle = true,
                    isCompactHeight = isCompactHeight,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onRequestCloseTab = requestCloseTab,
                    onRequestNewFile = { newFileDialogKind = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    // =========================================================================
    // Modal Dialogs & Sheets
    // =========================================================================

    if (uiState.showSettingsDialog) {
        SettingsDialog(
            currentTheme = uiState.themeId,
            currentLanguage = uiState.language,
            defaultBarsPerRow = uiState.defaultBarsPerRow,
            visionConfig = uiState.visionConfig,
            onSelectTheme = viewModel::setTheme,
            onSelectLanguage = viewModel::setLanguage,
            onSelectBarsPerRow = viewModel::setDefaultBarsPerRow,
            onUpdateVisionConfig = viewModel::updateVisionConfig,
            onOpenTrash = viewModel::openTrashDialog,
            onDismiss = viewModel::closeSettings,
        )
    }

    if (uiState.showTrashDialog) {
        TrashDialog(
            items = uiState.trashItems,
            isLoading = uiState.isLoadingTrash,
            hasActiveProject = uiState.activeProject != null,
            onRestore = viewModel::restoreTrashItem,
            onDeleteItem = viewModel::deleteTrashItem,
            onEmptyTrash = viewModel::emptyTrash,
            onDismiss = viewModel::closeTrashDialog,
        )
    }

    if (uiState.showHelpSheet) {
        HelpHarmonySheet(
            harmonyState = uiState.harmonyState,
            onSelectTopic = viewModel::selectHarmonyTopic,
            onDismiss = viewModel::closeHelpSheet,
        )
    }

    if (uiState.showAudioTranscribeSheet) {
        val activeScore = uiState.activeTab?.scoreState?.document
        AudioTranscribeSheet(
            state = uiState.audioTranscribeState,
            imageState = uiState.imageTranscribeState,
            visionConfig = uiState.visionConfig,
            hasActiveScoreTab = uiState.activeTab?.kind == "jianpu",
            defaultKey = activeScore?.key ?: "C",
            defaultBpm = activeScore?.bpm ?: 120,
            defaultNumerator = activeScore?.numerator ?: 4,
            defaultDenominator = activeScore?.denominator ?: 4,
            onStartRecording = viewModel::startMicTranscribeRecording,
            onPickWav = viewModel::transcribeLocalWav,
            onStopAndTranscribe = viewModel::stopAndTranscribeMicRecording,
            onCancelRecording = viewModel::cancelMicTranscribeRecording,
            onApplyNewScore = viewModel::applyTranscribedAsNewScore,
            onApplyToActiveScore = viewModel::applyTranscribedToActiveScore,
            onClearResult = viewModel::clearAudioTranscribeResult,
            onPickVisionImage = viewModel::onVisionImageSelected,
            onRunImageTranscription = viewModel::runImageTranscription,
            onClearImageResult = viewModel::clearImageTranscribeResult,
            onApplyImageNewScore = viewModel::applyImageTranscribedAsNewScore,
            onApplyImageToActiveScore = viewModel::applyImageTranscribedToActiveScore,
            onOpenSettings = {
                viewModel.closeAudioTranscribeSheet()
                viewModel.openSettings()
            },
            onDismiss = viewModel::closeAudioTranscribeSheet,
        )
    }

    if (showNewProjectDialog) {
        SingleInputDialog(
            title = "新建项目",
            label = "项目名称",
            initialValue = "",
            placeholder = "例如：我的新专辑",
            confirmLabel = "创建",
            onConfirm = { name ->
                showNewProjectDialog = false
                viewModel.createProject(name)
            },
            onDismiss = { showNewProjectDialog = false },
        )
    }

    projectToDelete?.let { proj ->
        ConfirmDeleteDialog(
            title = "删除项目",
            message = "确定要将项目「${proj.displayName}」移入回收站吗？",
            onConfirm = {
                projectToDelete = null
                viewModel.deleteProject(proj)
            },
            onDismiss = { projectToDelete = null },
        )
    }

    newFileDialogKind?.let { initialKind ->
        NewMusicFileDialog(
            initialKind = initialKind,
            onConfirm = { relPath, kindKey ->
                newFileDialogKind = null
                viewModel.createDocument(relPath, kindKey)
            },
            onDismiss = { newFileDialogKind = null },
        )
    }

    if (showNewFolderDialog) {
        SingleInputDialog(
            title = "新建子文件夹",
            label = "文件夹路径",
            initialValue = "",
            placeholder = "例如：第二乐章 或 节奏/前奏",
            confirmLabel = "创建",
            onConfirm = { path ->
                showNewFolderDialog = false
                viewModel.createFolder(path)
            },
            onDismiss = { showNewFolderDialog = false },
        )
    }

    itemToRename?.let { node ->
        SingleInputDialog(
            title = if (node.kind == "folder") "重命名文件夹" else "重命名文件",
            label = "新名称",
            initialValue = node.name,
            placeholder = node.name,
            confirmLabel = "重命名",
            onConfirm = { newName ->
                itemToRename = null
                viewModel.renameItem(node, newName)
            },
            onDismiss = { itemToRename = null },
        )
    }

    itemToDelete?.let { node ->
        ConfirmDeleteDialog(
            title = "删除项目内容",
            message = "确定要将「${node.relativePath}」移入回收站吗？",
            onConfirm = {
                itemToDelete = null
                viewModel.deleteItem(node)
            },
            onDismiss = { itemToDelete = null },
        )
    }

    val prompt = uiState.draftPrompt
    val recordingError = uiState.recordingFailure
    if (recordingError != null) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = palette.surface,
            title = { Text(uiText("录制未能写入乐谱", "Recording could not be applied")) },
            text = {
                Text(
                    recordingError + uiText("。放弃本次录制将保留录制前的草稿。", ". Discarding this take keeps your previous draft."),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveFailedRecording(discard = false) }) {
                    Text(uiText("重试", "Retry"))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolveFailedRecording(discard = true) }) {
                    Text(uiText("放弃本次录制", "Discard take"), color = palette.error)
                }
            },
        )
    } else if (prompt != null) {
        val cancel = { viewModel.resolveDrafts(DraftDecision.CANCEL) }
        AlertDialog(
            onDismissRequest = cancel,
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink,
            title = { Text(uiText("保存未保存的更改？", "Save changes?")) },
            text = {
                Text(
                    prompt.paths.joinToString("\n"),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveDrafts(DraftDecision.SAVE) }) {
                    Text(uiText("保存并继续", "Save and continue"), color = palette.accent)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = cancel) {
                        Text(uiText("取消", "Cancel"), color = palette.secondary)
                    }
                    TextButton(onClick = { viewModel.resolveDrafts(DraftDecision.CONTINUE_WITHOUT_SAVING) }) {
                        if (prompt.keepsTabs) {
                            Text(uiText("保留草稿", "Keep drafts"), color = palette.secondary)
                        } else {
                            Text(uiText("放弃修改", "Discard"), color = palette.error)
                        }
                    }
                }
            },
        )
    } else if (uiState.bundlePrompt != null) {
        BundlePreviewDialog(
            prompt = uiState.bundlePrompt!!,
            onCancel = viewModel::dismissBundlePrompt,
            onConfirm = viewModel::confirmBundlePrompt,
            onIncludeAttachments = viewModel::includeBundleAttachments,
        )
    } else if (uiState.changingWorkspace) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            CircularProgressIndicator(color = palette.accent)
        }
    } else if (uiState.sync.visible) {
        ProjectSyncDialog(uiState, viewModel.projectSync, onRequestSyncTree)
    }
}

@Composable
private fun DesktopIconRail(
    sidebarVisible: Boolean,
    onToggleSidebar: () -> Unit,
    onOpenTranscribe: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Column(
        modifier = Modifier
            .width(54.dp)
            .fillMaxHeight()
            .background(palette.soft)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconButton(onClick = onToggleSidebar) {
            Icon(
                imageVector = Icons.Default.Menu,
                contentDescription = "展开或收起项目侧栏",
                tint = if (sidebarVisible) palette.accent else palette.secondary,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        IconButton(onClick = onOpenTranscribe) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = "听音识谱",
                tint = palette.accent,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        // Help immediately above Settings at the bottom of the permanent icon rail
        IconButton(onClick = onOpenHelp) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                contentDescription = "使用教程与和声指南",
                tint = palette.secondary,
            )
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = "设置",
                tint = palette.secondary,
            )
        }
    }
    VerticalDivider(color = palette.line)
}

@Composable
private fun ProjectSidebarPanel(
    uiState: WorkspaceUiState,
    showFooterActions: Boolean,
    onSelectProject: (ProjectInfo) -> Unit,
    onRequestNewProject: () -> Unit,
    onRequestDeleteProject: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRequestNewFile: (NewFileDialogKind) -> Unit,
    onRequestImportFile: () -> Unit,
    onRequestImportBundle: () -> Unit,
    onRequestExportBundle: () -> Unit,
    onProjectSync: () -> Unit,
    onRequestNewFolder: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenNode: (TreeNode) -> Unit,
    onRequestRenameNode: (TreeNode) -> Unit,
    onRequestDeleteNode: (TreeNode) -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val language = LocalUiLanguage.current
    var showProjectDropdown by remember { mutableStateOf(false) }
    var showProjectMoreMenu by remember { mutableStateOf(false) }
    var showNewFileMenu by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .background(palette.window)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        // Brand & project switcher header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Melody Notation",
                style = MaterialTheme.typography.titleMedium,
                color = palette.ink,
                modifier = Modifier.weight(1f),
            )
            // Project ellipsis: strictly project operations only
            Box {
                IconButton(
                    onClick = { showProjectMoreMenu = true },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = uiText("项目操作", "Project actions"),
                        tint = palette.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = showProjectMoreMenu,
                    onDismissRequest = { showProjectMoreMenu = false },
                    containerColor = palette.surface,
                ) {
                    DropdownMenuItem(
                        text = { Text(uiText("新建项目", "New project"), color = palette.ink) },
                        leadingIcon = { Icon(Icons.Default.Add, null, tint = palette.accent) },
                        onClick = {
                            showProjectMoreMenu = false
                            onRequestNewProject()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(uiText("导入工程包", "Import project bundle"), color = palette.ink) },
                        leadingIcon = { Icon(Icons.Default.FileOpen, null, tint = palette.secondary) },
                        onClick = {
                            showProjectMoreMenu = false
                            onRequestImportBundle()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(uiText("导出工程包", "Export project bundle"), color = palette.ink) },
                        leadingIcon = { Icon(Icons.Default.SaveAlt, null, tint = palette.secondary) },
                        enabled = uiState.activeProject != null,
                        onClick = {
                            showProjectMoreMenu = false
                            onRequestExportBundle()
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            val waiting = uiState.sync.report.reviewable || uiState.sync.problem.isNotBlank()
                            Text(
                                uiText("共享目录同步", "Shared folder sync") + if (waiting) " · !" else "",
                                color = if (waiting) palette.accent else palette.ink,
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Sync, null, tint = palette.secondary) },
                        enabled = uiState.activeProject != null,
                        onClick = {
                            showProjectMoreMenu = false
                            onProjectSync()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(uiText("新建子文件夹", "New folder"), color = palette.ink) },
                        leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, tint = palette.secondary) },
                        onClick = {
                            showProjectMoreMenu = false
                            onRequestNewFolder()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(uiText("回收站", "Trash"), color = palette.ink) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = palette.secondary) },
                        onClick = {
                            showProjectMoreMenu = false
                            onOpenTrash()
                        },
                    )
                    if (uiState.activeProject != null) {
                        HorizontalDivider(color = palette.line)
                        DropdownMenuItem(
                            text = { Text(uiText("删除当前项目", "Delete project"), color = palette.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = palette.error) },
                            onClick = {
                                showProjectMoreMenu = false
                                onRequestDeleteProject()
                            },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Active project selector pill
        Box {
            Surface(
                color = palette.soft,
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, palette.line, RoundedCornerShape(9.dp))
                    .clip(RoundedCornerShape(9.dp))
                    .clickable { showProjectDropdown = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.activeProject?.displayName ?: uiText("未打开项目", "No project open"),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val count = uiState.activeProject?.docCount ?: 0
                        Text(
                            text = if (language == UiLanguage.EN) "$count music files" else "$count 个音乐文件",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondary,
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.UnfoldMore,
                        contentDescription = uiText("切换项目", "Switch project"),
                        tint = palette.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = showProjectDropdown,
                onDismissRequest = { showProjectDropdown = false },
                containerColor = palette.surface,
            ) {
                uiState.projects.forEach { proj ->
                    val isCurrent = proj.path == uiState.activeProject?.path
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "${proj.displayName} (${proj.docCount})",
                                color = if (isCurrent) palette.accent else palette.ink,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            showProjectDropdown = false
                            onSelectProject(proj)
                        },
                    )
                }
                HorizontalDivider(color = palette.line)
                DropdownMenuItem(
                    text = {
                        Text(
                            uiText("+ 新建项目", "+ New project"),
                            color = palette.accent,
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    onClick = {
                        showProjectDropdown = false
                        onRequestNewProject()
                    },
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // "+ 新建音乐文件" button (holds score / drums / multitrack creation + external SAF import)
        Box {
            Button(
                onClick = { showNewFileMenu = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(9.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(uiText("新建音乐文件", "New music file"), style = MaterialTheme.typography.labelLarge)
            }

            DropdownMenu(
                expanded = showNewFileMenu,
                onDismissRequest = { showNewFileMenu = false },
                containerColor = palette.surface,
            ) {
                DropdownMenuItem(
                    text = { Text(uiText("新建简谱 (.jianpu)", "New score (.jianpu)"), color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.MusicNote, null, tint = palette.accent) },
                    onClick = {
                        showNewFileMenu = false
                        onRequestNewFile(NewFileDialogKind.SCORE)
                    },
                )
                DropdownMenuItem(
                    text = { Text(uiText("新建五线谱 (.staff)", "New staff (.staff)"), color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.MusicNote, null, tint = palette.accent) },
                    onClick = {
                        showNewFileMenu = false
                        onRequestNewFile(NewFileDialogKind.STAFF)
                    },
                )
                DropdownMenuItem(
                    text = { Text(uiText("新建鼓点 (.drum)", "New drums (.drum)"), color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.GridOn, null, tint = palette.drumSnareColor) },
                    onClick = {
                        showNewFileMenu = false
                        onRequestNewFile(NewFileDialogKind.DRUM)
                    },
                )
                DropdownMenuItem(
                    text = { Text(uiText("新建多轨工程 (.mtrack)", "New multitrack (.mtrack)"), color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.Layers, null, tint = palette.drumHihatColor) },
                    onClick = {
                        showNewFileMenu = false
                        onRequestNewFile(NewFileDialogKind.ARRANGEMENT)
                    },
                )
                HorizontalDivider(color = palette.line)
                DropdownMenuItem(
                    text = { Text(uiText("导入外部文件...", "Import file..."), color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.FileOpen, null, tint = palette.secondary) },
                    onClick = {
                        showNewFileMenu = false
                        onRequestImportFile()
                    },
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Project file search box
        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = {
                Text(
                    uiText("搜索项目文件", "Search project files"),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = palette.secondary,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = {
                if (uiState.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "清除搜索",
                            tint = palette.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(9.dp),
            textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.ink),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = uiText("项目文件", "Project files"),
            style = MaterialTheme.typography.labelSmall,
            color = palette.secondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )

        // File tree list
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val itemsList = uiState.filteredTreeItems
            if (itemsList.isEmpty()) {
                item {
                    Text(
                        text = if (uiState.searchQuery.isNotBlank()) "未找到匹配的文件" else "当前项目为空，点击上方新建音乐文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondary,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                items(itemsList, key = { it.relativePath }) { node ->
                    ProjectTreeRow(
                        node = node,
                        isSelected = node.fullPath == uiState.activeTabPath,
                        onOpen = { onOpenNode(node) },
                        onRename = { onRequestRenameNode(node) },
                        onDelete = { onRequestDeleteNode(node) },
                    )
                }
            }
        }

        if (showFooterActions) {
            HorizontalDivider(color = palette.line, modifier = Modifier.padding(vertical = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenHelp,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(uiText("指南", "Help"), style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(uiText("设置", "Settings"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ProjectTreeRow(
    node: TreeNode,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var showMenu by remember { mutableStateOf(false) }

    val icon = when (node.kind) {
        "folder" -> Icons.Default.Folder
        "jianpu", "staff" -> Icons.Default.MusicNote
        "drum" -> Icons.Default.GridOn
        "mtrack" -> Icons.Default.Layers
        else -> Icons.Default.MusicNote
    }
    val iconTint = when (node.kind) {
        "folder" -> palette.secondary
        "jianpu", "staff" -> palette.accent
        "drum" -> palette.drumSnareColor
        "mtrack" -> palette.drumHihatColor
        else -> palette.secondary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) palette.selected else Color.Transparent)
            .clickable(enabled = node.kind != "folder", onClick = onOpen)
            .padding(
                start = (8 + node.depth * 14).dp,
                end = 2.dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(17.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = node.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (isSelected || node.kind == "folder") FontWeight.Medium else FontWeight.Normal,
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "更多操作",
                    tint = palette.secondary,
                    modifier = Modifier.size(15.dp),
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
                containerColor = palette.surface,
            ) {
                DropdownMenuItem(
                    text = { Text("重命名", color = palette.ink) },
                    leadingIcon = { Icon(Icons.Default.Edit, null, tint = palette.secondary) },
                    onClick = {
                        showMenu = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("删除", color = palette.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = palette.error) },
                    onClick = {
                        showMenu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkstationMainColumn(
    uiState: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    snackbarHostState: SnackbarHostState,
    showDrawerToggle: Boolean,
    isCompactHeight: Boolean,
    onOpenDrawer: () -> Unit,
    onRequestCloseTab: (OpenDocumentTab) -> Unit,
    onRequestNewFile: (NewFileDialogKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val activeTab = uiState.activeTab
    var showMoreMenu by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        containerColor = palette.window,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = palette.surface,
                    titleContentColor = palette.ink,
                    navigationIconContentColor = palette.ink,
                    actionIconContentColor = palette.secondary,
                ),
                navigationIcon = {
                    if (showDrawerToggle) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Default.Menu, contentDescription = "打开项目导航")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = activeTab?.name ?: (uiState.activeProject?.displayName ?: "Melody Notation"),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activeTab != null && uiState.activeProject != null) {
                            Text(
                                text = "${uiState.activeProject.displayName} · ${activeTab.relativePath}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    // Prominent Audio-to-Score (听音识谱) entry point
                    Surface(
                        onClick = viewModel::openAudioTranscribeSheet,
                        color = palette.selected,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = "听音识谱",
                                tint = palette.accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = uiText("识谱", "Transcribe"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.accent,
                            )
                        }
                    }
                    IconButton(
                        onClick = viewModel::undoActiveTab,
                        enabled = activeTab?.canUndo == true,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "撤销",
                            tint = if (activeTab?.canUndo == true) palette.ink else palette.line,
                        )
                    }
                    IconButton(
                        onClick = viewModel::redoActiveTab,
                        enabled = activeTab?.canRedo == true,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "重做",
                            tint = if (activeTab?.canRedo == true) palette.ink else palette.line,
                        )
                    }
                    IconButton(
                        onClick = { viewModel.saveActiveTab() },
                        enabled = activeTab != null,
                    ) {
                        Icon(
                            Icons.Default.Save,
                            contentDescription = "保存",
                            tint = if (activeTab?.dirty == true) palette.accent else palette.secondary,
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多与导出")
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            containerColor = palette.surface,
                        ) {
                            if (activeTab != null) {
                                if (activeTab.kind == "jianpu") {
                                    DropdownMenuItem(
                                        text = { Text(uiText("转换为新五线谱", "Convert to new staff score"), color = palette.ink) },
                                        leadingIcon = { Icon(Icons.Default.MusicNote, null, tint = palette.accent) },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.convertActiveToStaff()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(uiText("另存为到本地...", "Save copy to device..."), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.SaveAlt, null, tint = palette.accent) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.saveActiveCopyToDevice()
                                    },
                                )
                                HorizontalDivider(color = palette.line)
                                DropdownMenuItem(
                                    text = { Text(uiText("导出 WAV 到本地...", "Save WAV to device..."), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.Download, null, tint = palette.secondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.exportActiveDocument("wav", saveToDevice = true)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(uiText("导出 MIDI 到本地...", "Save MIDI to device..."), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.Download, null, tint = palette.secondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.exportActiveDocument("mid", saveToDevice = true)
                                    },
                                )
                                if (activeTab.kind == "jianpu" || activeTab.kind == "staff") {
                                    DropdownMenuItem(
                                        text = { Text(uiText("导出 PNG 到本地...", "Save PNG to device..."), color = palette.ink) },
                                        leadingIcon = { Icon(Icons.Default.Download, null, tint = palette.secondary) },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.exportActiveDocument("png", saveToDevice = true)
                                        },
                                    )
                                }
                                HorizontalDivider(color = palette.line)
                                DropdownMenuItem(
                                    text = { Text(uiText("分享 WAV 音频", "Share WAV audio"), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.Share, null, tint = palette.secondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.exportActiveDocument("wav", saveToDevice = false)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(uiText("分享 MIDI 文件", "Share MIDI file"), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.Share, null, tint = palette.secondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.exportActiveDocument("mid", saveToDevice = false)
                                    },
                                )
                                if (activeTab.kind == "jianpu" || activeTab.kind == "staff") {
                                    DropdownMenuItem(
                                        text = { Text(uiText("分享打印 PNG 乐谱", "Share print PNG"), color = palette.ink) },
                                        leadingIcon = { Icon(Icons.Default.Share, null, tint = palette.secondary) },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.exportActiveDocument("png", saveToDevice = false)
                                        },
                                    )
                                }
                                HorizontalDivider(color = palette.line)
                            }
                            DropdownMenuItem(
                                text = { Text(uiText("回收站", "Trash"), color = palette.ink) },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = palette.secondary) },
                                onClick = {
                                    showMoreMenu = false
                                    viewModel.openTrashDialog()
                                },
                            )
                            if (showDrawerToggle) {
                                DropdownMenuItem(
                                    text = { Text(uiText("使用指南与和声", "Help & Harmony"), color = palette.ink) },
                                    leadingIcon = {
                                        Icon(Icons.AutoMirrored.Filled.HelpOutline, null, tint = palette.secondary)
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.openHelpSheet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(uiText("主题与设置", "Settings"), color = palette.ink) },
                                    leadingIcon = { Icon(Icons.Default.Settings, null, tint = palette.secondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.openSettings()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (activeTab != null) {
                DockedPlaybackTransportBar(
                    activeKind = activeTab.kind,
                    compact = isCompactHeight,
                    playbackState = uiState.playbackState,
                    instruments = uiState.instruments,
                    selectedInstrument = uiState.playbackInstrument,
                    selectedSpeed = uiState.playbackSpeed,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onStop = viewModel::stopPlayback,
                    onSeek = viewModel::seekPlayback,
                    onSelectInstrument = viewModel::setPlaybackInstrument,
                    onSelectSpeed = viewModel::setPlaybackSpeed,
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            HorizontalDivider(color = palette.line)

            // Only show document tab strip when 2+ tabs are open to avoid crowding
            if (uiState.openTabs.size > 1) {
                DocumentTabStrip(
                    tabs = uiState.openTabs,
                    activeTabPath = uiState.activeTabPath,
                    onSelectTab = viewModel::selectTab,
                    onCloseTab = onRequestCloseTab,
                )
                HorizontalDivider(color = palette.line)
            }

            // Central editor routing area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(palette.window),
            ) {
                when {
                    uiState.isInitializing -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(color = palette.accent)
                            Text(
                                text = "正在初始化 Melody Notation 引擎…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondary,
                            )
                        }
                    }

                    activeTab == null -> {
                        EmptyWorkstationPlaceholder(
                            onNewScore = { onRequestNewFile(NewFileDialogKind.SCORE) },
                            onNewDrum = { onRequestNewFile(NewFileDialogKind.DRUM) },
                            onNewArrangement = { onRequestNewFile(NewFileDialogKind.ARRANGEMENT) },
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }

                    activeTab.kind == "jianpu" && activeTab.scoreState != null -> {
                        val actions = remember(activeTab.filePath) {
                            viewModel.scoreActionsFor(activeTab.filePath)
                        }
                        ScoreEditorScreen(
                            state = activeTab.scoreState,
                            actions = actions,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    activeTab.kind == "staff" && activeTab.staffState != null -> {
                        val path = activeTab.filePath
                        StaffEditorScreen(
                            state = activeTab.staffState,
                            pianoActions = remember(path) { viewModel.pianoActionsFor(path) },
                            onEdit = { viewModel.editStaff(path, it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    activeTab.kind == "drum" && activeTab.drumState != null -> {
                        val actions = remember(activeTab.filePath) {
                            viewModel.drumActionsFor(activeTab.filePath)
                        }
                        DrumEditorScreen(
                            state = activeTab.drumState,
                            actions = actions,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    activeTab.kind == "mtrack" && activeTab.arrangementState != null -> {
                        val actions = remember(activeTab.filePath) {
                            viewModel.arrangementActionsFor(activeTab.filePath)
                        }
                        ArrangementEditorScreen(
                            state = activeTab.arrangementState,
                            actions = actions,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentTabStrip(
    tabs: List<OpenDocumentTab>,
    activeTabPath: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (OpenDocumentTab) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.window)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEach { tab ->
            val selected = tab.filePath == activeTabPath
            Surface(
                color = if (selected) palette.surface else palette.soft,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) palette.accent else palette.line,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelectTab(tab.filePath) },
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (tab.dirty) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(palette.accent),
                        )
                    }
                    Text(
                        text = tab.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) palette.ink else palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = { onCloseTab(tab) },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "关闭标签",
                            tint = palette.secondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DockedPlaybackTransportBar(
    activeKind: String,
    compact: Boolean,
    playbackState: PlaybackState,
    instruments: List<InstrumentInfo>,
    selectedInstrument: String,
    selectedSpeed: Double,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Int) -> Unit,
    onSelectInstrument: (String) -> Unit,
    onSelectSpeed: (Double) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var showInstMenu by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    val durationMs = playbackState.durationMs.coerceAtLeast(1)
    val sliderPos = playbackState.positionMs.coerceIn(0, durationMs).toFloat()
    val currentInstLabel = instruments.firstOrNull { it.id == selectedInstrument }?.name ?: selectedInstrument

    Surface(
        color = palette.surface,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = palette.line)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = if (compact) 3.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Play / Pause button
                Surface(
                    color = palette.accent,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(if (compact) 32.dp else 36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !playbackState.isPreparing, onClick = onTogglePlayPause),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playbackState.isPreparing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = palette.onAccent,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "暂停" else "播放",
                                tint = palette.onAccent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                // Stop button
                IconButton(
                    onClick = onStop,
                    enabled = playbackState.isPlaying || playbackState.isPaused,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "停止",
                        tint = if (playbackState.isPlaying || playbackState.isPaused) palette.ink else palette.line,
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Seek bar + clock
                Column(modifier = Modifier.weight(1f)) {
                    Slider(
                        value = if (playbackState.durationMs > 0) sliderPos else 0f,
                        onValueChange = { onSeek(it.toInt()) },
                        valueRange = 0f..durationMs.toFloat(),
                        enabled = playbackState.durationMs > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accent,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = palette.line,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatClock(playbackState.positionMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondary,
                        )
                        Text(
                            text = formatClock(playbackState.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondary,
                        )
                    }
                }

                // Instrument selector chip (applies to .jianpu playback)
                if (activeKind == "jianpu" || activeKind == "staff") {
                    Box {
                        Surface(
                            color = palette.soft,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .border(1.dp, palette.line, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showInstMenu = true },
                        ) {
                            Text(
                                text = currentInstLabel.substringBefore(" "),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = showInstMenu,
                            onDismissRequest = { showInstMenu = false },
                            containerColor = palette.surface,
                        ) {
                            instruments.forEach { inst ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = inst.name,
                                            color = if (inst.id == selectedInstrument) palette.accent else palette.ink,
                                            fontWeight = if (inst.id == selectedInstrument) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        showInstMenu = false
                                        onSelectInstrument(inst.id)
                                    },
                                )
                            }
                        }
                    }
                }

                // Playback speed selector chip
                Box {
                    Surface(
                        color = palette.soft,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .border(1.dp, palette.line, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showSpeedMenu = true },
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.2f×", selectedSpeed),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showSpeedMenu,
                        onDismissRequest = { showSpeedMenu = false },
                        containerColor = palette.surface,
                    ) {
                        WorkspaceViewModel.PLAYBACK_SPEEDS.forEach { speed ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = String.format(Locale.US, "%.2f×", speed),
                                        color = if (speed == selectedSpeed) palette.accent else palette.ink,
                                        fontWeight = if (speed == selectedSpeed) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    showSpeedMenu = false
                                    onSelectSpeed(speed)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyWorkstationPlaceholder(
    onNewScore: () -> Unit,
    onNewDrum: () -> Unit,
    onNewArrangement: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Melody Notation 创作工作台",
            style = MaterialTheme.typography.titleLarge,
            color = palette.ink,
        )
        Text(
            text = "从左侧项目树打开音乐文件，或新建简谱、五线谱、鼓点与多轨工程。",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.secondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onNewScore,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                ),
            ) {
                Text("+ 新建简谱")
            }
            OutlinedButton(onClick = onNewDrum) {
                Text("+ 新建鼓点")
            }
            OutlinedButton(onClick = onNewArrangement) {
                Text("+ 新建多轨")
            }
        }
    }
}

@Composable
private fun NewMusicFileDialog(
    initialKind: NewFileDialogKind,
    onConfirm: (relativePath: String, kindKey: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val language = LocalUiLanguage.current
    var kind by remember { mutableStateOf(initialKind) }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text(uiText("新建音乐文件", "New Music File")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NewFileDialogKind.entries.forEach { item ->
                        FilterChip(
                            selected = kind == item,
                            onClick = { kind = item },
                            label = { Text(if (language == UiLanguage.EN) item.labelEn else item.labelZh) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(uiText("文件名（支持子路径如 第一乐章/主旋律）", "File name (e.g. Movement1/Theme)")) },
                    placeholder = { Text(uiText("例如：新曲目${kind.ext}", "e.g. untitled${kind.ext}")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, kind.kindKey) },
                enabled = name.trim().isNotEmpty(),
            ) {
                Text(uiText("创建", "Create"), color = palette.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(uiText("取消", "Cancel"), color = palette.secondary)
            }
        },
    )
}

@Composable
private fun SingleInputDialog(
    title: String,
    label: String,
    initialValue: String,
    placeholder: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var value by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = value.trim().isNotEmpty(),
            ) {
                Text(confirmLabel, color = palette.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.secondary)
            }
        },
    )
}

@Composable
private fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = palette.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = palette.secondary)
            }
        },
    )
}

private fun formatClock(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
