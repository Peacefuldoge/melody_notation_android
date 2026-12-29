import json
import pytest

from melody_notation import android_bridge as bridge
from melody_notation.workspace import ProjectWorkspace


def test_sync_bridge_returns_objects_and_keeps_errors_in_envelope(tmp_path, monkeypatch):
    monkeypatch.setenv("MELODY_SYNC_HOME", "")
    sync_home = tmp_path / "private"
    assert json.loads(bridge.configure_sync_home(str(sync_home)))["ok"]
    folder = tmp_path / "mirror"
    folder.mkdir()
    root = str(ProjectWorkspace.create(tmp_path, "local").root)

    def call(action, opts=None):
        return json.loads(bridge.project_sync_command(root, action, json.dumps(opts or {})))

    assert not call("status")["data"]["enabled"]
    assert not json.loads(bridge.project_sync_command(root, "bind", "["))["ok"]
    assert not call("bind", {"folder": root})["ok"]
    result = call("bind", {"folder": str(folder)})
    assert result["ok"] and result["data"]["status"] == "idle"
    assert list(sync_home.rglob("state.json"))
    assert call("discover", {"folder": str(folder)})["data"]["projects"][0]["name"] == "local"
    assert not call("apply", {"token": "forged", "confirmed": True})["ok"]
    assert not call("disable")["data"]["enabled"]
    assert not call("refresh")["data"]["enabled"]


@pytest.mark.parametrize("entry", ["list_projects", "ensure_default_project"])
def test_rediscover_before_filtering_interrupted_manifest(tmp_path, monkeypatch, entry):
    from melody_notation import project_sync, sync_transaction

    monkeypatch.setenv("MELODY_SYNC_HOME", str(tmp_path / "device"))
    shared, projects = tmp_path / "shared", tmp_path / "projects"
    shared.mkdir()
    projects.mkdir()
    other = ProjectWorkspace.create(tmp_path, "Other").root
    root = ProjectWorkspace.create(projects, "Mine").root
    manifest = root / ".melody-project.json"
    before = manifest.read_bytes()
    first = project_sync.sync_command(other, "bind", folder=shared)
    plan = project_sync.sync_command(root, "bind", folder=shared, project_id=first["project_id"])
    assert plan["status"] == "conflict"

    class Cut(BaseException):
        pass

    def stop(*args):
        raise Cut

    with monkeypatch.context() as patch:
        patch.setattr(sync_transaction, "_install", stop)
        with pytest.raises(Cut):
            project_sync.sync_command(root, "apply", token=plan["token"], confirmed=True, resolution="incoming")
    assert not manifest.exists()
    result = json.loads(getattr(bridge, entry)(str(projects)))
    assert result["ok"] and [p["name"] for p in result["data"]["projects"]] == ["Mine"]
    assert manifest.read_bytes() == before
