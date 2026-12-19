package com.melodynotation.android.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.HarmonyReaderState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpHarmonySheet(
    harmonyState: HarmonyReaderState,
    onSelectTopic: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = uiText("使用指南与和声参考", "Guide & Harmony Reference"),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = uiText("关闭", "Close"),
                        tint = palette.secondary,
                    )
                }
            }

            SecondaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = palette.surface,
                contentColor = palette.accent,
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(uiText("简谱语法速查", "Jianpu Syntax")) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(uiText("和声与配器指南", "Harmony Guides")) },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedTab == 0) {
                JianpuQuickReferenceContent(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                HarmonyGuideBrowserContent(
                    harmonyState = harmonyState,
                    onSelectTopic = onSelectTopic,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun JianpuQuickReferenceContent(modifier: Modifier = Modifier) {
    val palette = LocalMelodyPalette.current
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HelpCard(title = "基本音符与休止符") {
            HelpLine("1 2 3 4 5 6 7", "对应 Do Re Mi Fa Sol La Si（四分音符 = 1 拍）")
            HelpLine("0", "休止符（1 拍），也可加时值如 0/2")
            HelpLine("-", "延音线，给前一个音符增加 1 拍（例：5 - 为 2 拍）")
            HelpLine("R", "全小节休止符")
        }

        HelpCard(title = "八度与临时升降号") {
            HelpLine("1'  2''", "高八度（单引号）/ 高两个八度")
            HelpLine("5,  6,,", "低八度（逗号）/ 低两个八度")
            HelpLine("#4  b7", "升记号 # 与降记号 b 写在音级前")
        }

        HelpCard(title = "时值与附点") {
            HelpLine("1/2", "八分音符（0.5 拍，一条减时线）")
            HelpLine("1/4", "十六分音符（0.25 拍，两条减时线）")
            HelpLine("1/8", "三十二分音符（0.125 拍，三条减时线）")
            HelpLine("1.  1./2", "附点（延长一半时值：1.5 拍 / 0.75 拍）")
        }

        HelpCard(title = "连音线、装饰音与转调") {
            HelpLine("(1 2 3)", "圆括号表示连音线（Slur）")
            HelpLine("5{tr}  3{staccato}", "花括号演奏记号：tr / mordent / lower_mordent / turn / staccato / accent / tenuto / tremolo")
            HelpLine("key_changes: 5=G", "在文件头声明第 5 小节起转为 1=G")
        }

        HelpCard(title = "示例简谱") {
            Surface(
                color = palette.soft,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
            ) {
                SelectionContainer {
                    Text(
                        text = """
                            title: 小星星片段
                            key: C
                            time: 4/4
                            bpm: 120
                            notes:
                            | 1 1 5 5 | 6 6 5 - |
                            | 4 4 3 3 | 2 2 1 - |
                        """.trimIndent(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }

        HelpCard(title = "多轨编排与鼓点说明") {
            HelpLine(".jianpu", "单声部简谱，支持点击谱面编辑、触屏钢琴与 USB-MIDI 实时录制")
            HelpLine(".drum", "鼓点音序器（每小节 16 步），支持自定义增删鼓轨与三套鼓组")
            HelpLine(".mtrack", "非破坏性多轨工程，引用项目内 .jianpu / .drum，支持裁剪、反转、拆分与音量调节")
        }
    }
}

@Composable
private fun HarmonyGuideBrowserContent(
    harmonyState: HarmonyReaderState,
    onSelectTopic: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    Column(
        modifier = modifier.padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (harmonyState.topics.isEmpty()) {
            Text(
                text = "暂无可用的和声参考主题。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.secondary,
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                harmonyState.topics.forEach { topic ->
                    FilterChip(
                        selected = topic.id == harmonyState.selectedTopicId,
                        onClick = { onSelectTopic(topic.id) },
                        label = { Text(topic.title) },
                    )
                }
            }
        }

        HorizontalDivider(color = palette.line)

        if (harmonyState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = palette.accent,
                    strokeWidth = 2.5.dp,
                )
            }
        } else {
            Surface(
                color = palette.soft,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .border(1.dp, palette.line, RoundedCornerShape(10.dp)),
            ) {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (harmonyState.selectedTitle.isNotBlank()) {
                            Text(
                                text = harmonyState.selectedTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.accent,
                            )
                        }
                        Text(
                            text = harmonyState.content.ifBlank { "请选择上方主题查看和声与配器知识。" },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HelpCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Surface(
        color = palette.paper,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.line, RoundedCornerShape(10.dp)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.accent,
            )
            content()
        }
    }
}

@Composable
private fun HelpLine(syntax: String, description: String) {
    val palette = LocalMelodyPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .background(palette.soft, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = syntax,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium,
                color = palette.ink,
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = palette.secondary,
            modifier = Modifier.weight(1f),
        )
    }
}
