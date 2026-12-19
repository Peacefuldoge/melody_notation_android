# Melody Notation Android (`melody_notation_android`) Agent Rules

## 1. Architecture & Compatibility Contract

- This repository is the Android APK port of desktop Melody Notation (`../melody_notation`, v0.5.10), built with **Kotlin + Jetpack Compose (Material 3) + Chaquopy 16.1.0 (Python 3.11)**.
- Document formats **MUST remain 100% compatible** with the desktop app:
  - `.jianpu` monophonic text score
  - `.drum` v1 & v2 JSON custom drum tracks (iterating `pattern.tracks` and resolving `track.sound` to `kick`/`snare`/`hihat`)
  - `.mtrack` non-destructive multitrack arrangement (never mutate source `.jianpu`/`.drum` when trimming/reversing)
  - `.melody-project.json` project manifest
- Embedded Python code under `app/src/main/python/melody_notation/` **MUST NOT** introduce hard imports of desktop-only or native C-extension packages (`soundfile`, `pretty_midi`, `send2trash`, `PySide6`, `tkinter`, `mido`, `sounddevice`). Chaquopy `pip` dependencies stay minimal (`numpy`, `Pillow` only); WAV export uses `wav_io.py`, MIDI export uses `smf.py`, and audio-to-score uses `audio_to_score.py`.
- Keep Gradle / Chaquopy aligned: `com.chaquo.python` **16.1.0+** with Gradle 8.7+ and `org.gradle.parallel=false` to avoid Gradle root-project state-lock failures.

## 2. Mandatory Verification Before Commit

Local Android build toolchain (Plan 1) is installed on this host:
- Portable JDK 17: `C:\Users\student\Work\.android-build-tools\jdk17`
- Portable Gradle 8.7: `C:\Users\student\Work\.android-build-tools\gradle-8.7`
- Android SDK: `C:\Users\student\AppData\Local\Android\Sdk` (via `local.properties`)
- Upgrade guide for JDK 25 + Gradle 9.1+ + AGP 9.x + Chaquopy 17.2+: `docs/UPGRADE_PLAN_JDK25_AGP9.md`

Before every commit/push:
1. **Read definitions before writing calls**: Never guess field names, method names, constructor parameters, or Composable signatures from memory (especially in large files like `WorkspaceViewModel.kt` and `MelodyWorkstationScreen.kt`). Always inspect the target class/function definition first.
2. **Run local Kotlin/APK build verification**:
   - Fast compile check: `powershell -ExecutionPolicy Bypass -File .\build-local-apk.ps1 -Task compileDebugKotlin`
   - Full APK build: `powershell -ExecutionPolicy Bypass -File .\build-local-apk.ps1 -Task assembleDebug`
   - Never ask the user to push Kotlin edits without passing local compilation first.
3. **Run Python unit tests**: Run `pytest -p no:cacheprovider -v python_tests` whenever Python engine or bridge code changes, and leave zero `__pycache__` or `.pytest_cache` directories in the repo.

## 3. Android Device & UX Guardrails

- **Live Audio (`LiveNoteAudioEngine.kt`)**:
  - Do **NOT** rely on per-note `AudioTrack.MODE_STATIC` + `PERFORMANCE_MODE_LOW_LATENCY` or `USAGE_GAME`, and do **NOT** silently swallow audio/bridge exceptions with empty `catch (_: Throwable) {}`. Always log failures (`android.util.Log`) and use a reliable `MODE_STREAM` + `USAGE_MEDIA` mixer path for responsive touch piano & drum playback.
- **Fonts & Score PNG (`png.py`)**:
  - Do **NOT** hardcode a single Android CJK font path. Dynamically discover system CJK fonts across `/system/fonts`, `/system_ext/fonts`, and `/product/fonts` with caching.
  - Avoid fragile Unicode music symbols (`♩`, `⌒`, `∽`, `●`, `■`) in rendered PNG text or button labels when a Material vector icon or ASCII/CJK-safe alternative exists. Never duplicate a vector `Icon` and a Unicode symbol in the same button label.
- **Landscape & Small-Screen Layouts**:
  - Always budget for phone landscape heights (**360–420dp**). Never stack fixed headers/footers/keyboards so that a `weight(1f)` content area collapses to 0dp without outer vertical scrolling.
  - Only show persistent wide-screen sidebars when both width and height qualify (e.g. `maxWidth >= 900.dp && maxHeight >= 500.dp`).
  - Keep editor screens (`ScoreEditorScreen`, `DrumEditorScreen`, `ArrangementEditorScreen`) vertically scrollable in compact landscape height; avoid showing redundant bars (e.g. hide `DocumentTabStrip` when only 1 tab is open).
- **Permissions & Audio-to-Score (`AudioTranscribeSheet.kt`)**:
  - Any microphone feature must declare `RECORD_AUDIO` in `AndroidManifest.xml`, request runtime permission cleanly via `ActivityResultContracts.RequestPermission()`, and handle denial gracefully without crashing.
