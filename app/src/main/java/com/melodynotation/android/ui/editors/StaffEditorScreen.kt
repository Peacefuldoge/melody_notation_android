package com.melodynotation.android.ui.editors

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.melodynotation.android.bridge.StaffHit
import com.melodynotation.android.bridge.StaffRenderResult
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.PianoPanelActions
import com.melodynotation.android.viewmodel.StaffEditorState
import com.melodynotation.android.viewmodel.hitAt
import com.melodynotation.android.viewmodel.operation
import com.melodynotation.android.viewmodel.pitchLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun StaffEditorScreen(
    state: StaffEditorState,
    pianoActions: PianoPanelActions,
    onEdit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val doc = state.document
    val preview = state.preview
    var choice by remember(doc.filePath) { mutableStateOf<StaffHit?>(null) }
    val hits = preview?.hits.orEmpty()
    val selected = hits.firstOrNull {
        it.staff == choice?.staff && it.measure == choice?.measure && it.event == choice?.event
    } ?: hits.firstOrNull()
    var zoom by remember { mutableFloatStateOf(1f) }
    var pitch by remember(doc.filePath) { mutableIntStateOf(60) }
    var beats by remember(doc.filePath) { mutableDoubleStateOf(1.0) }
    var quality by remember { mutableStateOf("maj") }
    val editable = !state.rendering && state.error == null && !state.pianoState.isRecording
    fun select(hit: StaffHit) {
        choice = hit
        pitch = hit.pitches.firstOrNull() ?: if (hit.staff == 0) 60 else 48
        beats = if (hit.pitches.isEmpty()) minOf(hit.beats, 1.0) else hit.beats
    }
    BoxWithConstraints(modifier) {
        val compact = maxHeight < 500.dp
        val paperWidth = (maxWidth - 24.dp) * zoom
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Toolbar {
                Text(doc.title, color = palette.ink, style = MaterialTheme.typography.titleMedium)
                Text("${doc.key}  ·  ${doc.numerator}/${doc.denominator}  ·  ${doc.bpm} BPM", color = palette.secondary)
                TextButton(onClick = { zoom = if (zoom >= 2f) 1f else zoom + .5f }) {
                    Text("${(zoom * 100).toInt()}%")
                }
                OutlinedButton(
                    enabled = editable,
                    onClick = { onEdit("""{"op":"add_measure"}""") },
                ) { Text(uiText("增加小节", "Add bar")) }
            }
            if (state.rendering) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = palette.error) }
            if (preview != null) {
                Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    StaffPaper(preview, selected, Modifier.width(paperWidth), ::select)
                }
            }
            if (selected != null) {
                val index = hits.indexOf(selected)
                Toolbar {
                    TextButton(enabled = index > 0, onClick = { select(hits[index - 1]) }) {
                        Text(uiText("上一个", "Previous"))
                    }
                    Text(
                        uiText(
                            "谱表 ${selected.staff + 1} · 第 ${selected.measure + 1} 小节 · 第 ${selected.beat + 1} 拍",
                            "Staff ${selected.staff + 1} · Bar ${selected.measure + 1} · Beat ${selected.beat + 1}",
                        ),
                        color = palette.ink,
                    )
                    TextButton(enabled = index < hits.lastIndex, onClick = { select(hits[index + 1]) }) {
                        Text(uiText("下一个", "Next"))
                    }
                }
                Toolbar {
                    Text(uiText("音高", "Pitch"), color = palette.secondary)
                    TextButton(onClick = { pitch = (pitch - 12).coerceAtLeast(12) }) { Text("-12") }
                    OutlinedButton(onClick = { pitch = (pitch - 1).coerceAtLeast(12) }) { Text("-1") }
                    Text(pitchLabel(pitch), style = MaterialTheme.typography.titleMedium, color = palette.ink)
                    OutlinedButton(onClick = { pitch = (pitch + 1).coerceAtMost(119) }) { Text("+1") }
                    TextButton(onClick = { pitch = (pitch + 12).coerceAtMost(119) }) { Text("+12") }
                    for (tone in selected.pitches) {
                        FilterChip(selected = pitch == tone, onClick = { pitch = tone }, label = { Text(pitchLabel(tone)) })
                    }
                }
                Toolbar {
                    Text(uiText("时值（拍）", "Beats"), color = palette.secondary)
                    for (length in listOf(.125, .25, .5, .75, 1.0, 1.5, 2.0, 3.0, 4.0)) {
                        FilterChip(selected = length == beats, onClick = { beats = length }, label = { Text(length.toString()) })
                    }
                }
                Toolbar {
                    Button(enabled = editable, onClick = { onEdit(selected.operation("place", pitch, beats)) }) {
                        Text(if (selected.pitches.isEmpty()) uiText("放入音符", "Place") else uiText("替换为单音", "Replace"))
                    }
                    OutlinedButton(enabled = editable, onClick = { onEdit(selected.operation("toggle", pitch)) }) {
                        Text(if (pitch in selected.pitches) uiText("移除此音", "Remove tone") else uiText("叠加此音", "Add tone"))
                    }
                    OutlinedButton(enabled = editable, onClick = { onEdit(selected.operation("duration", duration = beats)) }) {
                        Text(uiText("修改时值", "Set duration"))
                    }
                    TextButton(enabled = editable, onClick = { onEdit(selected.operation("delete")) }) {
                        Text(uiText("删除", "Delete"), color = palette.error)
                    }
                }
                Toolbar {
                    Text(uiText("和弦", "Chord"), color = palette.secondary)
                    Button(enabled = editable, onClick = { onEdit(selected.operation("chord", pitch, beats, quality = quality)) }) {
                        Text(uiText("写入", "Apply") + " " + pitchLabel(pitch) + " " + quality)
                    }
                    for (type in listOf("maj", "m", "7", "maj7", "m7", "sus2", "sus4", "dim", "aug", "add9")) {
                        FilterChip(selected = quality == type, onClick = { quality = type }, label = { Text(type) })
                    }
                }
            }
            PianoKeyboardPanel(state = state.pianoState, actions = pianoActions, compactHeight = compact)
        }
    }
}

@Composable
private fun Toolbar(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun StaffPaper(
    preview: StaffRenderResult,
    selection: StaffHit?,
    modifier: Modifier,
    onSelect: (StaffHit) -> Unit,
) {
    val color = LocalMelodyPalette.current.accent
    val bitmap by produceState<ImageBitmap?>(null, preview.pngPath) {
        value = withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply {
                // Bound GPU texture size on older phones. Hit testing stays in original page coordinates.
                inSampleSize = 1
                while (maxOf(preview.width, preview.height) / inSampleSize > 4096) inSampleSize *= 2
            }
            BitmapFactory.decodeFile(preview.pngPath, options)?.asImageBitmap()
        }
    }
    val image = bitmap ?: return
    Image(
        bitmap = image,
        contentDescription = uiText("五线谱，点按选中音符", "Staff score. Tap to select a note."),
        contentScale = ContentScale.FillBounds,
        modifier = modifier
            .aspectRatio(preview.width.toFloat() / preview.height)
            .pointerInput(preview) {
                detectTapGestures { pos ->
                    preview.hitAt(pos.x.toDouble(), pos.y.toDouble(), size.width, size.height)?.let(onSelect)
                }
            }
            .drawWithContent {
                drawContent()
                if (selection != null) {
                    val sx = size.width / preview.width
                    val sy = size.height / preview.height
                    drawRect(
                        color = color.copy(alpha = .25f),
                        topLeft = Offset(selection.x0.toFloat() * sx, selection.y0.toFloat() * sy),
                        size = Size(
                            (selection.x1 - selection.x0).toFloat() * sx,
                            (selection.y1 - selection.y0).toFloat() * sy,
                        ),
                    )
                }
            },
    )
}
