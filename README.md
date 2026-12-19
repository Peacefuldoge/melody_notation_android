# Melody Notation Android

**移动端可编辑简谱 · 鼓点音序器 · 多轨音乐工作台 · 触屏/USB-MIDI 钢琴录制**

> 版本：**v0.5.10-android**（与桌面版 Melody Notation v0.5.10 共享核心音乐引擎与文件格式）

Melody Notation Android 是 [Melody Notation](https://github.com/melody-notation) 桌面端的原生 Android 移植版本，采用 **Kotlin + Jetpack Compose (Material 3) + Chaquopy (Python 3.11)** 混合架构：界面与低延迟音频/MIDI 交互由原生 Android 实现，乐谱解析、编辑、节拍校验、PNG 谱面渲染、鼓点与多轨混音以及 WAV/MIDI 导出则直接复用 v0.5.10 Python 引擎，确保 `.jianpu`、`.drum`（v1/v2 自定义鼓轨）、`.mtrack` 与 `.melody-project.json` 与桌面版 **100% 互通**。

---

## 架构概览

```text
+---------------------------------------------------------------+
|  Jetpack Compose (Material 3) UI                              |
|  - 工作台壳层（项目树、多文档标签、4套主题、播放控制、帮助/和声）|
|  - 简谱编辑器（PNG 谱面点选、音符属性、连音线、源码模式、钢琴） |
|  - 鼓点音序器（16步网格、自定义鼓轨、鼓组切换）                |
|  - 多轨编排器（非破坏性片段、轨道静音/Solo/排序、时间轴视图）  |
+-----------------------------+---------------------------------+
                              |
      Kotlin ViewModel / Coroutines (Dispatchers.IO)
      - MediaPlayer (WAV 试听)
      - AudioTrack (触屏钢琴 / 鼓声低延迟 PCM 监听)
      - Android MidiManager (API 26+ USB-MIDI 输入)
      - FileProvider (系统分享 WAV / MIDI / PNG)
                              |
                    Chaquopy 16.1.0 (JSON Bridge)
                              |
+-----------------------------v---------------------------------+
|  Python 3.11 Core Engine (numpy + Pillow + stdlib)            |
|  - app/src/main/python/melody_notation/                       |
|  - android_bridge.py（统一 JSON / PCM16 接口）                |
|  - wav_io.py（纯 stdlib wave + numpy，替代 soundfile）        |
|  - smf.py（纯 Python SMF Type-1 MIDI，替代 pretty_midi）      |
|  - core / editing / drums / arrangement / png / performance   |
|  - harmony/*（内置和声知识库）                                |
+---------------------------------------------------------------+
```

---

## 与桌面版 v0.5.10 功能对照

| 功能模块 | 桌面版 v0.5.10 (PySide6) | Android 版 v0.5.10-android (Compose + Chaquopy) |
|---|---|---|
| 项目与文件管理 | 文件夹项目、子目录、重命名、搜索、移至系统回收站 | 支持：内置工作区目录、新建/切换/删除项目、子文件夹、重命名、搜索、安全软删除（`.trash/`） |
| 简谱编辑 (`.jianpu`) | 空白新建、点选/插入/删除音符、音级/八度/时值/升降号/装饰音、连音线、源码模式、撤销/重做、节拍校验 | 完全支持：PNG 谱面缩放与坐标命中点选、触控音符属性栏、连音线、源码编辑、每标签页独立撤销/重做 |
| 乐谱排版与 PNG 导出 | 每行 2–5 小节、4 套界面主题同步谱面配色、白色打印 PNG | 完全支持：4 套主题（浅色/深色/米色/橄榄绿）同步谱面预览，导出 PNG 并调用系统分享 |
| 鼓点音序器 (`.drum`) | v2 自定义鼓轨（默认 3 条空轨）、16 步网格、新增/重命名/改音色/删轨、3 套鼓组 | 完全支持：100% 兼容 `.drum` v1/v2，触控 16 步打击垫，点击音色试听 |
| 多轨编排 (`.mtrack`) | 引用 `.jianpu`/`.drum` 片段、开始拍、非破坏性裁剪/反转/拆分/音量、静音/Solo、音轨排序 | 完全支持：严格非破坏性（不改写源文件），时间轴总览与片段参数编辑 |
| 虚拟钢琴与 MIDI 录制 | 虚拟钢琴、电脑键盘、桌面 MIDI 输入、实时量化为简谱与原始复音 MIDI 导出 | 支持：多键触控/滑音钢琴（`AudioTrack` 实时发声）、USB-MIDI 输入（API 26+）、实时录制与 MIDI 导出 |
| 试听与导出 | 内置合成试听；MIDI、WAV、MP3（需 FFmpeg）、PNG | 支持：内置合成 WAV 试听（支持 1.00×–2.00× 变速与音色切换）；导出并分享 WAV / MIDI / PNG（不含需 FFmpeg 的 MP3） |
| 帮助与和声参考 | 软件内帮助搜索、和声知识库 | 支持：简谱语法速查与和声指南阅读器 |
| CLI / MCP / 图片识谱 | 支持桌面 CLI、MCP Server、Beta 视觉识谱 | 仅桌面版（Android 版聚焦本地离线创作） |

---

## 本地运行 Python 引擎测试

在构建 APK 之前，可以直接用本机 Python 3.11（需安装 `numpy`、`Pillow`、`pytest`）验证整个 Python 核心引擎与 `android_bridge.py`：

```powershell
# 建议使用已有的 melody Conda 环境（Python 3.11）
conda activate melody
cd C:\Users\student\Work\melody_notation_android
pip install numpy Pillow pytest
pytest python_tests -v
```

---

## 构建 Android APK

### 方式一：通过 GitHub Actions 自动构建（推荐，无需本机配置 Android SDK）

仓库已内置 [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)：

1. 将本仓库推送到 GitHub（`main` / `master` 分支），或在 GitHub 仓库的 **Actions** 页面手动触发 **Build Android Debug APK**（`workflow_dispatch`）。
2. 工作流会自动完成：
   - 配置 JDK 17（Temurin）与 Python 3.11
   - 运行 `pytest python_tests -v` 验证 Python 桥接层
   - 通过 `gradle/actions/setup-gradle@v4` 自动准备 Gradle 8.7（**无需向仓库提交二进制 `gradle-wrapper.jar`**）
   - 执行 Kotlin 单元测试并构建 `app-debug.apk`
3. 构建完成后，在对应运行记录的 **Artifacts** 中下载 `melody-notation-debug-apk`（内含 `app-debug.apk`），传输到 Android 8.0+（API 26+、`arm64-v8a` 或模拟器 `x86_64`）设备安装即可。

### 方式二：在 Windows 上使用 Android Studio 本地构建

#### 环境要求
- **Android Studio**（推荐 Koala 2024.1 或更新版本，内置 JDK 17 与 Android SDK 34）
- **Python 3.11**（Chaquopy 16.1.0 在构建阶段需要本机 Python 3.11 来解析并打包 `numpy`、`Pillow` 的 Android wheel）
- 网络连接（首次同步需要从 Google Maven / Maven Central / PyPI 下载依赖）

#### 步骤
1. 打开 Android Studio，选择 **File → Open**，选中目录 `C:\Users\student\Work\melody_notation_android`。
   - 项目已包含 `gradle/wrapper/gradle-wrapper.properties`（指向 Gradle 8.7），Android Studio 会自动完成 Gradle 同步；如需命令行直接使用 `./gradlew` / `gradlew.bat` 且本机已安装 Gradle 8.7，可执行一次 `gradle wrapper --gradle-version 8.7` 生成 `gradle-wrapper.jar`。
2. 如本机同时装有多个 Python 版本，可在 `gradle.properties` 中取消注释并指定 Python 3.11 路径，或在命令行通过 `-PbuildPython` 传入：
   ```powershell
   # 示例：指定 Conda 的 Python 3.11
   .\gradlew.bat assembleDebug -PbuildPython="C:/Users/YourName/miniconda3/envs/melody/python.exe"
   ```
3. 在 Android Studio 中点击 **Build → Build Bundle(s) / APK(s) → Build APK(s)**，生成的调试包位于：
   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

---

## 目录结构

| 路径 | 说明 |
|---|---|
| `settings.gradle.kts` / `build.gradle.kts` / `app/build.gradle.kts` | Gradle 8.7 + AGP 8.5.2 + Kotlin 2.0.21 + Compose + Chaquopy 16.1.0 构建配置 |
| `app/src/main/java/com/melodynotation/android/` | 原生 Android 应用代码（Compose 工作台、4 大音乐编辑器、音频/MIDI 引擎、Chaquopy 桥接封装） |
| `app/src/main/python/melody_notation/` | 移植自桌面版 v0.5.10 的纯 Python + numpy + Pillow 核心引擎与 `android_bridge.py` |
| `app/src/main/assets/samples/` | 内置示例简谱与工程素材 |
| `app/src/main/res/` | 自适应矢量图标、Material 3 主题、`FileProvider` 共享路径配置 |
| `python_tests/` | Python 引擎与 `android_bridge.py` 单元测试 |
| `.github/workflows/build-apk.yml` | GitHub Actions 自动测试与 Debug APK 打包工作流 |
