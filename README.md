# Melody Notation Android

本项目源代码采用 [Mozilla Public License 2.0（MPL-2.0）](LICENSE)。第三方依赖和资源遵循各自的许可条款。

**移动端可编辑简谱 · 离线听音识谱 · 图片识谱 · 鼓点音序器 · 多轨工作台 · 触屏/USB-MIDI 钢琴录制**

> 当前版本：**v1.3.0-android**（与桌面版 [Melody Notation](https://github.com/Peacefuldoge/melody_notation) v1.3.0 共享核心音乐引擎与文件格式，各项能力以版本说明为准）

### v1.3.0 更新

可在项目菜单中启用**共享目录同步**。第一台设备新建同步工程，另一台设备在同一个共享目录中选择相同工程 ID。两台设备需要能访问同一目录或使用已有的文件同步服务。已保存的工程自动发布，收到更新后先核对差异，确认后才改动本机文件。

离线修改不同文件可以合并。遇到同一文件双改、删除与编辑冲突或找不到共同版本时，可另存完整副本，再选择保留哪一版。应用前有本地备份，中断后重开工程自动检查恢复记录。工程包未加密，仅选择可信的目录。详见[同步与恢复指南](docs/PROJECT_SYNC.md)。

### v1.2.0 更新

新增 `.staff` 五线谱与多轨混编。支持双谱表、和弦、简谱转新五线谱、演奏录入、预览和 MIDI、WAV、PNG 导出。Android 可以选取本地 WAV 进行离线听音识谱。传给旧设备时请保留原包，1.1.0 可原样转交五线谱包。

### v1.1.0 更新

项目菜单支持导入和导出 `.melodypack` 工程包。保存草稿后打包，接收方先检查清单再导入新目录。包内保留各级子目录和乐谱，含未支持内容的包只读转交。不要将未加密的工程包存放到无权访问作品的共享位置。

**在另一台设备继续编辑**

1. 保存所有标签，从项目菜单导出 `.melodypack`。需要录音或图片时，核对附件清单再确认一并打包。单文件上限 8 MiB，工程包和解包总量各限 64 MiB。
2. 在另一端导入工程包，核对文件、所需功能和引用。导入时选择新目录，保留旧工程。若提示只读，请保留原包并升级接收端。
3. 在新目录中编辑保存，导出新包再传回。两个设备的本地副本独立，手动交换不会自动合并双方修改。

### v1.0.1 更新

新增双向工程回归测试。重命名会同步更新打开的编排和撤销记录，失败时回退。切换项目前处理未保存文档。交换多轨工程时请保持整个目录结构，单独传送编排文件不包含素材。

Melody Notation Android 是桌面端 Melody Notation 的原生 Android 版本，采用 **Kotlin + Jetpack Compose (Material 3) + Chaquopy 16.1.0 (Python 3.11)** 混合架构：界面、横屏响应式布局、系统文件互传（SAF）、低延迟实时合成与 USB-MIDI 交互由原生 Android 实现；乐谱解析、小节重排、按拍连线排版、离线听音识谱、零依赖视觉识谱、鼓点与多轨混音以及 WAV/MIDI/PNG 导出复用 Python 核心引擎，`.jianpu`、`.staff`、`.drum`（v1/v2）、`.mtrack` 与 `.melody-project.json` 沿用桌面版文件格式。

---

## 架构概览

```text
+-------------------------------------------------------------------+
|  Jetpack Compose (Material 3) UI · 中/英文双语 · 4 套主题         |
|  - 工作台壳层（项目树、SAF 导入/另存为、回收站还原、横屏滚动适配）|
|  - 简谱编辑器（自动排布/按拍连线 PNG、中途转调、一键整理小节）    |
|  - 识谱工作台（离线麦克风听音识谱 + 视觉模型图片识谱 Beta 双标签）|
|  - 虚拟钢琴（多点触控滑奏、三档量化网格、USB-MIDI 输入）          |
|  - 鼓点音序器（16 步网格、自定义鼓轨、3 套鼓组）                  |
|  - 多轨编排器（DAW 时间轴长按网格拖拽、非破坏性裁剪/反转/分割）   |
+-------------------------------+-----------------------------------+
                                |
      Kotlin ViewModel / Coroutines (Dispatchers.IO + Mutex)
      - LiveNoteAudioEngine (纯 Kotlin 多音合成 + MODE_STREAM 混音)
      - PreviewAudioPlayer (MediaPlayer 试听 / 进度 / 变速)
      - MicrophoneRecorder (AudioRecord 22050Hz 离线录音)
      - AndroidMidiInputManager (API 26+ USB-MIDI 输入)
      - Android SAF (OpenDocument 导入 / CreateDocument 保存到本地)
      - FileProvider (系统分享 WAV / MIDI / PNG)
                                |
                    Chaquopy 16.1.0 (JSON Bridge)
                                |
+-------------------------------v-----------------------------------+
|  Python 3.11 Core Engine (仅依赖 numpy + Pillow + 标准库)         |
|  - app/src/main/python/melody_notation/                           |
|  - android_bridge.py（JSON / PCM16 跨语言接口）                |
|  - wav_io.py（纯 stdlib wave + numpy，替代 soundfile）            |
|  - smf.py（纯 Python SMF Type-1 MIDI，替代 pretty_midi）          |
|  - audio_to_score.py（离线 FFT 自相关音高追踪与节拍量化）         |
|  - vision.py（纯 stdlib urllib.request OpenAI 兼容图片识谱）      |
|  - core / editing / drums / arrangement / png / performance       |
|  - harmony/*（内置和声知识库）                                    |
+-------------------------------------------------------------------+
```

---

## 与桌面版 v1.3.0 功能对照

| 功能模块 | 桌面版 v1.3.0 (PySide6) | Android 版 v1.3.0-android (Compose + Chaquopy) |
|---|---|---|
| 项目与文件管理 | 文件夹项目、子目录、重命名、搜索、系统回收站 | 完全支持：项目切换/新建/删除、子目录、重命名同步引用、搜索、**Android SAF 外部导入与本地另存为**、**应用内回收站查看与一键还原** |
| 简谱编辑 (`.jianpu`) | 点选/插删音符、升降号/装饰音、连音线、中途转调、源码模式、撤销重做、**整理小节（Reflow）**、智能加音、小节拍数进度 | 完全支持：缩放与点击选音、触控属性栏、连音线、**本小节转调**、源码编辑、每标签 50 步撤销重做、**一键整理小节**、智能加音、小节拍数进度 |
| 乐谱排版与 PNG 导出 | **自动排布**及 2–5 小节/行、**按拍连减时线**、时值加权间距、传统增时线 `-`、4 套主题、白底 PNG | 完全支持：同源引擎渲染，**动态扫描 Android 系统 CJK 字体**防缺字，支持分享或直接保存 PNG 到本地目录 |
| 五线谱 (`.staff`) | 大谱表、和弦、键盘录制与混编 | 触控点选与编辑、和弦、录制、转换、混编、PNG / WAV / MIDI 导出 |
| 离线听音识谱 | 麦克风 / 本地 WAV 离线转简谱（三档量化网格 `1/2` / `1/4` / `1/8` 拍） | 完全支持：顶栏显眼 **`识谱`** 入口、本地 WAV 选择、脉冲录音波形、三档量化网格、一键保存为新简谱或写入当前谱 |
| 图片识谱 (Beta) | 可配置 OpenAI 兼容视觉模型 API | 完全支持：零额外依赖纯标准库实现，相册选图、发送前隐私提示、设置页内置 DeepSeek / OpenAI 预设 |
| 鼓点音序器 (`.drum`) | v1/v2 自定义鼓轨、16 步网格、增删/改名/改音色、3 套鼓组 | 完全支持：100% 兼容 `.drum` v1/v2，触控 16 步打击垫与纯 Kotlin 低延迟试听 |
| 多轨编排 (`.mtrack`) | 引用 `.jianpu`/`.staff`/`.drum` 片段、非破坏性裁剪/反转/分割/音量、静音/Solo、排序、时间轴拖拽 | 完全支持：严格非破坏性，**DAW 时间轴长按 0.25 拍网格拖拽移动片段** + 数值精调 |
| 虚拟钢琴与 MIDI 录制 | 虚拟钢琴、电脑键盘、USB-MIDI、三档量化录制与原始复音 MIDI 导出 | 完全支持：多点触控滑奏钢琴（纯 Kotlin 低延迟多音合成）、USB-MIDI 输入、三档量化录制与原始复音 MIDI 导出 |
| 主题、语言与帮助 | 4 套主题、中/英文切换、软件内帮助与和声指南 | 完全支持：4 套主题、**中/英文双语切换**、简谱语法速查与和声指南阅读器、横屏流畅上下滚动 |
| 试听与导出 | 内置合成试听；MIDI、WAV、MP3（需 FFmpeg）、SF2、PNG | 支持：内置合成 WAV 试听（1.00×–2.00× 变速不变调）；分享或本地保存 WAV / MIDI / PNG（不含需重型原生库的 MP3/SF2） |

---

## 本地运行 Python 引擎测试

```powershell
conda activate eeg_agent   # 或 melody（Python 3.11，含 numpy / Pillow / pytest）
cd C:\Users\student\Work\melody_notation_android
python -m pytest -p no:cacheprovider -v python_tests
```

---

## 构建 Android APK

### 方式一：Windows 本地一键命令行构建（方案 1，已验证）

仓库提供了一键构建脚本 [`build-local-apk.ps1`](build-local-apk.ps1)（使用便携版 JDK 17 + Gradle 8.7 + 本机 Android SDK 34 + Python 3.11，不污染系统环境变量）：

```powershell
# 快速检查 Kotlin 编译
powershell -ExecutionPolicy Bypass -File .\build-local-apk.ps1 -Task compileDebugKotlin

# 完整构建可安装的 Debug APK
powershell -ExecutionPolicy Bypass -File .\build-local-apk.ps1 -Task assembleDebug
```

构建完成后安装包位于：`app/build/outputs/apk/debug/app-debug.apk`（支持 Android 8.0+ / API 26+，`arm64-v8a` 真机与 `x86_64` 模拟器）。

> 如未来希望升级到 **JDK 25 + Gradle 9.1+ + AGP 9.x + Chaquopy 17.2+**（方案 2），请参阅仓库内迁移文档 [`docs/UPGRADE_PLAN_JDK25_AGP9.md`](docs/UPGRADE_PLAN_JDK25_AGP9.md)。

### 方式二：GitHub Actions 自动构建

仓库已配置 [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)，推送到 `v1.*`、`main` 或 `master` 分支，向这些分支提交 PR 或手动触发即会自动运行 `pytest python_tests -v`、`gradle testDebugUnitTest assembleDebug` 并上传 `melody-notation-debug-apk` Artifact。

### 方式三：Android Studio 打开构建

使用 Android Studio 打开 `C:\Users\student\Work\melody_notation_android`，在 **Settings → Build Tools → Gradle → Gradle JDK** 中选择 **JDK 17**，同步完成后点击 **Build → Build APK(s)** 即可。

---

## 目录结构

| 路径 | 说明 |
|---|---|
| `settings.gradle.kts` / `build.gradle.kts` / `app/build.gradle.kts` | Gradle 8.7 + AGP 8.5.2 + Kotlin 2.0.21 + Compose + Chaquopy 16.1.0 构建配置 |
| `app/src/main/java/com/melodynotation/android/` | 原生 Android 应用代码（Compose 工作台、4 大编辑器、纯 Kotlin 实时合成器、麦克风录音、USB-MIDI、SAF、Chaquopy 桥接） |
| `app/src/main/python/melody_notation/` | 复用的纯 Python + `numpy` + `Pillow` 核心引擎（含 `android_bridge.py`、`audio_to_score.py`、`vision.py`、`wav_io.py`、`smf.py`） |
| `app/src/main/assets/samples/` | 内置示例简谱与演示工程素材 |
| `app/src/main/res/` | 自适应矢量图标、Material 3 主题、`FileProvider` 共享路径配置 |
| `python_tests/` | Python 引擎与 `android_bridge.py` 单元测试 |
| `docs/UPGRADE_PLAN_JDK25_AGP9.md` | 未来升级 JDK 25 / Gradle 9.1+ / AGP 9.x / Chaquopy 17.2+ 迁移方案文档 |
| `build-local-apk.ps1` | Windows 本地一键编译脚本 |
| `.github/workflows/build-apk.yml` | GitHub Actions 自动测试与 Debug APK 打包工作流 |
| `AGENTS.md` | Android 仓库工程约束与防回归验证规范 |
