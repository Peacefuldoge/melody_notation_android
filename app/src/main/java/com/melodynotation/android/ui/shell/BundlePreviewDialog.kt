package com.melodynotation.android.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.BundlePrompt

@Composable
internal fun BundlePreviewDialog(
    prompt: BundlePrompt,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    onIncludeAttachments: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val preview = prompt.preview
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text(uiText("工程包预检", "Project bundle preview")) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(preview.name, style = MaterialTheme.typography.titleMedium)
                    when {
                        !preview.canTransfer -> Text(
                            uiText("工程包未通过检查，未写入本地。", "Validation failed. No changes made."),
                            color = palette.error,
                        )
                        !preview.editable -> Text(
                            uiText("当前版本只读，仅可原样另存工程包。", "Read-only. Save the original package unchanged."),
                            color = palette.error,
                        )
                        prompt.exporting -> Text(uiText("仅包含已保存的文件。", "Includes saved files only."))
                        else -> Text(uiText("将导入为新工程，保留原工程。", "Import a new copy. Keep existing projects."))
                    }
                }
                items(preview.issues) { issue -> Text(issue, color = palette.error) }
                if (prompt.exporting && preview.excludedAttachments.isNotEmpty()) {
                    item { Text(uiText("以下附件未打包", "Attachments not included"), color = palette.error) }
                    items(preview.excludedAttachments) { path -> Text(path, style = MaterialTheme.typography.bodySmall) }
                    if (!prompt.includedAttachments) {
                        item {
                            TextButton(onClick = onIncludeAttachments) {
                                Text(uiText("包含这些附件并重新预览", "Include attachments and preview again"))
                            }
                        }
                    }
                }
                item {
                    if (preview.requiredFeatures.isNotEmpty()) {
                        Text(uiText("需要的功能", "Requires") + "  " + preview.requiredFeatures.joinToString(", "))
                    }
                    Text(uiText("文件数", "Files") + "  " + preview.files.size)
                }
                items(preview.files) { entry ->
                    Text("${entry.path}    ${entry.size} B", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (preview.canTransfer) {
                TextButton(onClick = onConfirm) {
                    Text(
                        if (prompt.exporting || !preview.editable) uiText("保存工程包", "Save bundle")
                        else uiText("导入副本", "Import copy"),
                        color = palette.accent,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(uiText("取消", "Cancel"), color = palette.secondary) }
        },
    )
}
