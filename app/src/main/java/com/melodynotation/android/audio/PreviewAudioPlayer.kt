package com.melodynotation.android.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val loadedFilePath: String? = null,
    val error: String? = null,
)

class PreviewAudioPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var pollJob: Job? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun setPreparing(preparing: Boolean) {
        _state.value = _state.value.copy(isPreparing = preparing, error = null)
    }

    fun playFile(filePath: String) {
        val file = File(filePath)
        if (!file.exists() || file.length() == 0L) {
            _state.value = PlaybackState(error = "音频文件不存在或为空")
            return
        }
        stopInternal(resetLoadedPath = false)
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(filePath)
                setOnCompletionListener {
                    pollJob?.cancel()
                    val duration = _state.value.durationMs
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isPaused = false,
                        isPreparing = false,
                        positionMs = duration,
                    )
                }
                setOnErrorListener { _, what, extra ->
                    pollJob?.cancel()
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isPaused = false,
                        isPreparing = false,
                        error = "音频播放失败 ($what/$extra)",
                    )
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            _state.value = PlaybackState(
                isPlaying = true,
                isPaused = false,
                isPreparing = false,
                positionMs = 0,
                durationMs = mp.duration.coerceAtLeast(0),
                loadedFilePath = filePath,
                error = null,
            )
            startPolling()
        } catch (e: Exception) {
            releasePlayer()
            _state.value = PlaybackState(
                isPlaying = false,
                isPaused = false,
                isPreparing = false,
                error = e.message ?: "音频播放初始化失败",
            )
        }
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        try {
            if (mp.isPlaying) {
                mp.pause()
                pollJob?.cancel()
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isPaused = true,
                    positionMs = mp.currentPosition.coerceAtLeast(0),
                )
            }
        } catch (_: IllegalStateException) {
            stop()
        }
    }

    fun resume() {
        val mp = mediaPlayer ?: return
        try {
            if (!mp.isPlaying) {
                mp.start()
                _state.value = _state.value.copy(
                    isPlaying = true,
                    isPaused = false,
                    error = null,
                )
                startPolling()
            }
        } catch (_: IllegalStateException) {
            val path = _state.value.loadedFilePath
            if (path != null) playFile(path)
        }
    }

    fun seekTo(positionMs: Int) {
        val mp = mediaPlayer ?: return
        val clamped = positionMs.coerceIn(0, _state.value.durationMs.coerceAtLeast(0))
        try {
            mp.seekTo(clamped)
            _state.value = _state.value.copy(positionMs = clamped)
        } catch (_: IllegalStateException) {
            // Ignore seek on unreleased/invalid state
        }
    }

    fun stop() {
        stopInternal(resetLoadedPath = true)
    }

    private fun stopInternal(resetLoadedPath: Boolean) {
        pollJob?.cancel()
        pollJob = null
        releasePlayer()
        _state.value = PlaybackState(
            isPlaying = false,
            isPaused = false,
            isPreparing = false,
            positionMs = 0,
            durationMs = 0,
            loadedFilePath = if (resetLoadedPath) null else _state.value.loadedFilePath,
            error = null,
        )
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                try {
                    if (mp.isPlaying) {
                        _state.value = _state.value.copy(
                            positionMs = mp.currentPosition.coerceAtLeast(0),
                            durationMs = mp.duration.coerceAtLeast(_state.value.durationMs),
                        )
                    } else {
                        break
                    }
                } catch (_: IllegalStateException) {
                    break
                }
                delay(80L)
            }
        }
    }

    private fun releasePlayer() {
        mediaPlayer?.let { mp ->
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.reset()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
        mediaPlayer = null
    }

    fun release() {
        stopInternal(resetLoadedPath = true)
        scope.cancel()
    }
}
