"""Core polyphonic grand-staff data model, validation, JSON I/O, and timeline expansion.

No GUI toolkit dependencies.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import json
import math
from pathlib import Path
from typing import Any

from melody_notation.core import KEYS, ORNAMENTS
from melody_notation.project_io import UnsupportedDocument, atomic_write_text


def _check_keys(data: dict, allowed: set[str]) -> None:
    extra = data.keys() - allowed
    if extra:
        raise UnsupportedDocument(f"五线谱含未知字段 {', '.join(sorted(extra))}，只读，请保留原件")


STAFF_FORMAT = "melody-staff"
STAFF_VERSION = 1

STEP_SEMITONES: dict[str, int] = {
    "C": 0,
    "D": 2,
    "E": 4,
    "F": 5,
    "G": 7,
    "A": 9,
    "B": 11,
}
VALID_CLEFS = ("treble", "bass")
VALID_DENOMINATORS = (1, 2, 4, 8, 16)


@dataclass
class StaffPitch:
    step: str
    alter: int = 0
    octave: int = 4
    tie_start: bool = False
    tie_end: bool = False

    def midi_pitch(self) -> int:
        step_u = self.step.upper() if isinstance(self.step, str) else ""
        if step_u not in STEP_SEMITONES:
            raise ValueError(f"Invalid pitch step: {self.step!r}")
        if self.alter not in (-2, -1, 0, 1, 2):
            raise ValueError(f"Invalid pitch alter: {self.alter!r}")
        pitch = 12 * (int(self.octave) + 1) + STEP_SEMITONES[step_u] + int(self.alter)
        if not 0 <= pitch <= 127:
            raise ValueError(f"Pitch out of MIDI range: {pitch}")
        return pitch

    def to_dict(self) -> dict[str, Any]:
        data: dict[str, Any] = {
            "step": self.step.upper(),
            "alter": int(self.alter),
            "octave": int(self.octave),
        }
        if self.tie_start:
            data["tie_start"] = True
        if self.tie_end:
            data["tie_end"] = True
        return data

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "StaffPitch":
        _check_keys(data, {"step", "alter", "octave", "tie_start", "tie_end"})
        return cls(
            step=str(data["step"]).upper(),
            alter=int(data.get("alter", 0)),
            octave=int(data.get("octave", 4)),
            tie_start=bool(data.get("tie_start", False)),
            tie_end=bool(data.get("tie_end", False)),
        )


def _canonical_pitches(pitches: list[StaffPitch]) -> list[StaffPitch]:
    """Deduplicate by (step, alter, octave) and sort low-to-high."""
    merged: dict[tuple[str, int, int], StaffPitch] = {}
    for p in pitches:
        key = (p.step.upper(), int(p.alter), int(p.octave))
        if key in merged:
            existing = merged[key]
            existing.tie_start = existing.tie_start or p.tie_start
            existing.tie_end = existing.tie_end or p.tie_end
        else:
            merged[key] = StaffPitch(
                step=key[0],
                alter=key[1],
                octave=key[2],
                tie_start=bool(p.tie_start),
                tie_end=bool(p.tie_end),
            )
    result = list(merged.values())
    result.sort(key=lambda p: (p.midi_pitch(), p.octave, STEP_SEMITONES[p.step], p.alter))
    return result


@dataclass
class StaffEvent:
    beats: float = 1.0
    dotted: int = 0
    pitches: list[StaffPitch] = field(default_factory=list)
    chord_symbol: str = ""
    slur_start: bool = False
    slur_end: bool = False
    ornament: str = ""

    @property
    def is_rest(self) -> bool:
        return len(self.pitches) == 0

    def to_dict(self) -> dict[str, Any]:
        pitches = _canonical_pitches(self.pitches) if self.pitches else []
        data: dict[str, Any] = {
            "beats": float(self.beats),
            "dotted": int(self.dotted),
            "pitches": [p.to_dict() for p in pitches],
        }
        if self.chord_symbol:
            data["chord_symbol"] = str(self.chord_symbol)
        if self.slur_start:
            data["slur_start"] = True
        if self.slur_end:
            data["slur_end"] = True
        if self.ornament:
            data["ornament"] = str(self.ornament)
        return data

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "StaffEvent":
        _check_keys(data, {"beats", "dotted", "pitches", "chord_symbol", "slur_start", "slur_end", "ornament"})
        return cls(
            beats=float(data.get("beats", 1.0)),
            dotted=int(data.get("dotted", 0)),
            pitches=[StaffPitch.from_dict(p) for p in data.get("pitches", [])],
            chord_symbol=str(data.get("chord_symbol", "")),
            slur_start=bool(data.get("slur_start", False)),
            slur_end=bool(data.get("slur_end", False)),
            ornament=str(data.get("ornament", "")),
        )


@dataclass
class StaffVoice:
    id: str = "v1"
    measures: list[list[StaffEvent]] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": str(self.id),
            "measures": [[ev.to_dict() for ev in bar] for bar in self.measures],
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "StaffVoice":
        _check_keys(data, {"id", "measures"})
        return cls(
            id=str(data.get("id", "v1")),
            measures=[
                [StaffEvent.from_dict(ev) for ev in bar]
                for bar in data.get("measures", [])
            ],
        )


@dataclass
class StaffPart:
    id: str
    name: str
    clef: str = "treble"
    voices: list[StaffVoice] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": str(self.id),
            "name": str(self.name),
            "clef": str(self.clef),
            "voices": [v.to_dict() for v in self.voices],
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "StaffPart":
        _check_keys(data, {"id", "name", "clef", "voices"})
        return cls(
            id=str(data["id"]),
            name=str(data.get("name", data["id"])),
            clef=str(data.get("clef", "treble")),
            voices=[StaffVoice.from_dict(v) for v in data.get("voices", [])],
        )


@dataclass
class StaffScore:
    title: str
    key: str
    bpm: int
    numerator: int
    denominator: int
    staves: list[StaffPart]
    key_changes: dict[int, str] = field(default_factory=dict)

    @property
    def beats_per_bar(self) -> float:
        return self.numerator * 4 / self.denominator

    @property
    def measure_count(self) -> int:
        if not self.staves or not self.staves[0].voices:
            return 0
        return len(self.staves[0].voices[0].measures)

    def validate(self, strict: bool = False) -> list[str]:
        issues: list[str] = []
        if not 20 <= self.bpm <= 400:
            issues.append("BPM must be 20..400")
        if not isinstance(self.key, str) or self.key.upper() not in KEYS:
            issues.append(f"Unsupported key: {self.key}")
        if self.numerator < 1:
            issues.append(f"Invalid time signature numerator: {self.numerator}")
        if self.denominator not in VALID_DENOMINATORS:
            issues.append(f"Invalid time signature denominator: {self.denominator}")
        if not self.staves:
            issues.append("Staff score has no staves")
            if strict:
                raise ValueError("; ".join(issues))
            return issues

        expected_measures = self.measure_count
        if expected_measures < 1:
            issues.append("Staff score must contain at least one measure")

        for bar_number, key_name in self.key_changes.items():
            if not isinstance(bar_number, int) or bar_number <= 1 or bar_number > expected_measures:
                issues.append(f"Invalid key change measure: {bar_number}")
            if not isinstance(key_name, str) or key_name.upper() not in KEYS:
                issues.append(f"Unsupported key change: {key_name}")

        seen_staff_ids: set[str] = set()
        for si, staff in enumerate(self.staves):
            if not staff.id:
                issues.append(f"Staff {si + 1}: empty staff id")
            elif staff.id in seen_staff_ids:
                issues.append(f"Duplicate staff id: {staff.id}")
            seen_staff_ids.add(staff.id)
            if staff.clef not in VALID_CLEFS:
                issues.append(f"Staff {staff.id}: unsupported clef {staff.clef!r}")
            if not staff.voices:
                issues.append(f"Staff {staff.id}: has no voices")
                continue

            for voice in staff.voices:
                if len(voice.measures) != expected_measures:
                    issues.append(
                        f"Staff {staff.id} voice {voice.id}: has {len(voice.measures)} measures; "
                        f"expected {expected_measures}"
                    )
                open_slur: tuple[int, int] | None = None
                for bi, bar in enumerate(voice.measures, 1):
                    if not bar:
                        issues.append(
                            f"Staff {staff.id} voice {voice.id} measure {bi}: "
                            f"0 beats; expected {self.beats_per_bar:g} beats"
                        )
                        continue
                    bar_beats = 0.0
                    for ei, ev in enumerate(bar, 1):
                        if not math.isfinite(ev.beats) or ev.beats <= 0:
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                f"beats must be > 0"
                            )
                        bar_beats += ev.beats
                        if ev.dotted not in (0, 1, 2):
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                f"dotted must be 0, 1, or 2"
                            )
                        if ev.ornament not in ORNAMENTS:
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                f"unsupported ornament {ev.ornament!r}"
                            )
                        if ev.is_rest and ev.ornament:
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                f"rest cannot carry an ornament"
                            )
                        if ev.slur_start:
                            if ev.is_rest:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                    f"a rest cannot start a slur"
                                )
                            if open_slur is not None:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                    f"nested slurs are unsupported"
                                )
                            open_slur = (bi, ei)
                        if open_slur is not None and ev.is_rest:
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                f"a slur cannot contain a rest"
                            )
                        if ev.slur_end:
                            if ev.is_rest:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                    f"a rest cannot end a slur"
                                )
                            if open_slur is None:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                    f"slur end without start"
                                )
                            elif open_slur == (bi, ei):
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei}: "
                                    f"slur needs at least two events"
                                )
                            open_slur = None
                        for pi, p in enumerate(ev.pitches, 1):
                            if not isinstance(p.step, str) or p.step.upper() not in STEP_SEMITONES:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei} pitch {pi}: "
                                    f"invalid step {p.step!r}"
                                )
                                continue
                            if p.alter not in (-2, -1, 0, 1, 2):
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei} pitch {pi}: "
                                    f"invalid alter {p.alter!r}"
                                )
                                continue
                            if not 0 <= p.octave <= 8:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei} pitch {pi}: "
                                    f"octave out of range 0..8: {p.octave}"
                                )
                                continue
                            try:
                                p.midi_pitch()
                            except ValueError as exc:
                                issues.append(
                                    f"Staff {staff.id} voice {voice.id} measure {bi} event {ei} pitch {pi}: {exc}"
                                )
                    if self.denominator in VALID_DENOMINATORS and self.numerator >= 1:
                        if abs(bar_beats - self.beats_per_bar) > 1e-5:
                            issues.append(
                                f"Staff {staff.id} voice {voice.id} measure {bi}: "
                                f"{bar_beats:g} beats; expected {self.beats_per_bar:g} beats"
                            )
                if open_slur is not None:
                    issues.append(
                        f"Staff {staff.id} voice {voice.id}: unclosed slur starting at "
                        f"measure {open_slur[0]} event {open_slur[1]}"
                    )

        if strict and issues:
            raise ValueError("; ".join(issues))
        return issues

    def to_dict(self) -> dict[str, Any]:
        return {
            "format": STAFF_FORMAT,
            "version": STAFF_VERSION,
            "title": str(self.title),
            "key": str(self.key),
            "bpm": int(self.bpm),
            "numerator": int(self.numerator),
            "denominator": int(self.denominator),
            "key_changes": {str(k): v for k, v in sorted(self.key_changes.items())},
            "staves": [s.to_dict() for s in self.staves],
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any], strict: bool = True) -> "StaffScore":
        _check_keys(data, {"format", "version", "title", "key", "bpm", "numerator", "denominator", "key_changes", "staves"})
        if data.get("format") != STAFF_FORMAT:
            raise ValueError(f"Unsupported staff format: {data.get('format')!r}")
        if data.get("version") != STAFF_VERSION:
            raise UnsupportedDocument(f"不支持五线谱版本 {data.get('version')!r}，只读，请保留原件")
        if any(len(part.get("voices", [])) > 1 for part in data.get("staves", [])):
            raise UnsupportedDocument("每谱表多个独立声部暂不支持，只读，请保留原件")
        raw_kc = data.get("key_changes", {})
        key_changes = {int(k): str(v) for k, v in raw_kc.items()}
        score = cls(
            title=str(data.get("title", "新五线谱")),
            key=str(data.get("key", "C")),
            bpm=int(data.get("bpm", 120)),
            numerator=int(data.get("numerator", 4)),
            denominator=int(data.get("denominator", 4)),
            staves=[StaffPart.from_dict(s) for s in data.get("staves", [])],
            key_changes=key_changes,
        )
        score.validate(strict=strict)
        return score

    def save(self, path: str | Path) -> Path:
        self.validate(strict=True)
        out = Path(path)
        if out.exists():
            type(self).load(out, strict=False)
        return atomic_write_text(out, json.dumps(self.to_dict(), ensure_ascii=False, indent=2))

    @classmethod
    def load(cls, path: str | Path, strict: bool = True) -> "StaffScore":
        raw = json.loads(Path(path).read_text(encoding="utf-8"))
        return cls.from_dict(raw, strict=strict)


def _whole_rest_measures(bars: int, beats_per_bar: float) -> list[list[StaffEvent]]:
    return [[StaffEvent(beats=float(beats_per_bar), pitches=[])] for _ in range(bars)]


def default_staff_score(
    title: str = "新五线谱",
    layout: str = "grand",
    bars: int = 4,
    key: str = "C",
    bpm: int = 120,
    numerator: int = 4,
    denominator: int = 4,
) -> StaffScore:
    if layout not in ("grand", "treble", "bass"):
        raise ValueError(f"Unsupported staff layout: {layout!r}; expected 'grand', 'treble', or 'bass'")
    if bars < 1:
        raise ValueError(f"bars must be >= 1, got {bars}")
    beats_per_bar = numerator * 4 / denominator
    staves: list[StaffPart] = []
    if layout in ("grand", "treble"):
        staves.append(
            StaffPart(
                id="treble",
                name="高音谱表",
                clef="treble",
                voices=[StaffVoice(id="v1", measures=_whole_rest_measures(bars, beats_per_bar))],
            )
        )
    if layout in ("grand", "bass"):
        staves.append(
            StaffPart(
                id="bass",
                name="低音谱表",
                clef="bass",
                voices=[StaffVoice(id="v1", measures=_whole_rest_measures(bars, beats_per_bar))],
            )
        )
    score = StaffScore(
        title=title,
        key=key,
        bpm=bpm,
        numerator=numerator,
        denominator=denominator,
        staves=staves,
    )
    score.validate(strict=True)
    return score


def _emit_note_with_ornament(
    out: list[tuple[float, float, int, int]],
    start: float,
    duration: float,
    midi: int,
    ornament: str,
    beats: float,
) -> None:
    gate = 0.55 if ornament == "staccato" else (0.96 if ornament == "tenuto" else 0.93)
    velocity = 116 if ornament == "accent" else 92
    upper = min(127, midi + 2)
    lower = max(0, midi - 2)
    if ornament == "tr":
        count = max(2, min(64, round(beats * 8)))
        pitches = [midi if i % 2 == 0 else upper for i in range(count)]
        portions = [duration / count] * count
    elif ornament in ("mordent", "lower_mordent"):
        middle = upper if ornament == "mordent" else lower
        quick = duration * 0.125
        pitches = [midi, middle, midi]
        portions = [quick, quick, duration - 2 * quick]
    elif ornament == "turn":
        pitches = [upper, midi, lower, midi]
        portions = [duration * 0.2, duration * 0.2, duration * 0.2, duration * 0.4]
    elif ornament == "tremolo":
        count = max(2, min(64, round(beats * 8)))
        pitches = [midi] * count
        portions = [duration / count] * count
    else:
        pitches = [midi]
        portions = [duration]

    offset = 0.0
    for sub_pitch, length in zip(pitches, portions):
        out.append((start + offset, start + offset + length * gate, sub_pitch, velocity))
        offset += length


def staff_timeline_events(
    score: StaffScore, speed: float = 1.0
) -> list[tuple[float, float, int, int]]:
    """Expand a StaffScore into polyphonic (start_sec, end_sec, midi_pitch, velocity) events.

    Handles per-pitch partial-chord ties across beats and barlines so tied tones
    merge into one continuous held note while untied tones release and re-attack.
    """
    if not 0.25 <= speed <= 4.0:
        raise ValueError("Playback speed must be between 0.25 and 4.0")
    seconds_per_beat = 60.0 / (score.bpm * speed)
    events: list[tuple[float, float, int, int]] = []

    for staff in score.staves:
        for voice in staff.voices:
            pos = 0.0
            # midi -> {"start": float, "end_raw": float, "ornament": str, "beats": float}
            active_ties: dict[int, dict[str, Any]] = {}

            def _flush_tie(midi_key: int) -> None:
                info = active_ties.pop(midi_key)
                total_dur = info["end_raw"] - info["start"]
                _emit_note_with_ornament(
                    events,
                    info["start"],
                    total_dur,
                    midi_key,
                    info["ornament"],
                    info["beats"],
                )

            for bar in voice.measures:
                for ev in bar:
                    duration = ev.beats * seconds_per_beat
                    if ev.is_rest:
                        for mk in list(active_ties):
                            _flush_tie(mk)
                        pos += duration
                        continue

                    # Identify which active ties are actually continued by this event
                    continued_midis = {
                        p.midi_pitch() for p in ev.pitches if p.tie_end and p.midi_pitch() in active_ties
                    }
                    # Flush any active tie that is NOT continued here
                    for mk in list(active_ties):
                        if mk not in continued_midis:
                            _flush_tie(mk)

                    for p in ev.pitches:
                        midi = p.midi_pitch()
                        if p.tie_end and midi in active_ties:
                            info = active_ties[midi]
                            info["end_raw"] = pos + duration
                            info["beats"] += ev.beats
                            if not p.tie_start:
                                _flush_tie(midi)
                        elif p.tie_start:
                            active_ties[midi] = {
                                "start": pos,
                                "end_raw": pos + duration,
                                "ornament": ev.ornament,
                                "beats": ev.beats,
                            }
                        else:
                            _emit_note_with_ornament(
                                events,
                                pos,
                                duration,
                                midi,
                                ev.ornament,
                                ev.beats,
                            )
                    pos += duration

            # Flush any remaining dangling ties at end of voice
            for mk in list(active_ties):
                _flush_tie(mk)

    events.sort(key=lambda item: (item[0], item[2], item[1]))
    return events
