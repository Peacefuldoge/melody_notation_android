"""Real-time keyboard/MIDI performance capture and editable jianpu transcription.

Time-accurate polyphonic MIDI is kept separately from the monophonic notation
projection, so transcribing a melody never silently destroys chord recordings.
This module has no Qt, pretty_midi, or audio-device dependency.
"""
from __future__ import annotations

from copy import deepcopy
from dataclasses import dataclass
from pathlib import Path
from time import perf_counter
from typing import Callable

from .core import KEYS, SCALE, Note, Score
from .staff import VALID_DENOMINATORS, StaffEvent, StaffPitch, StaffScore
from .staff_convert import pitch_from_midi
from .staff_editing import merge_bar_rests as merge_staff_bar_rests
from .editing import merge_bar_rests
from .midi import INSTRUMENTS
from .smf import MidiNote, MidiTrack, SimpleMidiFile

# These lengths can be rendered by text_from_score without extensions.
LENGTHS = (4.0, 3.0, 2.0, 1.75, 1.5, 1.0, .875, .75, .5, .375, .25, .125)
_STAFF_DURATIONS: tuple[tuple[float, int], ...] = (
    (4.0, 0),
    (3.0, 1),
    (2.0, 0),
    (1.5, 1),
    (1.0, 0),
    (0.75, 1),
    (0.5, 0),
    (0.375, 1),
    (0.25, 0),
    (0.125, 0),
)
VALID_QUANTUMS = (0.5, 0.25, 0.125)
DEFAULT_KEYS = {
    'A': 60, 'W': 61, 'S': 62, 'E': 63, 'D': 64, 'F': 65, 'T': 66,
    'G': 67, 'Y': 68, 'H': 69, 'U': 70, 'J': 71, 'K': 72, 'O': 73,
    'L': 74, 'P': 75, ';': 76, "'": 77, ']': 78, '\\': 79,
}
MIN_PITCH, MAX_PITCH = 48, 96


def normalized_key(key: str) -> str:
    """Use a single printable physical key label, without modifiers."""
    if not isinstance(key, str) or len(key) != 1 or not key.isprintable() or key.isspace():
        raise ValueError('键位须为一个可打印的字符（不支持组合快捷键）')
    return key.upper()


def validate_mapping(mapping: dict[str, int], *, min_pitch: int = MIN_PITCH,
                     max_pitch: int = MAX_PITCH) -> dict[str, int]:
    result = {}
    pitches = set()
    for key, pitch in mapping.items():
        name = normalized_key(key)
        pitch = int(pitch)
        if name in result or pitch in pitches:
            raise ValueError('不能重复分配同一个键位或琴键')
        if not min_pitch <= pitch <= max_pitch:
            raise ValueError('键位超出可演奏的钢琴范围')
        result[name] = pitch
        pitches.add(pitch)
    return result


def pitch_to_note(pitch: int, key: str = 'C', beats: float = 1.0) -> Note:
    """Find a diatonic degree and optional accidental matching exact MIDI pitch."""
    if not 0 <= pitch <= 127:
        raise ValueError('Invalid MIDI pitch')
    base = 60 + KEYS[key.upper()]
    candidates = []
    for octave in range(-6, 6):
        for degree, semitone in enumerate(SCALE, 1):
            for accidental in (0, 1, -1):
                if base + 12 * octave + semitone + accidental == pitch:
                    candidates.append((abs(accidental), accidental < 0, abs(octave),
                                       degree, octave, accidental))
    if not candidates:
        raise ValueError(f'MIDI pitch {pitch} is not notatable')
    _, _, _, degree, octave, accidental = min(candidates)
    return Note(degree=degree, octave=octave, accidental=accidental, beats=beats)


@dataclass(frozen=True)
class PerformedNote:
    pitch: int
    velocity: int
    start: float
    end: float
    source: str = 'keyboard'


class PerformanceSession:
    """Record note on/off at monotonic timestamps; project onto score per event."""

    def __init__(self, base: Score | StaffScore, *, quantum: float = .25,
                 clock: Callable[[], float] = perf_counter):
        q = float(quantum)
        if q not in VALID_QUANTUMS:
            raise ValueError('Recording grid quantum must be 0.5, 0.25 or 0.125 beats')
        self.base = deepcopy(base)
        self.quantum = q
        self.clock = clock
        self.origin = None
        self.active: dict[tuple[str, int], tuple[int, float]] = {}
        self.notes: list[PerformedNote] = []

    def note_on(self, pitch: int, velocity: int = 90, source: str = 'keyboard',
                now: float | None = None) -> bool:
        if not 0 <= pitch <= 127:
            return False
        if velocity <= 0:
            return self.note_off(pitch, source, now)
        stamp = self.clock() if now is None else now
        if self.origin is None:
            self.origin = stamp
        k = (source, pitch)
        if k in self.active:
            self.note_off(pitch, source, stamp)
        self.active[k] = (min(127, max(1, int(velocity))), max(0., stamp - self.origin))
        return True

    def note_off(self, pitch: int, source: str = 'keyboard',
                 now: float | None = None) -> bool:
        k = (source, pitch)
        v = self.active.pop(k, None)
        if v is None:
            return False
        stamp = self.clock() if now is None else now
        self.notes.append(PerformedNote(
            pitch, v[0], v[1], max(v[1] + .025, stamp - self.origin), source))
        return True

    def finish(self, now: float | None = None) -> None:
        for source, pitch in list(self.active):
            self.note_off(pitch, source, now)

    def all_notes(self, *, include_active: bool = True, now: float | None = None) -> list[PerformedNote]:
        notes = list(self.notes)
        if include_active and self.origin is not None:
            t = (self.clock() if now is None else now) - self.origin
            for (source, pitch), (vel, start) in self.active.items():
                notes.append(PerformedNote(pitch, vel, start, max(start + .025, t), source))
        return sorted(notes, key=lambda n: (n.start, n.pitch, n.end))

    def notation(self, *, include_active: bool = True, now: float | None = None) -> Score:
        """Project recorded performance into editable, single-voice notation."""
        score = deepcopy(self.base)
        played = self.all_notes(include_active=include_active, now=now)
        if not played:
            return score
        beat_seconds = 60.0 / score.bpm
        bar_size = score.beats_per_bar

        melody = []
        for event in played:
            if melody and event.start - melody[-1].start < .020:
                continue
            melody.append(event)
        quantum = self.quantum
        if quantum == .25 and any(
            .020 <= b.start - a.start < beat_seconds * .25
            for a, b in zip(melody, melody[1:])
        ):
            quantum = .125
        bar_ticks = round(bar_size / quantum)
        if bar_ticks <= 0 or abs(bar_ticks * quantum - bar_size) > 1e-7:
            raise ValueError('Time signature cannot be expressed on the recording grid')

        if score.measures and any(score.measures[-1]):
            score.measures.append([])
        if not score.measures:
            score.measures = [[]]
        start_bar = len(score.measures) - 1
        cursor_ticks = 0

        def insert(pitch: int | None, ticks: int):
            nonlocal cursor_ticks
            while ticks > 0:
                current_bar = start_bar + cursor_ticks // bar_ticks
                while len(score.measures) <= current_bar:
                    score.measures.append([])
                room = bar_ticks - cursor_ticks % bar_ticks
                available = min(ticks, room)
                size = next((length for length in LENGTHS
                             if round(length / quantum) <= available
                             and abs(round(length / quantum) * quantum - length) < 1e-7),
                            quantum)
                size_ticks = round(size / quantum)
                current_key = score.key
                for number, new_key in sorted(score.key_changes.items()):
                    if number <= current_bar + 1:
                        current_key = new_key
                note = pitch_to_note(pitch, current_key, size) if pitch is not None else Note(0, beats=size)
                score.measures[current_bar].append(note)
                cursor_ticks += size_ticks
                ticks -= size_ticks

        events = []
        last_tick = -1
        for event in melody:
            ideal_tick = round((event.start / beat_seconds) / quantum)
            begin_tick = max(last_tick + 1, ideal_tick)
            last_tick = begin_tick
            end_tick = max(begin_tick + 1, round((event.end / beat_seconds) / quantum))
            events.append((begin_tick, end_tick, event))

        close_gap = min(.15, beat_seconds * .30)
        for i, (begin, end, event) in enumerate(events):
            if i + 1 < len(events):
                next_begin, _, next_event = events[i + 1]
                end = min(end, next_begin)
                if next_event.start - event.end <= close_gap:
                    end = next_begin
            end = max(begin + 1, end)
            if begin > cursor_ticks:
                insert(None, begin - cursor_ticks)
            insert(event.pitch, end - begin)
        remainder = cursor_ticks % bar_ticks
        if remainder:
            insert(None, bar_ticks - remainder)
        for bi in range(start_bar, len(score.measures)):
            score.measures[bi] = merge_bar_rests(score.measures[bi], bar_size)
        score.validate(strict=True)
        return score

    def staff_measures(
        self,
        key: str = 'C',
        bpm: int = 120,
        numerator: int = 4,
        denominator: int = 4,
        split_grand_staff: bool = True,
        split_midi: int = 60,
        *,
        include_active: bool = True,
        now: float | None = None,
    ) -> tuple[list[list[StaffEvent]], list[list[StaffEvent]]]:
        """Quantize recorded notes into rest-filled `(treble_measures, bass_measures)`.

        Simultaneous quantized notes are grouped into polyphonic `StaffEvent` chords
        spelled via `pitch_from_midi()`. When `split_grand_staff=True`, notes with
        `pitch < split_midi` route to bass and `pitch >= split_midi` route to treble;
        otherwise all notes route to treble and bass is rest-filled to match.
        """
        if not 20 <= int(bpm) <= 400:
            raise ValueError('BPM must be 20..400')
        if not isinstance(key, str) or key.upper() not in KEYS:
            raise ValueError(f'Unsupported key: {key!r}')
        if numerator < 1 or denominator not in VALID_DENOMINATORS:
            raise ValueError(f'Invalid time signature: {numerator}/{denominator}')

        beats_per_bar = numerator * 4 / denominator
        quantum = self.quantum
        bar_ticks = round(beats_per_bar / quantum)
        if bar_ticks <= 0 or abs(bar_ticks * quantum - beats_per_bar) > 1e-7:
            raise ValueError('Time signature cannot be expressed on the recording grid')

        played = self.all_notes(include_active=include_active, now=now)
        if not played:
            return [], []

        beat_seconds = 60.0 / float(bpm)
        if split_grand_staff:
            treble_notes = [n for n in played if n.pitch >= split_midi]
            bass_notes = [n for n in played if n.pitch < split_midi]
        else:
            treble_notes = list(played)
            bass_notes = []

        def _quantize_staff(staff_notes: list[PerformedNote]) -> list[list[StaffEvent]]:
            if not staff_notes:
                return []
            starts: dict[int, dict[int, int]] = {}
            boundaries = {0}
            for note in staff_notes:
                start_tick = max(0, round((note.start / beat_seconds) / quantum))
                end_tick = max(start_tick + 1, round((note.end / beat_seconds) / quantum))
                attacks = starts.setdefault(start_tick, {})
                attacks[note.pitch] = max(attacks.get(note.pitch, 0), end_tick)
                boundaries.update((start_tick, end_tick))

            measures: list[list[StaffEvent]] = []
            cursor_tick = 0

            def _emit_rest(ticks: int) -> None:
                nonlocal cursor_tick
                while ticks > 0:
                    bar_idx = cursor_tick // bar_ticks
                    while len(measures) <= bar_idx:
                        measures.append([])
                    room = bar_ticks - (cursor_tick % bar_ticks)
                    chunk = min(ticks, room)
                    measures[bar_idx].append(
                        StaffEvent(beats=round(chunk * quantum, 6), pitches=[])
                    )
                    cursor_tick += chunk
                    ticks -= chunk

            # Split at every attack and release, then at barlines and notation
            # boundaries. Each pitch keeps its own attack and release throughout.
            active: dict[int, tuple[int, int]] = {}
            ticks = sorted(boundaries)
            for start, stop in zip(ticks, ticks[1:]):
                active = {m: span for m, span in active.items() if span[1] > start}
                for midi, release in starts.get(start, {}).items():
                    # Multiple input devices can overlap on the same key.
                    if midi in active:
                        release = max(release, active[midi][1])
                    active[midi] = (start, release)
                if not active:
                    _emit_rest(stop - start)
                    continue

                while cursor_tick < stop:
                    bar_idx, offset = divmod(cursor_tick, bar_ticks)
                    while len(measures) <= bar_idx:
                        measures.append([])
                    room = min(stop - cursor_tick, bar_ticks - offset)
                    for dur, dots in _STAFF_DURATIONS:
                        dur_ticks = round(dur / quantum)
                        if dur_ticks <= room and abs(dur_ticks * quantum - dur) < 1e-7:
                            break
                    else:
                        dur, dots, dur_ticks = quantum, 0, 1
                    next_tick = cursor_tick + dur_ticks
                    reattacks = starts.get(next_tick, {})
                    pitches: list[StaffPitch] = []
                    for midi, (attack, release) in sorted(active.items()):
                        pitch = pitch_from_midi(midi, key)
                        pitch.tie_end = attack < cursor_tick
                        pitch.tie_start = release > next_tick and midi not in reattacks
                        pitches.append(pitch)
                    measures[bar_idx].append(
                        StaffEvent(beats=dur, dotted=dots, pitches=pitches)
                    )
                    cursor_tick = next_tick

            remainder = cursor_tick % bar_ticks
            if remainder:
                _emit_rest(bar_ticks - remainder)
            return measures

        treble_measures = _quantize_staff(treble_notes)
        bass_measures = _quantize_staff(bass_notes)

        total_bars = max(len(treble_measures), len(bass_measures), 1)
        while len(treble_measures) < total_bars:
            treble_measures.append([StaffEvent(beats=beats_per_bar, pitches=[])])
        while len(bass_measures) < total_bars:
            bass_measures.append([StaffEvent(beats=beats_per_bar, pitches=[])])

        treble_measures = [merge_staff_bar_rests(bar) for bar in treble_measures]
        bass_measures = [merge_staff_bar_rests(bar) for bar in bass_measures]
        return treble_measures, bass_measures

    def export_midi(self, path, instrument: str = 'piano', now: float | None = None):
        """Export original timing, velocities and all simultaneous MIDI notes."""
        if instrument not in INSTRUMENTS:
            raise ValueError(f'Unsupported instrument: {instrument}')
        smf = SimpleMidiFile(initial_tempo=self.base.bpm)
        inst = MidiTrack(program=INSTRUMENTS[instrument], name=instrument)
        for item in self.all_notes(now=now):
            inst.notes.append(MidiNote(
                velocity=item.velocity, pitch=item.pitch, start=item.start, end=item.end))
        smf.instruments.append(inst)
        out = Path(path)
        out.parent.mkdir(parents=True, exist_ok=True)
        smf.write(out)
        return out
