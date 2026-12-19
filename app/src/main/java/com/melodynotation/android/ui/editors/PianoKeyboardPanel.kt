@file:OptIn(ExperimentalMaterial3Api::class)

package com.melodynotation.android.ui.editors

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodynotation.android.bridge.InstrumentInfo
import com.melodynotation.android.ui.theme.LocalMelodyPalette
import com.melodynotation.android.viewmodel.PianoPanelActions
import com.melodynotation.android.viewmodel.PianoPanelState
import kotlin.math.abs

private val RECORDING_QUANTUM_OPTIONS: List<Pair<String, Double>> = listOf(
    "1/2拍" to 0.5,
    "1/4拍" to 0.25,
    "1/8拍" to 0.125,
)

private val FALLBACK_KEYBOARD_INSTRUMENTS = listOf(
    InstrumentInfo("piano", "钢琴 Piano", 0),
    InstrumentInfo("music_box", "八音盒 Music Box", 10),
    InstrumentInfo("guitar", "吉他 Guitar", 24),
    InstrumentInfo("violin", "小提琴 Violin", 40),
    InstrumentInfo("strings", "弦乐 Strings", 48),
    InstrumentInfo("flute", "长笛 Flute", 73),
    InstrumentInfo("clarinet", "单簧管 Clarinet", 71),
    InstrumentInfo("gameboy", "8-bit Game Boy", 80),
)

private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val WHITE_SEMITONE_OFFSETS = intArrayOf(0, 2, 4, 5, 7, 9, 11)
private val BLACK_KEY_AFTER_WHITE_INDEX = mapOf(
    0 to 1, // C# after C
    1 to 3, // D# after D
    3 to 6, // F# after F
    4 to 8, // G# after G
    5 to 10, // A# after A
)

private data class PianoKeySpec(
    val pitch: Int,
    val label: String,
    val isBlack: Boolean,
    val whiteSlotIndex: Int, // For white: its index; for black: left adjacent white index
)

private fun buildPianoKeys(startOctave: Int, octaveSpan: Int): Pair<List<PianoKeySpec>, List<PianoKeySpec>> {
    val clampedOctave = startOctave.coerceIn(2, 5)
    val baseMidi = (clampedOctave + 1) * 12 // C3 = 48, C4 = 60
    val whites = mutableListOf<PianoKeySpec>()
    val blacks = mutableListOf<PianoKeySpec>()

    var slot = 0
    for (oct in 0 until octaveSpan) {
        val octBase = baseMidi + oct * 12
        for (i in WHITE_SEMITONE_OFFSETS.indices) {
            val pitch = octBase + WHITE_SEMITONE_OFFSETS[i]
            if (pitch <= 127) {
                val noteName = NOTE_NAMES[pitch % 12]
                val noteOct = pitch / 12 - 1
                whites.add(
                    PianoKeySpec(
                        pitch = pitch,
                        label = "$noteName$noteOct",
                        isBlack = false,
                        whiteSlotIndex = slot,
                    )
                )
                val blackOffset = BLACK_KEY_AFTER_WHITE_INDEX[i]
                if (blackOffset != null) {
                    val blackPitch = octBase + blackOffset
                    if (blackPitch <= 127) {
                        blacks.add(
                            PianoKeySpec(
                                pitch = blackPitch,
                                label = NOTE_NAMES[blackPitch % 12],
                                isBlack = true,
                                whiteSlotIndex = slot,
                            )
                        )
                    }
                }
                slot++
            }
        }
    }
    // Add closing C at top of range (e.g., C3..C5 has 15 white keys, matching desktop)
    val topC = baseMidi + octaveSpan * 12
    if (topC <= 127) {
        whites.add(
            PianoKeySpec(
                pitch = topC,
                label = "C${topC / 12 - 1}",
                isBlack = false,
                whiteSlotIndex = slot,
            )
        )
    }
    return whites to blacks
}

@Composable
fun PianoKeyboardPanel(
    state: PianoPanelState,
    actions: PianoPanelActions,
    compactHeight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val instruments = state.instruments.ifEmpty { FALLBACK_KEYBOARD_INSTRUMENTS }
    val selectedInstrumentLabel = instruments
        .firstOrNull { it.id == state.keyboardInstrument }
        ?.name ?: state.keyboardInstrument

    var instrumentMenuExpanded by remember { mutableStateOf(false) }
    var compactOneOctave by remember { mutableStateOf(false) }
    val octaveSpan = if (compactOneOctave) 1 else 2

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = palette.line, thickness = 1.dp)

            // Collapsible panel header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { actions.onToggleExpanded() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Piano,
                        contentDescription = null,
                        tint = if (state.isRecording) palette.error else palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "钢琴键盘 · 演奏与录制",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                    )
                    if (state.isRecording) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.error)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "录制中 · ${state.recordedNoteCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    } else if (state.midiStatus.connectedDevices.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.selected)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "MIDI 已连接",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "C${state.startOctave}–C${state.startOctave + octaveSpan}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondary,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (state.expanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                        contentDescription = if (state.expanded) "收起钢琴键盘" else "展开钢琴键盘",
                        tint = palette.secondary,
                    )
                }
            }

            AnimatedVisibility(visible = state.expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.window)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Controls strip (horizontally scrollable for phones & tablets)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Keyboard instrument selector (independent of playback instrument)
                        Box {
                            OutlinedButton(
                                onClick = { instrumentMenuExpanded = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                border = BorderStroke(1.dp, palette.line),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Text(
                                    text = "键盘音色: $selectedInstrumentLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            DropdownMenu(
                                expanded = instrumentMenuExpanded,
                                onDismissRequest = { instrumentMenuExpanded = false },
                            ) {
                                instruments.forEach { inst ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = inst.name,
                                                fontWeight = if (inst.id == state.keyboardInstrument) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            )
                                        },
                                        onClick = {
                                            instrumentMenuExpanded = false
                                            actions.onSelectKeyboardInstrument(inst.id)
                                        },
                                    )
                                }
                            }
                        }

                        // Octave shift stepper (C2..C5 start -> up to C6/C7)
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .border(1.dp, palette.line, RoundedCornerShape(8.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { actions.onChangeStartOctave((state.startOctave - 1).coerceIn(2, 5)) },
                                enabled = state.startOctave > 2,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Text("−", fontWeight = FontWeight.Bold, color = palette.ink)
                            }
                            Text(
                                text = "C${state.startOctave}–C${state.startOctave + octaveSpan}",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.ink,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            IconButton(
                                onClick = { actions.onChangeStartOctave((state.startOctave + 1).coerceIn(2, 5)) },
                                enabled = state.startOctave < 5,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Text("+", fontWeight = FontWeight.Bold, color = palette.ink)
                            }
                        }

                        // 1-octave vs 2-octave key width toggle for phones
                        OutlinedButton(
                            onClick = { compactOneOctave = !compactOneOctave },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(1.dp, palette.line),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                text = if (compactOneOctave) "大键(1八度)" else "标准(2八度)",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.secondary,
                            )
                        }

                        // USB-MIDI connection badge + refresh
                        val midiConnected = state.midiStatus.connectedDevices.isNotEmpty()
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (midiConnected) palette.selected else palette.soft)
                                .border(
                                    1.dp,
                                    if (midiConnected) palette.accent else palette.line,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { actions.onRefreshMidi() }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Usb,
                                contentDescription = "USB-MIDI",
                                tint = if (midiConnected) palette.accent else palette.secondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = state.midiStatus.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (midiConnected) palette.ink else palette.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "刷新 MIDI 设备",
                                tint = palette.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }

                        // Recording quantization grid selector (1/2, 1/4, 1/8 beat; disabled while recording)
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface)
                                .border(1.dp, palette.line, RoundedCornerShape(8.dp))
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "量化",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.secondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            RECORDING_QUANTUM_OPTIONS.forEach { (label, quantumVal) ->
                                val selected = abs(state.recordingQuantum - quantumVal) < 1e-4
                                val enabled = !state.isRecording
                                Box(
                                    modifier = Modifier
                                        .height(26.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            when {
                                                selected && enabled -> palette.accent
                                                selected -> palette.accent.copy(alpha = 0.5f)
                                                else -> Color.Transparent
                                            },
                                        )
                                        .clickable(enabled = enabled) {
                                            actions.onChangeRecordingQuantum(quantumVal)
                                        }
                                        .padding(horizontal = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            selected -> palette.onAccent
                                            enabled -> palette.ink
                                            else -> palette.secondary.copy(alpha = 0.55f)
                                        },
                                    )
                                }
                            }
                        }

                        // Record / Stop button
                        Button(
                            onClick = {
                                if (state.isRecording) actions.onFinishRecording()
                                else actions.onStartRecording()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.isRecording) palette.error else palette.accent,
                                contentColor = if (state.isRecording) Color.White else palette.onAccent,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (state.isRecording) {
                                    "结束录制 (${state.recordedNoteCount})"
                                } else {
                                    "开始录制"
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }

                        // Export recorded MIDI button
                        OutlinedButton(
                            onClick = { actions.onExportRecordedMidi() },
                            enabled = state.hasRecordingToExport && !state.isRecording,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(
                                1.dp,
                                if (state.hasRecordingToExport && !state.isRecording) palette.accent else palette.line,
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.FileDownload,
                                contentDescription = null,
                                tint = if (state.hasRecordingToExport && !state.isRecording) palette.accent else palette.secondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "导出录制 MIDI",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.hasRecordingToExport && !state.isRecording) palette.ink else palette.secondary,
                            )
                        }
                    }

                    // Multi-touch + glissando piano keyboard canvas
                    TouchPianoKeysCanvas(
                        startOctave = state.startOctave,
                        octaveSpan = octaveSpan,
                        externalHeldPitches = state.heldPitches,
                        onNoteOn = actions.onNoteOn,
                        onNoteOff = actions.onNoteOff,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (compactHeight) 112.dp else 148.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TouchPianoKeysCanvas(
    startOctave: Int,
    octaveSpan: Int,
    externalHeldPitches: Set<Int>,
    onNoteOn: (pitch: Int, velocity: Int) -> Unit,
    onNoteOff: (pitch: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMelodyPalette.current
    val (whiteKeys, blackKeys) = remember(startOctave, octaveSpan) {
        buildPianoKeys(startOctave, octaveSpan)
    }

    val currentOnNoteOn by rememberUpdatedState(onNoteOn)
    val currentOnNoteOff by rememberUpdatedState(onNoteOff)

    // PointerId -> active MIDI pitch for smooth multi-touch and slide/glissando
    val pointerNotes = remember { mutableStateMapOf<PointerId, Int>() }

    // Ensure no stuck notes when octave/span changes or composable leaves screen
    DisposableEffect(startOctave, octaveSpan) {
        onDispose {
            val activePitches = pointerNotes.values.toSet()
            pointerNotes.clear()
            activePitches.forEach { currentOnNoteOff(it) }
        }
    }

    fun hitTestPitch(pos: Offset, canvasWidth: Float, canvasHeight: Float): Int? {
        if (canvasWidth <= 0f || canvasHeight <= 0f || whiteKeys.isEmpty()) return null
        if (pos.x < 0f || pos.x > canvasWidth || pos.y < 0f || pos.y > canvasHeight) return null

        val whiteWidth = canvasWidth / whiteKeys.size
        val blackWidth = (whiteWidth * 0.62f).coerceAtLeast(16f)
        val blackHeight = canvasHeight * 0.60f

        // Check black keys first because they overlap white keys
        if (pos.y <= blackHeight) {
            for (bk in blackKeys) {
                val left = (bk.whiteSlotIndex + 1) * whiteWidth - blackWidth / 2f
                val rect = Rect(left, 0f, left + blackWidth, blackHeight)
                if (rect.contains(pos)) {
                    return bk.pitch
                }
            }
        }

        // Then white keys
        val slotIndex = (pos.x / whiteWidth).toInt().coerceIn(0, whiteKeys.lastIndex)
        return whiteKeys[slotIndex].pitch
    }

    val localHeldPitches = pointerNotes.values.toSet()
    val allHeldPitches = externalHeldPitches + localHeldPitches

    val whiteLabelPaint = remember(palette.pianoKeyLabel) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pianoKeyLabel.toArgb()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val blackLabelPaint = remember(palette.pianoBlackKeyLabel) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pianoBlackKeyLabel.toArgb()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
        }
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.pianoKeyBorder)
            .border(1.dp, palette.pianoKeyBorder, RoundedCornerShape(8.dp))
            .pointerInput(whiteKeys, blackKeys) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()

                        for (change in event.changes) {
                            val id = change.id
                            val previousPitch = pointerNotes[id]

                            if (change.pressed) {
                                val hitPitch = hitTestPitch(change.position, w, h)
                                if (hitPitch != previousPitch) {
                                    if (previousPitch != null) {
                                        pointerNotes.remove(id)
                                        if (previousPitch !in pointerNotes.values) {
                                            currentOnNoteOff(previousPitch)
                                        }
                                    }
                                    if (hitPitch != null) {
                                        val alreadyHeld = hitPitch in pointerNotes.values
                                        pointerNotes[id] = hitPitch
                                        if (!alreadyHeld) {
                                            currentOnNoteOn(hitPitch, 100)
                                        }
                                    }
                                }
                                change.consume()
                            } else {
                                if (previousPitch != null) {
                                    pointerNotes.remove(id)
                                    if (previousPitch !in pointerNotes.values) {
                                        currentOnNoteOff(previousPitch)
                                    }
                                }
                                change.consume()
                            }
                        }
                    }
                }
            },
    ) {
        if (whiteKeys.isEmpty()) return@Canvas
        val canvasWidth = size.width
        val canvasHeight = size.height
        val whiteWidth = canvasWidth / whiteKeys.size
        val blackWidth = (whiteWidth * 0.62f).coerceAtLeast(16f)
        val blackHeight = canvasHeight * 0.60f
        val cornerPx = 5.dp.toPx()

        whiteLabelPaint.textSize = (whiteWidth * 0.30f).coerceIn(9.sp.toPx(), 12.sp.toPx())
        blackLabelPaint.textSize = (blackWidth * 0.36f).coerceIn(7.5.sp.toPx(), 10.sp.toPx())

        // Draw white keys
        for (wk in whiteKeys) {
            val left = wk.whiteSlotIndex * whiteWidth
            val isActive = wk.pitch in allHeldPitches
            val fillColor = if (isActive) palette.pianoWhiteKeyActive else palette.pianoWhiteKey
            val keyGap = 1.dp.toPx()
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(left + keyGap * 0.5f, 0f),
                size = Size((whiteWidth - keyGap).coerceAtLeast(1f), canvasHeight - 1.dp.toPx()),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
            )
            drawRoundRect(
                color = palette.pianoKeyBorder,
                topLeft = Offset(left + keyGap * 0.5f, 0f),
                size = Size((whiteWidth - keyGap).coerceAtLeast(1f), canvasHeight - 1.dp.toPx()),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = 1.dp.toPx()),
            )

            // Draw note label near bottom (always show C notes; show all when keys are wide enough)
            if (wk.pitch % 12 == 0 || whiteWidth >= 26.dp.toPx()) {
                val labelText = if (wk.pitch % 12 == 0) wk.label else NOTE_NAMES[wk.pitch % 12]
                drawContext.canvas.nativeCanvas.drawText(
                    labelText,
                    left + whiteWidth / 2f,
                    canvasHeight - 10.dp.toPx(),
                    whiteLabelPaint,
                )
            }
        }

        // Draw black keys
        for (bk in blackKeys) {
            val left = (bk.whiteSlotIndex + 1) * whiteWidth - blackWidth / 2f
            val isActive = bk.pitch in allHeldPitches
            val fillColor = if (isActive) palette.pianoBlackKeyActive else palette.pianoBlackKey
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(left, 0f),
                size = Size(blackWidth, blackHeight),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
            )
            drawRoundRect(
                color = palette.ink.copy(alpha = 0.45f),
                topLeft = Offset(left, 0f),
                size = Size(blackWidth, blackHeight),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = 1.dp.toPx()),
            )
            if (blackWidth >= 22.dp.toPx()) {
                drawContext.canvas.nativeCanvas.drawText(
                    bk.label,
                    left + blackWidth / 2f,
                    blackHeight - 8.dp.toPx(),
                    blackLabelPaint,
                )
            }
        }
    }
}
