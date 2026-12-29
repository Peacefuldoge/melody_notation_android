@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.melodynotation.android.ui.editors

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodynotation.android.bridge.NoteHitbox
import com.melodynotation.android.bridge.NoteModel
import com.melodynotation.android.bridge.ScoreDocument
import com.melodynotation.android.bridge.ScoreRenderResult
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.viewmodel.ScoreEditorActions
import com.melodynotation.android.viewmodel.ScoreEditorState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val SCORE_KEYS = listOf("C", "G", "D", "A", "E", "B", "F", "Bb", "Eb", "Ab", "Db", "Gb")
private val TIME_SIGNATURES = listOf(2 to 4, 3 to 4, 4 to 4, 6 to 8)
private val BARS_PER_ROW_OPTIONS = listOf(0, 2, 3, 4, 5)
private val DURATION_OPTIONS: List<Pair<String, Double>> = listOf(
    "1/8" to 0.125,
    "1/4" to 0.25,
    "1/2" to 0.5,
    "3/4" to 0.75,
    "1" to 1.0,
    "1.5" to 1.5,
    "2" to 2.0,
    "3" to 3.0,
    "4" to 4.0,
)
private val ACCIDENTAL_OPTIONS: List<Pair<String, Int>> = listOf(
    "b" to -1,
    "♮" to 0,
    "#" to 1,
)

private fun formatScoreBeat(value: Double): String {
    val rounded = (value * 1000.0).roundToInt() / 1000.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        String.format(Locale.US, "%.3f", rounded).trimEnd('0').trimEnd('.')
    }
}

private fun ornamentLabel(code: String): String = when (code) {
    "" -> "无"
    "tr" -> "颤音 tr"
    "mordent" -> "波音"
    "lower_mordent" -> "下波音"
    "turn" -> "回音"
    "staccato" -> "跳音"
    "accent" -> "重音"
    "tenuto" -> "保持音"
    "tremolo" -> "震音"
    else -> code
}

private fun matchHitbox(
    hitboxes: List<NoteHitbox>,
    x: Float,
    y: Float,
): NoteHitbox? {
    // 1. Exact box match first
    hitboxes.firstOrNull { x in it.x0..it.x1 && y in it.y0..it.y1 }?.let { return it }
    // 2. Touch forgiveness radius (12px in PNG space) choosing nearest center
    val margin = 12f
    return hitboxes
        .filter { x in (it.x0 - margin)..(it.x1 + margin) && y in (it.y0 - margin)..(it.y1 + margin) }
        .minByOrNull { box ->
            val cx = (box.x0 + box.x1) * 0.5f
            val cy = (box.y0 + box.y1) * 0.5f
            hypot(x - cx, y - cy)
        }
}

@Composable
fun ScoreEditorScreen(
    state: ScoreEditorState,
    actions: ScoreEditorActions,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val doc = state.document

    var showTitleBpmDialog by remember { mutableStateOf(false) }

    val selectedNoteModel: NoteModel? = remember(doc, state.selectedBar, state.selectedNote) {
        val b = state.selectedBar
        val n = state.selectedNote
        if (b != null && n != null) doc.findNote(b, n) else null
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(palette.window),
    ) {
        val isCompactHeight = maxHeight < 460.dp
        val outerScroll = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isCompactHeight) Modifier.verticalScroll(outerScroll) else Modifier),
        ) {
            // 1. Metadata header strip
            ScoreMetadataHeader(
                doc = doc,
                barsPerRow = state.barsPerRow,
                showSourceEditor = state.showSourceEditor,
                pianoExpanded = state.pianoState.expanded,
                onEditTitleAndBpm = { showTitleBpmDialog = true },
                onUpdateMeta = actions.onUpdateMeta,
                onChangeBarsPerRow = actions.onChangeBarsPerRow,
                onReflowMeasures = actions.onReflowMeasures,
                onToggleSourceEditor = actions.onToggleSourceEditor,
                onTogglePianoPanel = actions.pianoActions.onToggleExpanded,
            )

            // 2. Validation warning banner
            val invalidBars = state.renderResult?.invalidBars?.ifEmpty { doc.invalidBars } ?: doc.invalidBars
            if (invalidBars.isNotEmpty() || doc.issues.isNotEmpty()) {
                ScoreValidationBanner(
                    invalidBars = invalidBars,
                    issues = doc.issues,
                )
            }

            // 3. Interactive PNG score canvas
            ScoreCanvasArea(
                doc = doc,
                renderResult = state.renderResult,
                renderVersion = state.renderVersion,
                isRendering = state.isRendering,
                allowInternalVerticalScroll = !isCompactHeight,
                onSelectNote = actions.onSelectNote,
                onQuickAddNote = {
                    actions.onSmartAddNote(1, 0, 1.0, 0)
                },
                onAddBar = actions.onAddBar,
                modifier = if (isCompactHeight) {
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                },
            )

            // 4. Touch-friendly Note Inspector & Quick Action Bar
            ScoreInspectorSection(
                doc = doc,
                selectedNote = selectedNoteModel,
                slurAnchor = state.slurAnchor,
                ornaments = state.ornaments,
                actions = actions,
            )

            // 5. Collapsible .jianpu plain-text source editor
            AnimatedVisibility(visible = state.showSourceEditor) {
                ScoreSourceEditorPanel(
                    sourceText = doc.sourceText,
                    draftText = state.sourceDraft ?: doc.sourceText,
                    onChange = actions.onSourceDraftChanged,
                    onApply = actions.onApplySourceText,
                )
            }

            // 6. Collapsible PianoKeyboardPanel at bottom (score tab only)
            PianoKeyboardPanel(
                state = state.pianoState,
                actions = actions.pianoActions,
                compactHeight = isCompactHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (showTitleBpmDialog) {
        ScoreTitleBpmDialog(
            initialTitle = doc.title,
            initialBpm = doc.bpm,
            onDismiss = { showTitleBpmDialog = false },
            onConfirm = { newTitle, newBpm ->
                showTitleBpmDialog = false
                actions.onUpdateMeta(
                    newTitle.ifBlank { "未命名" },
                    doc.key,
                    newBpm.coerceIn(20, 400),
                    doc.numerator,
                    doc.denominator,
                )
            },
        )
    }
}

@Composable
private fun ScoreMetadataHeader(
    doc: ScoreDocument,
    barsPerRow: Int,
    showSourceEditor: Boolean,
    pianoExpanded: Boolean,
    onEditTitleAndBpm: () -> Unit,
    onUpdateMeta: (title: String, key: String, bpm: Int, numerator: Int, denominator: Int) -> Unit,
    onChangeBarsPerRow: (Int) -> Unit,
    onReflowMeasures: () -> Unit,
    onToggleSourceEditor: () -> Unit,
    onTogglePianoPanel: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var keyMenuExpanded by remember { mutableStateOf(false) }
    var timeMenuExpanded by remember { mutableStateOf(false) }
    var barsMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = palette.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Title chip (tap to edit title & exact BPM)
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.soft)
                        .border(1.dp, palette.line, RoundedCornerShape(8.dp))
                        .clickable { onEditTitleAndBpm() }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = doc.title.ifBlank { "未命名" },
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "编辑标题与速度",
                        tint = palette.secondary,
                        modifier = Modifier.size(14.dp),
                    )
                }

                // Key selector
                Box {
                    OutlinedButton(
                        onClick = { keyMenuExpanded = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, palette.line),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = "1=${doc.key}",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent,
                        )
                    }
                    DropdownMenu(
                        expanded = keyMenuExpanded,
                        onDismissRequest = { keyMenuExpanded = false },
                    ) {
                        SCORE_KEYS.forEach { k ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "1=$k",
                                        fontWeight = if (k.equals(doc.key, ignoreCase = true)) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    )
                                },
                                onClick = {
                                    keyMenuExpanded = false
                                    onUpdateMeta(doc.title, k, doc.bpm, doc.numerator, doc.denominator)
                                },
                            )
                        }
                    }
                }

                // BPM stepper
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.soft)
                        .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            onUpdateMeta(doc.title, doc.key, (doc.bpm - 5).coerceIn(20, 400), doc.numerator, doc.denominator)
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "减慢 BPM", tint = palette.ink, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = "BPM ${doc.bpm}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.ink,
                        modifier = Modifier
                            .clickable { onEditTitleAndBpm() }
                            .padding(horizontal = 4.dp),
                    )
                    IconButton(
                        onClick = {
                            onUpdateMeta(doc.title, doc.key, (doc.bpm + 5).coerceIn(20, 400), doc.numerator, doc.denominator)
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "加快 BPM", tint = palette.ink, modifier = Modifier.size(16.dp))
                    }
                }

                // Time signature selector
                Box {
                    OutlinedButton(
                        onClick = { timeMenuExpanded = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, palette.line),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = "${doc.numerator}/${doc.denominator}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink,
                        )
                    }
                    DropdownMenu(
                        expanded = timeMenuExpanded,
                        onDismissRequest = { timeMenuExpanded = false },
                    ) {
                        TIME_SIGNATURES.forEach { (num, den) ->
                            DropdownMenuItem(
                                text = { Text("$num/$den 拍") },
                                onClick = {
                                    timeMenuExpanded = false
                                    onUpdateMeta(doc.title, doc.key, doc.bpm, num, den)
                                },
                            )
                        }
                    }
                }

                // Bars-per-row selector (0=Auto, 2..5 fixed)
                Box {
                    OutlinedButton(
                        onClick = { barsMenuExpanded = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, palette.line),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = if (barsPerRow == 0) "自动排布" else "$barsPerRow 小节/行",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink,
                        )
                    }
                    DropdownMenu(
                        expanded = barsMenuExpanded,
                        onDismissRequest = { barsMenuExpanded = false },
                    ) {
                        BARS_PER_ROW_OPTIONS.forEach { count ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (count == 0) "自动排布 (按密度)" else "$count 小节/行",
                                        fontWeight = if (count == barsPerRow) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    barsMenuExpanded = false
                                    onChangeBarsPerRow(count)
                                },
                            )
                        }
                    }
                }

                // Reflow measures action button
                OutlinedButton(
                    onClick = onReflowMeasures,
                    enabled = doc.noteCount > 0 || doc.measures.size > 1,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(
                        1.dp,
                        if (doc.invalidBars.isNotEmpty()) palette.accent else palette.line,
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = if (doc.invalidBars.isNotEmpty()) palette.accent else palette.secondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "整理小节",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (doc.invalidBars.isNotEmpty()) palette.accent else palette.ink,
                    )
                }

                // Toggle Source Editor button
                FilterChip(
                    selected = showSourceEditor,
                    onClick = onToggleSourceEditor,
                    label = { Text("源码", style = MaterialTheme.typography.labelMedium) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Code,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.selected,
                        selectedLabelColor = palette.accent,
                        selectedLeadingIconColor = palette.accent,
                    ),
                    modifier = Modifier.height(34.dp),
                )

                // Toggle Piano Panel button
                FilterChip(
                    selected = pianoExpanded,
                    onClick = onTogglePianoPanel,
                    label = { Text("钢琴", style = MaterialTheme.typography.labelMedium) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Piano,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.selected,
                        selectedLabelColor = palette.accent,
                        selectedLeadingIconColor = palette.accent,
                    ),
                    modifier = Modifier.height(34.dp),
                )
            }
            HorizontalDivider(color = palette.line, thickness = 1.dp)
        }
    }
}

@Composable
private fun ScoreValidationBanner(
    invalidBars: List<Int>,
    issues: List<String>,
) {
    val palette = LocalMelodyPalette.current
    val summary = buildString {
        if (invalidBars.isNotEmpty()) {
            append("拍数异常小节：第 ${invalidBars.joinToString("、")} 小节")
        }
        if (issues.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append(issues.first())
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.scoreInvalidFill)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            tint = palette.scoreInvalidInk,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = palette.scoreInvalidInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ScoreCanvasArea(
    doc: ScoreDocument,
    renderResult: ScoreRenderResult?,
    renderVersion: Long,
    isRendering: Boolean,
    allowInternalVerticalScroll: Boolean = true,
    onSelectNote: (bar: Int?, index: Int?) -> Unit,
    onQuickAddNote: () -> Unit,
    onAddBar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val density = LocalDensity.current

    val imageBitmap = remember(renderResult?.pngPath, renderVersion) {
        val path = renderResult?.pngPath
        if (path.isNullOrBlank()) null
        else runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
    }

    var userZoom by remember { mutableFloatStateOf(1.0f) }
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()

    BoxWithConstraints(
        modifier = modifier
            .background(palette.paper)
            .pointerInput(Unit) {
                // Two-finger pinch zoom only; leaves single-finger scroll & tap untouched
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            if (abs(zoomChange - 1f) > 0.005f) {
                                userZoom = (userZoom * zoomChange).coerceIn(0.5f, 2.5f)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(320f)

        if (imageBitmap != null && renderResult != null && renderResult.width > 0 && renderResult.height > 0) {
            val baseScale = ((viewportWidthPx - 24f) / renderResult.width.toFloat()).coerceIn(0.35f, 1.25f)
            val effectiveScale = baseScale * userZoom
            val displayWidthPx = (renderResult.width * effectiveScale).coerceAtLeast(1f)
            val displayHeightPx = (renderResult.height * effectiveScale).coerceAtLeast(1f)
            val displayWidthDp = with(density) { displayWidthPx.toDp() }
            val displayHeightDp = with(density) { displayHeightPx.toDp() }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll)
                    .then(if (allowInternalVerticalScroll) Modifier.verticalScroll(vScroll) else Modifier)
                    .padding(12.dp),
            ) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "简谱谱面",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .size(displayWidthDp, displayHeightDp)
                        .pointerInput(renderResult, displayWidthPx, displayHeightPx) {
                            detectTapGestures { offset ->
                                val origX = offset.x * (renderResult.width.toFloat() / displayWidthPx)
                                val origY = offset.y * (renderResult.height.toFloat() / displayHeightPx)
                                val hit = matchHitbox(renderResult.hitboxes, origX, origY)
                                if (hit != null) {
                                    onSelectNote(hit.bar, hit.index)
                                } else {
                                    onSelectNote(null, null)
                                }
                            }
                        },
                )
            }
        } else {
            // Empty / first-render placeholder
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (isRendering) "正在渲染简谱谱面…" else "当前谱面暂无音符",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.secondary,
                )
                if (!isRendering && doc.noteCount == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onQuickAddNote,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                            ),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加音符")
                        }
                        OutlinedButton(onClick = onAddBar) {
                            Text("+ 添加小节", color = palette.ink)
                        }
                    }
                }
            }
        }

        if (isRendering) {
            LinearProgressIndicator(
                color = palette.accent,
                trackColor = palette.soft,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            )
        }

        // Floating zoom controls overlay (bottom-end)
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp),
            shape = RoundedCornerShape(10.dp),
            color = palette.surface.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, palette.line),
            shadowElevation = 2.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                IconButton(
                    onClick = { userZoom = (userZoom - 0.2f).coerceIn(0.5f, 2.5f) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.ZoomOut, contentDescription = "缩小", tint = palette.ink, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = "${(userZoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                    modifier = Modifier
                        .clickable { userZoom = 1.0f }
                        .padding(horizontal = 4.dp),
                )
                IconButton(
                    onClick = { userZoom = (userZoom + 0.2f).coerceIn(0.5f, 2.5f) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.ZoomIn, contentDescription = "放大", tint = palette.ink, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = { userZoom = 1.0f },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.FitScreen, contentDescription = "适应宽度", tint = palette.secondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ScoreInspectorSection(
    doc: ScoreDocument,
    selectedNote: NoteModel?,
    slurAnchor: Pair<Int, Int>?,
    ornaments: List<String>,
    actions: ScoreEditorActions,
) {
    val palette = LocalMelodyPalette.current

    Surface(
        color = palette.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = palette.line, thickness = 1.dp)

            if (selectedNote == null) {
                val activeBarNum = doc.measures.size.coerceAtLeast(1)
                val activeBarUsed = doc.barBeats.getOrNull(activeBarNum - 1)
                    ?: doc.measures.getOrNull(activeBarNum - 1)?.sumOf { it.beats }
                    ?: 0.0

                // Quick bar when no note is selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BarBeatProgressPill(
                        barNumber = activeBarNum,
                        usedBeats = activeBarUsed,
                        capacityBeats = doc.beatsPerBar,
                    )
                    Text(
                        text = if (doc.noteCount == 0) {
                            "空简谱 · 可点击添加或钢琴录制"
                        } else {
                            "共 ${doc.barCount} 小节 ${doc.noteCount} 音"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                actions.onSmartAddNote(1, 0, 1.0, 0)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("+ 添加音符", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = actions.onAddBar,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("+ 添加小节", style = MaterialTheme.typography.labelMedium, color = palette.ink)
                        }
                    }
                }
            } else {
                val isRest = selectedNote.degree == 0
                val bar = selectedNote.bar
                val idx = selectedNote.index
                val ornamentList = ornaments.ifEmpty {
                    listOf("", "tr", "mordent", "lower_mordent", "turn", "staccato", "accent", "tenuto", "tremolo")
                }
                var barKeyMenuExpanded by remember(bar) { mutableStateOf(false) }
                val currentBarKeyChange = doc.keyChanges[bar.toString()]

                fun applyNoteEdit(
                    degree: Int = selectedNote.degree,
                    octave: Int = selectedNote.octave,
                    beats: Double = selectedNote.beats,
                    accidental: Int = selectedNote.accidental,
                    ornament: String = selectedNote.ornament,
                ) {
                    val safeOctave = if (degree == 0) 0 else octave.coerceIn(-2, 2)
                    val safeAcc = if (degree == 0) 0 else accidental.coerceIn(-1, 1)
                    val safeOrn = if (degree == 0) "" else ornament
                    actions.onEditNote(bar, idx, degree, safeOctave, beats, safeAcc, safeOrn)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Top inspector header + insert/delete quick actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "第 $bar 小节 · 第 $idx 音",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.ink,
                            )
                            val tokenBadge = selectedNote.token.ifBlank { selectedNote.degree.toString() }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.selected)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = tokenBadge,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.accent,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            val selectedBarUsed = doc.barBeats.getOrNull(bar - 1)
                                ?: doc.measures.getOrNull(bar - 1)?.sumOf { it.beats }
                                ?: 0.0
                            BarBeatProgressPill(
                                barNumber = bar,
                                usedBeats = selectedBarUsed,
                                capacityBeats = doc.beatsPerBar,
                                compact = true,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OutlinedButton(
                                onClick = { actions.onInsertNote(bar, idx, 1, 0, 1.0, 0) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                border = BorderStroke(1.dp, palette.line),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("前插", style = MaterialTheme.typography.labelSmall, color = palette.ink)
                            }
                            OutlinedButton(
                                onClick = { actions.onInsertNote(bar, idx + 1, 1, 0, 1.0, 0) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                border = BorderStroke(1.dp, palette.line),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("后插", style = MaterialTheme.typography.labelSmall, color = palette.ink)
                            }
                            OutlinedButton(
                                onClick = { actions.onDeleteNote(bar, idx) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                border = BorderStroke(1.dp, palette.error.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "删除音符",
                                    tint = palette.error,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            IconButton(
                                onClick = { actions.onSelectNote(null, null) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "取消选中",
                                    tint = palette.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    // Degree chips: 0..7
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("音级", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                        (0..7).forEach { deg ->
                            val selected = selectedNote.degree == deg
                            SelectablePill(
                                label = if (deg == 0) "0 休" else deg.toString(),
                                selected = selected,
                                onClick = { applyNoteEdit(degree = deg) },
                            )
                        }
                    }

                    // Octave stepper (-2..+2) + Accidental chips (b, ♮, #)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text("八度", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                            Row(
                                modifier = Modifier
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.soft)
                                    .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = { applyNoteEdit(octave = (selectedNote.octave - 1).coerceIn(-2, 2)) },
                                    enabled = !isRest && selectedNote.octave > -2,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Text("−", fontWeight = FontWeight.Bold, color = if (!isRest) palette.ink else palette.secondary)
                                }
                                Text(
                                    text = if (selectedNote.octave > 0) "+${selectedNote.octave}" else selectedNote.octave.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (!isRest) palette.ink else palette.secondary,
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                )
                                IconButton(
                                    onClick = { applyNoteEdit(octave = (selectedNote.octave + 1).coerceIn(-2, 2)) },
                                    enabled = !isRest && selectedNote.octave < 2,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Text("+", fontWeight = FontWeight.Bold, color = if (!isRest) palette.ink else palette.secondary)
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text("升降", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                            ACCIDENTAL_OPTIONS.forEach { (label, accValue) ->
                                SelectablePill(
                                    label = label,
                                    selected = !isRest && selectedNote.accidental == accValue,
                                    enabled = !isRest,
                                    onClick = { applyNoteEdit(accidental = accValue) },
                                )
                            }
                        }
                    }

                    // Duration chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text("时值", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                        DURATION_OPTIONS.forEach { (label, beatValue) ->
                            val isSelected = abs(selectedNote.beats - beatValue) < 1e-4
                            SelectablePill(
                                label = label,
                                selected = isSelected,
                                onClick = { applyNoteEdit(beats = beatValue) },
                            )
                        }
                    }

                    // Ornament chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text("记号", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                        ornamentList.forEach { code ->
                            SelectablePill(
                                label = ornamentLabel(code),
                                selected = !isRest && selectedNote.ornament == code,
                                enabled = !isRest,
                                onClick = { applyNoteEdit(ornament = code) },
                            )
                        }
                    }

                    // Slur anchor flow & bar add
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "连音线",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                        OutlinedButton(
                            onClick = { actions.onSetSlurAnchor(bar to idx) },
                            enabled = !isRest,
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("设为起点", style = MaterialTheme.typography.labelSmall, color = if (!isRest) palette.ink else palette.secondary)
                        }
                        if (slurAnchor != null) {
                            val canConnect = !isRest && (slurAnchor.first != bar || slurAnchor.second != idx)
                            Button(
                                onClick = {
                                    actions.onToggleSlur(slurAnchor.first, slurAnchor.second, bar, idx)
                                },
                                enabled = canConnect,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = "连接(${slurAnchor.first}-${slurAnchor.second} → $bar-$idx)",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            TextButton(
                                onClick = { actions.onSetSlurAnchor(null) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("取消起点", style = MaterialTheme.typography.labelSmall, color = palette.secondary)
                            }
                        }
                        OutlinedButton(
                            onClick = { actions.onRemoveSlur(bar, idx) },
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("移除连音", style = MaterialTheme.typography.labelSmall, color = palette.ink)
                        }
                        OutlinedButton(
                            onClick = actions.onAddBar,
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text("+ 小节", style = MaterialTheme.typography.labelSmall, color = palette.ink)
                        }
                        // Mid-piece key change dropdown (bar >= 2) / main key selector (bar == 1)
                        Box {
                            val hasBarKeyChange = bar >= 2 && !currentBarKeyChange.isNullOrBlank()
                            OutlinedButton(
                                onClick = { barKeyMenuExpanded = true },
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (hasBarKeyChange) palette.accent else palette.line,
                                ),
                                shape = RoundedCornerShape(7.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = when {
                                        bar == 1 -> "本小节主调: 1=${doc.key}"
                                        hasBarKeyChange -> "本小节转调: 1=$currentBarKeyChange"
                                        else -> "本小节转调: 默认"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hasBarKeyChange) palette.accent else palette.ink,
                                )
                            }
                            DropdownMenu(
                                expanded = barKeyMenuExpanded,
                                onDismissRequest = { barKeyMenuExpanded = false },
                            ) {
                                if (bar >= 2) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "不转调 (默认)",
                                                fontWeight = if (currentBarKeyChange.isNullOrBlank()) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            )
                                        },
                                        onClick = {
                                            barKeyMenuExpanded = false
                                            actions.onSetKeyChange(bar, "")
                                        },
                                    )
                                }
                                SCORE_KEYS.forEach { k ->
                                    val isSelectedKey = if (bar == 1) {
                                        k.equals(doc.key, ignoreCase = true)
                                    } else {
                                        k.equals(currentBarKeyChange, ignoreCase = true)
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "1=$k",
                                                fontWeight = if (isSelectedKey) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            )
                                        },
                                        onClick = {
                                            barKeyMenuExpanded = false
                                            if (bar == 1) {
                                                actions.onUpdateMeta(doc.title, k, doc.bpm, doc.numerator, doc.denominator)
                                            } else {
                                                actions.onSetKeyChange(bar, k)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarBeatProgressPill(
    barNumber: Int,
    usedBeats: Double,
    capacityBeats: Double,
    compact: Boolean = false,
) {
    val palette = LocalMelodyPalette.current
    val isOverfull = usedBeats > capacityBeats + 1e-4
    val isIncomplete = usedBeats > 1e-4 && usedBeats < capacityBeats - 1e-4

    val bg = when {
        isOverfull -> palette.scoreInvalidFill
        isIncomplete -> palette.selected
        else -> palette.soft
    }
    val fg = when {
        isOverfull -> palette.scoreInvalidInk
        isIncomplete -> palette.accent
        else -> palette.secondary
    }
    val borderColor = when {
        isOverfull -> palette.scoreInvalidInk.copy(alpha = 0.45f)
        isIncomplete -> palette.accent.copy(alpha = 0.45f)
        else -> palette.line
    }

    val label = if (compact) {
        "${formatScoreBeat(usedBeats)}/${formatScoreBeat(capacityBeats)}拍"
    } else {
        "第 $barNumber 小节 · ${formatScoreBeat(usedBeats)} / ${formatScoreBeat(capacityBeats)} 拍"
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = if (isOverfull || isIncomplete) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun SelectablePill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val bg = when {
        !enabled -> palette.soft.copy(alpha = 0.5f)
        selected -> palette.accent
        else -> palette.soft
    }
    val fg = when {
        !enabled -> palette.secondary.copy(alpha = 0.5f)
        selected -> palette.onAccent
        else -> palette.ink
    }
    val borderColor = if (selected && enabled) palette.accent else palette.line

    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ScoreSourceEditorPanel(
    sourceText: String,
    draftText: String,
    onChange: (String) -> Unit,
    onApply: (String) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val isDirty = draftText != sourceText

    Surface(
        color = palette.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HorizontalDivider(color = palette.line, thickness = 1.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isDirty) "简谱源码 (.jianpu · 未应用)" else "简谱源码 (.jianpu)",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isDirty) palette.accent else palette.secondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isDirty) {
                        TextButton(
                            onClick = { onChange(sourceText) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("还原", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                        }
                    }
                    Button(
                        onClick = { onApply(draftText) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("从源码更新谱面", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            OutlinedTextField(
                value = draftText,
                onValueChange = onChange,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = palette.ink,
                    lineHeight = 18.sp,
                ),
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ScoreTitleBpmDialog(
    initialTitle: String,
    initialBpm: Int,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    var titleText by remember(initialTitle) { mutableStateOf(initialTitle) }
    var bpmText by remember(initialBpm) { mutableStateOf(initialBpm.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑乐谱信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { titleText = it },
                    label = { Text("曲目名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bpmText,
                    onValueChange = { bpmText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("速度 BPM (20–400)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val bpmVal = bpmText.toIntOrNull()?.coerceIn(20, 400) ?: initialBpm
                    onConfirm(titleText.trim(), bpmVal)
                },
            ) {
                Text("应用")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
