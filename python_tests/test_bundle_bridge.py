import json
from pathlib import Path

from melody_notation import android_bridge as bridge
from melody_notation.arrangement import Arrangement, add_clip
from melody_notation.drums import DrumPattern
from melody_notation.workspace import ProjectWorkspace


def unpack(text):
    result = json.loads(text)
    assert result["ok"], result
    return result["data"]


def test_bundle_bridge_preserves_subfolders(tmp_path):
    ws = ProjectWorkspace.create(tmp_path, '原件')
    arr = Arrangement()
    mix = ws.root / "mix.mtrack"
    for i, name in enumerate(['甲', '乙']):
        ws.new_folder(name)
        path = ws.new_asset(name + '/鼓.drum', 'drum')
        drum = DrumPattern.load(path)
        drum.toggle("kick", i)
        drum.save(path)
        add_clip(arr, mix, path)
    arr.save(mix)
    archive = str(tmp_path / 'copy.melodypack')
    info = unpack(bridge.export_project_bundle(str(ws.root), archive))
    assert info["status"] == "ready" and len(info["files"]) == 4
    assert info == unpack(bridge.inspect_project_bundle(archive))
    copy = tmp_path / "副本"
    data = unpack(bridge.import_project_bundle(archive, str(copy)))
    assert Path(data["path"]) == copy and data["doc_count"] == 3
    for i, track in enumerate(Arrangement.load(copy / "mix.mtrack").tracks):
        assert DrumPattern.load(copy / track.clips[0].source).hits["kick"] == [i]
    assert not json.loads(bridge.import_project_bundle(archive, str(copy)))["ok"]
    assert not json.loads(bridge.export_project_bundle(str(ws.root), archive))["ok"]


def test_bad_bundle_never_creates_project(tmp_path):
    bad = tmp_path / 'incomplete.melodypack'
    bad.write_bytes(b"PK")
    assert unpack(bridge.inspect_project_bundle(str(bad)))["status"] == "blocked"
    assert not json.loads(bridge.import_project_bundle(str(bad), str(tmp_path / 'broken')))["ok"]
    assert not (tmp_path / 'broken').exists()
