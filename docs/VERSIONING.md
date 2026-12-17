# 版本规则、兼容性与升级回滚

---

## 1. 版本号规则

`MAJOR.MINOR.PATCH`，与 `versionCode` 成对出现，两者都在 `app/build.gradle.kts`：

```kotlin
versionCode = 13
versionName = "1.8.1"
```

| 位 | 何时递增 | 例子 |
|---|---|---|
| `MAJOR` | 出现**不可平滑升级**的变更：数据库不再迁移旧版本、备份格式不再兼容、applicationId/签名变更 | 假设 2.0.0 放弃 Room 迁移、要求导出重建 |
| `MINOR` | 新增用户可见能力，或有可感知的行为/性能改进（同步、发送、启动耗时） | 1.5.0 翻译、1.6.0 DeepL 备用、1.8.0 同步提速 |
| `PATCH` | 只修缺陷、改文案、调样式，无新增能力也无行为变化 | 1.3.1、1.7.0 之前的样式修补 |

**`versionCode` 规则**：每次对外发版 +1，单调递增，不与 `versionName` 做算术映射，不回退、不复用。
当前序列：5 → 1.2.2，6 → 1.3.0，7 → 1.3.1，8 → 1.4.0，9 → 1.5.0，10 → 1.6.0，11 → 1.7.0，12 → 1.8.0，13 → 1.8.1。

`debug` 变体的 `versionName` 会自动带 `-debug` 后缀、`applicationId` 带 `.debug`，属于同版本的另一条安装线。

发布前检查：`versionCode` 大于上一个已发布版本，`versionName` 与 `docs/CHANGELOG.md` 顶部条目一致。

---

## 2. 兼容性影响一览

改以下内容前，先在这里确认影响面。

| 变更对象 | 位置 | 影响 | 必须同步做 |
|---|---|---|---|
| `applicationId` / `namespace` | `app/build.gradle.kts` | **禁止修改**。改了等于换应用：升级失败、数据不继承、备份路径与 FileProvider authority 变化 | 无（保持 `com.mailhub.app`） |
| 签名密钥 | `signingConfigs.release` | 证书变了就无法覆盖安装，只能卸载重装（本地数据全丢） | 备份 keystore 与其口令；换签等于 MAJOR |
| Room 实体 / 表结构 | `data/entity/`、`data/db/` | 版本 +1；缺迁移会触发破坏性重建，**本地缓存、联系人、分组、账号配置全部清空** | 写 `Migration(n, n+1)` 并登记到 `addMigrations` |
| 数据库版本降级 | 安装旧 APK | Room 无法降级 → `fallbackToDestructiveMigration()` 清库重建 | 升级前提示用户先做 WebDAV 备份 |
| 备份 `schema` | `backup/BackupModels.kt` | 升 schema 后：旧备份→新版本仍可恢复（缺字段用默认值）；新备份→旧版本会忽略未知字段 | 新字段必须给默认值；在 CHANGELOG 标注 schema 变化 |
| 备份加密格式 | `backup/BackupCrypto.kt` | 改魔数/派生参数会让**所有旧备份永久无法解密** | 只在 MAJOR 版本做，且提供迁移工具 |
| DataStore key | `data/prefs/SettingsStore.kt` | 改 key 等于丢用户设置（读不到就回默认） | 保留旧 key 读取逻辑或写迁移 |
| Keystore 别名 | `data/secure/SecureStore.kt`（`mailhub_vault_v1`） | 改别名后所有已存凭据无法解密，表现为「账号还在但登录失败」 | 保留旧别名解密、新别名写入的双读期 |
| `minSdk` | `app/build.gradle.kts` | 提高会让老设备无法升级（应用商店层面），降低需确认 API 兼容 | 在 CHANGELOG 写明放弃的系统版本 |
| 服务商预设 | `mail/AccountType.kt` | 改 host/port/auth 会影响新账号；已保存账号使用自身配置，不受影响 | 提示老用户重新测试连接 |
| 文件夹角色规则 | `mail/FolderRoles.kt` | 影响聚合视图归类与归档目标 | 老库需要重算：仿 1.3.0 的迁移把旧角色重置为 `OTHER` |

---

## 3. 数据库变更的标准动作

1. 改 `data/entity/`。
2. `AppDatabase` 的 `version` +1。
3. 新增 `val MIGRATION_n_m = object : Migration(n, m) { … }`，SQL 与 Room 生成的建表语句**逐字对齐**
   （`exportSchema = false`，没有 schema JSON 可对照，只能手写并自测）。
4. 登记：`.addMigrations(..., MIGRATION_n_m)`。
5. 自测路径：装上一版本 → 造数据（账号、邮件、联系人）→ 覆盖安装新版本 → 数据仍在、功能可用。
6. `CHANGELOG` 写明「数据库升到 vN（迁移内容）」。

> 只加字段/加表是安全的最小改动。删列、改类型、改主键属于破坏性变更，需要临时表搬迁。
> 任何情况下都不要依赖 `fallbackToDestructiveMigration()` 兜底——它意味着用户数据被清空。

---

## 4. 升级注意事项

- **覆盖安装前提**：同一签名证书 + 同一 `applicationId` + `versionCode` 不小于已装版本。
- 升级不会清除本地数据；数据库按迁移链前进（如 1→2→3→4 可一次跑完）。
- 用户可见风险点：
  1. 升级后首次同步可能较慢（角色重算、自愈全量重拉）；
  2. 若上一版本存在空文件夹（1.3.1 之前），升级后首次同步会自动补拉，属预期；
  3. 主题/布局大改的版本（如 1.7.0）首次进入会重建界面状态，属正常。
- 建议在发布说明里写一句「升级前可在 设置 → 备份与恢复 做一次备份」。

---

## 5. 回滚注意事项

回滚 = 安装**更低 versionCode** 的 APK。Android 默认拒绝，需要：

```bash
# 保留数据降级（仅调试场景，且签名一致）
adb install -r -d app-release-old.apk

# 或不保留数据（会清空本地库）
adb uninstall com.mailhub.app && adb install app-release-old.apk
```

务必先明确三件事：

1. **数据库不可降级**。旧 APK 打开新库会触发破坏性重建，账号配置、联系人、分组、已同步邮件全部丢失
   （服务器上的邮件不受影响，重新添加账号可同步回来）。
2. **备份是唯一可靠的退路**。回滚前先做 WebDAV 备份；回滚后用旧版本恢复该备份
   （若备份 schema 高于旧版本能识别的，未知字段会被忽略，可能缺少部分新设置）。
3. **签名不变**才能覆盖安装；若曾更换签名，回滚等同重装。

建议在发布说明中标注「本次是否变更数据库版本」，让用户知道回滚代价。

---

## 6. 发布前必查（与 RELEASING.md 联动）

- [ ] `versionCode` 已 +1，`versionName` 与 CHANGELOG 顶部一致
- [ ] 若改过实体：迁移已写、已登记、已做覆盖安装自测
- [ ] 若改过备份字段：`schema` 已递增，旧备份恢复已实测
- [ ] 若改过 DataStore key / Keystore 别名：已做兼容读取
- [ ] CHANGELOG 写明兼容性影响（数据库版本、备份 schema、最低系统）
- [ ] 标签 `v<versionName>` 打在发布提交上，不与后续修补混在同一标签
