package com.melodynotation.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.melodynotation.android.bridge.PythonBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections

class LiveNoteAudioEngine {
    companion object {
        private const val SAMPLE_RATE = 22050
        private const val MAX_CACHE_ENTRIES = 180
        private const val MAX_CONCURRENT_VOICES = 10
        private const val DEFAULT_NOTE_DURATION_SEC = 0.70
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheLock = Any()
    private val trackMutex = Mutex()

    private val pcmCache = object : LinkedHashMap<String, ByteArray>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private val activeTracks = Collections.synchronizedList(mutableListOf<AudioTrack>())

    @Volatile
    var volume: Float = 0.85f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    fun playNote(pitch: Int, instrument: String, velocity: Int = 100) {
        val clampedPitch = pitch.coerceIn(0, 127)
        val gain = ((velocity.coerceIn(1, 127) / 127f) * volume).coerceIn(0.05f, 1f)
        val key = "note:$instrument:$clampedPitch"

        val cached = synchronized(cacheLock) { pcmCache[key] }
        if (cached != null) {
            scope.launch { playPcmStatic(cached, gain) }
            return
        }

        scope.launch {
            val pcm = PythonBridge.renderSingleNotePcm(
                pitch = clampedPitch,
                instrument = instrument,
                duration = DEFAULT_NOTE_DURATION_SEC,
            )
            if (pcm.isNotEmpty()) {
                synchronized(cacheLock) {
                    pcmCache[key] = pcm
                }
                playPcmStatic(pcm, gain)
            }
        }
    }

    fun playDrumHit(sound: String, kit: String) {
        val key = "drum:$kit:$sound"
        val cached = synchronized(cacheLock) { pcmCache[key] }
        if (cached != null) {
            scope.launch { playPcmStatic(cached, volume.coerceIn(0.05f, 1f)) }
            return
        }

        scope.launch {
            val pcm = PythonBridge.renderDrumHitPcm(sound = sound, kit = kit)
            if (pcm.isNotEmpty()) {
                synchronized(cacheLock) {
                    pcmCache[key] = pcm
                }
                playPcmStatic(pcm, volume.coerceIn(0.05f, 1f))
            }
        }
    }

    fun prewarmPianoRange(startOctave: Int, instrument: String) {
        val low = ((startOctave + 1) * 12).coerceIn(24, 96)
        val high = (low + 24).coerceAtMost(108)
        scope.launch {
            for (pitch in low..high) {
                val key = "note:$instrument:$pitch"
                val exists = synchronized(cacheLock) { pcmCache.containsKey(key) }
                if (!exists) {
                    val pcm = PythonBridge.renderSingleNotePcm(
                        pitch = pitch,
                        instrument = instrument,
                        duration = DEFAULT_NOTE_DURATION_SEC,
                    )
                    if (pcm.isNotEmpty()) {
                        synchronized(cacheLock) { pcmCache[key] = pcm }
                    }
                }
            }
        }
    }

    private suspend fun playPcmStatic(pcm: ByteArray, gain: Float) {
        if (pcm.size < 4) return
        trackMutex.withLock {
            cleanupFinishedTracksLocked()
            while (activeTracks.size >= MAX_CONCURRENT_VOICES) {
                val oldest = activeTracks.removeAt(0)
                releaseTrackSafe(oldest)
            }

            try {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()

                val audioFormat = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                val track = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(pcm.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    releaseTrackSafe(track)
                    return
                }

                val written = track.write(pcm, 0, pcm.size)
                if (written <= 0) {
                    releaseTrackSafe(track)
                    return
                }

                track.setVolume(gain)
                track.play()
                activeTracks.add(track)
            } catch (_: Exception) {
                // Swallow audio hardware edge cases on emulators without audio HAL
            }
        }
    }

    private fun cleanupFinishedTracksLocked() {
        val iterator = activeTracks.iterator()
        while (iterator.hasNext()) {
            val track = iterator.next()
            val finished = try {
                track.playState == AudioTrack.PLAYSTATE_STOPPED ||
                    (track.playbackHeadPosition >= track.bufferSizeInFrames && track.bufferSizeInFrames > 0)
            } catch (_: Exception) {
                true
            }
            if (finished) {
                iterator.remove()
                releaseTrackSafe(track)
            }
        }
    }

    private fun releaseTrackSafe(track: AudioTrack) {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
    }

    fun release() {
        scope.cancel()
        synchronized(activeTracks) {
            activeTracks.forEach { releaseTrackSafe(it) }
            activeTracks.clear()
        }
        synchronized(cacheLock) {
            pcmCache.clear()
        }
    }
}
