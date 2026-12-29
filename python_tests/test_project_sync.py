"""Public synchronizer contract. All data belongs to disposable local projects."""
from hashlib import sha256
import json
from pathlib import Path
import shutil
from zipfile import ZipFile

import pytest

from melody_notation import project_sync as sync
from melody_notation.core import blank_score_text
from melody_notation.project_bundle import inspect_bundle
from melody_notation.workspace import ProjectWorkspace


def command(root, action="refresh", **options):
    return sync.sync_command(root, action, **options)


def change(root, name, title):
    (root / name).write_text(blank_score_text(title), encoding="utf8")


def music(root):
    return {p.relative_to(root).as_posix(): p.read_bytes() for p in root.rglob("*")
            if p.is_file() and not any(part.startswith(".melody-sync") for part in p.relative_to(root).parts)}


def apply(root, proposal, resolution="merge", **kwargs):
    return command(root, "apply", token=proposal["token"], confirmed=True, resolution=resolution, **kwargs)


@pytest.fixture(autouse=True)
def device(tmp_path, monkeypatch):
    monkeypatch.setenv("MELODY_SYNC_HOME", str(tmp_path / "private"))


@pytest.fixture
def projects(tmp_path):
    folder = tmp_path / "shared"
    folder.mkdir()
    one, two = (tmp_path / f"local{i}" for i in range(2))
    one.mkdir()
    two.mkdir()
    root = ProjectWorkspace.create(one, "双端").root
    (root / "空").mkdir()
    change(root, "A.jianpu", "v1")
    change(root, "B.jianpu", "v1")
    other = shutil.copytree(root, two / root.name)
    return root, other, folder


@pytest.fixture
def pair(projects):
    left, right, folder = projects
    first = command(left, "bind", folder=folder)
    assert first["enabled"] and first["pending"] == 0
    assert first["project_id"] and first["revision_id"]
    discovered = command(right, "discover", folder=folder)["projects"]
    assert [item["project_id"] for item in discovered] == [first["project_id"]]
    joined = command(right, "bind", folder=folder, project_id=first["project_id"])
    assert joined["revision_id"] == first["revision_id"]
    assert joined["status"] == "idle"
    return projects


def test_opt_in_only_and_channel_isolation(projects, tmp_path):
    left, right, shared = projects
    before = list(left.iterdir())
    assert command(left, "status")["status"] == "disabled"
    assert command(left)["status"] == "disabled"
    assert list(left.iterdir()) == before and not (tmp_path / "private").exists()
    for unsafe in (left, left / "空", left.parent, tmp_path / "private"):
        with pytest.raises((ValueError, OSError)):
            command(left, "bind", folder=unsafe)
    assert command(left, "status")["status"] == "disabled"
    a = command(left, "bind", folder=shared)
    b = command(right, "bind", folder=shared)
    assert a["project_id"] != b["project_id"]
    change(right, "A.jianpu", "unrelated")
    command(right)
    assert command(left)["status"] == "idle"
    assert len(command(left, "discover", folder=shared)["projects"]) == 2


def test_out_of_space_at_first_binding_does_not_make_project_unopenable(projects, monkeypatch):
    from melody_notation import sync_store
    root, _, folder = projects
    before = music(root)

    def fail(path, data):
        path.write_bytes(data[:7])
        raise OSError("disk full")

    with monkeypatch.context() as patch:
        patch.setattr(sync_store, "_write_bytes", fail)
        with pytest.raises(OSError, match="disk full"):
            command(root, "bind", folder=folder)
    assert ProjectWorkspace(root).name == "双端"
    assert not (root / ".melody-sync-id").exists()
    assert music(root) == before and not list(folder.iterdir())
    assert command(root, "bind", folder=folder)["status"] == "idle"


def test_android_without_hard_links_still_installs_exclusively(tmp_path, monkeypatch):
    import errno
    import sys
    from types import SimpleNamespace
    from melody_notation import sync_transaction

    def deny_link(*args):
        raise PermissionError(errno.EACCES, "android denied hard link")

    class File:
        def __init__(self, name):
            self.path = Path(name)

        def toPath(self):
            return self.path

    def move(source, target):
        if target.exists():
            raise FileExistsError(target)
        source.rename(target)

    monkeypatch.setattr(sync_transaction.os, "link", deny_link)
    monkeypatch.setitem(sys.modules, "java.io", SimpleNamespace(File=File))
    monkeypatch.setitem(sys.modules, "java.nio.file", SimpleNamespace(Files=SimpleNamespace(move=move)))
    staged, target = tmp_path / "staged", tmp_path / "live"
    staged.write_bytes(b"saved")
    sync_transaction._install_posix(staged, target)
    assert not staged.exists() and target.read_bytes() == b"saved"
    staged.write_bytes(b"new")
    with pytest.raises(FileExistsError):
        sync_transaction._install_posix(staged, target)
    assert target.read_bytes() == b"saved" and staged.read_bytes() == b"new"


def test_join_existing_requires_explicit_decision_and_keeps_both(projects, tmp_path):
    left, right, shared = projects
    first = command(left, "bind", folder=shared)
    change(right, "A.jianpu", "我的同名工程")
    mine = music(right)
    original = music(left)
    proposal = command(right, "bind", folder=shared, project_id=first["project_id"])
    assert proposal["status"] == "conflict" and proposal["token"]
    assert music(right) == mine and len(list(shared.glob("*.ready"))) == 1
    with pytest.raises(ValueError):
        apply(right, proposal)
    destination = tmp_path / "传入副本"
    command(right, "copy", token=proposal["token"], destination=destination)
    assert music(destination) == original and not command(destination, "status")["enabled"]
    with pytest.raises(FileExistsError):
        command(right, "copy", token=proposal["token"], destination=destination)
    report = apply(right, proposal, "incoming")
    assert report["backup"] and music(right) == original
    assert command(left)["status"] == "idle"
    restore = command(right, "preview_backup", revision_id=report["backup"])
    apply(right, restore, "restore")
    assert music(right) == mine


def test_status_does_not_claim_sync_for_offline_queue_or_unreviewed_offer(pair, tmp_path):
    left, right, shared = pair
    offline = tmp_path / "offline"
    shared.rename(offline)
    change(left, "A.jianpu", "keep this edit")
    assert command(left)["pending"] == 1
    saved = command(left, "status")
    assert saved["status"] == "queued" and saved["pending"] == 1
    assert "已同步" not in saved["message"]
    offline.rename(shared)
    assert command(left)["pending"] == 0
    preview = command(right)
    assert preview["status"] == "incoming"
    assert "已同步" not in command(right, "status")["message"]
    apply(right, preview)
    assert command(right)["message"] == "已同步"


def test_receive_is_preview_only_and_stale_confirm_is_rejected(pair):
    left, right, shared = pair
    prior = music(right)
    change(left, "A.jianpu", "received")
    sent = command(left)
    proposal = command(right)
    assert proposal["status"] == "incoming" and proposal["changed"] == ["A.jianpu"]
    assert proposal["incoming_id"] == sent["revision_id"] and music(right) == prior
    assert command(right)["token"] == proposal["token"]
    for options in ({"dirty": ["missing"]}, {"recording": True}):
        with pytest.raises(ValueError):
            apply(right, proposal, **options)
    with pytest.raises(ValueError):
        command(right, "apply", token=proposal["token"], resolution="merge")
    with pytest.raises(ValueError):
        command(right, "apply", token="invalid", resolution="merge", confirmed=True)
    assert music(right) == prior
    change(right, "B.jianpu", "edited during confirmation")
    external = music(right)
    with pytest.raises(ValueError):
        apply(right, proposal)
    assert music(right) == external
    assert command(right)["status"] == "merge"


def test_offline_replay_merge_two_parents_and_late_arrivals(pair, tmp_path):
    left, right, shared = pair
    first = command(left, "status")["revision_id"]
    away = shared.rename(tmp_path / "offline")
    change(left, "A.jianpu", "left")
    change(right, "B.jianpu", "right")
    (right / "新增空目录").mkdir()
    a = command(left)
    b = command(right)
    assert a["pending"] == b["pending"] == 1
    assert a["status"] == b["status"] == "queued"
    assert command(left)["pending"] == 1
    assert len(list(away.glob("*.ready"))) == 1
    old = {p.name: p.read_bytes() for p in away.iterdir()}
    away.rename(shared)
    assert command(left)["pending"] == 0
    pending = command(right)
    assert pending["status"] == "merge" and pending["pending"] == 0
    assert pending["changed"] == ["A.jianpu"]
    merged = apply(right, pending)
    assert merged["backup"] == b["revision_id"]
    assert music(right)["A.jianpu"] == music(left)["A.jianpu"]
    assert b"right" in music(right)["B.jianpu"]
    command(right)
    archives = {m["revision_id"]: m for m in map(inspect_bundle, shared.glob("*.melodypack"))}
    assert set(archives[merged["revision_id"]]["parents"]) == {a["revision_id"], b["revision_id"]}
    assert first in archives and len(archives) == 4
    proposal = command(left)
    assert proposal["status"] == "incoming"
    apply(left, proposal)
    assert music(left) == music(right) and (left / "新增空目录").is_dir()
    for name, data in old.items():
        assert (shared / name).read_bytes() == data
        (shared / name).touch()
    for root in (left, right, left, right):
        assert command(root)["status"] == "idle"
    assert len(list(shared.glob("*.ready"))) == 4


def test_confirmation_cannot_follow_a_new_local_revision_while_offline(pair, tmp_path):
    left, right, shared = pair
    change(left, "A.jianpu", "on peer")
    command(left)
    previous = command(right)
    shared.rename(tmp_path / "offline")
    change(right, "B.jianpu", "local after preview")
    assert command(right)["status"] == "queued"
    prior = music(right)
    with pytest.raises(ValueError, match="预览"):
        apply(right, previous)
    assert music(right) == prior


@pytest.mark.parametrize("delete", [False, True])
@pytest.mark.parametrize("choice", ["local", "incoming"])
def test_offline_conflict_keeps_full_versions_and_resolves(pair, tmp_path, delete, choice):
    left, right, shared = pair
    change(left, "A.jianpu", "edit")
    if delete:
        (right / "A.jianpu").unlink()
    else:
        change(right, "A.jianpu", "other")
    original = music(right)
    received = music(left)
    command(left)
    report = command(right)
    assert report["status"] == "conflict" and report["conflicts"] == ["A.jianpu"]
    assert music(right) == original
    copy = tmp_path / "conflict-copy"
    command(right, "copy", token=report["token"], destination=copy)
    assert music(copy) == received
    result = apply(right, report, choice)
    assert music(right) == (original if choice == "local" else received)
    assert result["backup"] in {v["revision_id"] for v in command(right, "backups")["backups"]}
    command(right)
    come_back = command(left)
    if come_back["status"] == "incoming":
        apply(left, come_back)
    assert music(left) == music(right)
    assert command(left)["status"] == command(right)["status"] == "idle"


def test_ignore_partial_damage_and_retry_without_publishing_private_files(pair):
    left, right, shared = pair
    for name in ("密码.txt", "说明.pdf", "本地.wav"):
        (left / name).write_bytes(b"private")
    before = music(right)
    change(left, "A.jianpu", "future")
    sent = command(left)
    [marker] = shared.glob("*" + sent["revision_id"] + "*.ready")
    pack = marker.with_suffix(".melodypack")
    valid = pack.read_bytes()
    meta = json.loads(marker.read_bytes())
    assert meta["sha256"] == sha256(valid).hexdigest() and meta["size"] == len(valid)
    with ZipFile(pack) as archive:
        assert set(archive.namelist()) == {"bundle.json", "project/.melody-project.json",
                                          "project/A.jianpu", "project/B.jianpu"}
    marker_bytes = marker.read_bytes()
    marker.unlink()
    assert command(right)["status"] == "idle"
    marker.write_bytes(b"{")
    assert not command(right)["token"]
    marker.write_bytes(marker_bytes)
    # A cloud service may deliver the completion marker before the package.
    # Never report convergence or apply anything based on that marker alone.
    delayed = pack.rename(pack.with_suffix(".waiting"))
    waiting = command(right)
    assert waiting["status"] == "warning" and not waiting["token"]
    assert waiting["pending"] == 0 and music(right) == before
    delayed.rename(pack)
    pack.write_bytes(valid[:-3])
    assert not command(right)["token"] and music(right) == before
    pack.write_bytes(valid)
    proposal = command(right)
    assert proposal["status"] == "incoming"
    apply(right, proposal)
    assert b"future" in music(right)["A.jianpu"]
    assert command(right)["status"] == "idle"


def test_abandoned_marker_is_a_warning_not_a_phantom_outbox(pair):
    left, right, shared = pair
    [complete] = shared.glob("*.ready")
    partial = shared / (complete.name.rsplit("-", 1)[0] + "-" + "a" * 32 + ".ready")
    with partial.open("xb") as f:
        f.write(b'{"')
    for root in (left, right):
        result = command(root)
        assert result["pending"] == 0 and result["status"] == "warning"
        assert "完成标记" in result["message"] and "已同步" not in result["message"]
        assert not result["token"]
    assert partial.read_bytes() == b'{"'


def test_pause_reconnect_and_restore_preserves_unmanaged_files(pair):
    left, right, shared = pair
    state = command(left, "disable")
    count = len(list(shared.iterdir()))
    change(left, "A.jianpu", "paused edit")
    assert command(left)["status"] == "disabled" and len(list(shared.iterdir())) == count
    original = music(right)
    (right / "private.wav").write_bytes(b"local audio")
    command(left, "bind", folder=shared, project_id=state["project_id"])
    p = command(right)
    result = apply(right, p)
    assert (right / "private.wav").read_bytes() == b"local audio"
    command(right, "disable")
    previous = command(right, "preview_backup", revision_id=result["backup"])
    assert previous["status"] == "restore"
    restored = apply(right, previous, "restore")
    assert not restored["enabled"] and restored["revision_id"] != result["backup"]
    assert music(right) == {**original, "private.wav": b"local audio"}


def test_rebinding_old_queue_requires_proof_of_channel(pair, tmp_path):
    left, _, shared = pair
    original = command(left, "status")
    offline = shared.rename(tmp_path / "offline")
    change(left, "A.jianpu", "private pending work")
    assert command(left)["pending"] == 1
    command(left, "disable")
    unrelated = tmp_path / "unrelated"
    unrelated.mkdir()
    with pytest.raises(ValueError, match="同步工程"):
        command(left, "bind", folder=unrelated, project_id=original["project_id"])
    assert not list(unrelated.iterdir())
    assert command(left, "status")["enabled"] is False
    assert command(left, "status")["pending"] == 1
    # New mount path, but the completed parent matches a known local revision.
    resumed = command(left, "bind", folder=offline, project_id=original["project_id"])
    assert resumed["pending"] == 0
    assert len(list(offline.glob("*.ready"))) == 2


def test_remounted_empty_directory_does_not_receive_a_private_queue(pair, tmp_path):
    left, _, shared = pair
    old = shared.rename(tmp_path / "real")
    shared.mkdir()
    change(left, "A.jianpu", "not for this directory")
    result = command(left)
    assert result["status"] == "queued" and result["pending"] == 1
    assert not list(shared.iterdir())
    shared.rmdir()
    old.rename(shared)
    assert command(left)["pending"] == 0


def test_first_marker_silently_truncated_by_provider_must_not_acknowledge(projects, monkeypatch):
    from contextlib import contextmanager
    from pathlib import Path

    left, right, folder = projects
    real_open = Path.open

    @contextmanager
    def truncate_after_close(path):
        with real_open(path, "xb") as stream:
            yield stream
        path.write_bytes(b"{")

    def provider_open(path, mode="r", *args, **kwargs):
        if path.parent == folder and path.suffix == ".ready" and mode == "xb":
            return truncate_after_close(path)
        return real_open(path, mode, *args, **kwargs)

    with monkeypatch.context() as patch:
        patch.setattr(Path, "open", provider_open)
        failed = command(left, "bind", folder=folder)
    assert failed["status"] == "queued" and failed["pending"] == 1
    [broken] = folder.glob("*.ready")
    retried = command(left)
    assert retried["pending"] == 0 and retried["revision_id"] == failed["revision_id"]
    assert broken.read_bytes() == b"{" and len(list(folder.glob("*.ready"))) == 2
    joined = command(right, "bind", folder=folder, project_id=failed["project_id"])
    assert joined["revision_id"] == retried["revision_id"] and not joined["token"]


def test_interrupted_transfer_reuses_revision_and_never_replaces_partial_bytes(pair, monkeypatch):
    from melody_notation import sync_transport
    left, right, folder = pair
    change(left, "A.jianpu", "on disk")
    original = sync_transport._transfer
    partial = []

    def cut(source, target=None):
        if target and target.parent == folder:
            with target.open("xb") as stream:
                stream.write(b"incomplete")
            partial.append(target)
            raise OSError("offline")
        return original(source, target)

    with monkeypatch.context() as patch:
        patch.setattr(sync_transport, "_transfer", cut)
        queued = command(left)
    assert queued["status"] == "queued" and queued["pending"] == 1
    assert command(right)["status"] == "idle"
    sent = command(left)
    assert sent["revision_id"] == queued["revision_id"] and sent["pending"] == 0
    assert partial[0].read_bytes() == b"incomplete"
    assert not partial[0].with_suffix(".ready").exists()
    assert command(right)["incoming_id"] == sent["revision_id"]


@pytest.mark.parametrize("lost", ["marker", "archive", "corrupt"])
def test_repair_missing_published_head_when_previous_revision_proves_identity(pair, lost):
    left, right, shared = pair
    change(left, "A.jianpu", "repair")
    sent = command(left)
    [marker] = shared.glob("*" + sent["revision_id"] + "*.ready")
    archive = marker.with_suffix(".melodypack")
    if lost == "corrupt":
        archive.write_bytes(b"x" * archive.stat().st_size)
    else:
        (marker if lost == "marker" else archive).unlink()
    unchanged = {p.name: p.read_bytes() for p in shared.iterdir()}
    assert not command(right)["token"]
    repaired = command(left)
    assert repaired["revision_id"] == sent["revision_id"]
    proposal = command(right)
    assert proposal["incoming_id"] == sent["revision_id"]
    apply(right, proposal)
    assert music(left) == music(right)
    for name, prior in unchanged.items():
        assert (shared / name).read_bytes() == prior
    count = len(list(shared.iterdir()))
    command(left)
    command(right)
    assert len(list(shared.iterdir())) == count


def test_snapshot_after_confirmation_aborts_on_late_external_edit(pair, monkeypatch):
    from melody_notation import sync_transaction
    left, right, _ = pair
    change(left, "A.jianpu", "remote")
    command(left)
    preview = command(right)
    real_write = sync_transaction.atomic_write_text

    def late_change(path, text):
        result = real_write(path, text)
        if path.name == "journal.json" and json.loads(text)["prepared"]:
            change(right, "A.jianpu", "late external edit")
        return result

    with monkeypatch.context() as patch:
        patch.setattr(sync_transaction, "atomic_write_text", late_change)
        with pytest.raises(ValueError):
            apply(right, preview)
    assert b"late external edit" in music(right)["A.jianpu"]
    assert command(right, "status")["revision_id"] == preview["revision_id"]
    assert not list(right.glob(".melody-apply-*"))


def test_power_failure_after_state_commit_keeps_new_head_and_backup(pair, monkeypatch):
    from melody_notation import sync_transaction
    left, right, _ = pair
    before = music(right)
    change(left, "A.jianpu", "after")
    (left / "B.jianpu").unlink()
    new = command(left)["revision_id"]
    proposal = command(right)

    class Cut(BaseException):
        pass

    def crash(*_):
        raise Cut

    with monkeypatch.context() as patch:
        patch.setattr(sync_transaction, "_cleanup", crash)
        with pytest.raises(Cut):
            apply(right, proposal)
    ProjectWorkspace(right)
    assert music(right) == music(left)
    assert command(right, "status")["revision_id"] == new
    backup = command(right, "backups")["backups"][0]
    restore = command(right, "preview_backup", revision_id=backup["revision_id"])
    apply(right, restore, "restore")
    assert music(right) == before


def test_parallel_confirmations_of_same_merge_converge(pair):
    left, right, shared = pair
    change(left, "A.jianpu", "left")
    change(right, "B.jianpu", "right")
    command(left)
    b = command(right)
    a = command(left)
    assert a["status"] == b["status"] == "merge"
    one = apply(left, a)
    two = apply(right, b)
    assert music(left) == music(right)
    assert one["revision_id"] == two["revision_id"]
    for device in (left, right, left, right):
        assert command(device)["status"] == "idle"
    assert len(list(shared.glob("*.ready"))) == 4


@pytest.mark.parametrize("reverse", (False, True))
def test_rename_case_only_rollback_before_state_commit(pair, monkeypatch, reverse):
    from melody_notation.sync_store import Store
    left, right, _ = pair
    (left / "A.jianpu").rename(left / "tmp.jianpu").rename(left / "a.jianpu")
    (left / "B.jianpu").rename(left / "tmp.jianpu").rename(left / "b.jianpu")
    if reverse:
        command(left)
        apply(right, command(right))
        (left / "a.jianpu").rename(left / "tmp.jianpu").rename(left / "A.jianpu")
    before = music(right)
    command(left)
    proposal = command(right)
    assert proposal["status"] == "incoming"

    def fail(*_):
        raise OSError("disk full")

    with monkeypatch.context() as patch:
        patch.setattr(Store, "backup", fail)
        with pytest.raises(OSError, match="disk full"):
            apply(right, proposal)
    ProjectWorkspace(right)
    assert music(right) == before
    assert command(right)["token"] == proposal["token"]


def test_recovery_if_posix_link_restored_but_parked_name_remains(pair, monkeypatch):
    from melody_notation import sync_transaction
    from melody_notation.sync_store import Store
    left, right, _ = pair
    before = music(right)
    change(left, "A.jianpu", "new")
    command(left)
    proposal = command(right)

    class Restart(BaseException):
        pass

    install = sync_transaction._install
    def install_and_stop(staged, live):
        if staged.suffix == ".old":
            # Same-inode state after os.link and before unlink; simulate on
            # Windows filesystems which may not allow creating hard links.
            shutil.copyfile(staged, live)
            raise Restart
        install(staged, live)

    def fail(*_):
        raise OSError("disk full")

    with monkeypatch.context() as patch:
        patch.setattr(Store, "backup", fail)
        patch.setattr(sync_transaction, "_install", install_and_stop)
        with pytest.raises(Restart):
            apply(right, proposal)
    original = sync_transaction.os.path.samefile

    def samefile(a, b):
        if ".old" in (Path(a).suffix, Path(b).suffix):
            return True
        return original(a, b)

    monkeypatch.setattr(sync_transaction.os.path, "samefile", samefile)
    ProjectWorkspace(right)
    assert music(right) == before


def test_interrupted_switch_rolled_back_on_workspace_open(pair, monkeypatch):
    from melody_notation import sync_transaction
    left, right, _ = pair
    before = music(right)
    old_head = command(right, "status")["revision_id"]
    change(left, "A.jianpu", "partial")
    (left / "B.jianpu").unlink()
    change(left, "C.jianpu", "new")
    command(left)
    proposal = command(right)

    class PowerCut(BaseException):
        pass

    install = sync_transaction._install
    def interrupt(*args):
        install(*args)
        raise PowerCut

    with monkeypatch.context() as patch:
        patch.setattr(sync_transaction, "_install", interrupt)
        with pytest.raises(PowerCut):
            apply(right, proposal)
    ProjectWorkspace(right)
    assert music(right) == before
    assert command(right, "status")["revision_id"] == old_head
    apply(right, command(right))
    assert music(left) == music(right)


def test_merge_rechecks_new_references_and_never_commits_dangling_mix(pair):
    from melody_notation.arrangement import Arrangement, add_clip
    left, right, _ = pair
    # One writer removes an unused source. The other starts using it in a new mix.
    (left / "A.jianpu").unlink()
    change(right, "A.jianpu", "prepared")
    (right / "A.jianpu").write_text("title: A\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n| 0 - - - |\n", encoding="utf8")
    # Establish a playable common starting point.
    (left / "A.jianpu").write_bytes((right / "A.jianpu").read_bytes())
    command(left)
    intermediate = command(right)
    if intermediate["token"]:
        apply(right, intermediate)
    command(right)
    intermediate = command(left)
    if intermediate["token"]:
        apply(left, intermediate)
    (left / "A.jianpu").unlink()
    mix = right / "引用.mtrack"
    arrangement = Arrangement()
    add_clip(arrangement, mix, right / "A.jianpu")
    arrangement.save(mix)
    before = music(right)
    command(left)
    proposal = command(right)
    assert proposal["status"] == "conflict"
    assert "A.jianpu" in proposal["message"] and music(right) == before
    with pytest.raises(ValueError):
        apply(right, proposal)
    assert music(right) == before
