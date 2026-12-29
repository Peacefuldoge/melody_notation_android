package com.melodynotation.android.ui.shell

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.ProjectSyncController
import com.melodynotation.android.viewmodel.WorkspaceUiState
import com.melodynotation.android.viewmodel.displayName
import com.melodynotation.android.viewmodel.syncGuard

@Composable
private fun SyncAction(text: String, enabled: Boolean = true, click: () -> Unit) {
    OutlinedButton(onClick = click, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(text)
    }
}

/** Every long list and action is in the same scrollable area on a compact landscape display. */
@Composable
internal fun ProjectSyncDialog(
    state: WorkspaceUiState,
    controller: ProjectSyncController,
    pickDirectory: (String) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val project = state.activeProject ?: return
    val guard = state.syncGuard(project.path)
    val ui = state.sync
    val report = ui.report
    val catalog = ui.catalog
    val backups = ui.backups
    val ready = !ui.busy
    var reviewing by remember(report.token) { mutableStateOf(report.status == "restore") }
    var decision by remember(report.token) { mutableStateOf("") }
    val back = {
        when {
            decision.isNotBlank() -> decision = ""
            catalog != null || backups != null -> controller.back()
            reviewing -> reviewing = false
            else -> controller.dismiss()
        }
    }
    AlertDialog(
        onDismissRequest = back,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Text(when {
                catalog != null -> uiText("选择要同步的工程", "Choose project")
                backups != null -> uiText("恢复备份", "Restore backup")
                reviewing -> uiText("核对工程变更", "Review changes")
                else -> uiText("共享目录同步", "Shared folder sync")
            })
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(project.displayName, style = MaterialTheme.typography.titleMedium)
                    if (ui.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (ui.problem.isNotEmpty()) Text(ui.problem, color = palette.error)
                }
                when {
                    catalog != null -> {
                        item {
                            val folder = Uri.parse(catalog.tree).lastPathSegment.orEmpty().substringAfterLast(':')
                            Text(uiText("共享目录", "Folder") + " · $folder")
                            Text(uiText(
                                "仅选择可信目录。启用后，保存的工程乐谱会自动以未加密的工程包发布。传入变更需确认。",
                                "Use a trusted folder. Saved music is published as unencrypted bundles. Incoming changes require approval.",
                            ))
                            if (catalog.issues.isNotEmpty()) {
                                Text(uiText("已忽略无效的完成标记", "Ignored invalid markers") + " · ${catalog.issues.size}", color = palette.error)
                            }
                        }
                        if (report.projectId.isNotEmpty() && catalog.projects.none { it.projectId == report.projectId }) {
                            item {
                                SyncAction(uiText("继续上次的工程", "Resume previous project") +
                                    " · ${report.projectId.take(8)}", ready) { controller.bind(report.projectId) }
                            }
                        }
                        items(catalog.projects) { candidate ->
                            val verb = if (candidate.projectId == report.projectId) uiText("继续同步", "Resume")
                                else uiText("加入", "Join")
                            SyncAction("$verb · ${candidate.name} · ${candidate.projectId.take(8)}", ready) {
                                controller.bind(candidate.projectId)
                            }
                        }
                        item {
                            SyncAction(uiText("发布为新的共享工程", "Publish as new project"), ready) { controller.bind("") }
                        }
                    }
                    backups != null -> {
                        if (backups.isEmpty()) item { Text(uiText("暂无本机备份", "No local backups")) }
                        items(backups) { backup ->
                            SyncAction("${backup.created} · ${backup.name} · ${backup.revisionId.take(8)}", ready) {
                                controller.previewBackup(backup.revisionId)
                            }
                        }
                    }
                    reviewing && report.reviewable -> {
                        item {
                            Text(report.message)
                            Text(uiText("本机", "Local") + " ${report.revisionId.take(8)}  ·  " +
                                uiText("待处理", "Proposed") + " ${report.incomingId.take(8)}")
                            if (report.status == "conflict") {
                                Text(uiText(
                                    "冲突时选择一份完整工程，另一份会备份。也可以先单独保存对端副本。",
                                    "Choose one whole project. Both versions will be backed up. You can also save a separate copy first.",
                                ), color = palette.error)
                            }
                            if (guard.drafts.isNotEmpty()) Text(
                                uiText("请先保存或处理源码草稿", "Resolve drafts before applying") +
                                    "\n" + guard.drafts.joinToString("\n"), color = palette.error,
                            )
                            if (guard.recording || guard.busy) Text(
                                uiText("请先结束录音或等识谱完成", "Finish recording or transcription first"),
                                color = palette.error,
                            )
                        }
                        items(report.conflicts) { Text(uiText("冲突", "Conflict") + "  $it", color = palette.error) }
                        items(report.directoriesAdded) { Text(uiText("新增目录", "Add folder") + "  $it") }
                        items(report.added) { Text(uiText("新增", "Add") + "  $it") }
                        items(report.changed) { Text(uiText("修改", "Change") + "  $it") }
                        items(report.deleted) { Text(uiText("删除", "Delete") + "  $it", color = palette.error) }
                        items(report.directoriesDeleted) { Text(uiText("删除目录", "Delete folder") + "  $it", color = palette.error) }
                        item {
                            val canApply = ready && guard.allowed
                            if (report.status == "conflict") {
                                SyncAction(uiText("保留本机", "Keep local"), canApply) { decision = "local" }
                                SyncAction(uiText("使用对端", "Use incoming"), canApply) { decision = "incoming" }
                            } else if (report.status == "restore") {
                                SyncAction(uiText("备份并恢复", "Back up and restore"), canApply) { decision = "restore" }
                            } else {
                                SyncAction(uiText("备份并应用", "Back up and apply"), canApply) { decision = "merge" }
                            }
                            if (report.status != "restore") {
                                SyncAction(uiText("另存对端副本", "Save incoming copy"), ready) {
                                    controller.copyIncoming(report.token)
                                }
                            }
                        }
                    }
                    else -> {
                        item {
                            if (ui.problem.isEmpty() || report.reviewable) {
                                Text(report.message.ifBlank { uiText("未启用同步", "Sync disabled") })
                            }
                            if (report.projectId.isNotBlank()) Text(
                                uiText("工程标识", "Project ID") + " · ${report.projectId.take(8)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (report.pending > 0) Text(
                                uiText("待发送", "Pending uploads") + " · ${report.pending}",
                                color = palette.accent,
                            )
                            if (report.reviewable) SyncAction(uiText("查看变更", "Review changes"), ready) { reviewing = true }
                            if (report.enabled) {
                                SyncAction(uiText("立即检查", "Check now"), ready, controller::refresh)
                                SyncAction(uiText("重新授权原目录", "Reauthorize folder"), ready) { pickDirectory(project.path) }
                            } else {
                                Text(uiText(
                                    "在两台设备上选择同一个共享目录。首次使用时可发布本机工程，或加入另一端的工程。",
                                    "Choose the same shared folder on both devices. Publish this project or join the project from the other device.",
                                ))
                                SyncAction(uiText("绑定共享目录", "Link folder"), ready) { pickDirectory(project.path) }
                            }
                            if (report.projectId.isNotEmpty()) {
                                SyncAction(uiText("恢复备份", "Restore backup"), ready, controller::listBackups)
                            }
                            if (report.enabled) {
                                SyncAction(uiText("停用同步", "Disable sync"), ready) { decision = "disable" }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = back) {
                Text(
                    if (catalog != null || backups != null || reviewing) uiText("返回", "Back") else uiText("关闭", "Close"),
                    color = palette.secondary,
                )
            }
        },
    )
    if (decision.isNotEmpty()) {
        val action = decision
        val disable = action == "disable"
        AlertDialog(
            onDismissRequest = { decision = "" },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink,
            title = { Text(when (action) {
                "disable" -> uiText("停用同步？", "Disable sync?")
                "local" -> uiText("保留本机完整工程？", "Keep the complete local project?")
                "incoming" -> uiText("使用对端完整工程？", "Use the complete incoming project?")
                "restore" -> uiText("恢复所选备份？", "Restore this backup?")
                else -> uiText("应用以上变更？", "Apply reviewed changes?")
            }) },
            text = {
                Text(if (disable) uiText(
                    "之后仅在本机保存，保留本机备份和待发队列。",
                    "Future saves stay local. Backups and pending uploads are kept.",
                ) else uiText(
                    "当前工程会先备份，应用后重新打开。已启用同步时，确认的版本将与另一端共享。",
                    "The current project will be backed up and reopened. With sync enabled, the confirmed version will be shared.",
                ))
            },
            confirmButton = {
                TextButton(
                    enabled = ready && (disable || guard.allowed),
                    onClick = {
                        decision = ""
                        if (disable) controller.disable() else controller.apply(report.token, action)
                    },
                ) { Text(uiText("确认", "Confirm"), color = palette.accent) }
            },
            dismissButton = {
                TextButton(onClick = { decision = "" }) { Text(uiText("取消", "Cancel"), color = palette.secondary) }
            },
        )
    }
}
