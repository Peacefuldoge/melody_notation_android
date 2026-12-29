"""Harmony chord builder and `.jianpu` -> `.staff` converter.

No GUI toolkit dependencies.
"""
from __future__ import annotations

from copy import deepcopy
from functools import lru_cache
import json
from pathlib import Path
import re
from typing import Any

from melody_notation.core import KEYS, SCALE, Score
from melody_notation.staff import (
    STEP_SEMITONES,
    StaffEvent,
    StaffPart,
    StaffPitch,
    StaffScore,
    StaffVoice,
)
from melody_notation.staff_editing import DIATONIC_STEPS, merge_bar_rests

_CHORDS_JSON = Path(__file__).parent / "harmony" / "chords.json"
_ROOT_RE = re.compile(r"^([A-Ga-g])([#b]?)$")

# Diatonic major-scale spellings for all supported keys (key_upper -> 7 (step, alter) tuples)
_MAJOR_SCALE_SPELLING: dict[str, tuple[tuple[str, int], ...]] = {
    "C":  (("C", 0), ("D", 0), ("E", 0), ("F", 0), ("G", 0), ("A", 0), ("B", 0)),
    "G":  (("G", 0), ("A", 0), ("B", 0), ("C", 0), ("D", 0), ("E", 0), ("F", 1)),
    "D":  (("D", 0), ("E", 0), ("F", 1), ("G", 0), ("A", 0), ("B", 0), ("C", 1)),
    "A":  (("A", 0), ("B", 0), ("C", 1), ("D", 0), ("E", 0), ("F", 1), ("G", 1)),
    "E":  (("E", 0), ("F", 1), ("G", 1), ("A", 0), ("B", 0), ("C", 1), ("D", 1)),
    "B":  (("B", 0), ("C", 1), ("D", 1), ("E", 0), ("F", 1), ("G", 1), ("A", 1)),
    "F#": (("F", 1), ("G", 1), ("A", 1), ("B", 0), ("C", 1), ("D", 1), ("E", 1)),
    "C#": (("C", 1), ("D", 1), ("E", 1), ("F", 1), ("G", 1), ("A", 1), ("B", 1)),
    "F":  (("F", 0), ("G", 0), ("A", 0), ("B", -1), ("C", 0), ("D", 0), ("E", 0)),
    "BB": (("B", -1), ("C", 0), ("D", 0), ("E", -1), ("F", 0), ("G", 0), ("A", 0)),
    "EB": (("E", -1), ("F", 0), ("G", 0), ("A", -1), ("B", -1), ("C", 0), ("D", 0)),
    "AB": (("A", -1), ("B", -1), ("C", 0), ("D", -1), ("E", -1), ("F", 0), ("G", 0)),
    "DB": (("D", -1), ("E", -1), ("F", 0), ("G", -1), ("A", -1), ("B", -1), ("C", 0)),
    "GB": (("G", -1), ("A", -1), ("B", -1), ("C", -1), ("D", -1), ("E", -1), ("F", 0)),
    # Practical enharmonic fallbacks for rare sharp keys in KEYS
    "D#": (("E", -1), ("F", 0), ("G", 0), ("A", -1), ("B", -1), ("C", 0), ("D", 0)),
    "G#": (("A", -1), ("B", -1), ("C", 0), ("D", -1), ("E", -1), ("F", 0), ("G", 0)),
    "A#": (("B", -1), ("C", 0), ("D", 0), ("E", -1), ("F", 0), ("G", 0), ("A", 0)),
}

_FLAT_KEYS = {"F", "BB", "EB", "AB", "DB", "GB"}

_SHARP_CHROMATIC: tuple[tuple[str, int], ...] = (
    ("C", 0), ("C", 1), ("D", 0), ("D", 1), ("E", 0), ("F", 0),
    ("F", 1), ("G", 0), ("G", 1), ("A", 0), ("A", 1), ("B", 0),
)
_FLAT_CHROMATIC: tuple[tuple[str, int], ...] = (
    ("C", 0), ("D", -1), ("D", 0), ("E", -1), ("E", 0), ("F", 0),
    ("G", -1), ("G", 0), ("A", -1), ("A", 0), ("B", -1), ("B", 0),
)

_QUALITY_ALIASES: dict[str, str] = {
    "major": "maj",
    "minor": "m",
    "min": "m",
    "dom7": "7",
    "M7": "maj7",
    "m7b5": "m7b5",
    "dim7": "dim7",
}


@lru_cache(maxsize=1)
def _load_chords_data() -> tuple[dict[str, Any], ...]:
    raw = json.loads(_CHORDS_JSON.read_text(encoding="utf-8"))
    return tuple(raw["chords"])


def list_chord_qualities() -> list[dict[str, Any]]:
    """Return chord quality definitions loaded from `src/harmony/chords.json`."""
    return [deepcopy(item) for item in _load_chords_data()]


def _parse_root(root: str) -> tuple[str, int]:
    m = _ROOT_RE.fullmatch(root.strip())
    if not m:
        raise ValueError(f"Invalid chord root: {root!r}; examples: C, F#, Bb")
    step = m.group(1).upper()
    acc_str = m.group(2)
    alter = 1 if acc_str == "#" else (-1 if acc_str == "b" else 0)
    return step, alter


def pitch_from_midi(midi: int, key: str = "C") -> StaffPitch:
    """Spell a MIDI pitch number (0..127) using key-aware diatonic spelling."""
    if not 0 <= int(midi) <= 127:
        raise ValueError(f"MIDI pitch out of range 0..127: {midi}")
    midi = int(midi)
    key_u = key.upper()
    if key_u not in KEYS:
        raise ValueError(f"Unsupported key: {key!r}")

    pc = midi % 12
    # Prefer a diatonic spelling belonging to the key's major scale when available
    scale_map = _MAJOR_SCALE_SPELLING.get(key_u, _MAJOR_SCALE_SPELLING["C"])
    for step, alter in scale_map:
        if (STEP_SEMITONES[step] + alter) % 12 == pc:
            octave = (midi - STEP_SEMITONES[step] - alter) // 12 - 1
            if 0 <= octave <= 8:
                return StaffPitch(step=step, alter=alter, octave=octave)

    table = _FLAT_CHROMATIC if key_u in _FLAT_KEYS else _SHARP_CHROMATIC
    step, alter = table[pc]
    octave = (midi - STEP_SEMITONES[step] - alter) // 12 - 1
    return StaffPitch(step=step, alter=alter, octave=octave)


def _find_chord_def(quality: str) -> dict[str, Any]:
    q = _QUALITY_ALIASES.get(quality.strip(), quality.strip())
    for item in _load_chords_data():
        if item["type"] == q:
            return item
    raise ValueError(f"Unsupported chord quality: {quality!r}")


def build_chord_pitches(
    root: str,
    quality: str,
    octave: int = 4,
    inversion: int = 0,
) -> list[StaffPitch]:
    """Build enharmonically spelled `StaffPitch` list for a chord and inversion."""
    if inversion < 0:
        raise ValueError(f"inversion must be >= 0, got {inversion}")
    root_step, root_alter = _parse_root(root)
    chord_def = _find_chord_def(quality)
    root_letter_idx = DIATONIC_STEPS.index(root_step)
    root_midi = 12 * (int(octave) + 1) + STEP_SEMITONES[root_step] + root_alter

    notes_c: list[str] = chord_def["notes_C"]
    semitones: list[int] = chord_def["semitones_from_root"]

    pitches: list[StaffPitch] = []
    for ref_note, semi in zip(notes_c, semitones):
        target_midi = root_midi + int(semi)
        if not 0 <= target_midi <= 127:
            raise ValueError(f"Chord tone MIDI out of range: {target_midi}")
        ref_letter = ref_note[0].upper()
        letter_offset = DIATONIC_STEPS.index(ref_letter)  # C=0, D=1, E=2, F=3, G=4, A=5, B=6
        target_step = DIATONIC_STEPS[(root_letter_idx + letter_offset) % 7]
        step_semi = STEP_SEMITONES[target_step]
        # Solve 12*(oct+1) + step_semi + alter = target_midi with |alter| minimized
        est_oct = round((target_midi - step_semi) / 12) - 1
        alter = target_midi - (12 * (est_oct + 1) + step_semi)
        if -2 <= alter <= 2 and 0 <= est_oct <= 8:
            pitches.append(StaffPitch(step=target_step, alter=alter, octave=est_oct))
        else:
            pitches.append(pitch_from_midi(target_midi, key=root if root.upper() in KEYS else "C"))

    for _ in range(inversion):
        lowest = pitches.pop(0)
        raised = StaffPitch(
            step=lowest.step,
            alter=lowest.alter,
            octave=lowest.octave + 1,
        )
        raised.midi_pitch()
        pitches.append(raised)

    return pitches


def split_chord_two_hands(
    root: str,
    quality: str,
    bass_octave: int = 3,
    treble_octave: int = 4,
    inversion: int = 0,
) -> tuple[list[StaffPitch], list[StaffPitch]]:
    """Split a chord into `(treble_pitches, bass_pitches)` for grand-staff accompaniment."""
    treble = build_chord_pitches(root, quality, octave=treble_octave, inversion=inversion)
    bass_full = build_chord_pitches(root, quality, octave=bass_octave, inversion=inversion)
    bass_note = bass_full[0]
    if bass_note.octave > bass_octave and bass_note.octave > 1:
        bass_note = StaffPitch(
            step=bass_note.step,
            alter=bass_note.alter,
            octave=bass_note.octave - 1,
        )
    return treble, [bass_note]


def _spell_jianpu_note(degree: int, octave: int, accidental: int, key: str) -> StaffPitch:
    key_u = key.upper()
    key_offset = KEYS.get(key_u)
    if key_offset is None:
        raise ValueError(f"Unsupported key: {key!r}")
    midi = 60 + key_offset + SCALE[degree - 1] + 12 * octave + accidental
    if not 0 <= midi <= 127:
        raise ValueError(f"Converted MIDI pitch out of range: {midi}")

    scale_map = _MAJOR_SCALE_SPELLING.get(key_u, _MAJOR_SCALE_SPELLING["C"])
    step, key_alter = scale_map[degree - 1]
    total_alter = key_alter + accidental
    if -2 <= total_alter <= 2:
        oct_num = (midi - STEP_SEMITONES[step] - total_alter) // 12 - 1
        if 0 <= oct_num <= 8:
            return StaffPitch(step=step, alter=total_alter, octave=oct_num)
    return pitch_from_midi(midi, key=key)


def jianpu_to_staff(score: Score) -> StaffScore:
    """Convert a monophonic `.jianpu` `Score` into a grand-staff `StaffScore`.

    - Never mutates the input `Score`.
    - Pads incomplete draft bars with trailing rests so the fixed-bar invariant holds.
    - Honors `key_changes` for key-aware diatonic spelling after modulations.
    - Generates a matching number of whole-rest measures in the bass staff.
    """
    bpb = float(score.beats_per_bar)
    treble_measures: list[list[StaffEvent]] = []
    bass_measures: list[list[StaffEvent]] = []

    source_measures = score.measures if score.measures else [[]]
    current_key = score.key

    for bar_idx, bar in enumerate(source_measures, 1):
        total = sum(note.beats for note in bar)
        if total > bpb + 1e-6:
            raise ValueError(f"第 {bar_idx} 小节有 {total:g} 拍，超出 {bpb:g} 拍，请先整理小节")
        current_key = score.key_changes.get(bar_idx, current_key)
        events: list[StaffEvent] = []
        used_beats = 0.0

        for n in bar:
            remaining = round(bpb - used_beats, 6)
            if remaining <= 1e-6:
                break
            ev_beats = min(float(n.beats), remaining)
            if n.degree == 0:
                events.append(StaffEvent(beats=ev_beats, dotted=n.dotted, pitches=[]))
            else:
                pitch = _spell_jianpu_note(n.degree, n.octave, n.accidental, current_key)
                events.append(
                    StaffEvent(
                        beats=ev_beats,
                        dotted=n.dotted,
                        pitches=[pitch],
                        slur_start=n.slur_start,
                        slur_end=n.slur_end,
                        ornament=n.ornament,
                    )
                )
            used_beats = round(used_beats + ev_beats, 6)

        if used_beats < bpb - 1e-5:
            events.append(StaffEvent(beats=round(bpb - used_beats, 6), pitches=[]))

        treble_measures.append(merge_bar_rests(events))
        bass_measures.append([StaffEvent(beats=bpb, pitches=[])])

    valid_kc = {
        int(k): str(v)
        for k, v in score.key_changes.items()
        if 2 <= int(k) <= len(treble_measures)
    }
    staff = StaffScore(
        title=score.title,
        key=score.key,
        bpm=int(score.bpm),
        numerator=int(score.numerator),
        denominator=int(score.denominator),
        staves=[
            StaffPart(
                id="treble",
                name="高音谱表",
                clef="treble",
                voices=[StaffVoice(id="v1", measures=treble_measures)],
            ),
            StaffPart(
                id="bass",
                name="低音谱表",
                clef="bass",
                voices=[StaffVoice(id="v1", measures=bass_measures)],
            ),
        ],
        key_changes=valid_kc,
    )
    staff.validate(strict=True)
    return staff
