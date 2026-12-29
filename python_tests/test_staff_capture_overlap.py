"""Regression tests for sustained tones in overlapping staff recordings."""
import pytest

from melody_notation.core import parse_text
from melody_notation.midi import make_midi as make_staff_midi
from melody_notation.performance import PerformanceSession
from melody_notation.staff import default_staff_score, staff_timeline_events


def _record(spans, quantum=0.25):
    session = PerformanceSession(parse_text('notes:\n| 0 0 0 0 |'), quantum=quantum)
    actions = [(time, on, pitch) for pitch, start, end in spans
               for time, on in ((start, True), (end, False))]
    for time, on, pitch in sorted(actions):
        (session.note_on if on else session.note_off)(pitch, now=time)
    original = session.all_notes()
    treble, bass = session.staff_measures(bpm=120)
    assert session.all_notes() == original
    score = default_staff_score(bars=len(treble), bpm=120)
    score.staves[0].voices[0].measures = treble
    score.staves[1].voices[0].measures = bass
    assert score.validate(strict=True) == []
    return score


def test_held_tone_survives_another_notes_attack_and_release():
    score = _record([(60, 0, 1.5), (64, 0.5, 1)])
    bar = score.staves[0].voices[0].measures[0]
    assert [(ev.beats, [(p.midi_pitch(), p.tie_end, p.tie_start) for p in ev.pitches])
            for ev in bar] == [
        (1, [(60, False, True)]),
        (1, [(60, True, True), (64, False, False)]),
        (1, [(60, True, False)]),
        (1, []),
    ]


@pytest.mark.parametrize('quantum', [0.5, 0.25, 0.125])
@pytest.mark.parametrize('spans', [
    [(60, 0, 1.5), (64, 0.5, 1)],
    [(60, 0, 0.5), (64, 0, 1.5), (67, 0, 1)],
    [(48, 0, 2.75), (60, 1, 3), (52, 1.5, 2.5)],
    [(60, 0, 1.5), (64, 0.5, 1), (64, 1, 1.5)],
])
def test_staff_playback_and_midi_preserve_each_attack_and_duration(quantum, spans):
    score = _record(spans, quantum)
    playback = staff_timeline_events(score)
    exported = make_staff_midi(score).instruments[0].notes
    assert len(playback) == len(exported) == len(spans)
    for (pitch, start, end), event, note in zip(spans, playback, exported):
        # Normal staff playback applies the default release gate once per held note.
        expected = (start, start + (end - start) * 0.93, pitch)
        assert event[:3] == pytest.approx(expected)
        assert (note.start, note.end, note.pitch) == pytest.approx(expected)
