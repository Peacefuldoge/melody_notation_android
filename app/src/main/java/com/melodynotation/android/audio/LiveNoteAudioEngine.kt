package com.melodynotation.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Low-latency, always-ready polyphonic synthesizer + single MODE_STREAM AudioTrack mixer.
 *
 * Replaces the old per-note MODE_STATIC + PERFORMANCE_MODE_LOW_LATENCY + Chaquopy path,
 * which silently failed on devices where static low-latency AudioTrack or Python bytes
 * bridging returned empty/uninitialized tracks.
 */
class LiveNoteAudioEngine {
    companion object {
        private const val TAG = "LiveNoteAudioEngine"
        private const val SAMPLE_RATE = 22050
        private const val MAX_CONCURRENT_VOICES = 16
        private const val DEFAULT_NOTE_DURATION_SEC = 0.72f
        private const val MIX_CHUNK_FRAMES = 256
    }

    private class ActiveVoice(
        val samples: FloatArray,
        var position: Int = 0,
        val gain: Float = 1f,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val noteCache = ConcurrentHashMap<String, FloatArray>()
    private val drumCache = ConcurrentHashMap<String, FloatArray>()
    private val activeVoices = CopyOnWriteArrayList<ActiveVoice>()

    @Volatile
    private var released = false

    @Volatile
    var volume: Float = 0.90f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    private val mixerLock = Object()
    private var mixerThread: Thread? = null

    init {
        startMixerIfNeeded()
    }

    fun playNote(pitch: Int, instrument: String, velocity: Int = 100) {
        if (released) return
        val clampedPitch = pitch.coerceIn(0, 127)
        val normInst = if (instrument.isBlank()) "piano" else instrument
        val gain = ((velocity.coerceIn(1, 127) / 127f) * volume).coerceIn(0.08f, 1f)
        val key = "$normInst:$clampedPitch"

        val samples = noteCache.getOrPut(key) {
            synthesizeNote(clampedPitch, normInst, DEFAULT_NOTE_DURATION_SEC)
        }
        enqueueVoice(samples, gain)
    }

    fun playDrumHit(sound: String, kit: String) {
        if (released) return
        val normSound = if (sound.isBlank()) "kick" else sound
        val normKit = if (kit.isBlank()) "acoustic" else kit
        val key = "$normKit:$normSound"

        val samples = drumCache.getOrPut(key) {
            synthesizeDrum(normSound, normKit)
        }
        enqueueVoice(samples, volume.coerceIn(0.10f, 1f))
    }

    fun prewarmPianoRange(startOctave: Int, instrument: String) {
        if (released) return
        val low = ((startOctave + 1) * 12).coerceIn(24, 96)
        val high = (low + 24).coerceAtMost(108)
        val normInst = if (instrument.isBlank()) "piano" else instrument
        scope.launch {
            for (pitch in low..high) {
                if (released) break
                val key = "$normInst:$pitch"
                noteCache.getOrPut(key) {
                    synthesizeNote(pitch, normInst, DEFAULT_NOTE_DURATION_SEC)
                }
            }
        }
    }

    private fun enqueueVoice(samples: FloatArray, gain: Float) {
        if (samples.isEmpty()) return
        startMixerIfNeeded()
        while (activeVoices.size >= MAX_CONCURRENT_VOICES) {
            try {
                activeVoices.removeAt(0)
            } catch (_: Exception) {
                break
            }
        }
        activeVoices.add(ActiveVoice(samples, 0, gain))
        synchronized(mixerLock) {
            mixerLock.notifyAll()
        }
    }

    private fun startMixerIfNeeded() {
        synchronized(mixerLock) {
            if (released || mixerThread?.isAlive == true) return
            val thread = Thread({ runMixerLoop() }, "MelodyLiveAudioMixer").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY
            }
            mixerThread = thread
            thread.start()
        }
    }

    private fun createStreamTrack(): AudioTrack? {
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufferBytes = if (minBuf > 0) {
                maxOf(minBuf, MIX_CHUNK_FRAMES * 2 * 4)
            } else {
                MIX_CHUNK_FRAMES * 2 * 8
            }

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "AudioTrack failed to initialize (state=${track.state})")
                track.release()
                null
            } else {
                track.play()
                track
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create AudioTrack", t)
            null
        }
    }

    private fun runMixerLoop() {
        var track: AudioTrack? = null
        val mixFloat = FloatArray(MIX_CHUNK_FRAMES)
        val outShort = ShortArray(MIX_CHUNK_FRAMES)

        try {
            while (!released) {
                if (activeVoices.isEmpty()) {
                    synchronized(mixerLock) {
                        if (!released && activeVoices.isEmpty()) {
                            mixerLock.wait(250)
                        }
                    }
                    continue
                }

                if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                    track?.release()
                    track = createStreamTrack()
                    if (track == null) {
                        activeVoices.clear()
                        synchronized(mixerLock) {
                            mixerLock.wait(400)
                        }
                        continue
                    }
                }

                mixFloat.fill(0f)
                val finished = mutableListOf<ActiveVoice>()

                for (voice in activeVoices) {
                    val remaining = voice.samples.size - voice.position
                    if (remaining <= 0) {
                        finished.add(voice)
                        continue
                    }
                    val count = min(MIX_CHUNK_FRAMES, remaining)
                    val src = voice.samples
                    val g = voice.gain
                    var pos = voice.position
                    for (i in 0 until count) {
                        mixFloat[i] += src[pos + i] * g
                    }
                    pos += count
                    voice.position = pos
                    if (pos >= src.size) {
                        finished.add(voice)
                    }
                }

                if (finished.isNotEmpty()) {
                    activeVoices.removeAll(finished.toSet())
                }

                for (i in 0 until MIX_CHUNK_FRAMES) {
                    val shaped = tanh(mixFloat[i] * 1.15).toFloat()
                    val sample = (shaped * 31000f).toInt().coerceIn(-32767, 32767)
                    outShort[i] = sample.toShort()
                }

                val written = try {
                    track.write(outShort, 0, MIX_CHUNK_FRAMES)
                } catch (t: Throwable) {
                    Log.e(TAG, "AudioTrack write failed", t)
                    -1
                }
                if (written < 0) {
                    try {
                        track.stop()
                    } catch (_: Exception) {
                    }
                    try {
                        track.release()
                    } catch (_: Exception) {
                    }
                    track = null
                }
            }
        } catch (_: InterruptedException) {
            // Normal shutdown
        } finally {
            if (track != null) {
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
        }
    }

    private fun synthesizeNote(midi: Int, instrument: String, holdSec: Float): FloatArray {
        val sr = SAMPLE_RATE.toDouble()
        val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)

        val (attack, decay, sustain, release, damping) = when (instrument) {
            "gameboy" -> doubleArrayOf(0.003, 0.02, 0.72, 0.07, 0.9)
            "flute" -> doubleArrayOf(0.04, 0.09, 0.82, 0.16, 0.08)
            "clarinet" -> doubleArrayOf(0.025, 0.08, 0.80, 0.15, 0.10)
            "violin", "strings" -> doubleArrayOf(0.055, 0.11, 0.84, 0.22, 0.08)
            "music_box" -> doubleArrayOf(0.002, 0.08, 0.50, 0.30, 1.9)
            "guitar" -> doubleArrayOf(0.003, 0.11, 0.62, 0.24, 1.25)
            else -> doubleArrayOf(0.003, 0.12, 0.72, 0.28, 0.85) // piano
        }

        val holdN = maxOf(1, (holdSec * sr).toInt())
        val relN = maxOf(1, (release * sr).toInt())
        val total = holdN + relN
        val out = FloatArray(total)
        val rng = Random(midi * 31 + instrument.hashCode())
        var lowpass = 0.0

        val twoPiHzOverSr = 2.0 * PI * hz / sr

        for (i in 0 until total) {
            val t = i / sr
            val env: Double = if (i < holdN) {
                val aN = maxOf(1, (attack * sr).toInt())
                val dN = maxOf(1, (decay * sr).toInt())
                var e = when {
                    i < aN -> i.toDouble() / aN
                    i < aN + dN -> 1.0 + (sustain - 1.0) * ((i - aN).toDouble() / dN)
                    else -> sustain
                }
                if (damping > 0.0) {
                    e *= exp(-damping * t)
                }
                e
            } else {
                val rt = (i - holdN + 1).toDouble() / relN
                val baseEnd = sustain * exp(-damping * holdSec)
                baseEnd * exp(-5.5 * rt) * (1.0 - rt)
            }

            val phase = twoPiHzOverSr * i
            val raw: Double = when (instrument) {
                "gameboy" -> {
                    val p = (hz * t) % 1.0
                    val pulse = if (p < 0.25) 1.0 else -1.0
                    val tri = sin(2.0 * PI * p)
                    (0.76 * pulse + 0.24 * tri) * 0.42
                }
                "flute" -> {
                    val vib = 0.0012 * sin(2.0 * PI * 5.2 * t)
                    val p = phase * (1.0 + vib)
                    val breath = (rng.nextDouble() - 0.5) * 0.05
                    (sin(p) + 0.14 * sin(2.0 * p) + 0.05 * sin(3.0 * p) + breath) * 0.58
                }
                "clarinet" -> {
                    (sin(phase) + 0.34 * sin(3.0 * phase) + 0.18 * sin(5.0 * phase)) * 0.46
                }
                "violin", "strings" -> {
                    val vib = 0.0018 * sin(2.0 * PI * 5.3 * t)
                    val p = phase * (1.0 + vib)
                    (sin(p) + 0.5 * sin(2.0 * p) + 0.3 * sin(3.0 * p) + 0.18 * sin(4.0 * p) + 0.1 * sin(5.0 * p)) * 0.38
                }
                "music_box" -> {
                    (sin(phase) + 0.42 * sin(3.99 * phase) + 0.18 * sin(6.01 * phase) + 0.10 * sin(8.0 * phase)) * 0.48
                }
                "guitar" -> {
                    val pluck = (rng.nextDouble() - 0.5) * 0.22 * exp(-t * 36.0)
                    (sin(phase) + 0.45 * sin(2.0 * phase) + 0.24 * sin(3.0 * phase) + 0.12 * sin(4.0 * phase) + pluck) * 0.46
                }
                else -> {
                    // Rich warm piano: detuned unison strings + soft body harmonics + hammer transient
                    val s1 = sin(phase) + 0.42 * sin(2.0 * phase) + 0.22 * sin(3.0 * phase) + 0.10 * sin(4.0 * phase) + 0.05 * sin(5.0 * phase)
                    val s2 = sin(phase * 1.0018) + 0.30 * sin(2.0 * phase * 0.9983)
                    val hammer = (rng.nextDouble() - 0.5) * 0.18 * exp(-t * 48.0)
                    (0.55 * s1 + 0.25 * s2 + hammer) * 0.56
                }
            }

            // Gentle one-pole smoothing to prevent harsh aliasing
            val cutoff = if (instrument == "gameboy") 0.85 else 0.58
            lowpass += cutoff * (raw - lowpass)
            out[i] = (lowpass * env).toFloat()
        }
        return out
    }

    private fun synthesizeDrum(voice: String, kit: String): FloatArray {
        val sr = SAMPLE_RATE.toDouble()
        val n = (0.28 * sr).toInt()
        val out = FloatArray(n)
        val rng = Random(voice.hashCode() * 17 + kit.hashCode())
        var phase = 0.0
        var prevNoise = 0.0

        for (i in 0 until n) {
            val t = i / sr
            val attack = min(1.0, t / 0.002)
            val sample = when (voice) {
                "kick" -> {
                    val fStart = if (kit == "electronic") 160.0 else 138.0
                    val fEnd = if (kit == "electronic") 46.0 else 52.0
                    val freq = fStart * exp(-t * 34.0) + fEnd
                    phase += 2.0 * PI * freq / sr
                    val decayRate = if (kit == "electronic") 9.0 else 14.0
                    val w = sin(phase) * exp(-t * decayRate)
                    if (kit == "gameboy") (if (w >= 0.0) 0.7 else -0.7) * exp(-t * 18.0) else w * 0.92
                }
                "snare" -> {
                    val noise = rng.nextDouble() * 2.0 - 1.0
                    val decayRate = if (kit == "electronic") 16.0 else 21.0
                    val body = sin(2.0 * PI * (if (kit == "electronic") 175.0 else 205.0) * t)
                    if (kit == "gameboy") {
                        (if (noise + 0.2 * body >= 0.0) 0.6 else -0.6) * exp(-t * 24.0)
                    } else {
                        (0.68 * noise + 0.34 * body) * exp(-t * decayRate) * 0.78
                    }
                }
                else -> {
                    // hihat
                    val noise = rng.nextDouble() * 2.0 - 1.0
                    val hp = noise - prevNoise
                    prevNoise = noise
                    val decayRate = if (kit == "electronic") 52.0 else 65.0
                    if (kit == "gameboy") {
                        (if (hp >= 0.0) 0.5 else -0.5) * exp(-t * 55.0)
                    } else {
                        hp * exp(-t * decayRate) * 0.55
                    }
                }
            }
            out[i] = (sample * attack).toFloat()
        }
        return out
    }

    fun release() {
        released = true
        activeVoices.clear()
        synchronized(mixerLock) {
            mixerLock.notifyAll()
            mixerThread?.interrupt()
            mixerThread = null
        }
        scope.cancel()
        noteCache.clear()
        drumCache.clear()
    }
}
