package com.melodynotation.android.ui.shell

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.viewmodel.AudioTranscribeUiState
import java.util.Locale

private val TRANSCRIBE_KEYS = listOf("C", "G", "D", "F", "Bb", "A", "Eb")
private val TRANSCRIBE_TIMES = listOf(4 to 4, 3 to 4, 2 to 4, 6 to 8)

private fun midiToNoteLabel(pitch: Int?): String {
    if (pitch == null) return "--"
    val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    return "${names[pitch % 12]}${pitch / 12 - 1}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioTranscribeSheet(
    state: AudioTranscribeUiState,
    hasActiveScoreTab: Boolean,
    defaultKey: String,
    defaultBpm: Int,
    defaultNumerator: Int,
    defaultDenominator: Int,
    onStartRecording: () -> Unit,
    onStopAndTranscribe: (key: String, bpm: Int, numerator: Int, denominator: Int) -> Unit,
    onCancelRecording: () -> Unit,
    onApplyNewScore: () -> Unit,
    onApplyToActiveScore: () -> Unit,
    onClearResult: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedKey by remember(defaultKey) { mutableStateOf(defaultKey.ifBlank { "C" }) }
    var bpm by remember(defaultBpm) { mutableIntStateOf(defaultBpm.coerceIn(40, 220)) }
    var timeSig by remember(defaultNumerator, defaultDenominator) {
        mutableStateOf(defaultNumerator to defaultDenominator)
    }
    var permissionDenied by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            permissionDenied = false
            onStartRecording()
        } else {
            permissionDenied = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (state.isRecording) {
                onCancelRecording()
            }
        }
    }

    val requestMicAndStart: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            permissionDenied = false
            onStartRecording()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "micPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.14f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (state.isRecording) onCancelRecording()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = palette.selected,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "听音识谱",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                        Text(
                            text = "离线哼唱 / 单音演奏自动转简谱",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondary,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        if (state.isRecording) onCancelRecording()
                        onDismiss()
                    }
                ) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = palette.secondary)
                }
            }

            // Key / BPM / Time signature compact controls
            Surface(
                color = palette.soft,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "调号",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        TRANSCRIBE_KEYS.forEach { k ->
                            val selected = selectedKey.equals(k, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { selectedKey = k },
                                label = { Text("1=$k") },
                                enabled = !state.isRecording && !state.isProcessing,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.selected,
                                    selectedLabelColor = palette.accent,
                                ),
                            )
                        }
                    }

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
                                text = "速度",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.secondary,
                            )
                            Surface(
                                color = palette.surface,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { bpm = (bpm - 5).coerceAtLeast(40) },
                                        enabled = !state.isRecording && !state.isProcessing,
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Default.Remove, null, modifier = Modifier.size(16.dp))
                                    }
                                    Text(
                                        text = "$bpm BPM",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.ink,
                                        modifier = Modifier.padding(horizontal = 4.dp),
                                    )
                                    IconButton(
                                        onClick = { bpm = (bpm + 5).coerceAtMost(220) },
                                        enabled = !state.isRecording && !state.isProcessing,
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TRANSCRIBE_TIMES.forEach { ts ->
                                val active = timeSig == ts
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) palette.selected else palette.surface)
                                        .clickable(enabled = !state.isRecording && !state.isProcessing) {
                                            timeSig = ts
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = "${ts.first}/${ts.second}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) palette.accent else palette.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Center recording / processing / result area
            val result = state.lastResult
            when {
                state.isProcessing -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = palette.accent)
                        Text(
                            text = "正在分析音高并量化为简谱...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondary,
                        )
                    }
                }

                result != null -> {
                    Surface(
                        color = palette.soft,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = "识别完成：${result.noteCount} 个音符 · ${result.barCount} 小节",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.ink,
                                )
                            }
                            Text(
                                text = "时长 ${String.format(Locale.US, "%.1f", result.durationSec)}s · 音域 ${midiToNoteLabel(result.pitchMin)}–${midiToNoteLabel(result.pitchMax)} · 置信度 ${(result.confidence * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                            Surface(
                                color = palette.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, palette.line, RoundedCornerShape(10.dp)),
                            ) {
                                Text(
                                    text = result.sourceText.lines()
                                        .dropWhile { !it.trim().startsWith("|") }
                                        .joinToString("\n")
                                        .ifBlank { result.sourceText },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onClearResult,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("重新录制")
                        }
                        if (hasActiveScoreTab) {
                            OutlinedButton(
                                onClick = onApplyToActiveScore,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("写入当前谱")
                            }
                        }
                    }
                    Button(
                        onClick = onApplyNewScore,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                    ) {
                        Text("保存为新简谱并打开", fontWeight = FontWeight.SemiBold)
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Big modern mic button
                        Box(contentAlignment = Alignment.Center) {
                            if (state.isRecording) {
                                Box(
                                    modifier = Modifier
                                        .size(88.dp)
                                        .scale(pulseScale)
                                        .clip(CircleShape)
                                        .background(palette.error.copy(alpha = 0.22f)),
                                )
                            }
                            Surface(
                                onClick = {
                                    if (state.isRecording) {
                                        onStopAndTranscribe(selectedKey, bpm, timeSig.first, timeSig.second)
                                    } else {
                                        requestMicAndStart()
                                    }
                                },
                                shape = CircleShape,
                                color = if (state.isRecording) palette.error else palette.accent,
                                shadowElevation = 4.dp,
                                modifier = Modifier.size(72.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (state.isRecording) Icons.Default.Stop else Icons.Default.Mic,
                                        contentDescription = if (state.isRecording) "停止并识别" else "开始录音识谱",
                                        tint = if (state.isRecording) Color.White else palette.onAccent,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }
                            }
                        }

                        if (state.isRecording) {
                            val sec = state.elapsedMs / 1000.0
                            Text(
                                text = String.format(Locale.US, "正在聆听 %.1fs · 点击停止并生成简谱", sec),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = palette.error,
                            )
                            // Live amplitude meter bar
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.75f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(palette.soft),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(state.amplitude.coerceIn(0.05f, 1f))
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(palette.error),
                                )
                            }
                        } else {
                            Text(
                                text = "点击麦克风，清晰哼唱或演奏单音旋律\n软件会在本机离线识别音高并生成可编辑简谱",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary,
                                textAlign = TextAlign.Center,
                            )
                        }

                        if (permissionDenied) {
                            Text(
                                text = "需要麦克风录音权限才能使用听音识谱，请在系统设置中允许。",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                        state.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}
