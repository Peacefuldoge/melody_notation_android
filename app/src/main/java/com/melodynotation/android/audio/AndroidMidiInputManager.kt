package com.melodynotation.android.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class MidiNoteEvent(
    val pitch: Int,
    val velocity: Int,
    val isNoteOn: Boolean,
    val timestampNanos: Long = System.nanoTime(),
)

data class MidiInputStatus(
    val supported: Boolean = false,
    val connectedDevices: List<String> = emptyList(),
    val statusText: String = "仅触屏钢琴 · 未连接外接 MIDI",
)

class AndroidMidiInputManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val midiSupported: Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)
    private val midiManager: MidiManager? =
        if (midiSupported) appContext.getSystemService(Context.MIDI_SERVICE) as? MidiManager else null

    private val openDevices = mutableMapOf<Int, MidiDevice>()
    private val openPorts = mutableMapOf<Int, List<MidiOutputPort>>()
    private val deviceNames = mutableMapOf<Int, String>()
    private var started = false

    private val _events = MutableSharedFlow<MidiNoteEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<MidiNoteEvent> = _events.asSharedFlow()

    private val _status = MutableStateFlow(
        MidiInputStatus(
            supported = midiManager != null,
            statusText = if (midiManager != null) {
                "触屏可用 · 未连接外接 MIDI 设备"
            } else {
                "当前设备不支持 Android MIDI · 可使用触屏钢琴"
            },
        )
    )
    val status: StateFlow<MidiInputStatus> = _status.asStateFlow()

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            connectDevice(device)
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            disconnectDevice(device.id)
        }
    }

    fun start() {
        if (started) return
        val manager = midiManager ?: return
        started = true
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.registerDeviceCallback(
                    MidiManager.TRANSPORT_MIDI_BYTE_STREAM,
                    { runnable -> mainHandler.post(runnable) },
                    deviceCallback,
                )
            } else {
                @Suppress("DEPRECATION")
                manager.registerDeviceCallback(deviceCallback, mainHandler)
            }
            refreshDevices()
        } catch (_: Exception) {
            _status.value = MidiInputStatus(
                supported = false,
                statusText = "MIDI 服务初始化失败 · 可使用触屏钢琴",
            )
        }
    }

    fun refreshDevices() {
        val manager = midiManager ?: return
        val infos: Collection<MidiDeviceInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
            } else {
                @Suppress("DEPRECATION")
                manager.devices.toList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        val currentIds = infos.filter { it.outputPortCount > 0 }.map { it.id }.toSet()
        val staleIds = openDevices.keys.filter { it !in currentIds }
        staleIds.forEach { disconnectDevice(it) }

        infos.filter { it.outputPortCount > 0 }.forEach { info ->
            if (!openDevices.containsKey(info.id)) {
                connectDevice(info)
            }
        }
        publishStatus()
    }

    private fun connectDevice(info: MidiDeviceInfo) {
        if (info.outputPortCount <= 0) return
        val manager = midiManager ?: return
        val label = resolveDeviceName(info)
        try {
            manager.openDevice(
                info,
                { device ->
                    if (device == null) return@openDevice
                    val ports = mutableListOf<MidiOutputPort>()
                    for (portIndex in 0 until info.outputPortCount) {
                        val port = device.openOutputPort(portIndex)
                        if (port != null) {
                            port.connect(createReceiver())
                            ports.add(port)
                        }
                    }
                    if (ports.isNotEmpty()) {
                        synchronized(this) {
                            openDevices[info.id] = device
                            openPorts[info.id] = ports
                            deviceNames[info.id] = label
                        }
                        publishStatus()
                    } else {
                        try {
                            device.close()
                        } catch (_: Exception) {
                        }
                    }
                },
                mainHandler,
            )
        } catch (_: Exception) {
        }
    }

    private fun disconnectDevice(deviceId: Int) {
        synchronized(this) {
            openPorts.remove(deviceId)?.forEach { port ->
                try {
                    port.close()
                } catch (_: Exception) {
                }
            }
            openDevices.remove(deviceId)?.let { device ->
                try {
                    device.close()
                } catch (_: Exception) {
                }
            }
            deviceNames.remove(deviceId)
        }
        publishStatus()
    }

    private fun createReceiver(): MidiReceiver = object : MidiReceiver() {
        private var runningStatus = 0

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            var i = offset
            val end = (offset + count).coerceAtMost(msg.size)
            while (i < end) {
                val raw = msg[i].toInt() and 0xFF
                // Skip single-byte real-time messages (0xF8..0xFF) without disturbing running status
                if (raw >= 0xF8) {
                    i++
                    continue
                }
                val status: Int
                if (raw and 0x80 != 0) {
                    status = raw
                    i++
                    if (status < 0xF0) {
                        runningStatus = status
                    } else {
                        runningStatus = 0
                        if (status == 0xF0) {
                            // SysEx: skip until 0xF7 or end of buffer
                            while (i < end && (msg[i].toInt() and 0xFF) != 0xF7) i++
                            if (i < end) i++
                            continue
                        } else if (status == 0xF1 || status == 0xF3) {
                            i += 1
                            continue
                        } else if (status == 0xF2) {
                            i += 2
                            continue
                        } else {
                            continue
                        }
                    }
                } else {
                    status = runningStatus
                    if (status == 0) {
                        i++
                        continue
                    }
                }

                val cmd = status and 0xF0
                when (cmd) {
                    0x80, 0x90 -> {
                        if (i + 1 >= end) break
                        val pitch = (msg[i].toInt() and 0x7F)
                        val velocity = (msg[i + 1].toInt() and 0x7F)
                        i += 2
                        val isNoteOn = (cmd == 0x90) && velocity > 0
                        _events.tryEmit(
                            MidiNoteEvent(
                                pitch = pitch,
                                velocity = if (isNoteOn) velocity else 0,
                                isNoteOn = isNoteOn,
                                timestampNanos = if (timestamp > 0L) timestamp else System.nanoTime(),
                            )
                        )
                    }
                    0xA0, 0xB0, 0xE0 -> {
                        i += 2
                    }
                    0xC0, 0xD0 -> {
                        i += 1
                    }
                    else -> {
                        i++
                    }
                }
            }
        }
    }

    private fun resolveDeviceName(info: MidiDeviceInfo): String {
        val props = info.properties
        val name = props.getString(MidiDeviceInfo.PROPERTY_NAME)
        val product = props.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
        val manufacturer = props.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER)
        return listOfNotNull(name, product, manufacturer)
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: "MIDI 设备 #${info.id}"
    }

    private fun publishStatus() {
        val connected = synchronized(this) { deviceNames.values.toList() }
        _status.value = MidiInputStatus(
            supported = midiManager != null,
            connectedDevices = connected,
            statusText = when {
                midiManager == null -> "当前设备不支持 Android MIDI · 可使用触屏钢琴"
                connected.isEmpty() -> "触屏可用 · 未连接外接 MIDI 设备"
                else -> "已连接 MIDI：${connected.joinToString(", ")}"
            },
        )
    }

    fun release() {
        if (started) {
            try {
                midiManager?.unregisterDeviceCallback(deviceCallback)
            } catch (_: Exception) {
            }
            started = false
        }
        val ids = synchronized(this) { openDevices.keys.toList() }
        ids.forEach { disconnectDevice(it) }
    }
}
