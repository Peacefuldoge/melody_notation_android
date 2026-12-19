package com.melodynotation.android.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.LocalUiLanguage
import com.melodynotation.android.ui.theme.MelodyThemeId
import com.melodynotation.android.ui.theme.UiLanguage
import com.melodynotation.android.ui.theme.VisionConfig
import com.melodynotation.android.ui.theme.paletteFor
import com.melodynotation.android.ui.theme.uiText

@Composable
fun SettingsDialog(
    currentTheme: MelodyThemeId,
    currentLanguage: UiLanguage,
    defaultBarsPerRow: Int,
    visionConfig: VisionConfig,
    onSelectTheme: (MelodyThemeId) -> Unit,
    onSelectLanguage: (UiLanguage) -> Unit,
    onSelectBarsPerRow: (Int) -> Unit,
    onUpdateVisionConfig: (VisionConfig) -> Unit,
    onOpenTrash: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val language = LocalUiLanguage.current

    var baseUrl by remember(visionConfig.baseUrl) { mutableStateOf(visionConfig.baseUrl) }
    var model by remember(visionConfig.model) { mutableStateOf(visionConfig.model) }
    var apiKey by remember(visionConfig.apiKey) { mutableStateOf(visionConfig.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }

    val persistAndDismiss: () -> Unit = {
        onUpdateVisionConfig(
            VisionConfig(
                apiKey = apiKey.trim(),
                baseUrl = baseUrl.trim(),
                model = model.trim(),
            )
        )
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = persistAndDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Text(
                text = uiText("外观与偏好设置", "Appearance & Preferences"),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Language selector
                Text(
                    text = uiText("界面语言 / Language", "Language"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UiLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = currentLanguage == lang,
                            onClick = { onSelectLanguage(lang) },
                            label = { Text(lang.label) },
                        )
                    }
                }

                HorizontalDivider(color = palette.line)

                // Theme selector (4 palettes)
                Text(
                    text = uiText("配色主题", "Theme"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                Text(
                    text = uiText(
                        "同时作用于界面、乐谱纸张与触屏钢琴；导出打印 PNG 保持纯白纸面。",
                        "Applies to UI, score paper, and piano; exported print PNG stays white.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clip(CircleShape)
                                            .background(preview.window)
                                            .border(1.dp, preview.line, CircleShape),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clip(CircleShape)
                                            .background(preview.paper)
                                            .border(1.dp, preview.line, CircleShape),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clip(CircleShape)
                                            .background(preview.accent),
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = if (language == UiLanguage.EN) themeId.labelEn else themeId.labelZh,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = palette.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Text(
                                        text = uiText("当前", "Active"),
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

                // Default bars per row
                Text(
                    text = uiText("简谱默认每行小节数", "Default Bars per Row"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0, 2, 3, 4, 5).forEach { bars ->
                        FilterChip(
                            selected = defaultBarsPerRow == bars,
                            onClick = { onSelectBarsPerRow(bars) },
                            label = {
                                Text(
                                    when {
                                        bars == 0 -> if (language == UiLanguage.EN) "Auto" else "自动 (Auto)"
                                        language == UiLanguage.EN -> "$bars bars"
                                        else -> "${bars} 小节"
                                    }
                                )
                            },
                        )
                    }
                }

                HorizontalDivider(color = palette.line)

                // Vision OMR API Settings
                Text(
                    text = uiText("图片识谱 API 配置（Beta）", "Image OMR API (Beta)"),
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                Text(
                    text = uiText(
                        "仅在主动使用「图片识谱」时将所选图片发送至以下兼容 OpenAI 的接口。",
                        "Images are only sent to this OpenAI-compatible endpoint when you run Image OMR.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = baseUrl.contains("deepseek", ignoreCase = true),
                        onClick = {
                            baseUrl = "https://api.deepseek.com"
                            model = "deepseek-flash"
                        },
                        label = { Text("DeepSeek") },
                    )
                    FilterChip(
                        selected = baseUrl.contains("openai.com", ignoreCase = true),
                        onClick = {
                            baseUrl = "https://api.openai.com/v1"
                            model = "gpt-4.1-mini"
                        },
                        label = { Text("OpenAI") },
                    )
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    placeholder = { Text("https://api.deepseek.com") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.ink),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text(uiText("模型名称 / Model", "Model")) },
                    placeholder = { Text("deepseek-flash") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.ink),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    placeholder = { Text("sk-...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = uiText("显示或隐藏密钥", "Toggle key visibility"),
                                tint = palette.secondary,
                            )
                        }
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.ink),
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider(color = palette.line)

                // Trash Manager entry point
                OutlinedButton(
                    onClick = {
                        onUpdateVisionConfig(
                            VisionConfig(
                                apiKey = apiKey.trim(),
                                baseUrl = baseUrl.trim(),
                                model = model.trim(),
                            )
                        )
                        onOpenTrash()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = palette.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = uiText("打开回收站管理", "Open Trash Manager"),
                        color = palette.ink,
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = uiText(
                        "设置自动保存到本机，下次启动保持生效。",
                        "Preferences are saved locally and persist across restarts.",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = persistAndDismiss) {
                Text(uiText("保存并关闭", "Done"), color = palette.accent)
            }
        },
    )
}
