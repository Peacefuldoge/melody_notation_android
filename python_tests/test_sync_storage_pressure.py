"""Fail only the chosen I/O inside an isolated pair. Never fill the host volume."""
import errno
import os
from pathlib import Path
import shutil
from threading import Event, Thread

import pytest

from melody_notation import sync_store, sync_transaction
from melody_notation.core import blank_score_text
from melody_notation.project_bundle import import_project_copy, inspect_bundle
from melody_notation.project_sync import sync_command
from melody_notation.workspace import ProjectWorkspace


@pytest.fixture
def pair(tmp_path, monkeypatch):
    monkeypatch.setenv("MELODY_SYNC_HOME", str(tmp_path / "private"))
    shared = tmp_path / "shared"
    shared.mkdir()
    left = ProjectWorkspace.create(tmp_path, "Original").root
    for name in ("A.jianpu", "B.jianpu"):
        (left / name).write_text(blank_score_text("base"), encoding="utf8")
    right = shutil.copytree(left, tmp_path / "Peer")
    first = sync_command(left, "bind", folder=shared)
    joined = sync_command(right, "bind", folder=shared, project_id=first["project_id"])
    assert first["revision_id"] == joined["revision_id"]
    return left, right, shared


def full(*args, **kwargs):
    raise OSError(errno.ENOSPC, "no space left")


def contents(folder):
    return {f.name: f.read_bytes() for f in folder.iterdir() if f.is_file()}


def incoming(left, right):
    for path in left.glob("*.jianpu"):
        path.write_text(blank_score_text("from peer"), encoding="utf8")
    sync_command(left, "refresh")
    proposal = sync_command(right, "refresh")
    assert proposal["status"] == "incoming"
    return proposal


def apply(root, proposal):
    return sync_command(root, "apply", token=proposal["token"], confirmed=True)


@pytest.mark.parametrize(("error", "hint"), [
    (errno.ENOSPC, "空间不足"), (errno.EACCES, "权限"), (errno.EROFS, "只读"),
])
def test_provider_failure_identifies_remedy_and_replays_same_revision(pair, monkeypatch, error, hint):
    left, right, shared = pair
    prior = contents(shared)
    (left / "A.jianpu").write_text(blank_score_text("not sent yet"), encoding="utf8")
    def reject(*args):
        raise OSError(error, "provider refused write")

    with monkeypatch.context() as patch:
        patch.setattr(sync_store.transport, "publish", reject)
        report = sync_command(left, "refresh")
        assert report["status"] == "queued" and report["pending"] == 1
        assert hint in report["message"] and "离线" not in report["message"]
        assert contents(shared) == prior
        assert sync_command(left, "status")["pending"] == 1
    sent = sync_command(left, "refresh")
    assert sent["pending"] == 0 and sent["revision_id"] == report["revision_id"]
    assert sync_command(right, "refresh")["incoming_id"] == report["revision_id"]


def test_denied_marker_read_blocks_publication_until_permissions_return(pair, monkeypatch):
    left, _, shared = pair
    prior = contents(shared)
    (left / "A.jianpu").write_text(blank_score_text("queued"), encoding="utf8")
    real_open = Path.open

    def denied(path, *args, **kwargs):
        if path.parent == shared and path.suffix == ".ready":
            raise PermissionError(errno.EACCES, "cloud access revoked")
        return real_open(path, *args, **kwargs)

    with monkeypatch.context() as patch:
        patch.setattr(Path, "open", denied)
        state = sync_command(left, "refresh")
        assert state["pending"] == 1 and "权限" in state["message"]
    assert contents(shared) == prior
    assert sync_command(left, "refresh")["pending"] == 0


def test_commit_out_of_space_can_finish_rollback_without_another_full_journal(pair, monkeypatch):
    left, right, _ = pair
    proposal = incoming(left, right)
    original = contents(right)
    cache = sync_store.device_path(right)
    save = sync_transaction.atomic_write_text
    exhausted = False

    def fail_commit(*_):
        nonlocal exhausted
        exhausted = True
        full()

    def cannot_allocate_after_commit_error(*args):
        if exhausted:
            full()
        save(*args)

    with monkeypatch.context() as fault:
        fault.setattr(sync_store, "atomic_write_text", fail_commit)
        fault.setattr(sync_transaction, "atomic_write_text", cannot_allocate_after_commit_error)
        with pytest.raises(OSError) as err:
            apply(right, proposal)
        assert err.value.errno == errno.ENOSPC and exhausted
        assert contents(right) == original
        ProjectWorkspace(right)
        assert not (cache / "journal.json").exists()
        assert not list(right.glob(".melody-apply-*"))
    assert sync_command(right, "status")["revision_id"] == proposal["revision_id"]
    assert apply(right, proposal)["status"] == "applied"


def test_local_edit_retry_reuses_only_the_same_private_snapshot(pair, monkeypatch):
    left, right, shared = pair
    cache = sync_store.device_path(left)
    status = sync_command(left, "status")
    history = cache / status["project_id"]
    before, published = contents(history), contents(shared)
    (left / "A.jianpu").write_text(blank_score_text("offline edit"), encoding="utf8")
    original = contents(left)
    with monkeypatch.context() as fault:
        fault.setattr(sync_store, "atomic_write_text", full)
        for _ in range(3):
            with pytest.raises(OSError) as err:
                sync_command(left, "refresh")
            assert err.value.errno == errno.ENOSPC
        assert contents(left) == original and contents(shared) == published
        assert sync_command(left, "status") == status
        kept = contents(history)
        [unrecorded] = kept.keys() - before.keys()
        assert before.items() <= kept.items()
    # The complete package still fits after a failed metadata write. A second
    # full package might not. Retrying must not allocate one.
    monkeypatch.setattr(sync_store, "pack_project", lambda *_: pytest.fail("repacked existing snapshot"))
    sent = sync_command(left, "refresh")
    assert sent["pending"] == 0 and sent["revision_id"] == Path(unrecorded).stem
    assert contents(history) == kept
    apply(right, sync_command(right, "refresh"))
    assert (left / "A.jianpu").read_bytes() == (right / "A.jianpu").read_bytes()


def test_save_racing_a_failed_queue_write_keeps_both_versions(pair, monkeypatch, tmp_path):
    left, _, shared = pair
    status = sync_command(left, "status")
    history = sync_store.device_path(left) / status["project_id"]
    before = set(history.glob("*.melodypack"))
    source = left / "A.jianpu"
    newer = tmp_path / "prepared"
    source.write_bytes(blank_score_text("unique-1").encode())
    newer.write_bytes(blank_score_text("unique-2").encode())
    first = source.read_bytes()
    failed, go, done = Event(), Event(), Event()
    read = sync_transaction._read_source

    def external_save():
        if go.wait(5):
            os.replace(newer, source)
            done.set()

    def fail_save(*_):
        failed.set()
        full()

    def read_before_replacement(root, name):
        data = read(root, name)
        if name == source.name and failed.is_set() and not go.is_set():
            go.set()
            assert done.wait(5)
        return data

    writer = Thread(target=external_save)
    writer.start()
    try:
        with monkeypatch.context() as fault:
            fault.setattr(sync_store, "atomic_write_text", fail_save)
            fault.setattr(sync_transaction, "_read_source", read_before_replacement)
            with pytest.raises(OSError) as err:
                sync_command(left, "refresh")
            assert err.value.errno == errno.ENOSPC
    finally:
        go.set()  # With no rescan the external save happens just after the error.
        writer.join(5)
    assert done.is_set() and b"unique-2" in source.read_bytes()
    [retained] = set(history.glob("*.melodypack")) - before
    sent = sync_command(left, "refresh")
    assert sent["revision_id"] != retained.stem
    assert not list(shared.glob(f"*{retained.stem}*"))
    recovered = import_project_copy(retained, tmp_path / "recovered")
    assert (recovered / source.name).read_bytes() == first
    assert b"unique-2" in source.read_bytes()


def test_an_unregistered_peer_snapshot_is_never_used_for_a_local_save(pair):
    left, right, shared = pair
    status = sync_command(left, "status")
    local = sync_store.device_path(left) / status["project_id"]
    remote = sync_store.device_path(right) / status["project_id"]
    for root in (left, right):
        (root / "A.jianpu").write_bytes(blank_score_text("identical").encode())
    away = shared.rename(shared.with_name("away"))
    peer_id = sync_command(right, "refresh")["revision_id"]
    peer_file = peer_id + ".melodypack"
    shutil.copyfile(remote / peer_file, local / peer_file)
    ours = sync_command(left, "refresh")["revision_id"]
    assert ours != peer_id
    away.rename(shared)
    assert sync_command(left, "refresh")["pending"] == 0
    assert not list(shared.glob(f"*{peer_id}*"))
    assert inspect_bundle(local / peer_file)["revision_id"] == peer_id
    assert not sync_command(left, "backups")["backups"]


def test_superseded_capture_is_recoverable_through_the_mobile_backup_menu(pair, monkeypatch):
    left, _, shared = pair
    file = left / "A.jianpu"
    file.write_bytes(blank_score_text("not yet queued").encode())
    retained = file.read_bytes()
    with monkeypatch.context() as patch:
        patch.setattr(sync_store, "atomic_write_text", full)
        with pytest.raises(OSError):
            sync_command(left, "refresh")
    file.write_bytes(blank_score_text("more recent").encode())
    latest = sync_command(left, "refresh")
    remote = contents(shared)
    [backup] = sync_command(left, "backups")["backups"]
    assert backup["revision_id"] != latest["revision_id"]
    assert sync_command(left, "backups")["backups"] == [backup]
    proposal = sync_command(left, "preview_backup", revision_id=backup["revision_id"])
    assert proposal["status"] == "restore" and proposal["changed"] == ["A.jianpu"]
    assert b"more recent" in file.read_bytes() and contents(shared) == remote
    result = sync_command(left, "apply", token=proposal["token"], resolution="restore", confirmed=True)
    assert result["backup"] == latest["revision_id"] and file.read_bytes() == retained
    assert contents(shared) == remote


@pytest.mark.parametrize("change", ["new_parent", "damaged"])
def test_retry_validates_both_parent_and_captured_archive(pair, monkeypatch, change):
    left, _, shared = pair
    status = sync_command(left, "status")
    history = sync_store.device_path(left) / status["project_id"]
    before = set(history.glob("*.melodypack"))
    source = left / "A.jianpu"
    first = blank_score_text("same content").encode()
    source.write_bytes(first)
    with monkeypatch.context() as fault:
        fault.setattr(sync_store, "atomic_write_text", full)
        with pytest.raises(OSError):
            sync_command(left, "refresh")
    [unrecorded] = set(history.glob("*.melodypack")) - before
    if change == "damaged":
        unrecorded.write_bytes(b"incomplete")
        with pytest.raises(ValueError):
            sync_command(left, "refresh")
        assert unrecorded.read_bytes() == b"incomplete"
        assert sync_command(left, "status") == status
    else:
        source.write_bytes(blank_score_text("intermediate").encode())
        parent = sync_command(left, "refresh")["revision_id"]
        source.write_bytes(first)
        sent = sync_command(left, "refresh")["revision_id"]
        assert sent != unrecorded.stem
        assert inspect_bundle(history / f"{sent}.melodypack")["parents"] == [parent]
        assert inspect_bundle(unrecorded)["parents"] == [status["revision_id"]]
    assert not list(shared.glob(f"*{unrecorded.stem}*"))
    assert source.read_bytes() == first


@pytest.mark.parametrize("stage", ["history", "receive"])
def test_denied_archive_access_pauses_upload_until_permission_returns(pair, monkeypatch, stage):
    left, right, shared = pair
    (left / "A.jianpu").write_text(blank_score_text("pending"), encoding="utf8")
    (right / "B.jianpu").write_text(blank_score_text("incoming"), encoding="utf8")
    incoming_id = sync_command(right, "refresh")["revision_id"]
    prior = contents(shared)
    size = sync_store.transport.regular_size

    def denied(path, limit):
        if (path.parent == shared and path.suffix == ".melodypack"
                and (incoming_id in path.name) == (stage == "receive")):
            raise PermissionError(errno.EACCES, "provider denied read")
        return size(path, limit)

    with monkeypatch.context() as fault:
        fault.setattr(sync_store.transport, "regular_size", denied)
        report = sync_command(left, "refresh")
        assert report["pending"] == 1 and "权限" in report["message"]
        assert contents(shared) == prior
    recovered = sync_command(left, "refresh")
    assert recovered["pending"] == 0 and recovered["status"] == "merge"


def test_queue_failure_does_not_discard_a_unique_snapshot_after_an_external_edit(pair, monkeypatch):
    left, _, shared = pair
    status = sync_command(left, "status")
    cache = sync_store.device_path(left)
    history = cache / status["project_id"]
    original = contents(history)
    file = left / "A.jianpu"
    file.write_text(blank_score_text("captured"), encoding="utf8")

    def changed_after_capture(*args):
        file.write_text(blank_score_text("newer"), encoding="utf8")
        full()

    with monkeypatch.context() as fault:
        fault.setattr(sync_store, "atomic_write_text", changed_after_capture)
        with pytest.raises(OSError):
            sync_command(left, "refresh")
    assert b"newer" in file.read_bytes()
    assert original.items() <= contents(history).items()
    assert len(contents(history)) == len(original) + 1
    assert len(list(shared.glob("*.ready"))) == 1


def test_error_after_persisting_queue_never_removes_its_snapshot(pair, monkeypatch):
    left, right, shared = pair
    (left / "A.jianpu").write_text(blank_score_text("survives"), encoding="utf8")
    save = sync_store.atomic_write_text

    def late_error(*args):
        save(*args)
        full()

    with monkeypatch.context() as fault:
        fault.setattr(sync_store, "atomic_write_text", late_error)
        with pytest.raises(OSError):
            sync_command(left, "refresh")
    pending = sync_command(left, "status")
    assert pending["pending"] == 1
    sent = sync_command(left, "refresh")
    assert sent["pending"] == 0 and sent["revision_id"] == pending["revision_id"]
    assert len(list(shared.glob("*.ready"))) == 2
    assert sync_command(right, "refresh")["incoming_id"] == sent["revision_id"]


@pytest.mark.parametrize("phase", ["staging", "restore", "mark", "cleanup"])
def test_also_exhausting_storage_mid_recovery_is_retryable(pair, monkeypatch, phase):
    left, right, shared = pair
    proposal = incoming(left, right)
    cache = sync_store.device_path(right)
    original, published = contents(right), contents(shared)
    attempted = []
    install = sync_transaction._install
    rename = Path.rename

    def short_write(path, data):
        path.write_bytes(data[:3])
        attempted.append("staging")
        full()

    def fail_restore(staged, destination):
        if staged.suffix == ".old":
            attempted.append("restore")
            full()
        install(staged, destination)

    def fail_cleanup(*_):
        attempted.append("cleanup")
        full()

    def fail_mark(source, target):
        if source == cache / "journal.json":
            attempted.append("mark")
            full()
        return rename(source, target)

    with monkeypatch.context() as fault:
        if phase == "staging":
            fault.setattr(sync_transaction, "_write_bytes", short_write)
        else:
            fault.setattr(sync_store, "atomic_write_text", full)
            if phase == "restore":
                fault.setattr(sync_transaction, "_install", fail_restore)
            elif phase == "mark":
                fault.setattr(Path, "rename", fail_mark)
            else:
                fault.setattr(sync_transaction, "_cleanup", fail_cleanup)
        with pytest.raises(OSError) as err:
            apply(right, proposal)
        assert err.value.errno == errno.ENOSPC and attempted == [phase]
        assert sync_command(right, "status")["revision_id"] == proposal["revision_id"]
        if phase == "cleanup":
            # The restored originals can be opened after another interruption.
            # Cleanup must never attempt to undo a completed rollback twice.
            fault.setattr(sync_transaction, "_undo", lambda *_: pytest.fail("repeated rollback"))
            with pytest.raises(OSError):
                ProjectWorkspace(right)
    ProjectWorkspace(right)
    assert contents(right) == original and contents(shared) == published
    assert not list(right.glob(".melody-apply-*"))
    assert not (cache / "journal.json").exists()
    assert not (cache / "rollback.json").exists()
    assert apply(right, proposal)["status"] == "applied"
    assert (right / "A.jianpu").read_bytes() == (left / "A.jianpu").read_bytes()
