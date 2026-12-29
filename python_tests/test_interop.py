"""Run the same contract as the desktop build when both engines are available."""
import os
from pathlib import Path
import runpy

import pytest


@pytest.mark.parametrize("origin", ["desktop", "android"])
def test_roundtrip_both_directions(tmp_path, origin):
    android = Path(__file__).resolve().parents[1]
    desktop = Path(os.environ.get("MELODY_DESKTOP_ROOT", android.parent / "melody_notation"))
    if not desktop.exists() and not os.environ.get("MELODY_DESKTOP_ROOT") and os.environ.get("MELODY_REQUIRE_INTEROP") != "1":
        pytest.skip("Check out melody_notation alongside the Android repository for pair testing")
    contract = runpy.run_path(str(desktop / "tests/interop/test_roundtrip.py"))
    contract["exercise_roundtrip"](tmp_path, android, origin)
