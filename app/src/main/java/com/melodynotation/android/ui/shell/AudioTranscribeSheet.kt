package com.melodynotation.android.ui.shell

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.ui.theme.VisionConfig
import com.melodynotation.android.ui.theme.uiText
import com.melodynotation.android.viewmodel.AudioTranscribeUiState
import com.melodynotation.android.viewmodel.ImageTranscribeUiState
import java.util.Locale

private val TRANSCRIBE_KEYS = listOf("C", "G", "D", "F", "Bb", "A", "Eb")
private val TRANSCRIBE_TIMES = listOf(4 to 4, 3 to 4, 2 to 4, 6 to 8)
private val TRANSCRIBE_QUANTA = listOf(
    Triple(0.5, "1/2拍 常规", "1/2 beat"),
    Triple(0.25, "1/4拍 精细", "1/4 beat"),
    Triple(0.125, "1/8拍 超精细", "1/8 beat"),
)

private fun midiToNoteLabel(pitch: Int?): String {
    if (pitch == null) return "--"
    val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    return "${names[pitch % 12]}${pitch / 12 - 1}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioTranscribeSheet(
    state: AudioTranscribeUiState,
    imageState: ImageTranscribeUiState,
    visionConfig: VisionConfig,
    hasActiveScoreTab: Boolean,
    defaultKey: String,
    defaultBpm: Int,
    defaultNumerator: Int,
    defaultDenominator: Int,
    onStartRecording: () -> Unit,
    onPickWav: (Uri, String, Int, Int, Int, Double) -> Unit,
    onStopAndTranscribe: (key: String, bpm: Int, numerator: Int, denominator: Int, quantum: Double) -> Unit,
    onCancelRecording: () -> Unit,
    onApplyNewScore: () -> Unit,
    onApplyToActiveScore: () -> Unit,
    onClearResult: () -> Unit,
    onPickVisionImage: (Uri) -> Unit,
    onRunImageTranscription: () -> Unit,
    onClearImageResult: () -> Unit,
    onApplyImageNewScore: () -> Unit,
    onApplyImageToActiveScore: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMelodyPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var activeTab by remember { mutableIntStateOf(0) }
    var selectedKey by remember(defaultKey) { mutableStateOf(defaultKey.ifBlank { "C" }) }
    var bpm by remember(defaultBpm) { mutableIntStateOf(defaultBpm.coerceIn(40, 220)) }
    var timeSig by remember(defaultNumerator, defaultDenominator) {
        mutableStateOf(defaultNumerator to defaultDenominator)
    }
    var selectedQuantum by remember { mutableStateOf(0.5) }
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

    val wavPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickWav(uri, selectedKey, bpm, timeSig.first, timeSig.second, selectedQuantum)
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null) {
            onPickVisionImage(uri)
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                                imageVector = if (activeTab == 0) Icons.Default.GraphicEq else Icons.Default.Image,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = uiText("智能识谱", "Score Transcription"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                        Text(
                            text = if (activeTab == 0) {
                                uiText("离线哼唱 / 单音演奏自动转简谱", "Offline humming / solo pitch-to-score")
                            } else {
                                uiText("选择简谱照片，通过视觉接口转可编辑简谱", "Convert sheet image via configured vision API")
                            },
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
                    Icon(
                        Icons.Default.Close,
                        contentDescription = uiText("关闭", "Close"),
                        tint = palette.secondary,
                    )
                }
            }

            // Dual-mode tabs
            SecondaryTabRow(
                selectedTabIndex = activeTab,
                containerColor = palette.surface,
                contentColor = palette.accent,
            ) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text(uiText("听音识谱（离线）", "Audio (Offline)")) },
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = {
                        if (state.isRecording) onCancelRecording()
                        activeTab = 1
                    },
                    text = { Text(uiText("图片识谱（Beta）", "Image OMR (Beta)")) },
                )
            }

            if (activeTab == 0) {
                // =============================================================
                // Tab 1: Offline Audio-to-Score
                // =============================================================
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
                                text = uiText("调号", "Key"),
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
                                    text = uiText("速度", "BPM"),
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

                        // Quantization grid selector (default 0.5 = eighth-note grid)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = uiText("量化精度", "Grid"),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.secondary,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                            TRANSCRIBE_QUANTA.forEach { (q, labelZh, labelEn) ->
                                val selected = selectedQuantum == q
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedQuantum = q },
                                    label = { Text(uiText(labelZh, labelEn)) },
                                    enabled = !state.isRecording && !state.isProcessing,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.selected,
                                        selectedLabelColor = palette.accent,
                                    ),
                                )
                            }
                        }
                    }
                }

                val result = state.lastResult
                if (!state.isRecording && !state.isProcessing && result == null) {
                    OutlinedButton(
                        onClick = { wavPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave", "application/octet-stream")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(uiText("选择本地 WAV 文件", "Choose a WAV file")) }
                }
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
                                text = uiText("正在分析音高并量化为简谱...", "Analyzing pitch & quantizing..."),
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
                                        text = uiText(
                                            "识别完成：${result.noteCount} 个音符 · ${result.barCount} 小节",
                                            "Recognized ${result.noteCount} notes · ${result.barCount} bars",
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.ink,
                                    )
                                }
                                Text(
                                    text = uiText(
                                        "时长 ${String.format(Locale.US, "%.1f", result.durationSec)}s · 音域 ${midiToNoteLabel(result.pitchMin)}–${midiToNoteLabel(result.pitchMax)} · 置信度 ${(result.confidence * 100).toInt()}%",
                                        "Duration ${String.format(Locale.US, "%.1f", result.durationSec)}s · Range ${midiToNoteLabel(result.pitchMin)}–${midiToNoteLabel(result.pitchMax)} · Confidence ${(result.confidence * 100).toInt()}%",
                                    ),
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
                                Text(uiText("重新录制", "Record Again"))
                            }
                            if (hasActiveScoreTab) {
                                OutlinedButton(
                                    onClick = onApplyToActiveScore,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(uiText("写入当前谱", "Apply to Score"))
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
                            Text(
                                uiText("保存为新简谱并打开", "Save as New Score & Open"),
                                fontWeight = FontWeight.SemiBold,
                            )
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
                                            onStopAndTranscribe(
                                                selectedKey,
                                                bpm,
                                                timeSig.first,
                                                timeSig.second,
                                                selectedQuantum,
                                            )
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
                                            contentDescription = if (state.isRecording) {
                                                uiText("停止并识别", "Stop and transcribe")
                                            } else {
                                                uiText("开始录音识谱", "Start recording")
                                            },
                                            tint = if (state.isRecording) Color.White else palette.onAccent,
                                            modifier = Modifier.size(34.dp),
                                        )
                                    }
                                }
                            }

                            if (state.isRecording) {
                                val sec = state.elapsedMs / 1000.0
                                Text(
                                    text = uiText(
                                        String.format(Locale.US, "正在聆听 %.1fs · 点击停止并生成简谱", sec),
                                        String.format(Locale.US, "Listening %.1fs · Tap stop to transcribe", sec),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.error,
                                )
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
                                    text = uiText(
                                        "点击麦克风，清晰哼唱或演奏单音旋律\n软件会在本机离线识别音高并生成可编辑简谱",
                                        "Tap the mic and hum or play a solo melody.\nPitch tracking runs fully offline on your device.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondary,
                                    textAlign = TextAlign.Center,
                                )
                            }

                            if (permissionDenied) {
                                Text(
                                    text = uiText(
                                        "麦克风录音需要权限。你仍可选择本地 WAV 文件。",
                                        "Recording needs microphone access. You can still choose a WAV file.",
                                    ),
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
            } else {
                // =============================================================
                // Tab 2: Image OMR (Beta)
                // =============================================================
                if (!visionConfig.isConfigured) {
                    Surface(
                        color = palette.scoreInvalidFill,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, palette.error.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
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
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = palette.scoreInvalidInk,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = uiText("尚未配置视觉识谱 API", "Vision OMR API Not Configured"),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.scoreInvalidInk,
                                )
                            }
                            Text(
                                text = uiText(
                                    "图片识谱需要将乐谱照片发送至您配置的兼容 OpenAI 视觉接口（如 DeepSeek / OpenAI）。请先在设置中填写 API Key。",
                                    "Image OMR sends the selected image to your configured OpenAI-compatible vision API. Configure your API key in Settings first.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink,
                            )
                            Button(
                                onClick = onOpenSettings,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(uiText("前往设置配置 API", "Open Settings"))
                            }
                        }
                    }
                } else {
                    // Explicit external-network privacy notice before upload
                    Surface(
                        color = palette.soft,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, palette.line, RoundedCornerShape(12.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = uiText(
                                    "隐私与网络提示：点击「开始识谱」后，所选图片将被发送至已配置的视觉接口进行解析。",
                                    "Privacy notice: Tapping \"Start OMR\" sends the selected image to your configured vision endpoint.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                            Text(
                                text = "${visionConfig.baseUrl} · ${visionConfig.model}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Image picker & preview
                val pickedPath = imageState.selectedImagePath
                val previewBitmap = remember(pickedPath) {
                    pickedPath?.let { path ->
                        try {
                            BitmapFactory.decodeFile(path)?.asImageBitmap()
                        } catch (_: Exception) {
                            null
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { imagePickerLauncher.launch("image/*") },
                        enabled = !imageState.isProcessing,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (pickedPath == null) {
                                uiText("选择乐谱图片", "Choose Sheet Image")
                            } else {
                                uiText("更换图片", "Change Image")
                            }
                        )
                    }
                    if (pickedPath != null && visionConfig.isConfigured && imageState.lastResult == null) {
                        Button(
                            onClick = onRunImageTranscription,
                            enabled = !imageState.isProcessing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(uiText("开始识谱", "Start OMR"))
                        }
                    }
                }

                if (previewBitmap != null) {
                    Surface(
                        color = palette.soft,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, palette.line, RoundedCornerShape(12.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            imageState.selectedImageName?.let { name ->
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Image(
                                bitmap = previewBitmap,
                                contentDescription = uiText("待识别乐谱图片", "Selected sheet image"),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }

                if (imageState.isProcessing) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = palette.accent)
                        Text(
                            text = uiText("正在调用视觉模型识别简谱...", "Transcribing sheet image..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.secondary,
                        )
                    }
                }

                imageState.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.error,
                    )
                }

                val imgResult = imageState.lastResult
                if (imgResult != null && !imageState.isProcessing) {
                    Surface(
                        color = palette.soft,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                                    text = uiText(
                                        "图片识谱完成：${imgResult.noteCount} 音符 · ${imgResult.barCount} 小节",
                                        "OMR complete: ${imgResult.noteCount} notes · ${imgResult.barCount} bars",
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.ink,
                                )
                            }
                            Text(
                                text = "1=${imgResult.key} · ${imgResult.numerator}/${imgResult.denominator} · ${imgResult.bpm} BPM",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondary,
                            )
                            if (imgResult.uncertainty.isNotBlank()) {
                                Surface(
                                    color = palette.scoreInvalidFill,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = uiText("不确定处提示：", "Uncertainty notes: ") + imgResult.uncertainty,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.scoreInvalidInk,
                                        modifier = Modifier.padding(8.dp),
                                    )
                                }
                            }
                            if (imgResult.invalidBars.isNotEmpty()) {
                                Text(
                                    text = uiText(
                                        "第 ${imgResult.invalidBars.joinToString(", ")} 小节拍数未完全对齐，打开后可在谱面点击微调。",
                                        "Bars ${imgResult.invalidBars.joinToString(", ")} have uneven beat totals; review in editor.",
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.error,
                                )
                            }
                            Surface(
                                color = palette.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, palette.line, RoundedCornerShape(10.dp)),
                            ) {
                                Text(
                                    text = imgResult.sourceText,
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
                            onClick = onClearImageResult,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(uiText("清除草稿", "Clear"))
                        }
                        if (hasActiveScoreTab) {
                            OutlinedButton(
                                onClick = onApplyImageToActiveScore,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(uiText("写入当前谱", "Apply to Score"))
                            }
                        }
                    }
                    Button(
                        onClick = onApplyImageNewScore,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                    ) {
                        Text(
                            uiText("保存为新简谱并打开", "Save as New Score & Open"),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
