@file:OptIn(ExperimentalMaterial3Api::class)

package com.melodynotation.android.ui.editors

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melodynotation.android.bridge.DrumKitInfo
import com.melodynotation.android.bridge.DrumTrackModel
import com.melodynotation.android.bridge.DrumVoiceInfo
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.MelodyPalette
import com.melodynotation.android.viewmodel.DrumEditorActions
import com.melodynotation.android.viewmodel.DrumEditorState

private val FALLBACK_DRUM_KITS = listOf(
    DrumKitInfo("acoustic", "原声鼓"),
    DrumKitInfo("electronic", "电子鼓 / 808"),
    DrumKitInfo("gameboy", "8-bit 芯片鼓"),
)

private val FALLBACK_DRUM_VOICES = listOf(
    DrumVoiceInfo("kick", "底鼓 Kick", 36),
    DrumVoiceInfo("snare", "军鼓 Snare", 38),
    DrumVoiceInfo("hihat", "踩镲 Hi-hat", 42),
)

private fun voiceColor(sound: String, palette: MelodyPalette): Color = when (sound) {
    "kick" -> palette.drumKickColor
    "snare" -> palette.drumSnareColor
    "hihat" -> palette.drumHihatColor
    else -> palette.accent
}

private fun voiceShortLabel(sound: String, voices: List<DrumVoiceInfo>): String {
    voices.firstOrNull { it.id == sound }?.let { return it.name }
    return when (sound) {
        "kick" -> "底鼓 Kick"
        "snare" -> "军鼓 Snare"
        "hihat" -> "踩镲 Hi-hat"
        else -> sound
    }
}

@Composable
fun DrumEditorScreen(
    state: DrumEditorState,
    actions: DrumEditorActions,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val doc = state.document
    val kits = state.drumKits.ifEmpty { FALLBACK_DRUM_KITS }
    val voices = state.drumVoices.ifEmpty { FALLBACK_DRUM_VOICES }

    var activeBarIndex by remember { mutableIntStateOf(0) }
    val safeBarIndex = activeBarIndex.coerceIn(0, (doc.bars - 1).coerceAtLeast(0))

    var showMetaDialog by remember { mutableStateOf(false) }
    var showAddTrackDialog by remember { mutableStateOf(false) }
    var editingTrack by remember { mutableStateOf<DrumTrackModel?>(null) }
    var pendingShrinkBars by remember { mutableStateOf<Int?>(null) }

    val gridHorizontalScroll = rememberScrollState()

    fun requestChangeBars(targetBars: Int) {
        val clamped = targetBars.coerceIn(1, 64)
        if (clamped == doc.bars) return
        if (clamped < doc.bars) {
            val cutoff = clamped * 16
            val hasLostHits = doc.hits.values.any { steps -> steps.any { it >= cutoff } }
            if (hasLostHits) {
                pendingShrinkBars = clamped
                return
            }
        }
        actions.onUpdateMeta(doc.title, doc.bpm, clamped, doc.kit)
    }

    val barStartStep = safeBarIndex * 16

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.window),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 1. Metadata bar (Title, BPM, Bars, Drum Kit chips, + 新增鼓轨)
        item(key = "drum_meta_header") {
            Surface(
                color = palette.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Row 1: Title, BPM stepper, Bars stepper, + 新增鼓轨
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, top = 8.dp),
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
                            text = doc.title.ifBlank { "新鼓点" },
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
                            onClick = { actions.onUpdateMeta(doc.title, (doc.bpm - 5).coerceIn(20, 400), doc.bars, doc.kit) },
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
                            onClick = { actions.onUpdateMeta(doc.title, (doc.bpm + 5).coerceIn(20, 400), doc.bars, doc.kit) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "加快 BPM", tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                    }

                    // Bars stepper (1..64)
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.soft)
                            .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { requestChangeBars(doc.bars - 1) },
                            enabled = doc.bars > 1,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减少小节", tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "${doc.bars} 小节",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink,
                            modifier = Modifier
                                .clickable { showMetaDialog = true }
                                .padding(horizontal = 4.dp),
                        )
                        IconButton(
                            onClick = { requestChangeBars(doc.bars + 1) },
                            enabled = doc.bars < 64,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "增加小节", tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                    }

                    // Add track button
                    Button(
                        onClick = { showAddTrackDialog = true },
                        enabled = doc.tracks.size < 64,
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
                        Text("新增鼓轨", style = MaterialTheme.typography.labelMedium)
                    }
                }

                // Row 2: Drum Kit chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("鼓组", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
                    kits.forEach { kitInfo ->
                        val selected = doc.kit == kitInfo.id
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    actions.onUpdateMeta(doc.title, doc.bpm, doc.bars, kitInfo.id)
                                }
                            },
                            label = {
                                Text(
                                    text = kitInfo.name,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.selected,
                                selectedLabelColor = palette.accent,
                            ),
                            modifier = Modifier.height(32.dp),
                        )
                    }
                }

                HorizontalDivider(color = palette.line, thickness = 1.dp)
            }
            }
        }

        // 2. Bar selector pills (Bar 1, Bar 2, ...)
        item(key = "drum_bar_selector") {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.soft.copy(alpha = 0.65f))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
            Text("小节", style = MaterialTheme.typography.labelMedium, color = palette.secondary)
            for (barIdx in 0 until doc.bars.coerceAtLeast(1)) {
                val startStep = barIdx * 16
                val endStep = startStep + 16
                val hitCountInBar = doc.hits.values.sumOf { steps ->
                    steps.count { it in startStep until endStep }
                }
                val isSelected = barIdx == safeBarIndex
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isSelected) palette.accent else palette.surface)
                        .border(
                            1.dp,
                            if (isSelected) palette.accent else palette.line,
                            RoundedCornerShape(16.dp),
                        )
                        .clickable { activeBarIndex = barIdx }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "Bar ${barIdx + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) palette.onAccent else palette.ink,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    if (hitCountInBar > 0) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) palette.onAccent else palette.accent),
                        )
                    }
                }
            }
        }
                HorizontalDivider(color = palette.line, thickness = 1.dp)
            }
        }

        // 3. Beat Header Row (1 . . . 2 . . . 3 . . . 4 . . .) synced horizontally with track step rows
        item(key = "drum_beat_header") {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
            Box(
                modifier = Modifier
                    .width(126.dp)
                    .padding(horizontal = 10.dp),
            ) {
                Text(
                    text = "鼓轨 (${doc.tracks.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondary,
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(gridHorizontalScroll)
                    .padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (beat in 0 until 4) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (sub in 0 until 4) {
                            Box(
                                modifier = Modifier.width(36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (sub == 0) "${beat + 1}" else "·",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (sub == 0) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sub == 0) palette.ink else palette.secondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
                HorizontalDivider(color = palette.line, thickness = 1.dp)
            }
        }

        // 4. Custom DrumTrack rows
        if (doc.tracks.isEmpty()) {
            item(key = "drum_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("暂无鼓点音轨", style = MaterialTheme.typography.titleMedium, color = palette.secondary)
                        Button(onClick = { showAddTrackDialog = true }) {
                            Text("+ 新增鼓轨")
                        }
                    }
                }
            }
        } else {
            items(items = doc.tracks, key = { it.id }) { track ->
                    val hitSet = remember(doc.hits[track.id]) {
                        (doc.hits[track.id] ?: emptyList()).toHashSet()
                    }
                    DrumTrackRow(
                        track = track,
                        voices = voices,
                        barStartStep = barStartStep,
                        activeSteps = hitSet,
                        gridScrollState = gridHorizontalScroll,
                        onOpenTrackMenu = { editingTrack = track },
                        onPreviewSound = { actions.onPreviewSound(track.sound) },
                        onToggleStep = { step ->
                            actions.onToggleStep(track.id, step)
                        },
                    )
                }
            }

            // Bottom hint bar
            item(key = "drum_hint") {
                Text(
                    text = "点按步进格点亮/关闭 · 点击左侧鼓轨名或音色徽章可重命名、切换鼓声或删除 · 每小节 16 步",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

    // Dialogs
    if (showMetaDialog) {
        DrumMetaDialog(
            initialTitle = doc.title,
            initialBpm = doc.bpm,
            initialBars = doc.bars,
            onDismiss = { showMetaDialog = false },
            onConfirm = { newTitle, newBpm, newBars ->
                showMetaDialog = false
                val safeTitle = newTitle.ifBlank { "新鼓点" }
                val safeBpm = newBpm.coerceIn(20, 400)
                val safeBars = newBars.coerceIn(1, 64)
                if (safeBars < doc.bars) {
                    val cutoff = safeBars * 16
                    val hasLostHits = doc.hits.values.any { steps -> steps.any { it >= cutoff } }
                    if (hasLostHits) {
                        actions.onUpdateMeta(safeTitle, safeBpm, doc.bars, doc.kit)
                        pendingShrinkBars = safeBars
                        return@DrumMetaDialog
                    }
                }
                actions.onUpdateMeta(safeTitle, safeBpm, safeBars, doc.kit)
            },
        )
    }

    if (showAddTrackDialog) {
        AddDrumTrackDialog(
            voices = voices,
            onDismiss = { showAddTrackDialog = false },
            onPreview = actions.onPreviewSound,
            onAdd = { sound ->
                showAddTrackDialog = false
                actions.onAddTrack(sound)
            },
        )
    }

    editingTrack?.let { track ->
        val hitCount = doc.hits[track.id]?.size ?: 0
        EditDrumTrackDialog(
            track = track,
            hitCount = hitCount,
            voices = voices,
            onDismiss = { editingTrack = null },
            onPreview = actions.onPreviewSound,
            onRename = { newName ->
                actions.onRenameTrack(track.id, newName)
            },
            onChangeSound = { newSound ->
                actions.onSetTrackSound(track.id, newSound)
            },
            onDelete = {
                editingTrack = null
                actions.onRemoveTrack(track.id)
            },
        )
    }

    pendingShrinkBars?.let { targetBars ->
        AlertDialog(
            onDismissRequest = { pendingShrinkBars = null },
            title = { Text("缩短小节数") },
            text = { Text("将小节数从 ${doc.bars} 缩短到 $targetBars 会丢弃第 ${targetBars + 1} 小节及之后的鼓击，确定继续吗？") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingShrinkBars = null
                        actions.onUpdateMeta(doc.title, doc.bpm, targetBars, doc.kit)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error),
                ) {
                    Text("确定缩短", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingShrinkBars = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun DrumTrackRow(
    track: DrumTrackModel,
    voices: List<DrumVoiceInfo>,
    barStartStep: Int,
    activeSteps: Set<Int>,
    gridScrollState: androidx.compose.foundation.ScrollState,
    onOpenTrackMenu: () -> Unit,
    onPreviewSound: () -> Unit,
    onToggleStep: (Int) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val trackAccent = voiceColor(track.sound, palette)

    Surface(
        color = palette.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left pinned track label + sound badge + preview button
            Row(
                modifier = Modifier
                    .width(126.dp)
                    .padding(start = 8.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenTrackMenu() }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = track.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(trackAccent.copy(alpha = 0.16f))
                            .border(1.dp, trackAccent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = voiceShortLabel(track.sound, voices).substringBefore(' '),
                            style = MaterialTheme.typography.labelSmall,
                            color = trackAccent,
                            maxLines = 1,
                        )
                    }
                }
                IconButton(
                    onClick = onPreviewSound,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "试听 ${track.name}",
                        tint = trackAccent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // Right 16-step beat-grouped pad grid (4 groups of 4)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(gridScrollState)
                    .padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (beat in 0 until 4) {
                    val isOddBeat = beat % 2 == 0
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (sub in 0 until 4) {
                            val stepIndex = barStartStep + beat * 4 + sub
                            val isActive = stepIndex in activeSteps
                            val inactiveBg = if (isOddBeat) palette.soft else palette.window
                            val padBg = if (isActive) trackAccent else inactiveBg
                            val padBorder = if (isActive) trackAccent else palette.line

                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(padBg)
                                    .border(
                                        width = if (sub == 0 && !isActive) 1.5.dp else 1.dp,
                                        color = if (sub == 0 && !isActive) palette.secondary.copy(alpha = 0.45f) else padBorder,
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .clickable { onToggleStep(stepIndex) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(palette.onAccent),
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
private fun AddDrumTrackDialog(
    voices: List<DrumVoiceInfo>,
    onDismiss: () -> Unit,
    onPreview: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var selectedSound by remember { mutableStateOf(voices.firstOrNull()?.id ?: "kick") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增鼓点音轨") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "选择新鼓轨的发声类型（支持后续随时重命名或更改音色）：",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondary,
                )
                voices.forEach { v ->
                    val isSelected = selectedSound == v.id
                    val accent = voiceColor(v.id, palette)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) accent.copy(alpha = 0.16f) else palette.soft)
                            .border(
                                1.dp,
                                if (isSelected) accent else palette.line,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                selectedSound = v.id
                                onPreview(v.id)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = v.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.ink,
                            )
                            Text(
                                text = "GM Channel 10 · Note ${v.midiNote}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary,
                            )
                        }
                        IconButton(
                            onClick = { onPreview(v.id) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "试听", tint = accent)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onAdd(selectedSound) }) {
                Text("添加鼓轨")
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
private fun EditDrumTrackDialog(
    track: DrumTrackModel,
    hitCount: Int,
    voices: List<DrumVoiceInfo>,
    onDismiss: () -> Unit,
    onPreview: (String) -> Unit,
    onRename: (String) -> Unit,
    onChangeSound: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    var nameText by remember(track.id, track.name) { mutableStateOf(track.name) }
    var chosenSound by remember(track.id, track.sound) { mutableStateOf(track.sound) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除鼓点音轨") },
            text = { Text("删除“${track.name}”将移除该行全部 $hitCount 个鼓点，确定删除吗？") },
            confirmButton = {
                Button(
                    onClick = onDelete,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error),
                ) {
                    Text("确定删除", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("取消")
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理鼓轨") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text("鼓轨名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("鼓声类型", style = MaterialTheme.typography.labelLarge, color = palette.secondary)
                voices.forEach { v ->
                    val isSelected = chosenSound == v.id
                    val accent = voiceColor(v.id, palette)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) accent.copy(alpha = 0.16f) else palette.soft)
                            .border(1.dp, if (isSelected) accent else palette.line, RoundedCornerShape(8.dp))
                            .clickable {
                                chosenSound = v.id
                                onPreview(v.id)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(v.name, style = MaterialTheme.typography.bodyMedium, color = palette.ink)
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "试听", tint = accent, modifier = Modifier.size(16.dp))
                    }
                }
                OutlinedButton(
                    onClick = {
                        if (hitCount > 0) confirmDelete = true else onDelete()
                    },
                    border = BorderStroke(1.dp, palette.error),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = palette.error, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("删除此鼓轨", color = palette.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = nameText.trim()
                    if (trimmed.isNotEmpty() && trimmed != track.name) {
                        onRename(trimmed)
                    }
                    if (chosenSound != track.sound) {
                        onChangeSound(chosenSound)
                    }
                    onDismiss()
                },
            ) {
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

@Composable
private fun DrumMetaDialog(
    initialTitle: String,
    initialBpm: Int,
    initialBars: Int,
    onDismiss: () -> Unit,
    onConfirm: (title: String, bpm: Int, bars: Int) -> Unit,
) {
    var titleText by remember(initialTitle) { mutableStateOf(initialTitle) }
    var bpmText by remember(initialBpm) { mutableStateOf(initialBpm.toString()) }
    var barsText by remember(initialBars) { mutableStateOf(initialBars.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑鼓点工程设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { titleText = it },
                    label = { Text("鼓点名称") },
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
                OutlinedTextField(
                    value = barsText,
                    onValueChange = { barsText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("小节数 (1–64)") },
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
                    val barsVal = barsText.toIntOrNull()?.coerceIn(1, 64) ?: initialBars
                    onConfirm(titleText.trim(), bpmVal, barsVal)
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
