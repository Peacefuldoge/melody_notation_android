@file:OptIn(ExperimentalMaterial3Api::class)

package com.melodynotation.android.ui.editors

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodynotation.android.bridge.ArrangementClipModel
import com.melodynotation.android.bridge.ArrangementDocument
import com.melodynotation.android.bridge.ArrangementTrackModel
import com.melodynotation.android.bridge.InstrumentInfo
import com.melodynotation.android.bridge.TreeNode
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.viewmodel.ArrangementEditorActions
import com.melodynotation.android.viewmodel.ArrangementEditorState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val FALLBACK_TRACK_INSTRUMENTS = listOf(
    InstrumentInfo("piano", "钢琴 Piano", 0),
    InstrumentInfo("music_box", "八音盒 Music Box", 10),
    InstrumentInfo("guitar", "吉他 Guitar", 24),
    InstrumentInfo("violin", "小提琴 Violin", 40),
    InstrumentInfo("strings", "弦乐 Strings", 48),
    InstrumentInfo("flute", "长笛 Flute", 73),
    InstrumentInfo("clarinet", "单簧管 Clarinet", 71),
    InstrumentInfo("gameboy", "8-bit Game Boy", 80),
)

private fun formatBeat(value: Double): String {
    val rounded = (value * 100.0).roundToInt() / 100.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
    }
}

private fun clipBaseName(sourcePath: String): String {
    val normalized = sourcePath.replace('\\', '/')
    return normalized.substringAfterLast('/').ifBlank { sourcePath }
}

private fun roundQuarterBeat(value: Double): Double =
    (value * 4.0).roundToInt() / 4.0

@Composable
fun ArrangementEditorScreen(
    state: ArrangementEditorState,
    actions: ArrangementEditorActions,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val doc = state.document
    val instruments = state.instruments.ifEmpty { FALLBACK_TRACK_INSTRUMENTS }

    var showMetaDialog by remember { mutableStateOf(false) }
    var addClipPresetTrackIndex by remember { mutableStateOf<Int?>(null) }
    var showAddClipDialog by remember { mutableStateOf(false) }
    var renamingTrackIndex by remember { mutableStateOf<Int?>(null) }
    var deletingTrackIndex by remember { mutableStateOf<Int?>(null) }
    var deletingClipTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val selectedTrackIdx = state.selectedTrackIndex?.takeIf { it in doc.tracks.indices }
    val selectedClipIdx = state.selectedClipIndex?.takeIf { ci ->
        selectedTrackIdx != null && ci in doc.tracks[selectedTrackIdx].clips.indices
    }
    val selectedClip: ArrangementClipModel? =
        if (selectedTrackIdx != null && selectedClipIdx != null) {
            doc.tracks[selectedTrackIdx].clips[selectedClipIdx]
        } else {
            null
        }

    // Scrollable workspace: Metadata Bar + Visual DAW Timeline Overview + Selected Clip Inspector + Track Cards
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.window),
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Metadata bar (Title, BPM stepper, + 添加素材片段)
        item(key = "arr_meta_header") {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(12.dp),
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, palette.line, RoundedCornerShape(12.dp)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Title chip
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.soft)
                            .border(1.dp, palette.line, RoundedCornerShape(8.dp))
                            .clickable { showMetaDialog = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = doc.title.ifBlank { "新音轨工程" },
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "编辑名称和速度",
                            tint = palette.secondary,
                            modifier = Modifier.size(14.dp),
                        )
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
                            onClick = { actions.onUpdateMeta(doc.title, (doc.bpm - 5).coerceIn(20, 400)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减慢 BPM", tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "BPM ${doc.bpm}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink,
                            modifier = Modifier
                                .clickable { showMetaDialog = true }
                                .padding(horizontal = 4.dp),
                        )
                        IconButton(
                            onClick = { actions.onUpdateMeta(doc.title, (doc.bpm + 5).coerceIn(20, 400)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "加快 BPM", tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                    }

                    // Summary badge
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.soft)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${doc.tracks.size} 轨 · 共 ${formatBeat(doc.totalBeats)} 拍",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary,
                        )
                    }

                    // + 添加素材片段 button
                    Button(
                        onClick = {
                            addClipPresetTrackIndex = null
                            showAddClipDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加素材片段", style = MaterialTheme.typography.labelMedium)
                    }
                }
                }
            }
        }

            // 2. Visual DAW Timeline Overview
            item(key = "daw_timeline") {
                DawTimelineOverviewCard(
                    doc = doc,
                    selectedTrackIndex = selectedTrackIdx,
                    selectedClipIndex = selectedClipIdx,
                    onSelectTrack = actions.onSelectTrack,
                    onSelectClip = actions.onSelectClip,
                    onMoveClip = { trackIdx, clipIdx, clip, newStartBeat ->
                        actions.onEditClip(
                            trackIdx,
                            clipIdx,
                            newStartBeat,
                            clip.trimStart,
                            clip.trimEnd,
                            clip.reversed,
                            clip.gain,
                        )
                    },
                )
            }

            // 3. Selected Clip Non-Destructive Inspector
            if (selectedTrackIdx != null && selectedClipIdx != null && selectedClip != null) {
                item(key = "clip_inspector_${selectedTrackIdx}_${selectedClipIdx}") {
                    ClipInspectorCard(
                        trackName = doc.tracks[selectedTrackIdx].name,
                        trackIndex = selectedTrackIdx,
                        clipIndex = selectedClipIdx,
                        clip = selectedClip,
                        onClose = actions.onClearClipSelection,
                        onEditClip = { startBeat, trimStart, trimEnd, reversed, gain ->
                            actions.onEditClip(
                                selectedTrackIdx,
                                selectedClipIdx,
                                startBeat,
                                trimStart,
                                trimEnd,
                                reversed,
                                gain,
                            )
                        },
                        onSplitClip = { posBeat ->
                            actions.onSplitClip(selectedTrackIdx, selectedClipIdx, posBeat)
                        },
                        onRequestDelete = {
                            deletingClipTarget = selectedTrackIdx to selectedClipIdx
                        },
                    )
                }
            }

            // 4. Track cards header
            item(key = "tracks_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "音轨与片段 (${doc.tracks.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Text(
                        text = "非破坏性编排 · 原始 .jianpu / .staff / .drum 保持不变",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary,
                    )
                }
            }

            if (doc.tracks.isEmpty()) {
                item(key = "empty_tracks") {
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.line),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.LibraryMusic,
                                contentDescription = null,
                                tint = palette.secondary,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "当前多轨工程暂无音轨",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.secondary,
                            )
                            Text(
                                text = "点击“添加素材片段”引入项目中的 .jianpu、.staff 或 .drum 文件。",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                            Button(
                                onClick = {
                                    addClipPresetTrackIndex = null
                                    showAddClipDialog = true
                                },
                            ) {
                                Text("+ 添加素材片段")
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = doc.tracks,
                    key = { idx, track -> "track_${idx}_${track.name}_${track.kind}" },
                ) { trackIndex, track ->
                    ArrangementTrackCard(
                        trackIndex = trackIndex,
                        trackCount = doc.tracks.size,
                        track = track,
                        instruments = instruments,
                        isTrackSelected = selectedTrackIdx == trackIndex,
                        selectedClipIndex = if (selectedTrackIdx == trackIndex) selectedClipIdx else null,
                        onSelectTrack = { actions.onSelectTrack(trackIndex) },
                        onSelectClip = { ci -> actions.onSelectClip(trackIndex, ci) },
                        onToggleMute = {
                            actions.onUpdateTrack(trackIndex, track.name, track.instrument, !track.muted, track.solo)
                        },
                        onToggleSolo = {
                            actions.onUpdateTrack(trackIndex, track.name, track.instrument, track.muted, !track.solo)
                        },
                        onChangeInstrument = { newInst ->
                            actions.onUpdateTrack(trackIndex, track.name, newInst, track.muted, track.solo)
                        },
                        onRenameClick = { renamingTrackIndex = trackIndex },
                        onMoveUp = { actions.onMoveTrack(trackIndex, -1) },
                        onMoveDown = { actions.onMoveTrack(trackIndex, 1) },
                        onDeleteTrack = { deletingTrackIndex = trackIndex },
                        onAddClipToTrack = {
                            addClipPresetTrackIndex = trackIndex
                            showAddClipDialog = true
                        },
                    )
                }
            }
        }

    // Dialogs
    if (showMetaDialog) {
        ArrangementMetaDialog(
            initialTitle = doc.title,
            initialBpm = doc.bpm,
            onDismiss = { showMetaDialog = false },
            onConfirm = { newTitle, newBpm ->
                showMetaDialog = false
                actions.onUpdateMeta(newTitle.ifBlank { "新音轨工程" }, newBpm.coerceIn(20, 400))
            },
        )
    }

    if (showAddClipDialog) {
        AddArrangementClipDialog(
            assets = state.availableAssets,
            tracks = doc.tracks,
            presetTrackIndex = addClipPresetTrackIndex,
            onDismiss = { showAddClipDialog = false },
            onConfirm = { sourceRelPath, targetTrackIndex, startBeat ->
                showAddClipDialog = false
                actions.onAddClip(sourceRelPath, targetTrackIndex, startBeat)
            },
        )
    }

    renamingTrackIndex?.let { ti ->
        val track = doc.tracks.getOrNull(ti)
        if (track != null) {
            RenameArrangementTrackDialog(
                initialName = track.name,
                onDismiss = { renamingTrackIndex = null },
                onConfirm = { newName ->
                    renamingTrackIndex = null
                    if (newName.isNotBlank() && newName != track.name) {
                        actions.onUpdateTrack(ti, newName, track.instrument, track.muted, track.solo)
                    }
                },
            )
        } else {
            renamingTrackIndex = null
        }
    }

    deletingTrackIndex?.let { ti ->
        val track = doc.tracks.getOrNull(ti)
        if (track != null) {
            AlertDialog(
                onDismissRequest = { deletingTrackIndex = null },
                title = { Text("删除音轨") },
                text = { Text("确定删除音轨“${track.name}”及其中的 ${track.clips.size} 个片段引用吗？不会删除原始素材文件。") },
                confirmButton = {
                    Button(
                        onClick = {
                            deletingTrackIndex = null
                            actions.onDeleteTrack(ti)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.error),
                    ) {
                        Text("确定删除", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingTrackIndex = null }) {
                        Text("取消")
                    }
                },
            )
        } else {
            deletingTrackIndex = null
        }
    }

    deletingClipTarget?.let { (ti, ci) ->
        val clip = doc.tracks.getOrNull(ti)?.clips?.getOrNull(ci)
        if (clip != null) {
            AlertDialog(
                onDismissRequest = { deletingClipTarget = null },
                title = { Text("移除片段") },
                text = { Text("从轨道移除“${clipBaseName(clip.source)}”片段引用吗？原始文件不会被修改或删除。") },
                confirmButton = {
                    Button(
                        onClick = {
                            deletingClipTarget = null
                            actions.onDeleteClip(ti, ci)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.error),
                    ) {
                        Text("移除片段", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingClipTarget = null }) {
                        Text("取消")
                    }
                },
            )
        } else {
            deletingClipTarget = null
        }
    }
}

private data class TimelineClipDragState(
    val trackIndex: Int,
    val clipIndex: Int,
    val originalStartBeat: Double,
    val targetStartBeat: Double,
    val effectiveBeats: Double,
    val label: String,
)

@Composable
private fun DawTimelineOverviewCard(
    doc: ArrangementDocument,
    selectedTrackIndex: Int?,
    selectedClipIndex: Int?,
    onSelectTrack: (Int?) -> Unit,
    onSelectClip: (Int, Int) -> Unit,
    onMoveClip: (trackIndex: Int, clipIndex: Int, clip: ArrangementClipModel, newStartBeat: Double) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val currentDoc by rememberUpdatedState(doc)
    val currentOnSelectClip by rememberUpdatedState(onSelectClip)
    val currentOnMoveClip by rememberUpdatedState(onMoveClip)

    var dragState by remember(doc) { mutableStateOf<TimelineClipDragState?>(null) }

    val rulerHeightDp = 28.dp
    val laneHeightDp = 50.dp
    val beatWidthDp = 28.dp
    val dragEndBeat = dragState?.let { it.targetStartBeat + it.effectiveBeats } ?: 0.0
    val totalBeatsToShow = max(16.0, ((max(doc.totalBeats, dragEndBeat) / 4.0).toInt() + 2) * 4.0)
    val canvasWidthDp = (totalBeatsToShow * beatWidthDp.value).dp
    val laneCount = doc.tracks.size.coerceAtLeast(1)
    val canvasHeightDp = rulerHeightDp + laneHeightDp * laneCount

    val rulerHeightPx = with(density) { rulerHeightDp.toPx() }
    val laneHeightPx = with(density) { laneHeightDp.toPx() }
    val beatWidthPx = with(density) { beatWidthDp.toPx() }
    val minClipWidthPx = with(density) { 24.dp.toPx() }

    val rulerTextPaint = remember(palette.secondary, density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.secondary.toArgb()
            textSize = with(density) { 10.sp.toPx() }
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val clipTitlePaint = remember(palette.onAccent, density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.onAccent.toArgb()
            textSize = with(density) { 11.sp.toPx() }
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val clipSubPaint = remember(palette.onAccent, density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.onAccent.copy(alpha = 0.85f).toArgb()
            textSize = with(density) { 9.5.sp.toPx() }
        }
    }
    val dragBadgePaint = remember(palette.onAccent, density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.onAccent.toArgb()
            textSize = with(density) { 10.sp.toPx() }
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, palette.line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "DAW 时间线总览",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.ink,
                )
                val activeDrag = dragState
                if (activeDrag != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accent)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "移动中 → ${formatBeat(activeDrag.targetStartBeat)} 拍",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onAccent,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Text(
                        text = "点按选片段 · 长按拖动移位",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary,
                    )
                }
            }
            HorizontalDivider(color = palette.line, thickness = 1.dp)

            Row(modifier = Modifier.fillMaxWidth()) {
                // Left pinned track labels column
                Column(
                    modifier = Modifier
                        .width(96.dp)
                        .background(palette.soft),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rulerHeightDp)
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text("拍数", style = MaterialTheme.typography.labelSmall, color = palette.secondary)
                    }
                    if (doc.tracks.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(laneHeightDp)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text("空轨道", style = MaterialTheme.typography.labelSmall, color = palette.secondary)
                        }
                    } else {
                        doc.tracks.forEachIndexed { ti, track ->
                            val isSelected = selectedTrackIndex == ti
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(laneHeightDp)
                                    .background(if (isSelected) palette.selected else Color.Transparent)
                                    .clickable { onSelectTrack(ti) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Column {
                                    Text(
                                        text = track.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (track.muted) palette.secondary else palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val statusSuffix = buildString {
                                        append(when (track.kind) { "drum" -> "鼓点"; "staff" -> "五线谱"; else -> "旋律" })
                                        if (track.muted) append(" · M")
                                        if (track.solo) append(" · S")
                                    }
                                    Text(
                                        text = statusSuffix,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (track.solo) palette.accent else palette.secondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Right horizontally scrollable DAW timeline Canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .height(canvasHeightDp)
                            .pointerInput(doc, beatWidthPx, rulerHeightPx, laneHeightPx, minClipWidthPx) {
                                detectTapGestures { offset ->
                                    if (offset.y < rulerHeightPx || doc.tracks.isEmpty()) return@detectTapGestures
                                    val trackIdx = ((offset.y - rulerHeightPx) / laneHeightPx).toInt()
                                    if (trackIdx !in doc.tracks.indices) return@detectTapGestures
                                    val track = doc.tracks[trackIdx]
                                    val hitClipIndex = track.clips.indexOfFirst { clip ->
                                        val left = (clip.startBeat * beatWidthPx).toFloat()
                                        val width = max(minClipWidthPx, (clip.effectiveBeats * beatWidthPx).toFloat())
                                        offset.x in left..(left + width)
                                    }
                                    if (hitClipIndex >= 0) {
                                        onSelectClip(trackIdx, hitClipIndex)
                                    } else {
                                        onSelectTrack(trackIdx)
                                    }
                                }
                            }
                            .pointerInput(beatWidthPx, rulerHeightPx, laneHeightPx, minClipWidthPx) {
                                var accumulatedDx = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { startOffset ->
                                        val latestDoc = currentDoc
                                        if (startOffset.y < rulerHeightPx || latestDoc.tracks.isEmpty()) return@detectDragGesturesAfterLongPress
                                        val trackIdx = ((startOffset.y - rulerHeightPx) / laneHeightPx).toInt()
                                        if (trackIdx !in latestDoc.tracks.indices) return@detectDragGesturesAfterLongPress
                                        val track = latestDoc.tracks[trackIdx]
                                        val hitClipIndex = track.clips.indexOfFirst { clip ->
                                            val left = (clip.startBeat * beatWidthPx).toFloat()
                                            val width = max(minClipWidthPx, (clip.effectiveBeats * beatWidthPx).toFloat())
                                            startOffset.x in left..(left + width)
                                        }
                                        if (hitClipIndex >= 0) {
                                            val clip = track.clips[hitClipIndex]
                                            accumulatedDx = 0f
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            currentOnSelectClip(trackIdx, hitClipIndex)
                                            dragState = TimelineClipDragState(
                                                trackIndex = trackIdx,
                                                clipIndex = hitClipIndex,
                                                originalStartBeat = clip.startBeat,
                                                targetStartBeat = clip.startBeat,
                                                effectiveBeats = clip.effectiveBeats,
                                                label = clipBaseName(clip.source),
                                            )
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        val active = dragState ?: return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        accumulatedDx += dragAmount.x
                                        val rawBeat = (active.originalStartBeat + accumulatedDx / beatWidthPx).coerceAtLeast(0.0)
                                        val snappedBeat = roundQuarterBeat(rawBeat).coerceAtLeast(0.0)
                                        if (snappedBeat != active.targetStartBeat) {
                                            dragState = active.copy(targetStartBeat = snappedBeat)
                                        }
                                    },
                                    onDragEnd = {
                                        val active = dragState
                                        dragState = null
                                        if (active != null && abs(active.targetStartBeat - active.originalStartBeat) > 1e-4) {
                                            val clip = currentDoc.tracks
                                                .getOrNull(active.trackIndex)
                                                ?.clips
                                                ?.getOrNull(active.clipIndex)
                                            if (clip != null) {
                                                currentOnMoveClip(
                                                    active.trackIndex,
                                                    active.clipIndex,
                                                    clip,
                                                    active.targetStartBeat,
                                                )
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        dragState = null
                                    },
                                )
                            },
                    ) {
                        // Ruler background
                        drawRect(
                            color = palette.soft,
                            topLeft = Offset.Zero,
                            size = Size(size.width, rulerHeightPx),
                        )

                        // Lane backgrounds
                        for (ti in 0 until laneCount) {
                            val top = rulerHeightPx + ti * laneHeightPx
                            val laneColor = when {
                                selectedTrackIndex == ti -> palette.selected.copy(alpha = 0.45f)
                                ti % 2 == 0 -> palette.surface
                                else -> palette.window
                            }
                            drawRect(
                                color = laneColor,
                                topLeft = Offset(0f, top),
                                size = Size(size.width, laneHeightPx),
                            )
                            drawLine(
                                color = palette.line,
                                start = Offset(0f, top + laneHeightPx),
                                end = Offset(size.width, top + laneHeightPx),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }

                        // Vertical beat & bar grid lines + ruler beat labels
                        val maxBeatInt = totalBeatsToShow.toInt()
                        for (b in 0..maxBeatInt) {
                            val x = b * beatWidthPx
                            val isBarLine = b % 4 == 0
                            drawLine(
                                color = if (isBarLine) palette.secondary.copy(alpha = 0.35f) else palette.line.copy(alpha = 0.55f),
                                start = Offset(x, if (isBarLine) 0f else rulerHeightPx * 0.55f),
                                end = Offset(x, size.height),
                                strokeWidth = if (isBarLine) 1.2.dp.toPx() else 0.7.dp.toPx(),
                            )
                            if (isBarLine) {
                                drawContext.canvas.nativeCanvas.drawText(
                                    "${b}拍",
                                    x + 4.dp.toPx(),
                                    rulerHeightPx - 8.dp.toPx(),
                                    rulerTextPaint,
                                )
                            }
                        }

                        // Ruler bottom divider
                        drawLine(
                            color = palette.line,
                            start = Offset(0f, rulerHeightPx),
                            end = Offset(size.width, rulerHeightPx),
                            strokeWidth = 1.dp.toPx(),
                        )

                        // Draw clip blocks per track
                        val clipPadV = 5.dp.toPx()
                        val cornerPx = 7.dp.toPx()
                        doc.tracks.forEachIndexed { ti, track ->
                            val laneTop = rulerHeightPx + ti * laneHeightPx
                            val baseColor = if (track.kind == "drum") palette.drumSnareColor else palette.accent

                            track.clips.forEachIndexed { ci, clip ->
                                val left = (clip.startBeat * beatWidthPx).toFloat()
                                val width = max(minClipWidthPx, (clip.effectiveBeats * beatWidthPx).toFloat())
                                val height = laneHeightPx - clipPadV * 2
                                val top = laneTop + clipPadV
                                val isClipSelected = selectedTrackIndex == ti && selectedClipIndex == ci

                                val isBeingDragged = dragState?.let {
                                    it.trackIndex == ti && it.clipIndex == ci
                                } == true
                                val rawColor = if (clip.missing) palette.error else baseColor
                                val baseAlpha = if (track.muted) 0.38f else 0.88f
                                val fillColor = rawColor.copy(alpha = if (isBeingDragged) baseAlpha * 0.40f else baseAlpha)

                                drawRoundRect(
                                    color = fillColor,
                                    topLeft = Offset(left, top),
                                    size = Size(width, height),
                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                )
                                drawRoundRect(
                                    color = if (isClipSelected) palette.scoreSelectedLine else palette.ink.copy(alpha = 0.25f),
                                    topLeft = Offset(left, top),
                                    size = Size(width, height),
                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                    style = Stroke(width = if (isClipSelected) 2.5.dp.toPx() else 1.dp.toPx()),
                                )

                                // Clip text inside block (clipped to block width via truncation)
                                val namePrefix = if (clip.reversed) "⇄ " else ""
                                val title = "$namePrefix${clipBaseName(clip.source)}"
                                val sub = "${formatBeat(clip.startBeat)}~${formatBeat(clip.startBeat + clip.effectiveBeats)}拍"

                                val maxChars = ((width - 10.dp.toPx()) / 7.dp.toPx()).toInt().coerceAtLeast(3)
                                val trimmedTitle = if (title.length > maxChars) title.take(maxChars - 1) + "…" else title
                                drawContext.canvas.nativeCanvas.drawText(
                                    trimmedTitle,
                                    left + 6.dp.toPx(),
                                    top + height * 0.44f,
                                    clipTitlePaint,
                                )
                                if (width >= 48.dp.toPx()) {
                                    val trimmedSub = if (sub.length > maxChars + 2) sub.take(maxChars + 1) + "…" else sub
                                    drawContext.canvas.nativeCanvas.drawText(
                                        trimmedSub,
                                        left + 6.dp.toPx(),
                                        top + height * 0.82f,
                                        clipSubPaint,
                                    )
                                }
                            }
                        }

                        // Live ghost preview outline + target beat badge while dragging a clip
                        dragState?.let { ds ->
                            val ghostLeft = (ds.targetStartBeat * beatWidthPx).toFloat()
                            val ghostWidth = max(minClipWidthPx, (ds.effectiveBeats * beatWidthPx).toFloat())
                            val ghostTop = rulerHeightPx + ds.trackIndex * laneHeightPx + clipPadV
                            val ghostHeight = laneHeightPx - clipPadV * 2

                            // Vertical snap guide from ruler to bottom of timeline
                            drawLine(
                                color = palette.scoreSelectedLine,
                                start = Offset(ghostLeft, rulerHeightPx),
                                end = Offset(ghostLeft, size.height),
                                strokeWidth = 1.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                            )

                            // Translucent ghost clip block with dashed highlight border
                            drawRoundRect(
                                color = palette.selected.copy(alpha = 0.65f),
                                topLeft = Offset(ghostLeft, ghostTop),
                                size = Size(ghostWidth, ghostHeight),
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                            )
                            drawRoundRect(
                                color = palette.scoreSelectedLine,
                                topLeft = Offset(ghostLeft, ghostTop),
                                size = Size(ghostWidth, ghostHeight),
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f),
                                ),
                            )

                            // Target beat badge pill on ruler
                            val badgeText = "${formatBeat(ds.targetStartBeat)}拍"
                            val badgeWidth = max(44.dp.toPx(), dragBadgePaint.measureText(badgeText) + 12.dp.toPx())
                            val badgeHeight = 18.dp.toPx()
                            val badgeLeft = (ghostLeft - badgeWidth * 0.5f)
                                .coerceIn(2.dp.toPx(), (size.width - badgeWidth - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                            val badgeTop = (rulerHeightPx - badgeHeight) * 0.5f
                            drawRoundRect(
                                color = palette.accent,
                                topLeft = Offset(badgeLeft, badgeTop),
                                size = Size(badgeWidth, badgeHeight),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                badgeText,
                                badgeLeft + badgeWidth * 0.5f,
                                badgeTop + badgeHeight * 0.72f,
                                dragBadgePaint,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipInspectorCard(
    trackName: String,
    trackIndex: Int,
    clipIndex: Int,
    clip: ArrangementClipModel,
    onClose: () -> Unit,
    onEditClip: (startBeat: Double, trimStart: Double, trimEnd: Double?, reversed: Boolean, gain: Double) -> Unit,
    onSplitClip: (positionBeat: Double) -> Unit,
    onRequestDelete: () -> Unit,
) {
    val palette = LocalMelodyPalette.current

    var startBeat by remember(trackIndex, clipIndex, clip) { mutableDoubleStateOf(clip.startBeat) }
    var trimStart by remember(trackIndex, clipIndex, clip) { mutableDoubleStateOf(clip.trimStart) }
    var useFullEnd by remember(trackIndex, clipIndex, clip) { mutableStateOf(clip.trimEnd == null) }
    var customTrimEnd by remember(trackIndex, clipIndex, clip) {
        mutableDoubleStateOf(clip.trimEnd ?: clip.sourceBeats.coerceAtLeast(clip.trimStart + 0.5))
    }
    var reversed by remember(trackIndex, clipIndex, clip) { mutableStateOf(clip.reversed) }
    var gain by remember(trackIndex, clipIndex, clip) { mutableFloatStateOf(clip.gain.toFloat().coerceIn(0f, 2f)) }

    val effectiveEnd = if (useFullEnd) clip.sourceBeats else customTrimEnd.coerceAtLeast(trimStart + 0.25)
    val previewEffectiveBeats = max(0.0, effectiveEnd - trimStart)
    val defaultSplitPos = roundQuarterBeat(clip.startBeat + clip.effectiveBeats / 2.0)
    var splitBeat by remember(trackIndex, clipIndex, clip) { mutableDoubleStateOf(defaultSplitPos) }

    val minSplit = clip.startBeat + 0.25
    val maxSplit = clip.startBeat + clip.effectiveBeats - 0.25
    val canSplit = maxSplit >= minSplit

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, palette.accent.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "片段属性 · $trackName #${clipIndex + 1}",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    Text(
                        text = "${clip.source}（原长 ${formatBeat(clip.sourceBeats)} 拍 · 有效 ${formatBeat(previewEffectiveBeats)} 拍）",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭片段属性", tint = palette.secondary, modifier = Modifier.size(18.dp))
                }
            }

            if (clip.missing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.scoreInvalidFill)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = palette.scoreInvalidInk, modifier = Modifier.size(16.dp))
                    Text(
                        text = "未找到素材文件：${clip.source}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.scoreInvalidInk,
                    )
                }
            }

            // start_beat stepper
            BeatStepperRow(
                label = "起始拍 (start_beat)",
                value = startBeat,
                step = 0.5,
                bigStep = 1.0,
                onChange = { startBeat = roundQuarterBeat(it.coerceAtLeast(0.0)) },
            )

            // trim_start stepper
            val maxTrimStart = (effectiveEnd - 0.25).coerceAtLeast(0.0)
            BeatStepperRow(
                label = "前裁剪 (trim_start)",
                value = trimStart,
                step = 0.5,
                bigStep = 1.0,
                onChange = { trimStart = roundQuarterBeat(it.coerceIn(0.0, maxTrimStart)) },
            )

            // trim_end toggle + stepper
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "后裁剪至素材末尾 (trim_end = null)",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink,
                )
                Switch(
                    checked = useFullEnd,
                    onCheckedChange = { checked ->
                        useFullEnd = checked
                        if (!checked && customTrimEnd <= trimStart) {
                            customTrimEnd = max(trimStart + 0.5, clip.sourceBeats)
                        }
                    },
                )
            }
            if (!useFullEnd) {
                BeatStepperRow(
                    label = "裁剪终点 (trim_end)",
                    value = customTrimEnd,
                    step = 0.5,
                    bigStep = 1.0,
                    onChange = {
                        val upper = max(clip.sourceBeats, trimStart + 0.5)
                        customTrimEnd = roundQuarterBeat(it.coerceIn(trimStart + 0.25, upper))
                    },
                )
            }

            // reversed toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                    Text("反转片段 (reversed)", style = MaterialTheme.typography.bodySmall, color = palette.ink)
                }
                Switch(
                    checked = reversed,
                    onCheckedChange = { reversed = it },
                )
            }

            // gain slider (0.0 .. 2.0)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("音量增益 (gain)", style = MaterialTheme.typography.bodySmall, color = palette.ink)
                    Text(
                        text = "${(gain * 100).roundToInt()}% (${String.format(Locale.US, "%.2f", gain)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                    )
                }
                Slider(
                    value = gain,
                    onValueChange = { gain = (it * 20f).roundToInt() / 20f },
                    valueRange = 0f..2f,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = palette.line,
                    ),
                )
            }

            // Apply & Delete row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        val finalTrimEnd = if (useFullEnd) null else customTrimEnd
                        onEditClip(startBeat, trimStart, finalTrimEnd, reversed, gain.toDouble())
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("应用片段修改")
                }
                OutlinedButton(
                    onClick = onRequestDelete,
                    border = BorderStroke(1.dp, palette.error),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = palette.error, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除片段", color = palette.error)
                }
            }

            HorizontalDivider(color = palette.line, thickness = 1.dp)

            // Split clip at beat
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("拆分位置", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                    IconButton(
                        onClick = {
                            if (canSplit) splitBeat = roundQuarterBeat((splitBeat - 0.5).coerceIn(minSplit, maxSplit))
                        },
                        enabled = canSplit,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "前移拆分点", tint = palette.ink, modifier = Modifier.size(15.dp))
                    }
                    Text(
                        text = "${formatBeat(splitBeat)} 拍",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.ink,
                    )
                    IconButton(
                        onClick = {
                            if (canSplit) splitBeat = roundQuarterBeat((splitBeat + 0.5).coerceIn(minSplit, maxSplit))
                        },
                        enabled = canSplit,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "后移拆分点", tint = palette.ink, modifier = Modifier.size(15.dp))
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (canSplit) {
                            onSplitClip(splitBeat.coerceIn(minSplit, maxSplit))
                        }
                    },
                    enabled = canSplit,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, if (canSplit) palette.accent else palette.line),
                    modifier = Modifier.height(34.dp),
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, tint = if (canSplit) palette.accent else palette.secondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("在此拆分", style = MaterialTheme.typography.labelMedium, color = if (canSplit) palette.accent else palette.secondary)
                }
            }
        }
    }
}

@Composable
private fun BeatStepperRow(
    label: String,
    value: Double,
    step: Double,
    bigStep: Double,
    onChange: (Double) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = palette.ink)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SmallStepChip("-${formatBeat(bigStep)}") { onChange(value - bigStep) }
            SmallStepChip("-${formatBeat(step)}") { onChange(value - step) }
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(palette.soft)
                    .border(1.dp, palette.line, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = formatBeat(value),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            SmallStepChip("+${formatBeat(step)}") { onChange(value + step) }
            SmallStepChip("+${formatBeat(bigStep)}") { onChange(value + bigStep) }
        }
    }
}

@Composable
private fun SmallStepChip(
    text: String,
    onClick: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(palette.soft)
            .border(1.dp, palette.line, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = palette.ink)
    }
}

@Composable
private fun ArrangementTrackCard(
    trackIndex: Int,
    trackCount: Int,
    track: ArrangementTrackModel,
    instruments: List<InstrumentInfo>,
    isTrackSelected: Boolean,
    selectedClipIndex: Int?,
    onSelectTrack: () -> Unit,
    onSelectClip: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit,
    onChangeInstrument: (String) -> Unit,
    onRenameClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDeleteTrack: () -> Unit,
    onAddClipToTrack: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var instMenuExpanded by remember { mutableStateOf(false) }

    val instLabel = instruments.firstOrNull { it.id == track.instrument }?.name ?: track.instrument

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (isTrackSelected) 1.5.dp else 1.dp,
            color = if (isTrackSelected) palette.accent else palette.line,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelectTrack() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Track Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (track.kind == "drum") Icons.Default.GraphicEq else Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = if (track.kind == "drum") palette.drumSnareColor else palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = track.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (track.muted) palette.secondary else palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable { onRenameClick() },
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.soft)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = when (track.kind) { "drum" -> "鼓点"; "staff" -> "五线谱"; else -> "旋律" },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondary,
                        )
                    }
                }

                // Mute / Solo / Move / Delete controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Mute toggle
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (track.muted) palette.error else palette.soft)
                            .border(1.dp, if (track.muted) palette.error else palette.line, RoundedCornerShape(7.dp))
                            .clickable { onToggleMute() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "M",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (track.muted) Color.White else palette.ink,
                        )
                    }
                    // Solo toggle
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (track.solo) palette.accent else palette.soft)
                            .border(1.dp, if (track.solo) palette.accent else palette.line, RoundedCornerShape(7.dp))
                            .clickable { onToggleSolo() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "S",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (track.solo) palette.onAccent else palette.ink,
                        )
                    }
                    IconButton(
                        onClick = onMoveUp,
                        enabled = trackIndex > 0,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Default.ArrowUpward,
                            contentDescription = "上移音轨",
                            tint = if (trackIndex > 0) palette.ink else palette.secondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = trackIndex < trackCount - 1,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Default.ArrowDownward,
                            contentDescription = "下移音轨",
                            tint = if (trackIndex < trackCount - 1) palette.ink else palette.secondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(
                        onClick = onDeleteTrack,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "删除音轨",
                            tint = palette.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Melody instrument selector + add clip shortcut
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (track.kind != "drum") {
                    Box {
                        OutlinedButton(
                            onClick = { instMenuExpanded = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(
                                text = "音色: $instLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink,
                            )
                        }
                        DropdownMenu(
                            expanded = instMenuExpanded,
                            onDismissRequest = { instMenuExpanded = false },
                        ) {
                            instruments.forEach { inst ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = inst.name,
                                            fontWeight = if (inst.id == track.instrument) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        instMenuExpanded = false
                                        onChangeInstrument(inst.id)
                                    },
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "鼓点轨道 · 使用各 .drum 文件自带鼓组",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary,
                    )
                }

                TextButton(
                    onClick = onAddClipToTrack,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("添加片段", style = MaterialTheme.typography.labelSmall)
                }
            }

            // Clips list inside track
            if (track.clips.isEmpty()) {
                Text(
                    text = "此轨道暂无片段",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    track.clips.forEachIndexed { ci, clip ->
                        val isSelected = selectedClipIndex == ci
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    when {
                                        clip.missing -> palette.scoreInvalidFill
                                        isSelected -> palette.selected
                                        else -> palette.soft
                                    },
                                )
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = when {
                                        clip.missing -> palette.error
                                        isSelected -> palette.accent
                                        else -> palette.line
                                    },
                                    shape = RoundedCornerShape(9.dp),
                                )
                                .clickable { onSelectClip(ci) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (clip.reversed) {
                                    Text("⇄", style = MaterialTheme.typography.labelSmall, color = palette.accent, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    text = clipBaseName(clip.source),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (clip.missing) palette.scoreInvalidInk else palette.ink,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                            Text(
                                text = "起 ${formatBeat(clip.startBeat)}拍 · 长 ${formatBeat(clip.effectiveBeats)}拍 · ${(clip.gain * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddArrangementClipDialog(
    assets: List<TreeNode>,
    tracks: List<ArrangementTrackModel>,
    presetTrackIndex: Int?,
    onDismiss: () -> Unit,
    onConfirm: (sourceRelPath: String, trackIndex: Int, startBeat: Double) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val presetTrack = presetTrackIndex?.let { tracks.getOrNull(it) }
    val filteredAssets = remember(assets, presetTrack) {
        val validAssets = assets.filter { it.kind == "jianpu" || it.kind == "staff" || it.kind == "drum" }
        if (presetTrack == null) {
            validAssets
        } else {
            val expectedKind = if (presetTrack.kind == "melody") "jianpu" else presetTrack.kind
            validAssets.filter { it.kind == expectedKind }
        }
    }

    var selectedAsset by remember(filteredAssets) { mutableStateOf(filteredAssets.firstOrNull()) }
    var targetTrackIndex by remember(presetTrackIndex) { mutableIntStateOf(presetTrackIndex ?: -1) }

    val defaultStartBeat = remember(targetTrackIndex, tracks) {
        val t = tracks.getOrNull(targetTrackIndex)
        t?.clips?.maxOfOrNull { it.startBeat + it.effectiveBeats } ?: 0.0
    }
    var startBeatText by remember(targetTrackIndex) { mutableStateOf(formatBeat(defaultStartBeat)) }

    // Compatible existing tracks for the chosen asset
    val compatibleTracks = remember(selectedAsset, tracks) {
        val asset = selectedAsset ?: return@remember emptyList<Pair<Int, ArrangementTrackModel>>()
        val neededKind = if (asset.kind == "jianpu") "melody" else asset.kind
        tracks.mapIndexedNotNull { idx, t -> if (t.kind == neededKind) idx to t else null }
    }
    val effectiveTargetTrackIndex =
        if (targetTrackIndex != -1 && compatibleTracks.any { it.first == targetTrackIndex }) {
            targetTrackIndex
        } else {
            -1
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加素材片段") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (filteredAssets.isEmpty()) {
                    Text(
                        text = if (presetTrack != null) {
                            "当前项目中暂无可添加到“${presetTrack.name}”的匹配素材文件。"
                        } else {
                            "当前项目中暂无 .jianpu、.staff 或 .drum 素材文件，请先新建对应的乐谱或鼓点。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondary,
                    )
                } else {
                    Text("选择项目素材 (.jianpu / .staff / .drum)", style = MaterialTheme.typography.labelLarge, color = palette.secondary)
                    filteredAssets.forEach { asset ->
                        val isSelected = selectedAsset?.relativePath == asset.relativePath
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) palette.selected else palette.soft)
                                .border(1.dp, if (isSelected) palette.accent else palette.line, RoundedCornerShape(8.dp))
                                .clickable { selectedAsset = asset }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (asset.kind == "drum") Icons.Default.GraphicEq else Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = if (asset.kind == "drum") palette.drumSnareColor else palette.accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(asset.name, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
                                Text(asset.relativePath, style = MaterialTheme.typography.labelSmall, color = palette.secondary)
                            }
                        }
                    }

                    Text("放入目标轨道", style = MaterialTheme.typography.labelLarge, color = palette.secondary)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SelectableTrackTargetPill(
                            label = "+ 新建轨道",
                            selected = effectiveTargetTrackIndex == -1,
                            onClick = { targetTrackIndex = -1 },
                        )
                        compatibleTracks.forEach { (idx, t) ->
                            SelectableTrackTargetPill(
                                label = t.name,
                                selected = effectiveTargetTrackIndex == idx,
                                onClick = { targetTrackIndex = idx },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = startBeatText,
                        onValueChange = { s -> startBeatText = s.filter { it.isDigit() || it == '.' } },
                        label = { Text("起始拍数 (start_beat)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val asset = selectedAsset ?: return@Button
                    val beat = startBeatText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    onConfirm(asset.relativePath, effectiveTargetTrackIndex, beat)
                },
                enabled = selectedAsset != null,
            ) {
                Text("添加到编排")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun SelectableTrackTargetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.accent else palette.soft)
            .border(1.dp, if (selected) palette.accent else palette.line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) palette.onAccent else palette.ink,
        )
    }
}

@Composable
private fun ArrangementMetaDialog(
    initialTitle: String,
    initialBpm: Int,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    var titleText by remember(initialTitle) { mutableStateOf(initialTitle) }
    var bpmText by remember(initialBpm) { mutableStateOf(initialBpm.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑多轨工程信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { titleText = it },
                    label = { Text("工程名称") },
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

@Composable
private fun RenameArrangementTrackDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameText by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名音轨") },
        text = {
            OutlinedTextField(
                value = nameText,
                onValueChange = { nameText = it },
                label = { Text("音轨名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(nameText.trim()) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
