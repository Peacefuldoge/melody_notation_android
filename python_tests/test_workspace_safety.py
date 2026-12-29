"""Same fault cases run against the desktop and embedded engines."""
import json
import os
from pathlib import Path

import pytest

from melody_notation.arrangement import Arrangement, Clip, Track
from melody_notation.drums import DrumPattern
from melody_notation.workspace import ProjectWorkspace


@pytest.fixture
def project(tmp_path):
    project = ProjectWorkspace.create(tmp_path, '工程')
    project.new_folder('甲')
    project.new_asset('甲/鼓.drum', 'drum')
    project.new_asset('鼓.drum', 'drum')
    mix = Arrangement(tracks=[Track('鼓', 'drum', muted=True,
                                     clips=[Clip('甲/鼓.drum'), Clip('鼓.drum')])])
    mix.save(project.root / '甲/内.mtrack')
    mix.save(project.root / '外.mtrack')
    return project


def snapshot(project):
    return {p.relative_to(project.root): p.read_bytes()
            for p in project.root.rglob('*') if p.is_file()}


def test_rename_then_undo_save(project):
    from melody_notation.project_io import remap_sources
    path = project.root / '甲/内.mtrack'
    previous = Arrangement.load(path)
    current = Arrangement.load(path)
    current.tracks[0].clips[0].gain = 0.45
    renamed = project.rename('甲', '乙')
    for state in (current, previous):
        assert remap_sources(state, project.root, path.parent, renamed)
        state.save(renamed / path.name)
    for item in (renamed / path.name, project.root / '外.mtrack'):
        clips = Arrangement.load(item).tracks[0].clips
        assert [c.source for c in clips] == ['乙/鼓.drum', '鼓.drum']
        assert clips[0].gain == 1


def test_second_write_failure_restores_originals(project, monkeypatch):
    before = snapshot(project)
    replace = os.replace
    writes = []

    def fail_second(src, dst):
        if str(dst).endswith('.mtrack'):
            writes.append(dst)
            if len(writes) == 2:
                raise OSError('simulated failure')
        return replace(src, dst)

    monkeypatch.setattr(os, 'replace', fail_second)
    with pytest.raises(OSError, match='simulated failure'):
        project.rename('甲', '乙')
    assert not (project.root / '乙').exists()
    assert snapshot(project) == before


@pytest.mark.parametrize('filename', ['外.mtrack', '鼓.drum'])
def test_interrupted_save_never_truncates(project, monkeypatch, filename):
    path = project.root / filename
    obj = (Arrangement if path.suffix == '.mtrack' else DrumPattern).load(path)
    obj.title = 'Edited'
    before = snapshot(project)

    def interrupted(*args):
        raise OSError('interrupted')

    monkeypatch.setattr(os, 'replace', interrupted)
    with pytest.raises(OSError, match='interrupted'):
        obj.save(path)
    assert snapshot(project) == before


@pytest.mark.parametrize('field', ['root', 'track', 'clip', 'version', 'kind'])
def test_unknown_clip_key_is_preserved(project, field):
    path = project.root / '外.mtrack'
    arr = Arrangement.load(path)
    raw = arr.to_dict()
    if field == 'version':
        raw['version'] = 42
    elif field == 'kind':
        raw['tracks'][0]['kind'] = 'future'
    else:
        node = {'root': raw, 'track': raw['tracks'][0],
                'clip': raw['tracks'][0]['clips'][0]}[field]
        node['x_future'] = {'value': 1}
    path.write_text(json.dumps(raw), encoding='utf-8')
    before = snapshot(project)
    for action in (lambda: Arrangement.load(path), lambda: arr.save(path),
                   lambda: project.rename('甲', '乙'), lambda: project.rename('外.mtrack', '新')):
        with pytest.raises(ValueError, match='只读'):
            action()
        assert snapshot(project) == before


def test_unknown_drum_data_preserved(project):
    path = project.root / '鼓.drum'
    drum = DrumPattern.load(path)
    raw = drum.to_dict()
    raw['tracks'][0]['x_future'] = 8
    path.write_text(json.dumps(raw), encoding='utf-8')
    before = snapshot(project)
    for action in (lambda: DrumPattern.load(path), lambda: drum.save(path),
                   lambda: project.rename('鼓.drum', 'new')):
        with pytest.raises(ValueError, match='只读'):
            action()
        assert snapshot(project) == before


def test_import_missing_or_conflicting_source_is_blocked(project):
    from melody_notation import android_bridge as bridge
    root = project.root
    mix = Arrangement.load(root / '外.mtrack')
    mix.tracks[0].clips[0].source = '缺/鼓.drum'
    result = json.loads(bridge.import_external_document(
        str(root), '导入.mtrack', json.dumps(mix.to_dict())))
    assert not result['ok'] and '缺/鼓.drum' in result['error']
    assert not (root / '导入.mtrack').exists()
    drum = DrumPattern(title='不同的鼓')
    duplicate = json.loads(bridge.import_external_document(
        str(root), '鼓.drum', json.dumps(drum.to_dict())))
    assert duplicate['ok'] and duplicate['data']['warning']
    result = json.loads(bridge.import_external_document(
        str(root), '导入.mtrack', (root / '外.mtrack').read_text(encoding='utf-8')))
    assert not result['ok'] and '鼓.drum' in result['error']
    assert not (root / '导入.mtrack').exists()


def test_bridge_payload_and_extension_gate(project):
    from melody_notation import android_bridge as bridge
    path = project.root / '外.mtrack'
    payload = json.loads(bridge.load_arrangement(str(path)))['data']
    assert json.loads(bridge.save_arrangement(str(path), json.dumps(payload)))['ok']
    before = snapshot(project)
    payload['tracks'][0]['clips'][0]['x_future'] = 'unrecognized'
    result = json.loads(bridge.save_arrangement(str(path), json.dumps(payload)))
    assert not result['ok'] and '只读' in result['error']
    assert snapshot(project) == before
