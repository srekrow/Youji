# 发布流程

从「代码改完」到「线上可下载」的完整步骤。默认通道是 **GitHub Actions**：推一个 `v*` 标签，
编译、签名、校验、建 Release、上传附件全部在 CI 完成，本机不跑 Gradle。
版本号规则见 [VERSIONING.md](VERSIONING.md)，构建环境与 CI 配置见 [BUILD.md](BUILD.md)。

仓库：`https://github.com/srekrow/Youji`（public）　产物目录：`dist/`（不入库）　标签格式：`v<versionName>`

---

## 1. 发布前检查

- [ ] `versionCode` 已 +1、`versionName` 与 `docs/CHANGELOG.md` 顶部条目标题一致
- [ ] CHANGELOG 条目自包含：变更、兼容性、升级、回滚、验证命令
- [ ] `docs/VERSIONING.md` 的兼容性表已核对（数据库版本、备份 schema、applicationId、签名）
- [ ] 本地 `./gradlew :app:compileDebugKotlin` 通过（CI 也会跑，但别把断编译推上去）
- [ ] 若改了数据库 / 备份格式，已按 [VERSIONING.md](VERSIONING.md) 第 3、4 节自测覆盖安装与恢复
- [ ] 至少过一遍 [TESTING.md](TESTING.md) 第 3 节的 P0 项（无设备时按第 5 节做替代验证）

---

## 2. 走 CI 发布（默认）

### 2.1 改版本号

`app/build.gradle.kts` 两行必须同时改，且与 CHANGELOG 标题一致：

```kotlin
versionCode = 12
versionName = "1.8.0"
```

### 2.2 写 CHANGELOG

在 `docs/CHANGELOG.md` 的 `---` 之后插入新段落，标题格式固定为
`## <versionName> — <YYYY-MM-DD>（versionCode <n>）`。
这一段会被原样用作 Release 正文，所以要按 [第 5 节](#5-发布说明release-notes-写法) 的结构写全。

### 2.3 提交并打标签

```bash
git add -A
git commit -m "release: 1.8.0 — <一句话主题>"
git push origin main

git tag -a v1.8.0 -m "1.8.0 2026-12-08"
git push origin v1.8.0
```

- 标签必须打在**发布提交**上；`release` job 用 `--verify-tag` 建 Release，标签不存在会失败。
- 不要在已发布的标签上追加提交；要修就发下一个 PATCH。
- 标签与 `versionName` 必须一致：workflow 从 `app/build.gradle.kts` 读版本号，从标签取 Release 名。

### 2.4 等 CI 做完

Actions → `Android` → 对应运行，两个 job：

| job | 做什么 |
|---|---|
| `Compile & package` | 编译 debug + release 的 Kotlin，产出 debug APK 并上传 Artifact |
| `Signing availability` | 检查 Secrets 是否齐备，输出 `can_sign` |
| `Sign & publish` | 用 Secrets 里的 keystore 签名 release、`apksigner verify`、`aapt2 dump badging`、`gh release create`（已存在则 `upload --clobber`） |

先看 `build` 是否绿。若 `Sign & publish` 显示为 **skipped**，说明 Secrets 没配齐（`preflight` 会输出
`can_sign=false` 并发一条 notice）——此时用第 3 节的本机兜底流程发版；配齐 Secrets 后重跑该次运行即可。

### 2.5 产物命名

CI 产出的附件固定为：

```
Youji-<versionName>-release.apk   # 已签名，versionCode = 当前值
Youji-<versionName>-debug.apk     # debug 签名，applicationId 带 .debug 后缀
SHA256SUMS.txt                    # 上述两个包的 SHA-256
```

`dist/` 只在本机兜底流程里用；CI 不依赖它。

---

## 3. 本机兜底（CI 不可用时）

```bash
# 1) 构建（keystore 与两项口令齐备才签名，见 BUILD.md 第 4 节）
./gradlew :app:assembleRelease :app:assembleDebug

# 2) 归档
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/Youji-1.8.0-release.apk
cp app/build/outputs/apk/debug/app-debug.apk     dist/Youji-1.8.0-debug.apk
(cd dist && sha256sum Youji-1.8.0-release.apk Youji-1.8.0-debug.apk > SHA256SUMS.txt)

# 3) 校验再发
$ANDROID_HOME/build-tools/34.0.0/apksigner verify --print-certs dist/Youji-1.8.0-release.apk
$ANDROID_HOME/build-tools/34.0.0/aapt2 dump badging dist/Youji-1.8.0-release.apk \
  | grep -E "^package|application-label:"

# 4) 建 Release（脚本从 CHANGELOG 抽正文）
export GITHUB_TOKEN=...        # 只在当前 shell，不落盘
python scripts/release.py --version 1.8.0 --title "1.8.0 — <主题>" \
  --assets dist/Youji-1.8.0-release.apk dist/Youji-1.8.0-debug.apk dist/SHA256SUMS.txt
```

`scripts/release.py` 只用标准库，可重复执行：Release 已存在时更新正文，附件重名会提示先删除旧附件
（或改用 `gh release upload --clobber`）。

---

## 4. 凭据与令牌安全

### 4.1 CI 用 Secrets，不用 PAT

发布所需的凭据全部放仓库 Secrets（`ANDROID_*` 四个，见 [BUILD.md](BUILD.md) 8.2），由 Actions 在运行时注入。
`GITHUB_TOKEN` 是运行期自动生成的临时令牌，不需要也不应该手工配置 PAT。

### 4.2 手工操作时的 PAT 规则

只有在本机兜底流程（第 3 节）里才需要 PAT，权限 `repo`；要改 workflow 文件才需要 `workflow`。

1. **只从环境变量读取**，不写进任何文件、命令历史或提交：
   ```bash
   export GITHUB_TOKEN=...        # 当前 shell 有效
   ```
2. **不要**把令牌写进远端 URL（`https://user:token@github.com/...`）——它会留在 `.git/config`，
   也会出现在 `git remote -v` 输出里。
3. 推送时用 `GIT_ASKPASS` 临时提供，不改远端地址；askpass 脚本放在仓库外的临时目录，用完删除。
4. 令牌一旦出现在截图、日志、聊天记录里，视为已泄露 → 立即撤销并重新签发。
5. 仓库已转为 **public**：任何提交都会立刻公开。提交前确认没有把 `keystore/`、`local.properties`、
   `dist/`、真实口令或令牌带进去（`.gitignore` 已覆盖，但 `git add -f` 会绕过它）。

### 4.3 签名密钥

真实 keystore 与其口令只放三处：本机 `~/.gradle/gradle.properties`、CI Secrets、离线备份。
仓库里只有「怎么配置」的说明，没有任何密钥材料，也没有默认口令：本机兜底构建前必须先在
`~/.gradle/gradle.properties` 设置 `MAILHUB_STORE_PASSWORD` 与 `MAILHUB_KEY_PASSWORD`（缺任一项只会
产出未签名 APK）。

---

## 5. 发布说明（Release Notes）写法

`docs/CHANGELOG.md` 的版本段落就是 Release 正文（CI 用 `scripts/changelog_section.py` 抽取），
因此必须自包含——读者只看这一页就能判断要不要升级、出问题怎么退回去：

```markdown
## 1.8.0 — 2026-12-08（versionCode 12）

一句话结论 + 「同步结果/B行为是否变化」。

### 本次变更
- 按「现象 → 根因 → 处理」列，不写「优化了性能」这种无法验证的话

### 兼容性
| 项 | 状态 |
|---|---|
| 数据库 | v4，未变更（无迁移） |
| 备份格式 | schema 3，未变更 |
| applicationId / 签名 | 未变更，可覆盖升级 |
| 最低系统 | Android 8.0（API 26） |

### 升级
覆盖安装即可；说明本地数据是否保留、首轮是否有额外开销。

### 回滚
可回滚到哪个版本、需要什么命令、会丢什么。数据库降级会清空本地缓存，必须写明「先备份」。

### 验证
能复制粘贴就跑的命令（脚本、`aapt2`、`sha256sum`），以及「没验证到什么」。
```

不要只贴 commit 列表：提交信息是给改代码的人看的，发布说明是给装包的人看的。

---

## 6. 发布后核对

```bash
curl -s https://api.github.com/repos/srekrow/Youji/releases/latest \
  | python -c "import sys,json;d=json.load(sys.stdin);print(d['tag_name'],[a['name'] for a in d['assets']])"
```

- [ ] Release 标签、标题、日期正确，且不是 draft / prerelease
- [ ] 三个附件都在（release APK、debug APK、`SHA256SUMS.txt`），大小与 CI 日志一致
- [ ] 下载 `release.apk` 后 `apksigner verify` 通过，`aapt2 dump badging` 的 `versionCode` 是本次值
- [ ] 在干净设备上装 release 包能启动、能加账号、能收到一轮同步
- [ ] 仓库首页右栏「Releases」显示为最新版本
- [ ] Artifact 保留期（30 天）过后仍能从 Release 取到包

---

## 7. 版本回滚（发错了怎么办）

线上包发错时**不要**改标签指向，按以下顺序处理：

1. **能修就发新 PATCH**（推荐）：`versionCode` 继续 +1，标签 `v1.8.1`，Release 说明里写清修复内容。
2. **必须撤回时**：把 GitHub Release 标为 draft（或删除），保留标签；已安装的用户不受影响，
   因为 Android 不会自动降级。
3. **本机验证回滚**：按 [VERSIONING.md](VERSIONING.md) 第 5 节，先备份再用 `adb install -r -d` 装旧包。

已发布的标签不要删除后重用同名标签——CI 与 `--verify-tag` 都会认到旧对象，容易发错包。
