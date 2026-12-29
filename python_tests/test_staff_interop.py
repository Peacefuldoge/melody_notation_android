"""Staff v1 files, bridge edits, polyphonic playback and mixed arrangements."""
import json
from pathlib import Path

from PIL import Image
import pytest

from melody_notation import android_bridge as bridge
from melody_notation.arrangement import Arrangement, add_clip, rendered_events
from melody_notation.staff import StaffScore, default_staff_score, staff_timeline_events
from melody_notation.workspace import ProjectWorkspace


def data(raw):
    response = json.loads(raw)
    assert response['ok'], response
    return response['data']


def edited(doc, **operation):
    return data(bridge.edit_staff(doc['staff_json'], json.dumps(operation)))


@pytest.fixture
def example(tmp_path):
    ws = ProjectWorkspace.create(tmp_path, '工程')
    created = data(bridge.create_document(str(ws.root), '键盘', 'staff'))
    doc = data(bridge.load_staff(created['full_path']))
    return ws, Path(created['full_path']), doc


def test_staff_edit_roundtrip(example):
    ws, path, doc = example
    tree = data(bridge.list_project_tree(str(ws.root)))
    assert tree['items'][0]['kind'] == 'staff'
    assert doc['staff_count'] == 2
    updated = edited(doc, op='place', staff=0, measure=0, beat=0, beats=1, pitches=[60, 64])
    updated = edited(updated, op='toggle', staff=0, measure=0, event=0, pitches=[67])
    updated = edited(updated, op='duration', event=0, beats=1.5)
    updated = edited(updated, op='add_measure')
    assert updated['measure_count'] == doc['measure_count'] + 1
    saved = data(bridge.save_staff(str(path), updated['staff_json']))
    assert saved == data(bridge.load_staff(str(path)))
    score = StaffScore.load(path)
    first = score.staves[0].voices[0].measures[0][0]
    assert first.beats == 1.5 and first.dotted == 1
    assert [p.midi_pitch() for p in first.pitches] == [60, 64, 67]
    transposed = edited(updated, op='transpose', steps=1)
    assert transposed['staff_json'] != updated['staff_json']
    cleared = edited(transposed, op='delete')
    assert not staff_timeline_events(StaffScore.from_dict(json.loads(cleared['staff_json'])))
    assert saved == data(bridge.load_staff(str(path)))


def test_tied_chord_events(example, tmp_path):
    _, path, doc = example
    doc = edited(doc, op='place', pitches=[60, 64], beats=1)
    doc = edited(doc, op='place', pitches=[60, 67], beat=1, beats=1)
    raw = json.loads(doc['staff_json'])
    bar = raw['staves'][0]['voices'][0]['measures'][0]
    bar[0]['pitches'][0]['tie_start'] = True
    bar[1]['pitches'][0]['tie_end'] = True
    staff = json.dumps(raw)
    result = data(bridge.save_staff(str(path), staff))
    assert json.loads(result['staff_json']) == raw
    assert len(staff_timeline_events(StaffScore.load(path))) == 3
    image = data(bridge.render_staff_preview(staff, str(tmp_path/'preview.png'), 'dark', 2, 980))
    assert image['width'] == Image.open(image['png_path']).width
    box = next(hit for hit in image['hits'] if hit['pitches'] == [60, 64])
    assert box['x1'] > box['x0'] and box['y1'] > box['y0']
    for ext in ['.mid', '.wav', '.png']:
        out = tmp_path / ('score' + ext)
        data(bridge.export_document('staff', staff, str(path), 'piano', str(out), 2))
        assert out.stat().st_size > 32
    assert Image.open(tmp_path/'score.png').getpixel((0, 0)) == (255, 255, 255)
    wav = [data(bridge.render_preview_wav('staff', staff, str(path), 'piano', speed,
                                          str(tmp_path/'preview.wav'))) for speed in [1, 2]]
    assert wav[0]['duration_sec'] > wav[1]['duration_sec'] > 0


def test_mixed_staff_v1(example):
    ws, staff, doc = example
    changed = edited(doc, op='place', pitches=[60, 64], beats=1)
    data(bridge.save_staff(str(staff), changed['staff_json']))
    original = staff.read_bytes()
    mix = ws.root / '混音.mtrack'
    arr = Arrangement()
    add_clip(arr, mix, ws.new_asset('节奏.drum', 'drum'))
    add_clip(arr, mix, staff)
    add_clip(arr, mix, ws.new_score('空.jianpu', 'title: test\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n| R |'))
    clip = arr.tracks[1].clips[0]
    clip.reversed = True
    clip.trim_end = 2
    arr.save(mix)
    doc = data(bridge.load_arrangement(str(mix)))
    assert doc['version'] == 1
    assert doc['tracks'][1]['kind'] == 'staff'
    assert not doc['tracks'][1]['clips'][0]['missing']
    assert sorted(e[3] for e in rendered_events(arr, mix)) == [60, 64]
    for ext in ['.mid', '.wav']:
        out = mix.with_suffix(ext)
        data(bridge.export_document('mtrack', doc['arr_json'], str(mix), 'piano', str(out), 2))
        assert out.stat().st_size > 32
    renamed = ws.rename(staff.name, '改名')
    assert renamed.read_bytes() == original
    assert Arrangement.load(mix).tracks[1].clips[0].source == renamed.name


def test_staff_conversion_does_not_drop_overflow():
    text = 'title: test\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n'
    assert data(bridge.convert_to_staff(text + '| R |'))['measure_count'] == 1
    failed = json.loads(bridge.convert_to_staff(text + '| 1 1 1 1 1 |'))
    assert not failed['ok'] and '1' in failed['error']


def test_staff_capture_touch_midi_and_repeated_finish(example, tmp_path):
    _, _, doc = example
    sid = 'poly'
    data(bridge.start_staff_recording(sid, doc['staff_json'], .5))
    for pitch in [48, 60, 64]:
        source = 'touch' if pitch == 48 else 'usb'
        assert data(bridge.record_note_on(sid, pitch, 80, source))['accepted']
    result = data(bridge.finish_staff_recording(sid))
    assert result['note_count'] == 3
    assert result == data(bridge.finish_staff_recording(sid))
    score = StaffScore.from_dict(json.loads(result['staff_json']))
    assert sorted(p for _, _, p, _ in staff_timeline_events(score)) == [48, 60, 64]
    assert any(e.pitches for bar in score.staves[1].voices[0].measures for e in bar)
    data(bridge.export_recorded_midi(sid, 'piano', str(tmp_path / 'raw.mid')))
    assert (tmp_path / 'raw.mid').read_bytes().startswith(b'MThd')


def test_unknown_staff_key_protects_original(tmp_path):
    p = tmp_path / 'protected.staff'
    raw = default_staff_score().to_dict()
    raw['staves'][0]['voices'][0]['measures'][0][0]['x_unknown'] = 'future'
    p.write_text(json.dumps(raw), encoding='utf-8')
    before = p.read_bytes()
    assert not json.loads(bridge.load_staff(str(p)))['ok']
    assert not json.loads(bridge.save_staff(str(p), json.dumps(default_staff_score().to_dict())))['ok']
    assert p.read_bytes() == before


def test_unsupported_voice_or_invalid_beats_cannot_omit_parts(example, tmp_path):
    _, _, doc = example
    for malformed in ('voices', 'duration'):
        raw = json.loads(doc['staff_json'])
        voices = raw['staves'][0]['voices']
        if malformed == 'voices':
            voices.append(dict(voices[0], id='v2'))
        else:
            voices[0]['measures'][0][0]['beats'] = float('nan')
        out = tmp_path / 'incomplete.png'
        result = json.loads(bridge.export_document('staff', json.dumps(raw), '', 'piano', str(out), 1))
        assert not result['ok'] and not out.exists()


def test_import_staff_copy_and_empty_hit(example, tmp_path):
    ws, original, doc = example
    before = original.read_bytes()
    image = data(bridge.render_staff_preview(doc['staff_json'], str(tmp_path/'new.png'), 'olive', 0, 900))
    assert {item['staff'] for item in image['hits'] if not item['pitches']} == {0, 1}
    changed = edited(doc, op='chord', root='C', quality='maj', beats=1)
    imported = data(bridge.import_external_document(str(ws.root), original.name, changed['staff_json']))
    assert imported['kind'] == 'staff' and imported['warning']
    assert original.read_bytes() == before
    assert len(staff_timeline_events(StaffScore.load(imported['full_path']))) == 3


def test_duration_cannot_overwrite_next_note(example):
    _, _, doc = example
    one = edited(doc, op='place', pitches=[60], beats=1)
    two = edited(one, op='place', pitches=[61], beat=1, beats=1)
    failed = json.loads(bridge.edit_staff(two['staff_json'], json.dumps({'op':'duration', 'beats':2})))
    assert not failed['ok'] and '音符' in failed['error']


def test_recording_after_key_change_preserves_preceding_notes():
    score = default_staff_score(bars=2, layout='bass')
    score.key_changes = {2:'Bb'}
    sid = 'single-staff'
    data(bridge.start_staff_recording(sid, json.dumps(score.to_dict()), .25))
    data(bridge.record_note_on(sid, 58, 90, 'touch'))
    data(bridge.record_note_off(sid, 58, 'touch'))
    result = data(bridge.finish_staff_recording(sid))
    loaded = StaffScore.from_dict(json.loads(result['staff_json']))
    assert loaded.measure_count == 3
    measures = loaded.staves[0].voices[0].measures
    assert measures[:2] == score.staves[0].voices[0].measures
    pitch = measures[2][0].pitches[0]
    assert (pitch.step, pitch.alter, pitch.octave) == ('B', -1, 3)


def test_start_fails_before_replacing_last_take_on_incompatible_grid():
    sid = 'check-grid'
    doc = json.dumps(default_staff_score(bars=1, numerator=5, denominator=16).to_dict())
    data(bridge.start_staff_recording(sid, doc, .25))
    data(bridge.record_note_on(sid, 60, 100, "touch"))
    data(bridge.record_note_off(sid, 60, "touch"))
    assert not json.loads(bridge.start_staff_recording(sid, doc, .5))['ok']
    assert data(bridge.finish_staff_recording(sid))['note_count'] == 1
