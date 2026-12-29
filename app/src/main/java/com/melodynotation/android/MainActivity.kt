package com.melodynotation.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.melodynotation.android.ui.shell.MelodyWorkstationScreen
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.MelodyTheme
import com.melodynotation.android.viewmodel.ShareFileEvent
import com.melodynotation.android.viewmodel.WorkspaceViewModel
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val workspaceViewModel: WorkspaceViewModel = viewModel()
            val uiState by workspaceViewModel.uiState.collectAsStateWithLifecycle()

            var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
            var syncPickerRoot by rememberSaveable { mutableStateOf<String?>(null) }

            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                if (syncPickerRoot == null) workspaceViewModel.projectSync.foreground()
            }

            val syncTreeLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree(),
            ) { uri ->
                val root = syncPickerRoot
                syncPickerRoot = null
                if (root != null && uri != null) workspaceViewModel.projectSync.selectedTree(root, uri.toString())
            }

            val openDocumentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri: Uri? ->
                if (uri != null) {
                    workspaceViewModel.importDocumentFromUri(uri)
                }
            }

            val openBundleLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri -> uri?.let(workspaceViewModel::inspectBundleFromUri) }

            val createDocumentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("*/*"),
            ) { uri: Uri? ->
                val source = pendingSavePath
                pendingSavePath = null
                if (source != null) {
                    if (uri != null) workspaceViewModel.writeFileToUri(source, uri)
                    else workspaceViewModel.cancelDeviceSave(source)
                }
            }

            LaunchedEffect(workspaceViewModel) {
                workspaceViewModel.shareEvents.collect { event ->
                    launchShareSheet(event)
                }
            }

            LaunchedEffect(workspaceViewModel) {
                workspaceViewModel.saveToDeviceEvents.collect { event ->
                    pendingSavePath = event.sourceFilePath
                    createDocumentLauncher.launch(event.suggestedName)
                }
            }

            MelodyTheme(
                themeId = uiState.themeId,
                language = uiState.language,
            ) {
                val palette = LocalMelodyPalette.current
                val isDark = uiState.themeId.isDark
                SideEffect {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = palette.surface.toArgb()
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = palette.surface.toArgb()
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !isDark
                    controller.isAppearanceLightNavigationBars = !isDark
                }

                MelodyWorkstationScreen(
                    viewModel = workspaceViewModel,
                    onRequestImportFile = { openDocumentLauncher.launch(arrayOf("*/*")) },
                    onRequestImportBundle = { openBundleLauncher.launch(arrayOf("*/*")) },
                    onRequestSyncTree = { root ->
                        syncPickerRoot = root
                        syncTreeLauncher.launch(null)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    private fun launchShareSheet(event: ShareFileEvent) {
        val file = File(event.filePath)
        if (!file.exists()) {
            Toast.makeText(this, "导出文件不存在：${file.name}", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val authority = "${BuildConfig.APPLICATION_ID}.fileprovider"
            val uri = FileProvider.getUriForFile(this, authority, file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = event.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(sendIntent, event.chooserTitle))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "打开分享菜单失败：${e.message ?: "未知错误"}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
