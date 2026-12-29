"""Shared assertions for the desktop and Android three-way planner."""
import itertools
import shutil
from copy import deepcopy
from hashlib import sha256

import pytest

from melody_notation.sync_plan import plan_sync


MANIFEST = ".melody-project.json"
DRUM = "节奏/鼓.drum"
SCORE = "乐谱/主旋律.jianpu"
MIX = "主编排.mtrack"


def revision(name, files, parents=(), dirs=(), project="sample"):
    records = []
    for path, content in {MANIFEST: "manifest", **files}.items():
        raw = content.encode("utf8")
        records.append({"path": path, "size": len(raw), "sha256": sha256(raw).hexdigest()})
    return dict(project_id=project, revision_id=name, parents=list(parents), files=records,
                directories=list(dirs), status="ready")


def checked(base, local, incoming):
    original = deepcopy((base, local, incoming))
    plan = plan_sync(base, local, incoming)
    assert (base, local, incoming) == original
    assert plan == plan_sync(*original)
    if plan["status"] == "conflict":
        assert plan["conflicts"] and plan["reason"]
        assert plan["sources"] == {}  # Never expose a partial tree as ready to apply.
    else:
        assert plan["conflicts"] == []
    return plan


@pytest.mark.parametrize("local_value,incoming_value", list(itertools.product(
    [None, "base", "desktop", "same"], [None, "base", "android", "same"]
)))
def test_single_path_matrix(local_value, incoming_value):
    def head(label, value):
        if value == "base":
            return base
        return revision(label, {} if value is None else {DRUM: value}, ["base"])

    base = revision("base", {DRUM: "base"})
    local, incoming = head("local", local_value), head("incoming", incoming_value)
    result = checked(base, local, incoming)
    if local_value == incoming_value == "base":
        assert result["status"] == "unchanged"
    elif incoming_value == "base":
        assert result["status"] == "local"
    elif local_value == "base":
        assert result["status"] == "incoming"
        assert result["deleted" if incoming_value is None else "changed"] == [DRUM]
    elif local_value != incoming_value:
        assert result["status"] == "conflict"
        assert result["conflicts"] == [DRUM]
        return
    else:
        assert result["status"] == "merge"
        assert result["parents"] == ["local", "incoming"]
    value = incoming_value if local_value == "base" else local_value
    assert (DRUM in result["sources"]) == (value is not None)


def test_two_offline_branches_preserve_edits_and_empty_directories():
    base = revision("base", {SCORE: "v1", DRUM: "v1", MIX: "v1"}, dirs=["废弃"])
    local = revision("local", {SCORE: "v2", DRUM: "v1", MIX: "v1"}, ["base"], dirs=["废弃", "甲/空"])
    incoming = revision("incoming", {SCORE: "v1", DRUM: "v2", "新.staff": "v1"}, ["other"], dirs=["乙"])
    # The caller has already proved base is an ancestor through the intervening revision.
    result = checked(base, local, incoming)
    assert result["status"] == "merge"
    assert result["sources"] == {MANIFEST: "local", SCORE: "local", DRUM: "incoming", "新.staff": "incoming"}
    assert result["added"] == ["新.staff"]
    assert result["changed"] == [DRUM]
    assert result["deleted"] == [MIX]
    assert set(result["directories"]) == {"甲", "甲/空", "乙", "节奏", "乐谱"}
    assert result["directory_deleted"] == ["废弃"]
    assert result["directory_added"] == ["乙"]
    assert result["parents"] == ["local", "incoming"]
    reverse = checked(base, incoming, local)
    assert reverse["status"] == "merge"
    assert reverse["sources"] == {MANIFEST: "local", SCORE: "incoming", DRUM: "local", "新.staff": "local"}
    assert reverse["directories"] == result["directories"]


def test_identical_revision_is_idempotent_even_when_reordered():
    local = revision("same", {SCORE: "abc", DRUM: "xyz"}, ["v0"])
    incoming = deepcopy(local)
    incoming["files"].reverse()
    assert checked(None, local, incoming)["status"] == "unchanged"
    incoming["files"][0]["sha256"] = "0" * 64
    assert checked(None, local, incoming)["status"] == "conflict"


def test_same_revision_cannot_change_parentage_or_baseline_contents():
    base = revision("v1", {DRUM: "1"})
    altered = revision("v1", {DRUM: "2"})
    assert checked(base, altered, revision("v2", {}, ["v1"]))["status"] == "conflict"
    assert checked(None, base, revision("v1", {DRUM: "1"}, ["x"]))["status"] == "conflict"


def test_no_common_base_or_unrelated_project_cannot_delete_anything():
    local = revision("local", {SCORE: "mine"})
    incoming = revision("incoming", {})
    assert checked(None, local, incoming)["status"] == "conflict"
    other = revision("incoming", {}, project="unrelated")
    assert checked(local, local, other)["status"] == "conflict"
    assert checked(other, local, incoming)["status"] == "conflict"


def test_new_file_same_path_with_different_content_requires_confirmation():
    base = revision("v1", {})
    local = revision("v2", {DRUM: "l"}, ["v1"])
    incoming = revision("v3", {DRUM: "r"}, ["v1"])
    local["timestamp"], incoming["timestamp"] = 1, 10**20
    assert checked(base, local, incoming)["conflicts"] == [DRUM]


@pytest.mark.parametrize("remote", [
    {}, {"另一个.drum": "v1"}, {"另一个.drum": "retouched"}, {DRUM: "retouched"},
])
def test_uncertain_rename_or_delete_never_silently_combines_versions(remote):
    base = revision("v1", {DRUM: "v1"})
    local = revision("v2", {"改名.drum": "v1"}, ["v1"])
    incoming = revision("v3", remote, ["v1"])
    assert DRUM in checked(base, local, incoming)["conflicts"]
    assert DRUM in checked(base, incoming, local)["conflicts"]


def test_clear_rename_and_unrelated_edit_merge():
    base = revision("base", {DRUM: "drum", SCORE: "score"})
    local = revision("local", {DRUM: "drum", SCORE: "modified"}, ["base"])
    incoming = revision("incoming", {"改名.drum": "drum", SCORE: "score"}, ["base"])
    result = checked(base, local, incoming)
    assert result["status"] == "merge"
    assert result["sources"] == {MANIFEST: "local", SCORE: "local", "改名.drum": "incoming"}
    assert result["deleted"] == [DRUM]


@pytest.mark.parametrize("left,right", [
    ("DRUM.drum", "drum.drum"), ("甲/É.drum", "甲/E\u0301.drum"),
    ("Piano/left.staff", "piano/right.staff"), ("鼓.drum", "鼓.drum/左.jianpu"),
])
def test_portability_conflicts_across_valid_revisions(left, right):
    base = revision("v1", {})
    local = revision("v2", {left: "a"}, ["v1"])
    incoming = revision("v3", {right: "b"}, ["v1"])
    assert checked(base, local, incoming)["status"] == "conflict"


def test_folder_deleted_while_other_side_added_a_child():
    base = revision("v1", {}, dirs=["节奏"])
    local = revision("v2", {}, ["v1"])
    incoming = revision("v3", {DRUM: "new"}, ["v1"])
    assert checked(base, local, incoming)["status"] == "conflict"


def test_empty_directory_renamed_differently_is_ambiguous():
    base = revision("v1", {}, dirs=["原名"])
    local = revision("v2", {}, ["v1"], dirs=["新名"])
    incoming = revision("v3", {}, ["v1"], dirs=["别名"])
    assert "原名" in checked(base, local, incoming)["conflicts"]


def test_replacing_a_directory_with_a_file_conflicts_with_a_new_child():
    base = revision("v1", {}, dirs=["原稿.staff"])
    local = revision("v2", {"原稿.staff": "new"}, ["v1"])
    incoming = revision("v3", {"原稿.staff/原稿.staff": "other"}, ["v1"])
    assert "原稿.staff" in checked(base, local, incoming)["conflicts"]


@pytest.mark.parametrize("status", ["blocked", "read_only"])
def test_unsupported_versions_cannot_be_planned_for_writing(status):
    local = revision("v1", {DRUM: "one"})
    incoming = revision("v2", {DRUM: "two"}, ["v1"])
    incoming["status"] = status
    assert checked(local, local, incoming)["status"] == "conflict"


@pytest.mark.parametrize("path", ["../逃逸.drum", "C:/绝对.drum", "AUX.drum", ".git/项目.drum"])
def test_illegal_path_cannot_reach_sources(path):
    local = revision("v1", {})
    with pytest.raises(ValueError):
        checked(local, local, revision("v2", {path: "bad"}, ["v1"]))


def test_duplicate_records_cannot_silently_replace_an_entry():
    local = revision("v1", {DRUM: "one"})
    incoming = revision("v2", {DRUM: "two"}, ["v1"])
    incoming["files"].append(local["files"][-1])
    with pytest.raises(ValueError):
        checked(local, local, incoming)


def test_verified_archive_comparison_preserves_every_byte(tmp_path):
    from melody_notation.core import blank_score_text
    from melody_notation.drums import default_drum_pattern
    from melody_notation.project_bundle import inspect_bundle, pack_project
    from melody_notation.workspace import ProjectWorkspace

    workspace = ProjectWorkspace.create(tmp_path, "测试工程")
    workspace.new_folder("节奏")
    workspace.new_folder("乐谱")
    workspace.new_score(SCORE, blank_score_text())
    drum = default_drum_pattern()
    drum.save(workspace.root / DRUM)
    left = shutil.copytree(workspace.root, tmp_path / "desktop")
    right = shutil.copytree(workspace.root, tmp_path / "android")
    (left / SCORE).write_text(blank_score_text("新标题"), encoding="utf8")
    drum.toggle("kick", 0)
    drum.save(right / DRUM)

    reports = []
    for name, tree in [("base", workspace.root), ("l", left), ("r", right)]:
        path = tmp_path / (name + ".melodypack")
        pack_project(tree, path, {"project_id": "demo", "revision_id": name,
                                  "parents": [] if name == "base" else ["base"]})
        reports.append(inspect_bundle(path))
        assert reports[-1]["status"] == "ready"

    def contents():
        return {p.relative_to(tmp_path): p.read_bytes() if p.is_file() else None for p in tmp_path.rglob("*")}

    before = contents()
    result = checked(*reports)
    assert result["status"] == "merge"
    assert result["sources"] == {MANIFEST: "local", SCORE: "local", DRUM: "incoming"}
    assert contents() == before
