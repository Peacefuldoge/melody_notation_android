"""Pure-Python + NumPy 16-bit PCM WAV writer for Android/Chaquopy.

Replaces soundfile/libsndfile so only numpy is needed at runtime.
"""
from __future__ import annotations

from pathlib import Path
import wave
import numpy as np


def float_to_pcm16_bytes(samples: np.ndarray) -> bytes:
    """Convert float audio array in [-1.0, 1.0] to little-endian 16-bit PCM bytes."""
    arr = np.asarray(samples, dtype=np.float32)
    if arr.size == 0:
        return b""
    clipped = np.clip(arr, -1.0, 1.0)
    pcm = np.round(clipped * 32767.0).astype("<i2")
    return pcm.tobytes()


def write_wav_pcm16(path: str | Path, samples: np.ndarray, sample_rate: int = 22050) -> Path:
    """Write mono (1D) or multi-channel (2D) float samples as 16-bit PCM WAV."""
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    arr = np.asarray(samples, dtype=np.float32)
    if arr.ndim == 1:
        channels = 1
    elif arr.ndim == 2:
        channels = int(arr.shape[1])
    else:
        raise ValueError(f"Expected 1D or 2D audio array, got shape {arr.shape}")
    pcm_bytes = float_to_pcm16_bytes(arr)
    with wave.open(str(out), "wb") as wf:
        wf.setnchannels(channels)
        wf.setsampwidth(2)
        wf.setframerate(int(sample_rate))
        wf.writeframes(pcm_bytes)
    return out
