"""Run the simultaneous edit contract against the Android bridge."""
import os
from pathlib import Path
import runpy

import pytest


@pytest.mark.parametrize("case", ["different", "same"])
def test_sync_concurrent_edits(tmp_path, case):
    android = Path(__file__).resolve().parents[1]
    desktop = Path(os.getenv("MELODY_DESKTOP_ROOT", android.parent / "melody_notation"))
    if not desktop.exists() and not os.getenv("MELODY_DESKTOP_ROOT") and os.getenv("MELODY_REQUIRE_INTEROP") != "1":
        pytest.skip("Check out the desktop repository alongside the Android project")
    contract = runpy.run_path(str(desktop / "tests/interop/test_sync_concurrent.py"))
    contract["exercise_concurrent_edits"](tmp_path, android, case)
