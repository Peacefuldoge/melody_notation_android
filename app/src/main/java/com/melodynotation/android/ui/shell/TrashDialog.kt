package com.melodynotation.android.ui.shell

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melodynotation.android.bridge.TrashItemModel
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.LocalUiLanguage
import com.melodynotation.android.ui.theme.UiLanguage
import com.melodynotation.android.ui.theme.uiText
import java.util.Locale

@Composable
fun TrashDialog(
    items: List<TrashItemModel>,
    isLoading: Boolean,
    hasActiveProject: Boolean,
    onRestore: (TrashItemModel) -> Unit,
    onDeleteItem: (TrashItemModel) -> Unit,
    onEmptyTrash: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val language = LocalUiLanguage.current
    var showEmptyConfirm by remember { mutableStateOf(false) }
    var itemToDeleteForever by remember { mutableStateOf<TrashItemModel?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uiText("回收站", "Trash"),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (items.isNotEmpty()) {
                    Text(
                        text = if (language == UiLanguage.EN) "${items.size} items" else "${items.size} 项",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.secondary,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = uiText(
                        "已删除的项目或音乐文件会暂存在此处。还原文件时将放入当前打开的项目，重名时会自动编号避免覆盖。",
                        "Deleted projects and files are stored here. Restoring places files in the active project and auto-renames on conflict.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = palette.accent,
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                            )
                        }
                    }

                    items.isEmpty() -> {
                        Surface(
                            color = palette.soft,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = uiText("回收站为空。", "Trash is empty."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondary,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(items, key = { it.trashName }) { item ->
                                TrashItemCard(
                                    item = item,
                                    canRestore = item.kind == "project" || hasActiveProject,
                                    onRestore = { onRestore(item) },
                                    onDeleteForever = { itemToDeleteForever = item },
                                )
                            }
                        }
                    }
                }

                if (items.isNotEmpty() && !isLoading) {
                    HorizontalDivider(color = palette.line)
                    OutlinedButton(
                        onClick = { showEmptyConfirm = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteForever,
                            contentDescription = null,
                            tint = palette.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = uiText("清空回收站", "Empty Trash"),
                            color = palette.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(uiText("关闭", "Close"), color = palette.accent)
            }
        },
    )

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink,
            title = { Text(uiText("清空回收站", "Empty Trash")) },
            text = {
                Text(
                    uiText(
                        "确定要永久删除回收站中的全部 ${items.size} 项内容吗？此操作无法撤销。",
                        "Permanently delete all ${items.size} items in Trash? This cannot be undone.",
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyConfirm = false
                        onEmptyTrash()
                    }
                ) {
                    Text(uiText("永久清空", "Empty"), color = palette.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) {
                    Text(uiText("取消", "Cancel"), color = palette.secondary)
                }
            },
        )
    }

    itemToDeleteForever?.let { item ->
        AlertDialog(
            onDismissRequest = { itemToDeleteForever = null },
            containerColor = palette.surface,
            titleContentColor = palette.ink,
            textContentColor = palette.ink,
            title = { Text(uiText("永久删除", "Delete Permanently")) },
            text = {
                Text(
                    uiText(
                        "确定要永久删除「${item.originalName}」吗？此操作无法撤销。",
                        "Permanently delete \"${item.originalName}\"? This cannot be undone.",
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        itemToDeleteForever = null
                        onDeleteItem(item)
                    }
                ) {
                    Text(uiText("永久删除", "Delete"), color = palette.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToDeleteForever = null }) {
                    Text(uiText("取消", "Cancel"), color = palette.secondary)
                }
            },
        )
    }
}

@Composable
private fun TrashItemCard(
    item: TrashItemModel,
    canRestore: Boolean,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val language = LocalUiLanguage.current

    val icon = when (item.kind) {
        "project", "folder" -> Icons.Default.Folder
        "jianpu" -> Icons.Default.MusicNote
        "drum" -> Icons.Default.GridOn
        "mtrack" -> Icons.Default.Layers
        else -> Icons.Default.MusicNote
    }
    val iconTint = when (item.kind) {
        "project" -> palette.accent
        "folder" -> palette.secondary
        "jianpu" -> palette.accent
        "drum" -> palette.drumSnareColor
        "mtrack" -> palette.drumHihatColor
        else -> palette.secondary
    }
    val kindLabel = when (item.kind) {
        "project" -> if (language == UiLanguage.EN) "Project" else "项目"
        "folder" -> if (language == UiLanguage.EN) "Folder" else "文件夹"
        "jianpu" -> if (language == UiLanguage.EN) "Score" else "简谱"
        "drum" -> if (language == UiLanguage.EN) "Drums" else "鼓点"
        "mtrack" -> if (language == UiLanguage.EN) "Multitrack" else "多轨"
        else -> item.kind
    }

    Surface(
        color = palette.soft,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.line, RoundedCornerShape(10.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.originalName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = buildList {
                    add(kindLabel)
                    add(formatBytes(item.sizeBytes))
                    if (item.deletedAt.isNotBlank()) add(item.deletedAt)
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onRestore,
                enabled = canRestore,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Restore,
                    contentDescription = null,
                    tint = if (canRestore) palette.accent else palette.line,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = uiText("还原", "Restore"),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (canRestore) palette.accent else palette.line,
                )
            }
            IconButton(
                onClick = onDeleteForever,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteForever,
                    contentDescription = uiText("永久删除", "Delete permanently"),
                    tint = palette.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "${bytes}B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
}
