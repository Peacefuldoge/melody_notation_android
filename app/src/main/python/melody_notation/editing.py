"""Pure score mutations shared by Android bridge, GUI, and unit tests."""
from __future__ import annotations

from copy import deepcopy
from dataclasses import replace

from .core import Note, ORNAMENTS, Score, parse_text, text_from_score

DURATIONS = (0.125, 0.25, 0.375, 0.5, 0.75, 0.875, 1, 1.5, 1.75, 2, 3, 4)
_DESC_DURATIONS = tuple(reversed(DURATIONS))


def _split_duration(beats: float) -> list[float]:
    """Decompose a positive beat span into descending valid jianpu DURATIONS."""
    remaining = round(float(beats), 6)
    chunks: list[float] = []
    while remaining > 1e-5:
        picked = next((d for d in _DESC_DURATIONS if d <= remaining + 1e-6), None)
        if picked is None:
            chunks.append(0.125)
            break
        chunks.append(float(picked))
        remaining = round(remaining - picked, 6)
    return chunks


def get_note(score: Score, bar: int, index: int):
    """Return a note at a **one-indexed** measure/note position."""
    if not 1 <= bar <= len(score.measures):
        raise IndexError(f'Measure {bar} out of range (1..{len(score.measures)})')
    notes = score.measures[bar - 1]
    if not 1 <= index <= len(notes):
        raise IndexError(f'Note {index} out of range in measure {bar}')
    return notes[index - 1]


def update_note(score: Score, bar: int, index: int, *, degree: int | None = None,
                octave: int | None = None, beats: float | None = None,
                accidental: int | None = None, ornament: str | None = None) -> Score:
    """Return new score with a changed note; temporarily incomplete bars are allowed."""
    s = deepcopy(score)
    n = get_note(s, bar, index)
    values = dict(degree=n.degree if degree is None else int(degree),
                  octave=n.octave if octave is None else int(octave),
                  beats=n.beats if beats is None else float(beats),
                  accidental=n.accidental if accidental is None else int(accidental),
                  ornament=n.ornament if ornament is None else str(ornament))
    if values['degree'] not in range(8):
        raise ValueError('Degree must be 0..7')
    if not -3 <= values['octave'] <= 3:
        raise ValueError('Octave must be between -3 and +3')
    if values['beats'] not in DURATIONS:
        raise ValueError(f'Beats must be one of {DURATIONS}')
    if values['accidental'] not in (-1, 0, 1):
        raise ValueError('Accidental must be -1, 0 or 1')
    if values['ornament'] not in ORNAMENTS:
        raise ValueError(f'Unsupported ornament {values["ornament"]}')
    if values['degree'] == 0:
        if ornament is None:
            values['ornament'] = ''
        if values['ornament']:
            raise ValueError('Rest cannot carry an ornament')
        if octave is None:
            values['octave'] = 0
        if accidental is None:
            values['accidental'] = 0
        if values['accidental'] != 0 or values['octave'] != 0:
            raise ValueError('Rest must be in base octave with no accidental')
        if n.slur_start or n.slur_end:
            raise ValueError('Remove the slur before changing its endpoint to a rest')
    s.measures[bar - 1][index - 1] = replace(n, **values, token='', dotted=0)
    return parse_text(text_from_score(s), strict=False)


def _positions(score: Score):
    return [(bi, ni) for bi, notes in enumerate(score.measures, 1)
            for ni, _ in enumerate(notes, 1)]


def existing_slurs(score: Score):
    start = None
    spans = []
    for pos in _positions(score):
        n = get_note(score, *pos)
        if n.slur_start:
            if start is not None:
                raise ValueError('Nested slurs are unsupported')
            start = pos
        if n.slur_end:
            if start is None:
                raise ValueError('Slur end without start')
            spans.append((start, pos))
            start = None
    if start is not None:
        raise ValueError('Unclosed slur')
    return spans


def add_slur(score: Score, start_bar: int, start_note: int, end_bar: int, end_note: int) -> Score:
    """Add a notation slur, allowing it to extend across bars and score rows."""
    start, end = (start_bar, start_note), (end_bar, end_note)
    allpos = _positions(score)
    if start not in allpos or end not in allpos:
        raise IndexError('Slur endpoint out of range')
    a, b = allpos.index(start), allpos.index(end)
    if b <= a:
        raise ValueError('Slur end must be later than its start')
    for pos in allpos[a:b + 1]:
        if get_note(score, *pos).degree == 0:
            raise ValueError('Slur cannot include rests')
    for old_start, old_end in existing_slurs(score):
        oa, ob = allpos.index(old_start), allpos.index(old_end)
        if not (b < oa or a > ob):
            raise ValueError('Slur overlaps an existing slur')
    s = deepcopy(score)
    get_note(s, *start).slur_start = True
    get_note(s, *end).slur_end = True
    return s


def clear_slur(score: Score, bar: int, index: int) -> Score:
    """Remove the slur containing a note. Unrelated slurs stay untouched."""
    pos = (bar, index)
    allpos = _positions(score)
    if pos not in allpos:
        raise IndexError('Note out of range')
    at = allpos.index(pos)
    for start, end in existing_slurs(score):
        if allpos.index(start) <= at <= allpos.index(end):
            s = deepcopy(score)
            get_note(s, *start).slur_start = False
            get_note(s, *end).slur_end = False
            return s
    raise ValueError('Selected note is not part of a slur')


def insert_note(score: Score, bar: int, index: int, degree: int = 1, beats: float = 1) -> Score:
    """Insert before one-indexed position; bar may be overfull until user fixes timing."""
    s = deepcopy(score)
    if not 1 <= bar <= len(s.measures):
        raise IndexError('Measure out of range')
    if not 1 <= index <= len(s.measures[bar - 1]) + 1:
        raise IndexError('Insert position out of range')
    if degree not in range(8) or beats not in DURATIONS:
        raise ValueError('Invalid note')
    s.measures[bar - 1].insert(index - 1, Note(degree=degree, beats=beats))
    return parse_text(text_from_score(s), strict=False)


def delete_note(score: Score, bar: int, index: int) -> Score:
    s = deepcopy(score)
    n = get_note(s, bar, index)
    if n.slur_start or n.slur_end:
        raise ValueError('Remove slur before deleting endpoint')
    del s.measures[bar - 1][index - 1]
    return s


def merge_bar_rests(bar: list[Note], beats_per_bar: float) -> list[Note]:
    """Merge consecutive rests inside a measure and collapse full-bar rests to 'R'."""
    if not bar:
        return []
    merged: list[Note] = []
    rest_acc = 0.0

    def flush_rests():
        nonlocal rest_acc
        if rest_acc > 1e-5:
            for chunk in _split_duration(rest_acc):
                merged.append(Note(degree=0, beats=chunk))
            rest_acc = 0.0

    for n in bar:
        if n.degree == 0 and not n.slur_start and not n.slur_end:
            rest_acc = round(rest_acc + n.beats, 6)
        else:
            flush_rests()
            merged.append(n)
    flush_rests()

    if merged and all(n.degree == 0 for n in merged):
        total = sum(n.beats for n in merged)
        if abs(total - beats_per_bar) <= 1e-5:
            return [Note(degree=0, beats=beats_per_bar, token='R')]
    return merged


def bar_beat_status(score: Score, bar: int) -> tuple[float, float, str]:
    """Return ``(actual_beats, expected_beats, status)`` for a 1-based measure."""
    if not 1 <= bar <= len(score.measures):
        raise IndexError(f'Measure {bar} out of range (1..{len(score.measures)})')
    notes = score.measures[bar - 1]
    expected = round(float(score.beats_per_bar), 4)
    if not notes:
        return 0.0, expected, 'empty'
    actual = round(sum(n.beats for n in notes), 4)
    if abs(actual - expected) <= 1e-5:
        return actual, expected, 'ok'
    return actual, expected, ('short' if actual < expected else 'over')


def reflow_measures(score: Score) -> Score:
    """Re-pack all notes into exact ``beats_per_bar`` measures, merge rests, and pad tail."""
    s = deepcopy(score)
    bpb = float(s.beats_per_bar)
    flat_notes = [n for bar in s.measures for n in bar]
    if not flat_notes:
        s.measures = [[]]
        s.key_changes = {}
        return parse_text(text_from_score(s), strict=True)

    packed: list[list[Note]] = [[]]
    used = 0.0

    for n in flat_notes:
        remaining = round(float(n.beats), 6)
        first_part = True
        while remaining > 1e-5:
            room = round(bpb - used, 6)
            if room <= 1e-5:
                packed.append([])
                used = 0.0
                room = bpb
            take = min(remaining, room)
            pieces = _split_duration(take)
            for idx, chunk in enumerate(pieces):
                is_last_overall = (remaining - take <= 1e-5) and (idx == len(pieces) - 1)
                if n.degree == 0:
                    packed[-1].append(Note(degree=0, beats=chunk))
                else:
                    packed[-1].append(Note(
                        degree=n.degree,
                        octave=n.octave,
                        beats=chunk,
                        accidental=n.accidental,
                        dotted=0,
                        token='',
                        slur_start=n.slur_start if first_part else False,
                        slur_end=n.slur_end if is_last_overall else False,
                        ornament=n.ornament if first_part else '',
                    ))
                first_part = False
                used = round(used + chunk, 6)
                if abs(used - bpb) <= 1e-5:
                    used = bpb
            remaining = round(remaining - take, 6)

    # Pad final incomplete bar with rests
    if packed[-1] and used < bpb - 1e-5:
        pad = round(bpb - used, 6)
        for chunk in _split_duration(pad):
            packed[-1].append(Note(degree=0, beats=chunk))

    s.measures = [merge_bar_rests(bar, bpb) for bar in packed if bar]
    if not s.measures:
        s.measures = [[]]
    # Keep only valid mid-piece key changes
    s.key_changes = {
        k: v for k, v in s.key_changes.items()
        if isinstance(k, int) and 2 <= k <= len(s.measures)
    }
    return parse_text(text_from_score(s), strict=True)


def smart_insert_note(
    score: Score,
    degree: int = 1,
    beats: float = 1.0,
    octave: int = 0,
    accidental: int = 0,
) -> tuple[Score, int, int]:
    """Append a note without creating an overfull bar; returns ``(score, bar, index)``."""
    deg = int(degree)
    dur = float(beats)
    octv = 0 if deg == 0 else int(octave)
    acc = 0 if deg == 0 else int(accidental)

    if deg not in range(8):
        raise ValueError('Degree must be 0..7')
    if not -3 <= octv <= 3:
        raise ValueError('Octave must be between -3 and +3')
    if dur not in DURATIONS:
        raise ValueError(f'Beats must be one of {DURATIONS}')
    if acc not in (-1, 0, 1):
        raise ValueError('Accidental must be -1, 0 or 1')

    s = deepcopy(score)
    if not s.measures:
        s.measures = [[]]
    bpb = float(s.beats_per_bar)
    new_note = Note(degree=deg, octave=octv, beats=dur, accidental=acc)

    last_bar = s.measures[-1]
    if not last_bar:
        last_bar.append(new_note)
        bar_no, note_idx = len(s.measures), 1
    elif (
        len(last_bar) == 1
        and last_bar[0].degree == 0
        and abs(last_bar[0].beats - bpb) <= 1e-5
        and dur <= bpb + 1e-5
    ):
        # Replace a placeholder full-bar rest ('R') in place so adding a note
        # right after "+ Add Bar" begins writing into that bar cleanly.
        last_bar[0] = new_note
        bar_no, note_idx = len(s.measures), 1
    else:
        used = round(sum(n.beats for n in last_bar), 6)
        if used + dur <= bpb + 1e-5:
            last_bar.append(new_note)
            bar_no, note_idx = len(s.measures), len(last_bar)
        else:
            # Pad any unfinished space in the previous bar with rests so it stays valid,
            # then start a fresh bar for the new note.
            if used < bpb - 1e-5:
                for chunk in _split_duration(round(bpb - used, 6)):
                    last_bar.append(Note(degree=0, beats=chunk))
                s.measures[-1] = merge_bar_rests(last_bar, bpb)
            s.measures.append([new_note])
            bar_no, note_idx = len(s.measures), 1

    updated = parse_text(text_from_score(s), strict=False)
    return updated, bar_no, note_idx
