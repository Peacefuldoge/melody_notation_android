"""Shared rhythm diagnostics for the desktop and embedded score editors."""
from __future__ import annotations

from math import isfinite
from typing import NamedTuple

from .core import Score


class BeatStatus(NamedTuple):
    actual: float
    capacity: float
    remaining: float
    status: str


def measure_status(score: Score, bar: int) -> BeatStatus:
    """Describe a one-based bar, distinguishing a blank canvas from a full rest."""
    if not 1 <= bar <= len(score.measures):
        raise IndexError(f'Measure {bar} out of range (1..{len(score.measures)})')
    notes = score.measures[bar - 1]
    capacity = float(score.beats_per_bar)
    actual = round(sum((note.beats for note in notes), 0.0), 6)
    remaining = round(capacity - actual, 6)
    if not notes:
        status = 'empty'
    elif abs(remaining) <= 1e-5:
        status = 'ok'
    else:
        status = 'short' if remaining > 0 else 'over'
    return BeatStatus(actual, capacity, remaining, status)


def check_grid(beats: float) -> None:
    """Repacking only has tokens down to an eighth of a quarter-note beat."""
    if not isfinite(beats) or abs(beats * 8 - round(beats * 8)) > 1e-5:
        raise ValueError('时值无法用 1/8 拍网格准确表示，已保留原谱')


def check_reflow(score: Score) -> None:
    if score.beats_per_bar <= 0:
        raise ValueError('小节拍数必须为正数')
    for bar in score.measures:
        for note in bar:
            if note.beats <= 0:
                raise ValueError('音符时值必须为正数')
            check_grid(note.beats)


def restore_extended_ornaments(score: Score) -> None:
    """Place the ornament on the note head, before any standalone extension dashes."""
    for bar in score.measures:
        for note in bar:
            if note.ornament and note.beats >= 2 and note.beats == int(note.beats):
                accidental = {-1: 'b', 0: '', 1: '#'}[note.accidental]
                octave = "'" * note.octave + ',' * -note.octave
                note.token = (f'{accidental}{note.degree}{octave}{{{note.ornament}}}'
                              + ' -' * (int(note.beats) - 1))
