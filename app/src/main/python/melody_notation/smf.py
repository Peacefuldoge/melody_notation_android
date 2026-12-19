"""Pure-Python Standard MIDI File (Format 1) writer for Android/Chaquopy.

Supports tempo meta events, GM program changes, channel 10 percussion (index 9),
polyphonic simultaneous notes, and per-note velocity with zero external C deps.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
import struct

# GM melodic channels (0-based), skipping channel 9 (GM percussion channel 10).
_MELODIC_CHANNELS = (0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 13, 14, 15)
_DRUM_CHANNEL = 9


def _encode_vlq(value: int) -> bytes:
    """Encode a non-negative integer as a MIDI variable-length quantity."""
    v = max(0, int(value))
    chunks = [v & 0x7F]
    v >>= 7
    while v:
        chunks.append((v & 0x7F) | 0x80)
        v >>= 7
    return bytes(reversed(chunks))


def _meta_event(meta_type: int, payload: bytes) -> bytes:
    return bytes((0xFF, meta_type & 0xFF)) + _encode_vlq(len(payload)) + payload


def _encode_track_chunk(events: list[tuple[int, int, bytes]]) -> bytes:
    """Encode sorted (tick, priority, raw_message) tuples into an MTrk chunk."""
    events_sorted = sorted(events, key=lambda item: (item[0], item[1]))
    body = bytearray()
    prev_tick = 0
    for tick, _priority, msg in events_sorted:
        delta = max(0, tick - prev_tick)
        body.extend(_encode_vlq(delta))
        body.extend(msg)
        prev_tick = tick
    # End-of-track meta event
    body.extend(b"\x00\xff\x2f\x00")
    return b"MTrk" + struct.pack(">I", len(body)) + bytes(body)


@dataclass
class MidiNote:
    velocity: int
    pitch: int
    start: float
    end: float


@dataclass
class MidiTrack:
    program: int = 0
    is_drum: bool = False
    name: str = ""
    notes: list[MidiNote] = field(default_factory=list)


class SimpleMidiFile:
    """Lightweight Standard MIDI File (Type 1) builder compatible with PrettyMIDI usage."""

    def __init__(self, initial_tempo: float = 120.0, ticks_per_beat: int = 480):
        if initial_tempo <= 0:
            raise ValueError(f"Tempo must be positive, got {initial_tempo}")
        self.initial_tempo = float(initial_tempo)
        self.ticks_per_beat = int(ticks_per_beat)
        self.instruments: list[MidiTrack] = []

    def _seconds_to_tick(self, seconds: float) -> int:
        beats = max(0.0, float(seconds)) * (self.initial_tempo / 60.0)
        return max(0, round(beats * self.ticks_per_beat))

    def to_bytes(self) -> bytes:
        chunks: list[bytes] = []

        # Track 0: tempo & time-signature meta track
        us_per_beat = max(1, min(0xFFFFFF, round(60_000_000.0 / self.initial_tempo)))
        tempo_payload = us_per_beat.to_bytes(3, "big")
        tempo_events = [(0, 0, _meta_event(0x51, tempo_payload))]
        chunks.append(_encode_track_chunk(tempo_events))

        melodic_slot = 0
        for track in self.instruments:
            if track.is_drum:
                channel = _DRUM_CHANNEL
            else:
                channel = _MELODIC_CHANNELS[melodic_slot % len(_MELODIC_CHANNELS)]
                melodic_slot += 1

            events: list[tuple[int, int, bytes]] = []
            if track.name:
                try:
                    name_bytes = track.name.encode("latin-1")
                except UnicodeEncodeError:
                    name_bytes = track.name.encode("utf-8")
                events.append((0, 0, _meta_event(0x03, name_bytes)))

            if not track.is_drum:
                prog = max(0, min(127, int(track.program)))
                events.append((0, 0, bytes((0xC0 | channel, prog))))

            for note in track.notes:
                pitch = max(0, min(127, int(note.pitch)))
                vel = max(1, min(127, int(note.velocity)))
                t_start = self._seconds_to_tick(note.start)
                t_end = max(t_start + 1, self._seconds_to_tick(note.end))
                # Priority 1 for note_off, 2 for note_on so consecutive identical
                # pitches release cleanly before re-attacking at the same tick.
                events.append((t_start, 2, bytes((0x90 | channel, pitch, vel))))
                events.append((t_end, 1, bytes((0x80 | channel, pitch, 0))))

            chunks.append(_encode_track_chunk(events))

        header = b"MThd" + struct.pack(">IHHH", 6, 1, len(chunks), self.ticks_per_beat)
        return header + b"".join(chunks)

    def write(self, path: str | Path) -> Path:
        out = Path(path)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(self.to_bytes())
        return out
