# 架构说明

本文回答「代码怎么组织、数据怎么流、状态存在哪里、改一处会影响什么」。
面向需要修改或接手这个项目的人。构建方式见 [BUILD.md](BUILD.md)，验证方式见 [TESTING.md](TESTING.md)。

---

## 1. 设计约束（改动前先读）

| 约束 | 含义 | 后果 |
|---|---|---|
| 本地优先 | 所有列表、正文、联系人先写 Room，网络只负责补数据 | 断网可读已同步内容；网络失败不改写本地状态，只提示 |
| 协议自实现 | IMAP/SMTP、MIME 解析、OAuth2 设备码、WebDAV 全在 `mail/`、`backup/` 里手写 | 不引入第三方邮件 SDK；协议问题只能在本仓库内定位 |
| 手写 DI | `AppContainer` 在 `YoujiApp` 里构造一次，通过 `AppGraph.container` 取用 | 新增依赖要改 `YoujiApp.kt`，没有注解处理器介入 |
| 单 Activity | `MainActivity` 承载全部 Compose 页面；分享入口也在这里 | 新增页面走 Compose 路由，不改清单 |
| applicationId 冻结 | `com.mailhub.app` 是历史命名，**不得修改** | 改名会导致升级安装失败、出现两个应用、备份与 FileProvider 失效 |
| 数据库只前进 | Room 版本 4，已有 1→2、2→3、3→4 三条迁移 | 降级 APK 会触发 `fallbackToDestructiveMigration()`，**本地缓存被清空**（服务器邮件不受影响） |

---

## 2. 分层

```
┌─────────────────────────────────────────────────────────────┐
│ ui/  Compose 页面 + ViewModel（每屏一组）                     │
│      components/ 为设计系统（IosToolbar、GroupedCard…）        │
└───────────────┬─────────────────────────────────────────────┘
                │ 调用 suspend 方法 / 订阅 Flow
┌───────────────▼─────────────────────────────────────────────┐
│ data/repo/MailRepository   唯一门面：读库 + 触发网络 + 合并状态  │
│ data/repo/ContactStore     通讯录读写                          │
└───────┬───────────────────────────────┬─────────────────────┘
        │                               │
┌───────▼──────────────┐        ┌───────▼─────────────────────┐
│ mail/                │        │ backup/                      │
│ MailEngine 编排       │        │ BackupManager 编排            │
│ ImapClient (JavaMail)│        │ BackupCrypto (PBKDF2+GCM)    │
│ SmtpSender           │        │ WebDavClient (PROPFIND/PUT…) │
│ MicrosoftAuth        │        │ BackupModels (schema 3)      │
│ TranslationService   │        └──────────────────────────────┘
│ work/SyncWorker      │
└───────┬──────────────┘
        │
┌───────▼─────────────────────────────────────────────────────┐
│ data/  Room（7 张表，v4）· DataStore（偏好）· SecureStore（Keystore）│
└─────────────────────────────────────────────────────────────┘
```

依赖方向单向向下：`ui → repo → (engine | backup) → data`。反向依赖一律通过回调或 Flow，不 import 上层。

---

## 3. 目录职责

| 路径 | 职责 | 改这里要注意 |
|---|---|---|
| `core/` | `AppResult` / `AppError` 统一结果与错误分类、`DiagLog` 诊断日志（脱敏）、`Intents`、`FileNames`、`AppDefaults` | 新增错误类型要在 UI 侧给出人话建议，别把异常类名抛给用户 |
| `data/entity/` | Room 实体：`Account` `Folder` `Message` `Attachment` `Group` `GroupAccountCrossRef` `Contact` | 加字段必须同时写迁移，否则升级会走破坏性重建 |
| `data/dao/` | 查询；列表页依赖的 Flow 在这里 | 复杂查询尽量留在 SQL，避免全表读进内存 |
| `data/db/` | `AppDatabase`，版本与迁移 | 版本 +1 必须补 `Migration(n, n+1)` 并登记 |
| `data/prefs/` | `SettingsStore`（DataStore）：主题、同步窗口/间隔/上限、正文缓存天数、翻译通道、WebDAV、最近备份时间等 | key 改名等于丢用户设置，需给默认值并兼容旧 key |
| `data/secure/` | `SecureStore`：Keystore 别名 `mailhub_vault_v1`，AES-256-GCM，密文存私有文件 | 别名不可随意改，改了等于所有凭据失效 |
| `data/repo/` | `MailRepository`（门面）、`ContactStore` | UI 只应依赖这一层，不要直接拿 DAO |
| `mail/` | `AccountType`（11 个预设 + 自定义）、`AccountMapping`（实体↔配置）、`FolderRoles`（角色识别）、`ImapClient`、`SmtpSender`、`MailEngine`、`MessageBodyParser`、`TextSummary`、`MailErrors` | 角色识别只认叶子名 + SPECIAL-USE；协议字符串不得出现中文（IMAP `ID` 用 `Youji`） |
| `mail/oauth/` | `MicrosoftAuth`：设备码 + refresh token | 客户端 ID 可被用户覆盖，读 `AppDefaults` 兜底 |
| `mail/translate/` | `TranslationService` 编排，`MicrosoftFreeTranslator` / `DeepLTranslator` 两个通道 | 通道失败要能降级并说明用了哪个 |
| `mail/work/` | `SyncWorker` + `SyncScheduler`（WorkManager） | 间隔下限 15 分钟；唯一任务名 `mailhub-periodic-sync` |
| `backup/` | 加密格式、WebDAV 客户端、导入导出编排 | schema 变更向后兼容：新字段必须有默认值 |
| `ui/` | 各屏 `Screen + ViewModel`；`AppRoot` 管底部 Tab 与路由；`ShareIntake` 处理分享 intent | 页面只用 `components/` 里的控件，别引入 Material 自绘控件 |
| `ui/theme/` | 色板、字阶、形状（`YoujiTheme`） | 改色板等于全站换肤，注意深色对比度 |

---

## 4. 关键数据流

### 4.1 启动
`YoujiApp.onCreate` → 构造 `AppContainer`（OkHttp、Room、SecureStore、SettingsStore、引擎、仓库、备份）
→ `AppGraph.install` → `MainActivity` 读主题偏好 → `YoujiTheme` → `AppRoot` 决定首屏
（未完成引导则进引导/加账号）。

### 4.2 同步
`SyncScheduler` 按偏好排周期任务（`SyncWorker`，网络约束：仅 Wi-Fi 或任意网络）→
`MailEngine.syncAccount`：
1. LIST 文件夹（不打开），比对角色与 `UIDVALIDITY`；
2. 同一条连接上依次 SELECT 已勾选文件夹（收件箱始终同步），按 UID 水位线增量拉
   `ENVELOPE/FLAGS/SIZE/BODYSTRUCTURE`（**一个合并的 `FetchProfile`，一次 FETCH**）；
3. 首次或 `UIDVALIDITY` 变化时取最新 `limit` 封（**不套日期窗口**）；
4. 增量时做删除核对：`UID FETCH <本地持有 UID 集合>` 一次问清，再逐条复核候选，异常则整轮跳过；
5. 每批结果落 Room（正文快照按 `uid IN (:uids)` 只读本次要写的行），失败按文件夹记录
   `FolderSyncFailure`，状态栏点名；
6. flags 回填只处理「本次没读到」的消息，目标集为空时整条连接被跳过；
7. 单账号预算 150 秒，超时的文件夹保留旧水位线。

**协议往返账**（8 个已勾选文件夹、无新邮件的一轮）：1 次 LIST 连接 + 1 次批量连接（含 8×SELECT
+ 8×FETCH）+ 0 次回填连接。1.7.0 及以前是 3 次连接、每目录 3 次 FETCH、每轮重下 12 封正文、
每目录一次 `[min, highest]` 全范围删除扫描、480 条逐封 `UPDATE`。差异与实测数据见
[CHANGELOG.md](CHANGELOG.md) 1.8.0。

**为什么不在账号之间并行**：`syncMutex` 让同步串行，是为了不把「163/QQ 的并发连接数限制」和
「同一账号的热会话」搅在一起；账号级并行会把失败重试变成账号集体被服务商锁定的风险。
慢的部分用「减少往返」而不是「增加并发」来解决。

### 4.3 读信
列表点开 → 先读 Room 缓存正文；缺失则用「热会话」（同账号 90 秒内复用，最多 3 条）拉正文 →
`MessageBodyParser` 转 HTML/纯文本 → WebView 沙箱渲染（禁 JS、默认阻止远程图片）→
写回 `bodyCachedAt`（供保留期清理）。

### 4.4 发送 / 存草稿
`ComposeViewModel` 组装 → `MailRepository.send`（或 `saveDraft`）→ `MailEngine` 在
`Dispatchers.IO` 上构建 MIME（读附件）→ SMTP 发送或 IMAP APPEND 到草稿箱 →
成功后写「已发送」本地记录、记入通讯录、清理草稿副本。
失败时 `AppError` 带 `FailureStage`（SEND / DRAFT），UI 只重试失败的那个动作。

### 4.5 翻译
详情页「翻译」→ `TranslationService`：默认 `microsoft_free`
（`POST edge.microsoft.com/translate/translatetext`，JSON 字符串数组，必须带浏览器 UA）→
失败且配置了 DeepL 密钥则自动降级 → 结果以纯文本呈现，提示条显示「源语言 → 目标语言 · 通道」。

### 4.6 备份 / 恢复
设置页或备份页 → `BackupManager`：
1. 读 Room（账号、分组、联系人、同步范围）+ DataStore 偏好（+ 可选凭据）；
2. `BackupCrypto` 加密：`PBKDF2-HMAC-SHA256(120k, 16B salt)` → `AES-256-GCM(12B IV)`；
3. `WebDavClient` PUT 到配置路径（默认 `mailhub/`）；
恢复时反向：下载 → 解密（口令错在 GCM 校验失败）→ 按地址合并联系人、按邮箱匹配账号，
不覆盖已有数据，跳过重复项。

---

## 5. 数据模型

| 表 | 关键字段 | 说明 |
|---|---|---|
| `accounts` | id、email、type、authKind、displayName、colorSeed、enabled、signature | 凭据不在表内，只有 `SecureStore` 的引用键 |
| `folders` | id、accountId、path、name、role、uidValidity、lastSyncAt、syncEnabled | `role` 由 `FolderRoles` 计算后写回 |
| `messages` | id、accountId、folderId、uid、subject、from、preview、sentAt、flags、hasAttachments、bodyCachedAt、lastAccessAt | 列表查询走 `accountId + folderId + sentAt` |
| `attachments` | id、messageId、fileName、mimeType、sizeBytes、localPath | 附件中心按账号/类型聚合 |
| `groups` / `group_accounts` | 分组与账号多对多 | 聚合视图按分组过滤 |
| `contacts` | emailLower（唯一索引）、name、useCount、lastUsedAt、source | 补全按 `lastUsedAt` 与 `useCount` 排序 |

数据库版本 **4**，迁移链：`1→2`（正文缓存字段 + 修正 Outlook 主机）、`2→3`（重置误判的文件夹角色）、
`3→4`（新增 `contacts`）。`exportSchema = false`，所以改实体必须手写迁移并自行核对 SQL。

---

## 6. 凭据与加密

- `SecureStore`：Android Keystore 内生成**不可导出** AES-256-GCM 密钥（别名 `mailhub_vault_v1`），
  IV 与密文一起存私有文件；数据库与备份都不含明文。
- 备份文件布局：`"MHBK" | version(1B) | salt(16B) | iv(12B) | ciphertext + tag`。
- 网络安全配置在 `res/xml/network_security_config.xml`；IMAP/SMTP 默认强制 TLS 并校验证书与主机名。
- 诊断日志（`DiagLog`）对 `password / token / bearer / ghp_*` 等模式脱敏，总量上限 256 KB。

---

## 7. 线程、超时与后台

| 项 | 取值 | 位置 |
|---|---|---|
| OkHttp 连接/读/写超时 | 20s / 60s / 90s | `YoujiApp.AppContainer` |
| 网络与协议调用线程 | `Dispatchers.IO` | `MailEngine`、`BackupManager` |
| IMAP 热会话 | 90 秒、最多 3 条 | `ImapClient` |
| 单账号同步预算 | 150 秒 | `MailEngine` |
| 后台周期 | ≥15 分钟，指数退避首次 10 分钟 | `SyncScheduler` |
| 唯一任务名 | `mailhub-periodic-sync` | `SyncScheduler` |

后台任务只做增量同步；任何耗时操作都不在主线程，UI 只读 Room 的 Flow。

---

## 8. 扩展点

- **新服务商**：`AccountType` 加枚举（host/port/auth/summary/setupSteps 自动进 UI），必要时补 `AccountMapping`。
- **新 OAuth 服务商**：仿 `MicrosoftAuth` 实现 provider，在 `MailEngine.credentialFor` 按 `authKind` 分支。
- **新翻译通道**：实现与 `MicrosoftFreeTranslator` 相同的接口，在 `TranslationService` 里排序与降级。
- **新备份字段**：`BackupModels` 加字段（给默认值）+ `schema` 递增，测试旧文件仍可恢复。
- **新页面**：`ui/` 下建 `XxxScreen` + `XxxViewModel`，在 `AppRoot` 注册路由；控件复用 `components/`。
