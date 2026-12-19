"""Pytest configuration ensuring app/src/main/python is importable."""
from pathlib import Path
import sys

PYTHON_SRC = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "python"
if str(PYTHON_SRC) not in sys.path:
    sys.path.insert(0, str(PYTHON_SRC))
