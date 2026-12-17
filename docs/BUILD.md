# 构建与环境

本文覆盖「从零把仓库编译成可安装 APK」的全部前置条件、命令与常见失败原因。
发布（打标签、上传 Release）见 [RELEASING.md](RELEASING.md)。

---

## 1. 环境要求

| 项 | 版本 | 说明 |
|---|---|---|
| JDK | **17**（Temurin / OpenJDK 均可） | AGP 8.5 要求 17；用 21 编译会报 `Unsupported class file major version`，用 11 会报无法解析 `VERSION_17` |
| Android SDK Platform | **android-34** | `compileSdk = 34`、`targetSdk = 34` |
| Android Build Tools | **34.0.0** | 校验产物时用其中的 `aapt2` |
| Gradle | **8.9**（`gradlew` 已锁定） | 用 `gradle/wrapper/gradle-wrapper.properties` 的 `distributionUrl`，不要用系统里的老版本 |
| Android Gradle Plugin | 8.5.2 | `build.gradle.kts` 根脚本 |
| Kotlin | 2.0.21 | 含 `kotlin.plugin.compose`、`kotlin.plugin.serialization` |
| KSP | 2.0.21-1.0.28 | 仅用于 Room |
| 操作系统 | Windows / macOS / Linux 均可 | 本仓库在 Windows + Git Bash 下验证过 |

内存：`gradle.properties` 已设 `-Xmx3072m`，低于 4 GB 可用内存的机器建议调低或关闭并行。

---

## 2. 一次性配置

```bash
# 指向本机 SDK（local.properties 不入库）
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 或者用环境变量
export ANDROID_HOME=/path/to/android-sdk
```

签名（`app/build.gradle.kts` 的 `signingConfigs.release`）：

| 属性 | 默认值 | 说明 |
|---|---|---|
| `MAILHUB_STORE_FILE` | `keystore/mailhub-release.jks` | 相对仓库根目录 |
| `MAILHUB_STORE_PASSWORD` | **无** | 必须由属性提供，仓库内不保存口令 |
| `MAILHUB_KEY_ALIAS` | `mailhub` | |
| `MAILHUB_KEY_PASSWORD` | **无** | 必须由属性提供，仓库内不保存口令 |

可用 `-PMAILHUB_STORE_FILE=...` 或 `~/.gradle/gradle.properties` 覆盖，避免把真实口令写进仓库。
`keystore/` 已在 `.gitignore` 中，**不会**被提交。

**签名是可选的**：`signingConfigs.release` 只在 `MAILHUB_STORE_FILE` 指向的文件存在、且
`MAILHUB_STORE_PASSWORD` 与 `MAILHUB_KEY_PASSWORD` 都非空时才被挂到 `release` 上，否则
`assembleRelease` 产出 `app-release-unsigned.apk`。这样新克隆的仓库、没有密钥的 CI 与贡献者都能
编译，不会因为缺 keystore 直接失败；仓库公开后也不再有任何默认口令可被利用。判断逻辑在
`app/build.gradle.kts` 的 `val signingReady = ...` 处。

---

## 3. 常用命令

```bash
# 只编译 Kotlin（改代码后最快的校验，约 1–2 分钟）
./gradlew :app:compileDebugKotlin

# Debug 包（自动用 debug 签名；applicationId 加 .debug 后缀）
./gradlew :app:assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk

# Release 包（keystore 存在才签名，否则产出 unsigned）
./gradlew :app:assembleRelease
# → app/build/outputs/apk/release/app-release.apk

# 清理
./gradlew clean
```

Windows 下若 `gradlew` 无执行权限，用 `./gradlew.bat` 或显式调用本地 Gradle：
`D:/gradle/gradle-8.9/bin/gradle :app:assembleRelease`。

**离线构建**：依赖已缓存时可加 `--offline`，适合无外网环境。

```bash
./gradlew :app:compileDebugKotlin --offline
```

---

## 4. 关键构建配置

```kotlin
android {
    namespace = "com.mailhub.app"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.mailhub.app"   // 冻结，不得修改
        minSdk = 26                          // Android 8.0
        targetSdk = 34
        versionCode = 12
        versionName = "1.8.0"
        resourceConfigurations += listOf("zh", "en")
    }
    buildTypes {
        debug   { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // 仅当 keystore 存在时挂载，否则产出未签名 APK
            signingConfig = if (releaseKeystore.exists()) signingConfigs.getByName("release") else null
        }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
```

- **未开启混淆**：便于排查线上堆栈；开启前需要补 `proguard-rules.pro`（JavaMail 反射较多）。
- **未开启资源压缩**：`isShrinkResources = false`，因此资源名在 APK 中会被 AAPT 缩短（如 `res/IG.xml`），属正常现象。
- **lint 不阻塞构建**：`abortOnError = false`，所以「构建成功」不代表没有 lint 问题，需要时单独跑
  `./gradlew :app:lintDebug`。
- **Room 不导出 schema**：`exportSchema = false`，改实体必须手写迁移（见 [VERSIONING.md](VERSIONING.md)）。

---

## 5. 依赖清单

全部来自 `app/build.gradle.kts`，仓库只配了 `google()` 与 `mavenCentral()`（`FAIL_ON_PROJECT_REPOS`）。

| 类别 | 依赖 | 版本 |
|---|---|---|
| Compose | `androidx.compose:compose-bom` | 2024.09.03 |
| | `ui`、`ui-graphics`、`ui-tooling-preview`、`foundation`、`material3`、`material3-window-size-class`、`material-icons-extended` | 由 BOM 管理 |
| AndroidX | `core-ktx` | 1.13.1 |
| | `activity-compose` | 1.9.2 |
| | `lifecycle-runtime-compose`、`lifecycle-viewmodel-compose` | 2.8.6 |
| | `navigation-compose` | 2.8.2 |
| 持久化 | `room-runtime`、`room-ktx`、`room-compiler`(KSP) | 2.6.1 |
| | `datastore-preferences` | 1.1.1 |
| | `documentfile` | 1.0.1 |
| 后台 | `work-runtime-ktx` | 2.9.1 |
| 协程/序列化 | `kotlinx-coroutines-android` | 1.9.0 |
| | `kotlinx-serialization-json` | 1.7.3 |
| 网络 | `okhttp` | 4.12.0 |
| 图片 | `coil-compose` | 2.7.0 |
| 邮件协议 | `com.sun.mail:android-mail`、`android-activation` | 1.6.7 |

`debug` 额外带 `ui-tooling`，release 不带。

---

## 6. 产物与校验

```bash
# 版本号与应用名
$ANDROID_HOME/build-tools/34.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk \
  | grep -E "^package|application-label:"
# package: name='com.mailhub.app' versionCode='11' versionName='1.7.0'
# application-label:'邮集'

# 签名（应显示 v1/v2/v3 方案与证书指纹）
$ANDROID_HOME/build-tools/34.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk

# 安装（保留数据）
adb install -r app/build/outputs/apk/release/app-release.apk
```

归档命名 `<产品名>-<版本>-<变体>.apk`（如 `Youji-1.7.0-release.apk`），并生成 `SHA256SUMS.txt`，
详见 [RELEASING.md](RELEASING.md)。

---

## 7. 常见构建失败

| 现象 | 原因 | 处理 |
|---|---|---|
| `Unsupported class file major version 65` | 用了 JDK 21 | `export JAVA_HOME=<jdk17>` 后重跑 |
| `Could not determine java version from '17.x'` / `VERSION_17` 无法解析 | 用了 JDK 11 或系统自带 JRE | 同上，确认 `java -version` 是 17 |
| `SDK location not found` | 缺 `local.properties` 或 `ANDROID_HOME` | 写 `sdk.dir`，路径不要带引号 |
| `Failed to find platform android-34` | SDK 未装该 platform | SDK Manager 安装 `platforms;android-34` 与 `build-tools;34.0.0` |
| `The daemon has terminated unexpectedly on startup attempt #1` 随后 `BUILD SUCCESSFUL` | Gradle 守护进程启动重试，属提示 | 可忽略；频繁出现时 `./gradlew --stop` 后重试 |
| `OutOfMemoryError: Java heap space` | 机器内存不足 | 调低 `org.gradle.jvmargs` 或 `org.gradle.parallel=false` |
| `Unresolved reference: R` | 资源编译失败被隐藏 | 先跑 `:app:processDebugResources` 看真实错误 |
| Room 报 `Cannot find setter` / 迁移校验失败 | 实体改了但没改迁移 | 见 [VERSIONING.md](VERSIONING.md) 第 3 节 |
| 依赖下载卡住 | 网络无法访问 `google()` / `mavenCentral()` | 配镜像或代理；已有缓存时加 `--offline` |

---

## 8. GitHub Actions（默认构建通道）

`.github/workflows/android.yml` 是仓库的常规编译通道：**本机不再需要为「能不能编译」跑 Gradle**，
只有写代码时想快速验证才在本机 `compileDebugKotlin`。

### 8.1 三个 job

| job | 触发 | 步骤 | 产出 |
|---|---|---|---|
| `build` | 推送到 `main`、任何 PR、手动 `workflow_dispatch` | checkout → JDK 17（temurin）→ `gradle/actions/setup-gradle` → 检查 `platforms;android-34` → `compileDebugKotlin` + `compileReleaseKotlin` → `assembleDebug` | Artifact `Youji-<版本>-debug`，保留 30 天 |
| `preflight` | 推送 `v*` 标签 | 检查 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_PASSWORD` 是否都存在，输出 `can_sign` | 无（job 级 `if` 读不到 `secrets`，所以由它转一手） |
| `release` | 推送 `v*` 标签且 `can_sign == 'true'`（`needs: [build, preflight]`） | 还原本地 keystore → `assembleRelease` → `apksigner verify` + `aapt2 dump badging` → `gh release create/upload` | GitHub Release 附件：release APK、debug APK、`SHA256SUMS.txt` |

- 两个 job 都在 checkout 后先 `chmod +x gradlew`：Windows 克隆（`core.filemode=false`）可能丢掉执行位，
  否则 runner 上会报 `./gradlew: Permission denied`（退出码 126）。
- 两个 job 都跑在 `ubuntu-latest`，`timeout-minutes: 45`；同一分支的重复触发由 `concurrency` 取消旧运行。
- 版本号不写在 workflow 里：`build` 用一个 `grep` 从 `app/build.gradle.kts` 读出 `versionName`，
  避免两处维护。
- 发布说明不写在 workflow 里：`python3 scripts/changelog_section.py <版本>` 从
  [CHANGELOG.md](CHANGELOG.md) 抽取对应段落，标题与标签由这段文字决定。版本号在 CHANGELOG 里
  找不到时脚本退出码为 1，job 直接失败，不会发出空说明的 Release。

### 8.2 需要一次性配置的 Secrets

`release` job 需要 4 个仓库 Secret（Settings → Secrets and variables → Actions）：

| Secret | 内容 | 怎么生成 |
|---|---|---|
| `ANDROID_KEYSTORE_BASE64` | keystore 的 base64 | `base64 -w0 keystore/mailhub-release.jks`（macOS 用 `base64 -i`） |
| `ANDROID_KEYSTORE_PASSWORD` | store 口令 | 与 keystore 一致 |
| `ANDROID_KEY_ALIAS` | key 别名 | 默认 `mailhub` |
| `ANDROID_KEY_PASSWORD` | key 口令 | 与 keystore 一致 |

没配齐三个必需 Secret（`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_PASSWORD`）时
`preflight` 输出 `can_sign=false`，`release` job **显示为 skipped**
（不是 failed），标签构建保持绿色；此时用 [RELEASING.md](RELEASING.md) 第 3 节的本机兜底流程发版。
这样「没有密钥」和「密钥错了」不会混成同一个红叉。
`GITHUB_TOKEN` 由 Actions 自动注入，无需配置；job 已声明 `permissions: contents: write` 才能建 Release。

### 8.3 看失败原因

| 现象 | 原因 | 处理 |
|---|---|---|
| `Sign & publish` 显示 skipped | 未配 `ANDROID_KEYSTORE_BASE64` | 按 8.2 配齐后重新跑该次运行（Re-run jobs） |
| `Keystore was tampered with, or password was incorrect` | base64 被换行截断，或口令不对 | 重新生成 base64（不要带换行），核对口令 |
| `Failed to find platform android-34` | runner 镜像未预装该 platform，`sdkmanager` 那步也没跑 | 检查「Ensure Android SDK packages」步骤日志 |
| `docs/CHANGELOG.md has no section for X` | 标签版本与 CHANGELOG 标题不一致 | 补 CHANGELOG 条目或改标签 |
| `gh: Not Found (HTTP 404)` | token 权限不足或仓库改名 | 确认 `permissions: contents: write` |
| 构建超时（45 分钟） | Gradle 缓存未命中且依赖下载慢 | 确认 `gradle/actions/setup-gradle` 步骤成功；必要时提高 `timeout-minutes` |
