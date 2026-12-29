package com.melodynotation.android.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.sqrt

/**
 * Simple on-device microphone recorder outputting 16-bit mono PCM WAV at 22050 Hz
 * for offline pitch-tracking transcription ("听音识谱").
 */
class MicrophoneRecorder {
    companion object {
        private const val TAG = "MicrophoneRecorder"
        const val SAMPLE_RATE = 22050
        private const val MAX_RECORD_MS = 60_000L
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @Volatile
    private var stopRequested = false
    private var recordThread: Thread? = null
    private var currentFile: File? = null

    @SuppressLint("MissingPermission")
    fun start(outputFile: File): Boolean {
        if (_isRecording.value || recordThread?.isAlive == true) return false
        _error.value = null
        outputFile.parentFile?.mkdirs()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            _error.value = "当前设备不支持 22050Hz 麦克风录音"
            return false
        }

        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 4096),
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord creation failed", t)
            _error.value = "无法打开麦克风：${t.message ?: "请检查录音权限"}"
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            _error.value = "麦克风初始化失败，请检查录音权限或重试"
            return false
        }

        currentFile = outputFile
        stopRequested = false
        _isRecording.value = true
        _elapsedMs.value = 0L
        _amplitude.value = 0f

        recordThread = Thread({
            var totalBytes = 0L
            val startTime = System.currentTimeMillis()
            val readBuf = ShortArray(1024)
            val byteBuf = ByteArray(readBuf.size * 2)

            try {
                FileOutputStream(outputFile).use { fos ->
                    // Placeholder 44-byte WAV header
                    fos.write(ByteArray(44))
                    audioRecord.startRecording()

                    while (!stopRequested) {
                        val read = audioRecord.read(readBuf, 0, readBuf.size)
                        check(read >= 0) { "AudioRecord 读取失败（$read）" }
                        if (read > 0) {
                            var sumSq = 0.0
                            for (i in 0 until read) {
                                val s = readBuf[i]
                                byteBuf[i * 2] = (s.toInt() and 0xFF).toByte()
                                byteBuf[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
                                val norm = s / 32768.0
                                sumSq += norm * norm
                            }
                            fos.write(byteBuf, 0, read * 2)
                            totalBytes += read * 2L
                            val rms = sqrt(sumSq / read).toFloat()
                            _amplitude.value = (rms * 4.5f).coerceIn(0f, 1f)
                        }
                        val elapsed = System.currentTimeMillis() - startTime
                        _elapsedMs.value = elapsed
                        if (elapsed >= MAX_RECORD_MS) {
                            stopRequested = true
                        }
                    }

                    try {
                        audioRecord.stop()
                    } catch (err: Exception) {
                        Log.w(TAG, "Could not stop audio capture", err)
                    }
                    fos.flush()
                }
                writeWavHeader(outputFile, totalBytes, SAMPLE_RATE, 1, 16)
            } catch (t: Throwable) {
                Log.e(TAG, "Recording failed", t)
                _error.value = "录音失败：${t.message ?: "未知错误"}"
            } finally {
                try {
                    audioRecord.release()
                } catch (err: Exception) {
                    Log.w(TAG, "Could not release audio capture", err)
                }
                _amplitude.value = 0f
                _isRecording.value = false
            }
        }, "MelodyMicRecorder").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun awaitStop(timeout: Long): Boolean {
        stopRequested = true
        val thread = recordThread ?: return true
        try {
            thread.join(timeout)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            _error.value = "等待录音结束被中断"
            Log.w(TAG, "Recording stop interrupted", interrupted)
            return false
        }
        if (thread.isAlive) {
            _error.value = "录音仍在结束，请稍后重试"
            Log.w(TAG, "Audio capture did not stop within $timeout ms")
            return false
        }
        recordThread = null
        return true
    }

    fun stopAndAwaitFile(): File? {
        if (!awaitStop(1500) || _error.value != null) return null
        val file = currentFile
        return if (file != null && file.isFile && file.length() > 44) file else null
    }

    fun cancel() {
        if (!awaitStop(1000)) return
        currentFile?.delete()
        currentFile = null
        _amplitude.value = 0f
        _elapsedMs.value = 0L
        _isRecording.value = false
    }

    private fun writeWavHeader(
        file: File,
        dataBytes: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8L
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val header = ByteArray(44)

        fun putAscii(offset: Int, text: String) {
            text.forEachIndexed { idx, c -> header[offset + idx] = c.code.toByte() }
        }
        fun putIntLE(offset: Int, v: Int) {
            header[offset] = (v and 0xFF).toByte()
            header[offset + 1] = ((v shr 8) and 0xFF).toByte()
            header[offset + 2] = ((v shr 16) and 0xFF).toByte()
            header[offset + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun putShortLE(offset: Int, v: Short) {
            header[offset] = (v.toInt() and 0xFF).toByte()
            header[offset + 1] = ((v.toInt() shr 8) and 0xFF).toByte()
        }

        putAscii(0, "RIFF")
        putIntLE(4, (36L + dataBytes).toInt())
        putAscii(8, "WAVE")
        putAscii(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1) // PCM
        putShortLE(22, channels.toShort())
        putIntLE(24, sampleRate)
        putIntLE(28, byteRate.toInt())
        putShortLE(32, blockAlign)
        putShortLE(34, bitsPerSample.toShort())
        putAscii(36, "data")
        putIntLE(40, dataBytes.toInt())

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }
}
