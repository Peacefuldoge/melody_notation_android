"""MIDI export using the pure-Python Standard MIDI File writer."""
from __future__ import annotations

from pathlib import Path
from .staff import StaffScore, staff_timeline_events
from .core import Score, timeline_events
from .smf import MidiNote, MidiTrack, SimpleMidiFile

INSTRUMENTS = {
    'piano': 0, 'music_box': 10, 'guitar': 24, 'violin': 40,
    'strings': 48, 'flute': 73, 'clarinet': 71,
    'gameboy': 80,  # GM Lead 1 (square), approximate chiptune sound on MIDI devices
}


def make_midi(score: Score | StaffScore, instrument: str = 'piano') -> SimpleMidiFile:
    score.validate(strict=True)
    if instrument not in INSTRUMENTS:
        raise ValueError(f"Unknown instrument: {instrument}; choose {list(INSTRUMENTS)}")
    smf = SimpleMidiFile(initial_tempo=score.bpm)
    track = MidiTrack(program=INSTRUMENTS[instrument], name=instrument)
    timeline = staff_timeline_events if isinstance(score, StaffScore) else timeline_events
    for t, end, pitch, velocity in timeline(score):
        track.notes.append(MidiNote(velocity=velocity, pitch=pitch, start=t, end=end))
    smf.instruments.append(track)
    return smf


def export_midi(score: Score | StaffScore, path: str | Path, instrument: str = 'piano') -> Path:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    make_midi(score, instrument).write(p)
    return p
