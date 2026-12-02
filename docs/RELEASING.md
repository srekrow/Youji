# 发布流程

本文是从「代码改完」到「线上可下载」的完整步骤，包含本仓库的实际做法（GitHub Release + APK 附件）。
版本号规则见 [VERSIONING.md](VERSIONING.md)，构建命令见 [BUILD.md](BUILD.md)。

---

## 1. 发布前检查

- [ ] `versionCode` 已 +1、`versionName` 与 `docs/CHANGELOG.md` 顶部条目一致
- [ ] CHANGELOG 写明「兼容性影响」（数据库版本、备份 schema、最低系统）
- [ ] `./gradlew :app:compileDebugKotlin` 通过
- [ ] `./gradlew :app:assembleRelease :app:assembleDebug` 通过
- [ ] `aapt2 dump badging` 的版本号与 label 正确（见 [TESTING.md](TESTING.md) 第 2 节）
- [ ] 至少过一遍 [TESTING.md](TESTING.md) 第 3 节的 P0 项
- [ ] 若改了数据库/备份格式，已按 [VERSIONING.md](VERSIONING.md) 第 3、4 节自测覆盖安装与恢复

---

## 2. 构建与归档产物

```bash
./gradlew :app:assembleRelease :app:assembleDebug

cp app/build/outputs/apk/release/app-release.apk dist/Youji-<版本>-release.apk
cp app/build/outputs/apk/debug/app-debug.apk     dist/Youji-<版本>-debug.apk

cd dist && sha256sum Youji-<版本>-release.apk Youji-<版本>-debug.apk > SHA256SUMS.txt
```

命名约定：`<产品名>-<versionName>-<变体>.apk`（例：`Youji-1.7.0-release.apk`）。
`dist/` 不入库，只作为本地产物与 Release 附件来源。

---

## 3. 提交、打标签

```bash
git add -A
git commit -m "release: <版本> — <一句话主题>"
git tag -a v<版本> -m "<版本> <日期>"
git push origin main
git push origin v<版本>
```

- 标签格式 `v<versionName>`（如 `v1.7.0`），annotated tag，打在**发布提交**上。
- 不要在已发布的标签上追加提交；确需修补就发下一个 PATCH 版本。
- 标签与 `versionName` 必须一致，便于脚本按 `git describe` 反查。

---

## 4. 凭据与令牌安全

本仓库的发布操作用一个 GitHub Personal Access Token（`repo` 权限；如需操作 Actions 再加 `workflow`）。

必须遵守：

1. **只从环境变量读取**，不写进任何文件、命令历史或提交：
   ```bash
   export GITHUB_TOKEN=...        # 或在当前 shell 临时 export
   ```
2. **不要**把令牌写进远端 URL（`https://user:token@github.com/...`），它会留在 `.git/config`，
   也会出现在 `git remote -v` 输出里。
3. 推送时用 `GIT_ASKPASS` 或凭据管理器临时提供，不改远端地址：
   ```bash
   git remote add origin https://github.com/srekrow/Youji.git
   GIT_ASKPASS=/path/to/askpass.sh git push origin main
   ```
   `askpass.sh` 只输出令牌、放在仓库外的临时目录，用完删除。
4. 令牌一旦出现在截图、日志、聊天记录里，视为已泄露 → 立即在 GitHub 设置里撤销并重新签发。
5. 仓库当前为 **private**。改成 public 之前，确认 `gradle.properties` 里的演示签名口令已替换、
   `keystore/` 未入库、历史中没有真实凭据（本项目远端从 1.7.0 单提交开始，历史干净）。

签名口令同理：真实 keystore 与其口令只放本机 `~/.gradle/gradle.properties` 或 CI Secret，
不要提交到仓库；对外分发的 APK 必须用你自己的密钥签名。

---

## 5. 创建 GitHub Release

### 5.1 用网页
仓库 → Releases → Draft a new release → 选择标签 `v<版本>` → 标题写 `<版本> <主题>` →
正文从 CHANGELOG 对应段落裁剪（保留「兼容性影响」）→ 上传两个 APK 与 `SHA256SUMS.txt` → Publish。

### 5.2 用仓库自带脚本（推荐）

`scripts/release.py` 只用标准库：从 `docs/CHANGELOG.md` 抽取对应版本段落作为发布说明，
创建 Release 并上传附件，避免说明与变更记录走形。

```bash
export GITHUB_TOKEN=...        # 只在当前 shell，不落盘

python scripts/release.py --version 1.7.0 \
  --title "1.7.0 — 更名「邮集」与 HIG 重设计" \
  --assets dist/Youji-1.7.0-release.apk dist/Youji-1.7.0-debug.apk dist/SHA256SUMS.txt
```

前置：标签已推送（`git push origin v1.7.0`），`docs/CHANGELOG.md` 已有 `## 1.7.0` 段落。
脚本输出 Release 链接与最终附件列表；附件重名会由 GitHub 拒绝，需先删除旧附件。

若本机装了 `gh`，等价写法：

```bash
gh release create v1.7.0 dist/Youji-1.7.0-release.apk dist/Youji-1.7.0-debug.apk \
  dist/SHA256SUMS.txt --title "1.7.0 — 更名「邮集」与 HIG 重设计" --notes-file docs/CHANGELOG.md
```

---

## 6. 发布说明（Release Notes）写法

必须自包含，读者只看这一页就能判断要不要升级：

```markdown
## 本次变更
- 应用更名为「邮集」，界面按 Apple HIG 重做，图标重绘
- 全站文案精简

## 兼容性
- 数据库版本：未变更（v4），可直接覆盖升级
- 备份格式：未变更（schema 3），旧备份与新备份互认
- 最低系统：Android 8.0（API 26）不变

## 升级 / 回滚
- 覆盖安装即可，本地数据保留
- 回滚到 1.6.0 需 `adb install -r -d`；数据库版本不一致会清空本地缓存，回滚前请先做 WebDAV 备份

## 安装包
- Youji-1.7.0-release.apk（versionCode 11，已签名）
- Youji-1.7.0-debug.apk（可共存）
- SHA256SUMS.txt（校验和）
```

---

## 7. 发布后核对

```bash
curl -s -H "Authorization: Bearer $GITHUB_TOKEN" \
  https://api.github.com/repos/srekrow/Youji/releases/latest \
  | python -c "import sys,json;d=json.load(sys.stdin);print(d['tag_name'],[a['name'] for a in d['assets']])"
```

- [ ] Release 页面标签、标题、日期正确
- [ ] 两个 APK 与 `SHA256SUMS.txt` 都已上传，大小与本地一致
- [ ] 下载 `release.apk` 后 `apksigner verify` 通过
- [ ] 在干净设备上装 release 包能启动、能加账号
- [ ] 仓库首页「Releases」显示为最新版本
