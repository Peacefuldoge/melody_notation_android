"""Staff v1 payloads and operations for the touch editor. All indices are zero-based."""
from __future__ import annotations

from copy import deepcopy
import json
import math
from pathlib import Path

from .performance import PerformanceSession
from .staff import StaffEvent, StaffScore
from .staff_convert import build_chord_pitches, pitch_from_midi
from .staff_editing import (
    add_measure,
    delete_event,
    place_event,
    toggle_chord_pitch,
    transpose_event_pitches,
)
from .staff_render import compute_staff_layout, render_staff_png


def staff_payload(score: StaffScore, file_path: str | None = None, note_count: int = 0) -> dict:
    score.validate(strict=True)
    return {
        'staff_json': json.dumps(score.to_dict(), ensure_ascii=False, indent=2),
        'title': score.title, 'key': score.key, 'bpm': score.bpm,
        'numerator': score.numerator, 'denominator': score.denominator,
        'measure_count': score.measure_count, 'staff_count': len(score.staves),
        'file_path': file_path, 'note_count': note_count,
    }


def _active_key(score: StaffScore, bar: int) -> str:
    latest = max((n for n in score.key_changes if n <= bar), default=1)
    return score.key_changes.get(latest, score.key)


def _require_editable(score: StaffScore) -> None:
    if any(len(s.voices) != 1 for s in score.staves):
        raise ValueError('暂不支持每谱表多个独立声部，请保留原件')


def apply_edit(score: StaffScore, operation: dict) -> StaffScore:
    _require_editable(score)
    action = operation['op']
    if action == 'add_measure':
        return add_measure(score)
    si = int(operation.get('staff', 0))
    mi = int(operation.get('measure', 0))
    ei = int(operation.get('event', 0))
    if not 0 <= si < len(score.staves) or not 0 <= mi < score.measure_count:
        raise IndexError('选中的谱表或小节无效')
    bar = score.staves[si].voices[0].measures[mi]
    if not 0 <= ei < len(bar):
        raise IndexError('选中的音符无效，请重新点选')
    if action == 'delete':
        return delete_event(score, si, mi, ei)
    if action == 'transpose':
        return transpose_event_pitches(score, si, mi, ei, int(operation['steps']))

    selected = bar[ei]
    key = _active_key(score, mi + 1)
    pitches = [pitch_from_midi(int(midi), key) for midi in operation.get('pitches', [])]
    if action == 'toggle':
        if len(pitches) != 1:
            raise ValueError('请选择一个和弦音')
        # An existing flat/sharp retains its original spelling when targeted.
        target = next((p for p in selected.pitches
                       if p.midi_pitch() == pitches[0].midi_pitch()), pitches[0])
        return toggle_chord_pitch(score, si, mi, ei, target)

    onset = sum(e.beats for e in bar[:ei])
    beat = onset if action == 'duration' else float(operation.get('beat', onset))
    beats = float(operation.get('beats', 1.0))
    if (not math.isfinite(beat) or not math.isfinite(beats)
            or beat < 0 or beats <= 0 or beat + beats > score.beats_per_bar + 1e-6):
        raise ValueError('时值超出本小节的可用拍数')
    # place_event replaces the requested span. Never erase a neighbouring note.
    pos = 0.0
    for existing in bar:
        if beat < pos < beat + beats - 1e-6 and not existing.is_rest:
            raise ValueError('后面已有音符，请先缩短时值')
        pos += existing.beats
    if action == 'duration':
        event = deepcopy(selected)
        event.beats = beats
    elif action == 'place':
        event = StaffEvent(beats=beats, pitches=pitches)
    elif action == 'chord':
        root, quality = str(operation['root']), str(operation['quality'])
        event = StaffEvent(
            beats=beats, chord_symbol=root + quality,
            pitches=build_chord_pitches(root, quality, int(operation.get('octave', 4)),
                                        int(operation.get('inversion', 0))),
        )
    else:
        raise ValueError(f'未知五线谱操作：{action}')
    event.dotted = int(beats in (3, 1.5, .75, .375))
    return place_event(score, si, mi, beat, event)


def staff_preview(score: StaffScore, output_png: str, theme: str, bars_per_row: int, width: int) -> dict:
    width = max(600, min(3072, int(width)))
    bars = max(0, min(8, int(bars_per_row)))
    layout = compute_staff_layout(score, bars, width)
    if layout.width * layout.height > 16_000_000:
        raise ValueError('五线谱预览尺寸过大，请减少小节数或调整每行小节数')
    image = render_staff_png(score, bars, theme, width)
    out = Path(output_png)
    out.parent.mkdir(parents=True, exist_ok=True)
    image.save(out, format='PNG')
    hits = []
    for box in layout.event_boxes:
        bar = score.staves[box.staff_index].voices[box.voice_index].measures[box.measure_index]
        x0, y0, x1, y1 = box.rect
        hits.append({
            'staff': box.staff_index, 'measure': box.measure_index, 'event': box.event_index,
            'beat': box.beat, 'beats': box.beats,
            'pitches': [p.midi_pitch() for p in bar[box.event_index].pitches],
            'x0': x0, 'y0': y0, 'x1': x1, 'y1': y1,
        })
    return {'png_path': str(out), 'width': image.width, 'height': image.height, 'hits': hits}


def append_recording(session: PerformanceSession) -> StaffScore:
    if not isinstance(session.base, StaffScore):
        raise ValueError('非五线谱录音会话')
    score = deepcopy(session.base)
    _require_editable(score)
    split = len(score.staves) == 2 and {s.clef for s in score.staves} == {'treble', 'bass'}
    if not split and len(score.staves) != 1:
        raise ValueError('录音仅支持单谱表或标准大谱表')
    treble, bass = session.staff_measures(
        key=_active_key(score, score.measure_count), bpm=score.bpm,
        numerator=score.numerator, denominator=score.denominator,
        split_grand_staff=split, include_active=False,
    )
    if not treble:
        return score
    # Fill a newly-created blank measure. In all other scores keep existing rests intact.
    blank = score.measure_count == 1 and all(
        event.is_rest for part in score.staves for event in part.voices[0].measures[0]
    )
    for part in score.staves:
        bars = bass if split and part.clef == 'bass' else treble
        measures = part.voices[0].measures
        if blank:
            measures.clear()
        measures.extend(bars)
    score.validate(strict=True)
    return score
