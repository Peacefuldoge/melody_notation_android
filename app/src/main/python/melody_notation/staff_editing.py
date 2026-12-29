"""Rest-filled fixed-bar editing engine for `.staff` scores.

All public editing functions return a new immutable copy of `StaffScore` and
preserve the fixed-bar invariant (`sum(e.beats) == score.beats_per_bar`).

No GUI toolkit dependencies.
"""
from __future__ import annotations

from copy import deepcopy

from melody_notation.staff import (
    STEP_SEMITONES,
    StaffEvent,
    StaffPitch,
    StaffScore,
    StaffVoice,
)

DIATONIC_STEPS = ("C", "D", "E", "F", "G", "A", "B")
_STANDARD_REST_DURATIONS: tuple[tuple[float, int], ...] = (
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
_EPS = 1e-6


def _split_rest_duration(total: float) -> list[StaffEvent]:
    """Break a positive rest duration into clean standard rest values."""
    rem = round(float(total), 6)
    result: list[StaffEvent] = []
    while rem > _EPS:
        matched = False
        for dur, dots in _STANDARD_REST_DURATIONS:
            if rem + _EPS >= dur:
                result.append(StaffEvent(beats=dur, dotted=dots, pitches=[]))
                rem = round(rem - dur, 6)
                matched = True
                break
        if not matched:
            result.append(StaffEvent(beats=rem, dotted=0, pitches=[]))
            break
    return result


def merge_bar_rests(events: list[StaffEvent]) -> list[StaffEvent]:
    """Coalesce adjacent rests in a measure into clean standard rest durations."""
    merged: list[StaffEvent] = []
    pending_rest = 0.0
    for ev in events:
        if ev.beats <= _EPS:
            continue
        if ev.is_rest:
            pending_rest = round(pending_rest + ev.beats, 6)
        else:
            if pending_rest > _EPS:
                merged.extend(_split_rest_duration(pending_rest))
                pending_rest = 0.0
            merged.append(deepcopy(ev))
    if pending_rest > _EPS:
        merged.extend(_split_rest_duration(pending_rest))
    return merged


def event_at_beat(events: list[StaffEvent], beat: float) -> tuple[int, float] | None:
    """Return `(event_index, event_start_beat)` for the event covering `beat`, or `None`."""
    if beat < -_EPS:
        return None
    pos = 0.0
    for idx, ev in enumerate(events):
        end = pos + ev.beats
        if pos - _EPS <= beat < end - _EPS:
            return (idx, round(pos, 6))
        pos = end
    return None


def _get_bar(
    score: StaffScore, staff_index: int, measure_index: int, voice_index: int = 0
) -> list[StaffEvent]:
    if not 0 <= staff_index < len(score.staves):
        raise IndexError(f"staff_index out of range: {staff_index}")
    staff = score.staves[staff_index]
    if not 0 <= voice_index < len(staff.voices):
        raise IndexError(f"voice_index out of range: {voice_index}")
    voice = staff.voices[voice_index]
    if not 0 <= measure_index < len(voice.measures):
        raise IndexError(f"measure_index out of range: {measure_index}")
    return voice.measures[measure_index]


def _dotted_for_beats(beats: float) -> int:
    for dur, dots in _STANDARD_REST_DURATIONS:
        if abs(beats - dur) <= _EPS:
            return dots
    return 0


def _sort_dedup_pitches(pitches: list[StaffPitch]) -> list[StaffPitch]:
    seen: dict[tuple[str, int, int], StaffPitch] = {}
    for p in pitches:
        key = (p.step.upper(), int(p.alter), int(p.octave))
        if key not in seen:
            seen[key] = StaffPitch(
                step=key[0],
                alter=key[1],
                octave=key[2],
                tie_start=p.tie_start,
                tie_end=p.tie_end,
            )
    result = list(seen.values())
    result.sort(key=lambda p: (p.midi_pitch(), p.octave, STEP_SEMITONES[p.step], p.alter))
    return result


def sanitize_voice_slurs(voice: StaffVoice) -> None:
    """Clear any orphaned, nested, single-event, or rest-interrupted slurs in a voice."""
    open_start: StaffEvent | None = None
    for bar in voice.measures:
        for ev in bar:
            if ev.is_rest:
                ev.slur_start = False
                ev.slur_end = False
                if open_start is not None:
                    open_start.slur_start = False
                    open_start = None
                continue
            if ev.slur_start and ev.slur_end:
                if open_start is not None:
                    ev.slur_start = False
                    open_start = None
                else:
                    ev.slur_start = False
                    ev.slur_end = False
                continue
            if ev.slur_start:
                if open_start is not None:
                    open_start.slur_start = False
                open_start = ev
            elif ev.slur_end:
                if open_start is None:
                    ev.slur_end = False
                else:
                    open_start = None
    if open_start is not None:
        open_start.slur_start = False


def place_event(
    score: StaffScore,
    staff_index: int,
    measure_index: int,
    beat: float,
    event: StaffEvent,
    voice_index: int = 0,
) -> StaffScore:
    """Place `event` at `beat` in the specified measure, splitting rests and clamping overflow.

    If `beat + event.beats` exceeds `score.beats_per_bar`, the placed event is clamped
    to the remaining beats in the bar so the fixed-bar invariant always holds.
    """
    if event.beats <= _EPS:
        raise ValueError(f"Event beats must be > 0, got {event.beats}")
    bpb = score.beats_per_bar
    if beat < -_EPS or beat >= bpb - _EPS:
        raise ValueError(f"Beat {beat} out of range for measure length {bpb}")
    beat = max(0.0, round(float(beat), 6))
    insert_end = min(round(beat + float(event.beats), 6), round(bpb, 6))
    actual_beats = round(insert_end - beat, 6)
    if actual_beats <= _EPS:
        raise ValueError("No remaining beats in measure at requested beat")

    out = deepcopy(score)
    bar = _get_bar(out, staff_index, measure_index, voice_index)

    new_event = deepcopy(event)
    if abs(actual_beats - event.beats) > _EPS:
        new_event.beats = actual_beats
        new_event.dotted = _dotted_for_beats(actual_beats)
    else:
        new_event.beats = actual_beats
    if new_event.pitches:
        new_event.pitches = _sort_dedup_pitches(new_event.pitches)

    rebuilt: list[StaffEvent] = []
    inserted = False
    pos = 0.0
    for existing in bar:
        s = round(pos, 6)
        e = round(pos + existing.beats, 6)
        pos = e

        if e <= beat + _EPS:
            rebuilt.append(existing)
            continue

        if s >= insert_end - _EPS:
            if not inserted:
                rebuilt.append(new_event)
                inserted = True
            rebuilt.append(existing)
            continue

        # Overlapping [beat, insert_end]
        if s < beat - _EPS:
            prefix_beats = round(beat - s, 6)
            if existing.is_rest:
                rebuilt.append(StaffEvent(beats=prefix_beats, pitches=[]))
            else:
                prefix = deepcopy(existing)
                prefix.beats = prefix_beats
                prefix.dotted = _dotted_for_beats(prefix_beats)
                rebuilt.append(prefix)

        if not inserted:
            rebuilt.append(new_event)
            inserted = True

        if e > insert_end + _EPS:
            suffix_beats = round(e - insert_end, 6)
            rebuilt.append(StaffEvent(beats=suffix_beats, pitches=[]))

    if not inserted:
        rebuilt.append(new_event)

    out.staves[staff_index].voices[voice_index].measures[measure_index] = merge_bar_rests(rebuilt)
    if not event.slur_start and not event.slur_end:
        sanitize_voice_slurs(out.staves[staff_index].voices[voice_index])
    return out


def toggle_chord_pitch(
    score: StaffScore,
    staff_index: int,
    measure_index: int,
    event_index: int,
    pitch: StaffPitch,
    voice_index: int = 0,
) -> StaffScore:
    """Add `pitch` to the target event's chord, or remove it if already present.

    If removing the last pitch of an event, the event becomes a rest and
    adjacent rests are merged.
    """
    out = deepcopy(score)
    bar = _get_bar(out, staff_index, measure_index, voice_index)
    if not 0 <= event_index < len(bar):
        raise IndexError(f"event_index out of range: {event_index}")

    ev = bar[event_index]
    target_key = (pitch.step.upper(), int(pitch.alter), int(pitch.octave))
    existing_keys = [(p.step.upper(), int(p.alter), int(p.octave)) for p in ev.pitches]
    if target_key in existing_keys:
        ev.pitches = [
            p for p in ev.pitches
            if (p.step.upper(), int(p.alter), int(p.octave)) != target_key
        ]
        if not ev.pitches:
            ev.chord_symbol = ""
            ev.ornament = ""
            ev.slur_start = False
            ev.slur_end = False
            out.staves[staff_index].voices[voice_index].measures[measure_index] = merge_bar_rests(bar)
            sanitize_voice_slurs(out.staves[staff_index].voices[voice_index])
    else:
        ev.pitches.append(deepcopy(pitch))
        ev.pitches = _sort_dedup_pitches(ev.pitches)
    return out


def delete_event(
    score: StaffScore,
    staff_index: int,
    measure_index: int,
    event_index: int,
    voice_index: int = 0,
) -> StaffScore:
    """Replace `bar[event_index]` with a rest of equal duration and merge adjacent rests."""
    out = deepcopy(score)
    bar = _get_bar(out, staff_index, measure_index, voice_index)
    if not 0 <= event_index < len(bar):
        raise IndexError(f"event_index out of range: {event_index}")
    dur = bar[event_index].beats
    bar[event_index] = StaffEvent(beats=dur, pitches=[])
    out.staves[staff_index].voices[voice_index].measures[measure_index] = merge_bar_rests(bar)
    sanitize_voice_slurs(out.staves[staff_index].voices[voice_index])
    return out


def delete_pitch(
    score: StaffScore,
    staff_index: int,
    measure_index: int,
    event_index: int,
    pitch_index: int,
    voice_index: int = 0,
) -> StaffScore:
    """Remove `ev.pitches[pitch_index]`; if no pitches remain, turn into rest and merge rests."""
    out = deepcopy(score)
    bar = _get_bar(out, staff_index, measure_index, voice_index)
    if not 0 <= event_index < len(bar):
        raise IndexError(f"event_index out of range: {event_index}")
    ev = bar[event_index]
    if not 0 <= pitch_index < len(ev.pitches):
        raise IndexError(f"pitch_index out of range: {pitch_index}")
    ev.pitches.pop(pitch_index)
    if not ev.pitches:
        ev.chord_symbol = ""
        ev.ornament = ""
        ev.slur_start = False
        ev.slur_end = False
        out.staves[staff_index].voices[voice_index].measures[measure_index] = merge_bar_rests(bar)
        sanitize_voice_slurs(out.staves[staff_index].voices[voice_index])
    return out


def _shift_pitch_diatonic(pitch: StaffPitch, diatonic_steps: int) -> StaffPitch:
    idx = pitch.octave * 7 + DIATONIC_STEPS.index(pitch.step.upper()) + diatonic_steps
    new_oct, step_i = divmod(idx, 7)
    if not 0 <= new_oct <= 8:
        raise ValueError(f"Transposed pitch octave out of range 0..8: {new_oct}")
    shifted = StaffPitch(
        step=DIATONIC_STEPS[step_i],
        alter=pitch.alter,
        octave=new_oct,
        tie_start=pitch.tie_start,
        tie_end=pitch.tie_end,
    )
    shifted.midi_pitch()  # validate 0..127
    return shifted


def transpose_event_pitches(
    score: StaffScore,
    staff_index: int,
    measure_index: int,
    event_index: int,
    diatonic_steps: int,
    pitch_index: int | None = None,
    voice_index: int = 0,
) -> StaffScore:
    """Transpose all pitches (or a single `pitch_index`) in an event by `diatonic_steps`."""
    out = deepcopy(score)
    bar = _get_bar(out, staff_index, measure_index, voice_index)
    if not 0 <= event_index < len(bar):
        raise IndexError(f"event_index out of range: {event_index}")
    ev = bar[event_index]
    if ev.is_rest:
        return out
    if pitch_index is None:
        ev.pitches = _sort_dedup_pitches(
            [_shift_pitch_diatonic(p, diatonic_steps) for p in ev.pitches]
        )
    else:
        if not 0 <= pitch_index < len(ev.pitches):
            raise IndexError(f"pitch_index out of range: {pitch_index}")
        ev.pitches[pitch_index] = _shift_pitch_diatonic(ev.pitches[pitch_index], diatonic_steps)
        ev.pitches = _sort_dedup_pitches(ev.pitches)
    return out


def add_measure(score: StaffScore, count: int = 1) -> StaffScore:
    """Append `count` whole-bar rest measures to every voice of every staff."""
    if count < 1:
        raise ValueError(f"count must be >= 1, got {count}")
    out = deepcopy(score)
    bpb = float(out.beats_per_bar)
    for staff in out.staves:
        for voice in staff.voices:
            for _ in range(count):
                voice.measures.append([StaffEvent(beats=bpb, pitches=[])])
    return out


def remove_last_measure(score: StaffScore) -> StaffScore:
    """Remove the final measure from every voice of every staff (requires >= 2 measures)."""
    if score.measure_count <= 1:
        raise ValueError("Cannot remove the last remaining measure")
    out = deepcopy(score)
    for staff in out.staves:
        for voice in staff.voices:
            voice.measures.pop()
            sanitize_voice_slurs(voice)
    new_count = out.measure_count
    out.key_changes = {k: v for k, v in out.key_changes.items() if k <= new_count}
    return out
