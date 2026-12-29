"""Run the shared synchronization contract against the Android bridge."""
import os
from pathlib import Path
import runpy

import pytest


@pytest.mark.parametrize("origin", ["desktop", "android"])
def test_project_sync_cross_device(tmp_path, origin):
    android = Path(__file__).resolve().parents[1]
    desktop = Path(os.environ.get("MELODY_DESKTOP_ROOT", android.parent / "melody_notation"))
    if not desktop.exists() and not os.getenv("MELODY_DESKTOP_ROOT") and os.getenv("MELODY_REQUIRE_INTEROP") != "1":
        pytest.skip("Check out the desktop repository alongside the Android project")
    contract = runpy.run_path(str(desktop / "tests/interop/test_project_sync_roundtrip.py"))
    contract["exercise_sync_roundtrip"](tmp_path, android, origin)
