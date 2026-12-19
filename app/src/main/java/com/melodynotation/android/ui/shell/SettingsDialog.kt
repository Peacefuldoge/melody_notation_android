package com.melodynotation.android.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.MelodyThemeId
import com.melodynotation.android.ui.theme.paletteFor

@Composable
fun SettingsDialog(
    currentTheme: MelodyThemeId,
    defaultBarsPerRow: Int,
    onSelectTheme: (MelodyThemeId) -> Unit,
    onSelectBarsPerRow: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Text(
                text = "外观与偏好设置",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "配色主题（同时作用于界面、乐谱纸张与触屏钢琴；导出打印 PNG 保持纯白纸面）",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MelodyThemeId.entries.forEach { themeId ->
                        val preview = paletteFor(themeId)
                        val selected = themeId == currentTheme
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) palette.accent else palette.line,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { onSelectTheme(themeId) },
                            color = if (selected) palette.selected else palette.soft,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Swatch preview: window, paper, accent
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(preview.window)
                                            .border(1.dp, preview.line, CircleShape),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(preview.paper)
                                            .border(1.dp, preview.line, CircleShape),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(preview.accent),
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = themeId.labelZh,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = palette.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accent,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.line)

                Text(
                    text = "简谱默认每行小节数",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(2, 3, 4, 5).forEach { bars ->
                        FilterChip(
                            selected = defaultBarsPerRow == bars,
                            onClick = { onSelectBarsPerRow(bars) },
                            label = { Text("${bars} 小节") },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "设置自动保存到本机，下次启动保持生效。",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成", color = palette.accent)
            }
        },
    )
}
