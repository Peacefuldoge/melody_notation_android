"""Use only tmp_path projects. This suite also runs against the Android engine."""
import hashlib
import json
from pathlib import Path
import stat
from zipfile import ZipFile, ZipInfo

import pytest

from melody_notation import project_bundle as bundle
from melody_notation.arrangement import Arrangement, add_clip
from melody_notation.core import blank_score_text
from melody_notation.drums import default_drum_pattern
from melody_notation.workspace import ProjectWorkspace


@pytest.fixture
def project(tmp_path):
    workspace = ProjectWorkspace.create(tmp_path, "合奏")
    for folder in ("甲", "乙", "编排", "空白"):
        workspace.new_folder(folder)
    workspace.new_score("草稿.jianpu", blank_score_text())
    root = workspace.root
    arrangement = Arrangement()
    path = root / "编排/主.mtrack"
    for offset, folder in enumerate(("甲", "乙")):
        drum = default_drum_pattern()
        drum.toggle("kick", offset)
        add_clip(arrangement, path, drum.save(root / folder / "鼓.drum"))
    arrangement.tracks[-1].muted = True
    arrangement.save(path)
    return root


def test_pack_preserves_tree(project, tmp_path):
    contents = {p.relative_to(project): p.read_bytes() for p in project.rglob("*") if p.is_file()}
    (project / "secret.txt").write_bytes(b"private")
    (project / "preview.wav").write_bytes(b"temp")
    (project / ".trash").mkdir()
    (project / ".trash/old.drum").write_bytes(b"old")
    archive = bundle.pack_project(project, tmp_path / "copy.melodypack", {"parents": ["previous"]})
    report = bundle.inspect_bundle(archive)
    assert report["status"] == "ready" and report["name"] == "合奏"
    assert report["parents"] == ["previous"] and report["revision_id"] and report["project_id"]
    assert {doc["path"] for doc in report["files"]} == {f.as_posix() for f in contents}
    copy = bundle.import_project_copy(archive, tmp_path / "copy")
    assert (copy / "空白").is_dir()
    assert {p.relative_to(copy): p.read_bytes() for p in copy.rglob("*") if p.is_file()} == contents
    with pytest.raises(FileExistsError):
        bundle.import_project_copy(archive, project)
    with pytest.raises(FileExistsError):
        bundle.pack_project(project, archive)


def test_invalid_staff_cannot_replace_saved_score(project):
    from melody_notation.staff import default_staff_score

    score = default_staff_score(bars=1)
    saved = score.save(project / "原件.staff")
    original = saved.read_bytes()
    score.staves[0].voices[0].measures[0][0].beats = 5
    with pytest.raises(ValueError, match="measure 1"):
        score.save(saved)
    assert saved.read_bytes() == original


def test_bundle_rejects_unplayable_staff(project, tmp_path, monkeypatch):
    from melody_notation.staff import default_staff_score

    score = default_staff_score(bars=1)
    score.staves[0].voices[0].measures[0][0].beats = 5
    (project / "失拍.staff").write_text(json.dumps(score.to_dict()), encoding="utf8")
    archive = tmp_path / "broken.melodypack"
    with pytest.raises(ValueError, match="失拍[.]staff.*measure 1"):
        bundle.pack_project(project, archive)
    assert not archive.exists()
    # A client without staff.v1 can forward the unchanged bytes.
    with monkeypatch.context() as older:
        older.setattr(bundle, "StaffScore", None)
        bundle.pack_project(project, archive)
    report = bundle.inspect_bundle(archive)
    assert report["status"] == "blocked"
    assert "失拍.staff" in str(report) and "measure 1" in str(report)
    with pytest.raises(ValueError):
        bundle.import_project_copy(archive, tmp_path / "blocked")
    assert not (tmp_path / "blocked").exists()


def test_draft_melody_only_blocks_pack_if_used_by_an_arrangement(project, tmp_path):
    draft = project / "草稿.jianpu"
    draft.write_text(blank_score_text().replace("| |", "| 1 |"), encoding="utf8")
    bundle.pack_project(project, tmp_path / "draft.melodypack")
    path = project / "编排/主.mtrack"
    data = json.loads(path.read_text(encoding="utf8"))
    data["tracks"][-1].update(kind="melody", clips=[{"source": draft.name}])
    path.write_text(json.dumps(data), encoding="utf8")
    with pytest.raises(ValueError, match="主[.]mtrack.*草稿[.]jianpu.*Measure 1"):
        bundle.pack_project(project, tmp_path / "incomplete.melodypack")


def test_missing_muted_clip(project, tmp_path):
    (project / "乙/鼓.drum").unlink()
    with pytest.raises(ValueError, match="乙/鼓.drum"):
        bundle.pack_project(project, tmp_path / "missing.melodypack")
    assert not (tmp_path / "missing.melodypack").exists()


def test_nested_projects_rejected_in_both_directions(project, tmp_path):
    archive = bundle.pack_project(project, tmp_path / "single.melodypack")
    with pytest.raises(ValueError, match="嵌套"):
        bundle.import_project_copy(archive, project / "甲/inner")
    ProjectWorkspace.create(project, "inner")
    with pytest.raises(ValueError, match="嵌套"):
        bundle.pack_project(project, tmp_path / "nested.melodypack")


@pytest.mark.parametrize("path", [".草稿.jianpu", "__pycache__/鼓.drum", ".草稿/鼓.drum"])
def test_hidden_music_not_silently_omitted(project, tmp_path, path):
    target = project / path
    target.parent.mkdir(exist_ok=True)
    target.write_bytes(b"draft")
    with pytest.raises(ValueError, match="隐藏"):
        bundle.pack_project(project, tmp_path / "hidden.melodypack")


def test_opt_in_attachments(project, tmp_path):
    (project / "乙/录音.wav").write_bytes(b"audio")
    (project / "api.key").write_bytes(b"secret")
    choices = bundle.list_attachments(project)
    assert choices == ["乙/录音.wav"]
    archive = bundle.pack_project(project, tmp_path / "files.melodypack", {"attachments": choices})
    new = bundle.import_project_copy(archive, tmp_path / "copy")
    assert (new / "乙/录音.wav").read_bytes() == b"audio"
    assert not (new / "api.key").exists()


@pytest.mark.parametrize("changes", [{"trim_end": 10}, {"trim_start": -1}, {"source": "../鼓.drum"}])
def test_invalid_muted_clip(project, tmp_path, changes):
    path = project / "编排/主.mtrack"
    raw = json.loads(path.read_text(encoding="utf8"))
    raw["tracks"][-1]["clips"][0].update(changes)
    path.write_text(json.dumps(raw), encoding="utf8")
    with pytest.raises(ValueError, match="主.mtrack"):
        bundle.pack_project(project, tmp_path / "bad.melodypack")


@pytest.mark.parametrize("extension", ["unknown", "version", "staff"])
def test_unsupported_bytes_survive_for_transfer_only(project, tmp_path, extension, monkeypatch):
    path = project / "编排/主.mtrack"
    raw = json.loads(path.read_text(encoding="utf8"))
    if extension == "staff":
        monkeypatch.setattr(bundle, "StaffScore", None)
        (project / "新.staff").write_text('{"format":"melody-staff","version":1}', encoding="utf8")
        raw["tracks"].append({"name": "新", "kind": "staff", "clips": [{"source": "新.staff"}]})
    elif extension == "version":
        raw["version"] = 123
    else:
        raw["tracks"][0]["clips"][0]["future"] = 42
    path.write_text(json.dumps(raw), encoding="utf8")
    archive = bundle.pack_project(project, tmp_path / "transfer.melodypack")
    report = bundle.inspect_bundle(archive)
    assert report["status"] == "read_only" and report["issues"]
    if extension == "staff":
        assert "staff.v1" in report["required_features"]
    with ZipFile(archive) as stream:
        assert stream.read("project/编排/主.mtrack") == path.read_bytes()
    with pytest.raises(ValueError):
        bundle.import_project_copy(archive, tmp_path / "out")
    assert not (tmp_path / "out").exists()


@pytest.mark.parametrize("member", [
    "../escape.drum", "/absolute.drum", "C:/abs.drum", "a\\b.drum", "a//b.drum",
    "AUX.drum", "a:secret.drum", "file./a.drum", "bad /a.drum", ".git/config",
    "file.drum", "FIlE.drum", "e\u0301.drum", "link.drum",
])
def test_reject_unsafe_members(project, tmp_path, member):
    original = bundle.pack_project(project, tmp_path / "original.melodypack")
    archive = tmp_path / "bad.melodypack"
    drum = (project / "甲/鼓.drum").read_bytes()
    with ZipFile(original) as source, ZipFile(archive, "w") as stream:
        for name in source.namelist():
            if name != "bundle.json":
                stream.writestr(name, source.read(name))
        header = json.loads(source.read("bundle.json"))
        for name in sorted({"file.drum", "é.drum", member}):
            header["files"].append({"path": name, "size": len(drum), "sha256": hashlib.sha256(drum).hexdigest()})
        stream.writestr("bundle.json", json.dumps(header))
        stream.writestr("project/file.drum", drum)
        stream.writestr("project/é.drum", drum)
        info = ZipInfo("project/" + member)
        if member == "link.drum":
            info.external_attr = (stat.S_IFLNK | 0o777) << 16
        if member == "file.drum":
            with pytest.warns(UserWarning, match="Duplicate name"):
                stream.writestr(info, drum)
        else:
            stream.writestr(info, drum)
    assert bundle.inspect_bundle(archive)["status"] == "blocked"
    with pytest.raises(ValueError):
        bundle.import_project_copy(archive, tmp_path / "out")
    assert not (tmp_path / "out").exists()


def test_damaged_or_oversize_archive(project, tmp_path, monkeypatch):
    original = bundle.pack_project(project, tmp_path / "ok.melodypack")
    changed = tmp_path / "changed.melodypack"
    with ZipFile(original) as source, ZipFile(changed, "w") as dest:
        for item in source.namelist():
            data = source.read(item)
            dest.writestr(item, data.replace(b"120", b"125") if item.endswith(".drum") else data)
    assert bundle.inspect_bundle(changed)["status"] == "blocked"
    monkeypatch.setattr(bundle, "MAX_FILE", 32)
    assert bundle.inspect_bundle(original)["status"] == "blocked"
    assert bundle.inspect_bundle(tmp_path / "absent")["status"] == "blocked"


def test_corrupted_deflate_is_reported_as_blocked(project, tmp_path):
    archive = bundle.pack_project(project, tmp_path / "damaged.melodypack")
    with ZipFile(archive) as stream:
        header_offset = stream.getinfo("bundle.json").header_offset
    content = bytearray(archive.read_bytes())
    # Set the first deflate block's reserved BTYPE bit pair.
    content[header_offset + 30 + len("bundle.json")] |= 6
    archive.write_bytes(content)
    assert bundle.inspect_bundle(archive)["status"] == "blocked"


def test_concurrent_save_aborts_export(project, tmp_path, monkeypatch):
    original = bundle._read_source
    output = tmp_path / "unstable.melodypack"

    def read_and_modify(root, name):
        data = original(root, name)
        if name == "草稿.jianpu":
            (root / name).write_bytes(data.replace(b"120", b"121"))
        return data

    monkeypatch.setattr(bundle, "_read_source", read_and_modify)
    with pytest.raises(ValueError, match="草稿.jianpu"):
        bundle.pack_project(project, output)
    assert not output.exists()


def test_interrupted_export_cleans_up_partial_archive(project, tmp_path, monkeypatch):
    output = tmp_path / "failed.melodypack"

    def fail_copy(source, target):
        target.write(b"partial")
        raise OSError("disk full")

    monkeypatch.setattr(bundle.shutil, "copyfileobj", fail_copy)
    with pytest.raises(OSError, match="disk full"):
        bundle.pack_project(project, output)
    assert not output.exists()


def test_unknown_bundle_metadata_is_read_only(project, tmp_path):
    original = bundle.pack_project(project, tmp_path / "old.melodypack")
    extra = tmp_path / "future.melodypack"
    with ZipFile(original) as source, ZipFile(extra, "w") as dest:
        for name in source.namelist():
            data = source.read(name)
            if name == "bundle.json":
                data = json.dumps({**json.loads(data), "unknown": 42})
            dest.writestr(name, data)
    assert bundle.inspect_bundle(extra)["status"] == "read_only"


def test_interrupted_import_leaves_target_unchanged(project, tmp_path, monkeypatch):
    archive = bundle.pack_project(project, tmp_path / "copy.melodypack")
    original = Path.open
    before = set(tmp_path.iterdir())

    def fail_write(self, mode="r", *args, **kwargs):
        if self.suffix == ".drum" and mode == "xb":
            raise OSError("disk full")
        return original(self, mode, *args, **kwargs)

    monkeypatch.setattr(Path, "open", fail_write)
    with pytest.raises(OSError, match="disk full"):
        bundle.import_project_copy(archive, tmp_path / "copy")
    assert set(tmp_path.iterdir()) == before
    assert (project / "乙/鼓.drum").is_file()
