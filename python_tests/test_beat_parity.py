"""The two clients run these same score cases with their own legacy return type."""
from copy import deepcopy

import pytest

from melody_notation.core import parse_text, text_from_score
from melody_notation.editing import bar_beat_status, reflow_measures, smart_insert_note


def score(notes, meter='4/4', changes=''):
    return parse_text(f'title: T\nkey: C\ntime: {meter}\nbpm: 120\n{changes}notes:\n| {notes} |', strict=False)


@pytest.mark.parametrize('notes, actual, remaining, status', [
    ('', 0, 3, 'empty'), ('1 2/2', 1.5, 1.5, 'short'),
    ('R', 3, 0, 'ok'), ('1 - - -', 4, -1, 'over'),
])
def test_beat_status_and_legacy_result(notes, actual, remaining, status):
    from melody_notation.beat_status import measure_status
    original = score(notes, '6/8')
    result = measure_status(original, 1)
    assert (result.actual, result.capacity, result.remaining, result.status) == (actual, 3, remaining, status)
    assert bar_beat_status(original, 1) == (actual, 3, status)
    with pytest.raises(IndexError):
        measure_status(original, 0)


def test_reflow_preserves_ornament_on_sustained_split_and_slur():
    original = score("( #4'{accent} - - - 2 ) | 0/2 0/2 3", '3/4', 'key_changes: 2=G\n')
    before = deepcopy(original)
    fixed = reflow_measures(original)
    assert original == before
    assert fixed.key_changes == {2: 'G'}
    assert fixed.measures[0][0].ornament == 'accent'
    assert fixed.measures[0][0].beats == 3
    assert fixed.measures[0][0].slur_start
    assert fixed.measures[1][0].ornament == ''
    assert fixed.measures[1][0].accidental == 1
    assert fixed.measures[1][1].slur_end
    assert parse_text(text_from_score(fixed)) == fixed


@pytest.mark.parametrize('notes', ['', 'R', '1 2/2'])
def test_oversize_smart_insert_never_creates_invalid_measure(notes):
    original = score(notes, '3/4')
    before = deepcopy(original)
    with pytest.raises(ValueError, match='小节'):
        smart_insert_note(original, beats=4)
    assert original == before


def test_smart_insert_fills_gap_and_preserves_indices():
    result, bar, index = smart_insert_note(score('1 2 3/2', '6/8'), degree=3, beats=1.5)
    assert (bar, index) == (2, 1)
    assert [(n.degree, n.beats) for n in result.measures[0]] == [(1, 1), (2, 1), (3, .5), (0, .5)]
    assert result.measures[1][0].beats == 1.5


def test_subgrid_duration_is_never_silently_rounded():
    original = score('1./8 2')
    with pytest.raises(ValueError, match='1/8'):
        reflow_measures(original)
    assert original.measures[0][0].beats == .1875


def test_reflow_rejects_zero_capacity_before_packing():
    with pytest.raises(ValueError, match='小节'):
        reflow_measures(score('1', '0/4'))


def test_smart_padding_does_not_round_a_partial_subgrid_gap():
    original = score('1 - - 2./8')
    with pytest.raises(ValueError, match='1/8'):
        smart_insert_note(original, beats=1)
    assert len(original.measures) == 1
    assert original.measures[0][-1].beats == .1875
