# 方案 2 迁移文档：升级至 JDK 25 + Gradle 9.1+ + AGP 9.x + Chaquopy 17.2+

> **状态**：规划与参考文档（当前仓库默认采用**方案 1**：JDK 17 + Gradle 8.7 + AGP 8.5.2 + Chaquopy 16.1.0，本地与 GitHub Actions 已对齐）。  
> **适用时机**：当项目需要升级 `compileSdk` / `targetSdk` 至 36+、或希望完全摆脱 JDK 17 直接使用 Android Studio 自带的 JBR 25 编译时，按本文档执行迁移。

---

## 一、目标工具链版本矩阵

| 组件 | 方案 1（当前稳定版） | 方案 2（目标升级版） |
|---|---|---|
| **JDK（运行 Gradle）** | JDK 17（Temurin 17） | **JDK 25**（复用 Android Studio JBR 25） |
| **Gradle** | `8.7` | **`9.1.0+`**（官方自 9.1.0 起原生支持在 JDK 25 上运行） |
| **Android Gradle Plugin (AGP)** | `8.5.2` | **`9.0.0+`**（内置 Kotlin 编译支持，默认 Build Tools 36.0.0） |
| **Chaquopy** | `16.1.0` | **`17.2.0+`**（官方支持 AGP 9.x + Gradle 9 + 16KB 页对齐） |
| **Java 字节码目标** | Java 17 | Java 17（保持对 Android 8.0 / API 26+ 设备的完整兼容） |
| **Python 运行时** | Python 3.11（`numpy`, `Pillow`） | Python 3.11+（`numpy`, `Pillow`） |

---

## 二、AGP 9.0 + Gradle 9.1 破坏性变更与改造清单

### 1. 升级 Gradle Wrapper (`gradle/wrapper/gradle-wrapper.properties`)

将 `distributionUrl` 指向 Gradle 9.1.0 或更高版本：

```properties
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\://services.gradle.org/distributions/gradle-9.1.0-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
```

### 2. 根工程插件声明 (`build.gradle.kts`)

- 升级 `com.android.application` 至 `9.0.x`。
- 升级 `com.chaquo.python` 至 `17.2.0`（或最新 17.x）。
- **移除 `org.jetbrains.kotlin.android`**：AGP 9.0 已内置 Kotlin 编译支持，显式声明旧 `kotlin.android` 插件会报错。
- 保留 `org.jetbrains.kotlin.plugin.compose` 与 `org.jetbrains.kotlin.plugin.serialization`（版本需与 AGP 9.0 内置 KGP 版本匹配）。

```kotlin
plugins {
    id("com.android.application") version "9.0.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.20" apply false
    id("com.chaquo.python") version "17.2.0" apply false
}
```

### 3. 应用模块配置 (`app/build.gradle.kts`)

1. 从 `plugins { ... }` 中删除 `id("org.jetbrains.kotlin.android")`。
2. 升级 `compileSdk = 36`（与本机 Build Tools `36.0.0` 及 AGP 9.0 基线保持一致）。
3. **移除 `android { kotlinOptions { jvmTarget = "17" } }`**，改到模块顶层使用 `kotlin { ... }` 块：

```kotlin
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
```

4. 检查 `chaquopy { defaultConfig { ... } }` 是否需要按 Chaquopy 17.2.0 文档微调（若旧插件依赖 legacy variant API，可临时在 `gradle.properties` 中观察是否需要 `android.enableLegacyVariantApi=true`）。

### 4. 同步更新 GitHub Actions (`.github/workflows/build-apk.yml`)

- `actions/setup-java`: `java-version: "25"`（或保持 `"21"`/`"25"` 与本地一致，并同步升级到 `actions/setup-java@v5`）。
- `gradle/actions/setup-gradle`: `gradle-version: "9.1.0"`。

---

## 三、迁移验证步骤

执行升级后，按以下顺序验证（先本地、后 CI）：

1. 运行 Python 引擎与桥接单测（确保 0 回归）：
   ```powershell
   pytest -p no:cacheprovider -v python_tests
   ```
2. 使用本机 Android Studio JBR 25 验证 Kotlin 编译与 APK 打包：
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   $env:ANDROID_HOME = "C:\Users\student\AppData\Local\Android\Sdk"
   gradle testDebugUnitTest assembleDebug --no-daemon -PbuildPython="<python3.11路径>"
   ```
3. 真机安装 `app/build/outputs/apk/debug/app-debug.apk`，重点复测：
   - Chaquopy Python 3.11 启动与 `numpy` / `Pillow` 导入
   - 简谱 PNG 渲染与点击命中、实时钢琴发声、离线听音识谱、鼓点与多轨试听/导出

---

## 四、回滚策略

若升级过程中遇到 AGP 9.0 与 Compose / Serialization / Chaquopy 17.2.0 的插件兼容问题，只需在独立分支（如 `feat/upgrade-agp9-jdk25`）操作，随时可切回 `main` 分支继续使用已验证稳定的方案 1（JDK 17 + Gradle 8.7 + AGP 8.5.2 + Chaquopy 16.1.0）。
