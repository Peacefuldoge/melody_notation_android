"""Offline monophonic audio-to-jianpu transcription using pure numpy + stdlib.

Uses RMS energy gating, normalized autocorrelation pitch detection with
parabolic lag interpolation, median smoothing, run segmentation, and beat
quantization aligned to the requested key, BPM, and time signature.
No external dependencies beyond numpy are required (Chaquopy-safe).
"""
from __future__ import annotations

from dataclasses import dataclass
import math
from pathlib import Path
import wave
import numpy as np

from .core import KEYS, Note, Score, text_from_score
from .editing import merge_bar_rests
from .performance import LENGTHS, VALID_QUANTUMS, pitch_to_note

SAMPLE_RATE = 22050
MIN_FREQ_HZ = 80.0
MAX_FREQ_HZ = 1100.0
FRAME_SIZE = 2048
HOP_SIZE = 512
MIN_NOTE_DURATION_SEC = 0.09
PITCH_CONTINUITY_SEMITONES = 0.65


@dataclass(frozen=True)
class DetectedSegment:
    midi_pitch: int | None  # None for rest
    start_sec: float
    end_sec: float
    confidence: float


def _read_wav_mono(wav_path: str | Path) -> tuple[np.ndarray, int]:
    path = Path(wav_path)
    if not path.is_file():
        raise FileNotFoundError(f'找不到录音文件：{path}')
    with wave.open(str(path), 'rb') as wf:
        channels = wf.getnchannels()
        sample_width = wf.getsampwidth()
        sr = wf.getframerate()
        raw = wf.readframes(wf.getnframes())
    if not raw or sr <= 0:
        return np.zeros(0, dtype=np.float32), SAMPLE_RATE
    if sample_width == 2:
        data = np.frombuffer(raw, dtype='<i2').astype(np.float32) / 32768.0
    elif sample_width == 1:
        data = (np.frombuffer(raw, dtype=np.uint8).astype(np.float32) - 128.0) / 128.0
    elif sample_width == 4:
        data = np.frombuffer(raw, dtype='<i4').astype(np.float32) / 2147483648.0
    else:
        raise ValueError(f'不支持的 WAV 位深：{sample_width * 8}-bit')
    if channels > 1:
        data = data.reshape(-1, channels).mean(axis=1)
    # Remove DC offset
    if len(data):
        data = data - float(np.mean(data))
    return data, int(sr)


def _estimate_frame_pitch(frame: np.ndarray, sr: int) -> tuple[float | None, float]:
    """Return (frequency_hz | None, confidence 0..1) via FFT autocorrelation."""
    n = len(frame)
    if n < 256:
        return None, 0.0
    windowed = frame * np.hanning(n)
    energy = float(np.dot(windowed, windowed))
    if energy <= 1e-8:
        return None, 0.0

    # Zero-padded FFT autocorrelation
    fft_size = 1 << (2 * n - 1).bit_length()
    spec = np.fft.rfft(windowed, n=fft_size)
    acf = np.fft.irfft(spec * np.conj(spec), n=fft_size)[:n]
    if acf[0] <= 1e-8:
        return None, 0.0
    acf = acf / acf[0]

    min_lag = max(2, int(sr / MAX_FREQ_HZ))
    max_lag = min(n // 2 - 1, int(sr / MIN_FREQ_HZ))
    if max_lag <= min_lag + 2:
        return None, 0.0

    search = acf[min_lag:max_lag + 1]
    # Prefer the first strong peak above 0.85 * global peak to reduce octave-down errors
    peak_val = float(np.max(search))
    if peak_val < 0.38:
        return None, peak_val

    threshold = peak_val * 0.85
    peak_idx = int(np.argmax(search))
    # Walk peaks to pick earliest clear local maximum meeting threshold
    for i in range(1, len(search) - 1):
        if search[i] >= threshold and search[i] >= search[i - 1] and search[i] >= search[i + 1]:
            peak_idx = i
            break

    lag = min_lag + peak_idx
    # Parabolic interpolation around peak lag
    if 0 < lag < len(acf) - 1:
        y0, y1, y2 = float(acf[lag - 1]), float(acf[lag]), float(acf[lag + 1])
        denom = y0 - 2.0 * y1 + y2
        if abs(denom) > 1e-9:
            delta = 0.5 * (y0 - y2) / denom
            delta = max(-0.5, min(0.5, delta))
            lag_refined = lag + delta
        else:
            lag_refined = float(lag)
    else:
        lag_refined = float(lag)

    freq = float(sr) / lag_refined
    if not MIN_FREQ_HZ <= freq <= MAX_FREQ_HZ:
        return None, peak_val
    return freq, float(max(0.0, min(1.0, peak_val)))


def _freq_to_midi_float(freq_hz: float) -> float:
    return 69.0 + 12.0 * math.log2(freq_hz / 440.0)


def _median_smooth(values: list[float | None], radius: int = 2) -> list[float | None]:
    out: list[float | None] = []
    n = len(values)
    for i in range(n):
        if values[i] is None:
            out.append(None)
            continue
        window = [
            values[j]
            for j in range(max(0, i - radius), min(n, i + radius + 1))
            if values[j] is not None
        ]
        if len(window) < 2:
            out.append(values[i])
        else:
            out.append(float(np.median(window)))
    return out


def _segment_frames(
    smoothed_midi: list[float | None],
    confidences: list[float],
    hop_sec: float,
) -> list[DetectedSegment]:
    if not smoothed_midi:
        return []

    raw_segments: list[DetectedSegment] = []
    start_idx = 0
    current_vals: list[float] = []
    current_confs: list[float] = []
    is_voiced = smoothed_midi[0] is not None
    if is_voiced and smoothed_midi[0] is not None:
        current_vals.append(smoothed_midi[0])
        current_confs.append(confidences[0])

    def flush(end_idx: int):
        if end_idx <= start_idx:
            return
        st = start_idx * hop_sec
        ed = end_idx * hop_sec
        if current_vals:
            midi_pitch = int(round(float(np.median(current_vals))))
            avg_conf = float(np.mean(current_confs)) if current_confs else 0.0
            raw_segments.append(DetectedSegment(midi_pitch, st, ed, avg_conf))
        else:
            raw_segments.append(DetectedSegment(None, st, ed, 0.0))

    for i in range(1, len(smoothed_midi)):
        val = smoothed_midi[i]
        conf = confidences[i]
        if val is None:
            if is_voiced:
                flush(i)
                start_idx = i
                current_vals = []
                current_confs = []
                is_voiced = False
        else:
            if not is_voiced:
                flush(i)
                start_idx = i
                current_vals = [val]
                current_confs = [conf]
                is_voiced = True
            else:
                ref = float(np.median(current_vals[-5:]))
                if abs(val - ref) > PITCH_CONTINUITY_SEMITONES:
                    flush(i)
                    start_idx = i
                    current_vals = [val]
                    current_confs = [conf]
                else:
                    current_vals.append(val)
                    current_confs.append(conf)
    flush(len(smoothed_midi))

    # Drop tiny noise blips and merge adjacent identical pitches
    filtered: list[DetectedSegment] = []
    for seg in raw_segments:
        dur = seg.end_sec - seg.start_sec
        if seg.midi_pitch is not None and dur < MIN_NOTE_DURATION_SEC:
            if filtered and filtered[-1].midi_pitch is None:
                prev = filtered[-1]
                filtered[-1] = DetectedSegment(None, prev.start_sec, seg.end_sec, 0.0)
            else:
                filtered.append(DetectedSegment(None, seg.start_sec, seg.end_sec, 0.0))
            continue
        if filtered and filtered[-1].midi_pitch == seg.midi_pitch:
            prev = filtered[-1]
            c = max(prev.confidence, seg.confidence)
            filtered[-1] = DetectedSegment(seg.midi_pitch, prev.start_sec, seg.end_sec, c)
        else:
            filtered.append(seg)

    # Trim leading & trailing rests
    while filtered and filtered[0].midi_pitch is None:
        filtered.pop(0)
    while filtered and filtered[-1].midi_pitch is None:
        filtered.pop()

    return filtered


def _quantize_segments_to_score(
    segments: list[DetectedSegment],
    *,
    title: str,
    key: str,
    bpm: int,
    numerator: int,
    denominator: int,
    quantum: float = 0.5,
) -> tuple[Score, int, int | None, int | None]:
    q = float(quantum)
    if q not in VALID_QUANTUMS:
        raise ValueError('量化精度仅支持 0.5、0.25 或 0.125 拍')
    score = Score(
        title=title.strip() or '听音识谱草稿',
        key=key.upper() if key.upper() in KEYS else 'C',
        bpm=max(20, min(400, int(bpm))),
        numerator=max(1, int(numerator)),
        denominator=int(denominator) if int(denominator) in (1, 2, 4, 8, 16) else 4,
        measures=[[]],
    )
    if not segments:
        score.measures = [[Note(0, beats=score.beats_per_bar, token='R')]]
        return score, 0, None, None

    beat_sec = 60.0 / score.bpm
    bar_ticks = round(score.beats_per_bar / q)
    if bar_ticks <= 0 or abs(bar_ticks * q - score.beats_per_bar) > 1e-7:
        raise ValueError('不支持的拍号或量化精度组合')

    # Shift timeline so the first voiced note starts at t = 0
    origin = segments[0].start_sec
    cursor_ticks = 0
    detected_pitches: list[int] = []

    def append_ticks(midi_pitch: int | None, ticks: int):
        nonlocal cursor_ticks
        while ticks > 0:
            bar_idx = cursor_ticks // bar_ticks
            while len(score.measures) <= bar_idx:
                score.measures.append([])
            room = bar_ticks - (cursor_ticks % bar_ticks)
            available = min(ticks, room)
            size = next(
                (
                    length
                    for length in LENGTHS
                    if round(length / q) <= available
                    and abs(round(length / q) * q - length) < 1e-7
                ),
                q,
            )
            size_ticks = round(size / q)
            if midi_pitch is None:
                score.measures[bar_idx].append(Note(0, beats=size))
            else:
                score.measures[bar_idx].append(pitch_to_note(midi_pitch, score.key, size))
            cursor_ticks += size_ticks
            ticks -= size_ticks

    min_rest_ticks = max(1, round(0.5 / q))
    for seg in segments:
        begin_tick = max(cursor_ticks, round(((seg.start_sec - origin) / beat_sec) / q))
        end_tick = max(begin_tick + 1, round(((seg.end_sec - origin) / beat_sec) / q))
        if begin_tick > cursor_ticks:
            append_ticks(None, begin_tick - cursor_ticks)
        dur_ticks = end_tick - begin_tick
        if seg.midi_pitch is not None:
            detected_pitches.append(seg.midi_pitch)
            append_ticks(seg.midi_pitch, dur_ticks)
        elif dur_ticks >= min_rest_ticks:  # Ignore tiny sub-half-beat breaths
            append_ticks(None, dur_ticks)

    remainder = cursor_ticks % bar_ticks
    if remainder:
        append_ticks(None, bar_ticks - remainder)

    score.measures = [merge_bar_rests(bar, score.beats_per_bar) for bar in score.measures if bar]
    if not score.measures:
        score.measures = [[Note(0, beats=score.beats_per_bar, token='R')]]
    score.validate(strict=True)
    p_min = min(detected_pitches) if detected_pitches else None
    p_max = max(detected_pitches) if detected_pitches else None
    return score, len(detected_pitches), p_min, p_max


def transcribe_wav_to_jianpu(
    wav_path: str | Path,
    *,
    title: str = '听音识谱草稿',
    key: str = 'C',
    bpm: int = 120,
    numerator: int = 4,
    denominator: int = 4,
    quantum: float = 0.5,
) -> dict:
    """Transcribe a monophonic WAV recording into editable .jianpu text."""
    q = float(quantum)
    if q not in VALID_QUANTUMS:
        raise ValueError('量化精度仅支持 0.5、0.25 或 0.125 拍')
    samples, sr = _read_wav_mono(wav_path)
    duration_sec = round(len(samples) / float(sr), 3) if sr > 0 else 0.0
    if len(samples) < FRAME_SIZE:
        raise ValueError('录音时间过短，请至少录制 0.5 秒以上的清晰单音旋律。')

    # Adaptive RMS gate based on peak amplitude
    peak = float(np.max(np.abs(samples)))
    if peak < 0.015:
        raise ValueError('录音音量过低，没有检测到清晰声音。请靠近麦克风重试。')

    rms_gate = max(0.01, peak * 0.14)
    hop_sec = HOP_SIZE / float(sr)

    raw_midi: list[float | None] = []
    confidences: list[float] = []
    for start in range(0, len(samples) - FRAME_SIZE + 1, HOP_SIZE):
        frame = samples[start:start + FRAME_SIZE]
        rms = float(np.sqrt(np.mean(frame * frame)))
        if rms < rms_gate:
            raw_midi.append(None)
            confidences.append(0.0)
            continue
        freq, conf = _estimate_frame_pitch(frame, sr)
        if freq is None:
            raw_midi.append(None)
            confidences.append(conf)
        else:
            raw_midi.append(_freq_to_midi_float(freq))
            confidences.append(conf)

    smoothed = _median_smooth(raw_midi, radius=2)
    segments = _segment_frames(smoothed, confidences, hop_sec)
    voiced = [s for s in segments if s.midi_pitch is not None]
    if not voiced:
        raise ValueError('未能识别出稳定的音高。请尝试放慢速度、逐个音清晰哼唱或演奏单音。')

    score, note_count, p_min, p_max = _quantize_segments_to_score(
        segments,
        title=title,
        key=key,
        bpm=bpm,
        numerator=numerator,
        denominator=denominator,
        quantum=q,
    )
    avg_conf = round(float(np.mean([s.confidence for s in voiced])), 3)
    return {
        'source_text': text_from_score(score),
        'title': score.title,
        'key': score.key,
        'bpm': score.bpm,
        'numerator': score.numerator,
        'denominator': score.denominator,
        'note_count': note_count,
        'bar_count': len(score.measures),
        'duration_sec': duration_sec,
        'pitch_min': p_min,
        'pitch_max': p_max,
        'confidence': avg_conf,
        'quantum': q,
    }
