# 邮集（Youji）

[![Android](https://github.com/srekrow/Youji/actions/workflows/android.yml/badge.svg)](https://github.com/srekrow/Youji/actions/workflows/android.yml)

一个**本地优先**的多账号聚合邮件客户端：Android 原生，Kotlin + Jetpack Compose，直接讲 IMAP/SMTP 协议，
不依赖任何第三方邮件 SDK。所有邮件、联系人、分组先落在本机数据库，网络失败只降级为提示，不影响阅读。

- 包名 / applicationId：`com.mailhub.app`（历史遗留命名，**不再变更**，以免升级时被系统当成另一个应用）
- 仓库：`srekrow/Youji`（公开）　·　当前版本：**1.8.1**（versionCode 13）　·　最低系统：Android 8.0（API 26）
- 目标系统：Android 14（API 34）　·　界面语言：简体中文
- 编译与打包由 GitHub Actions 完成（`.github/workflows/android.yml`），本地只需装包验证

> 本文档面向「拿到仓库就能跑起来、能改、能发版」的维护者。所有事实均可在仓库内文件核对，
> 不依赖任何外部对话记录。文档索引见下一节。

---

## 一、文档索引

| 文档 | 回答什么问题 |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 代码怎么分层、数据怎么流、数据库与凭据怎么存、备份文件长什么样 |
| [docs/BUILD.md](docs/BUILD.md) | 需要装什么、怎么编译、签名怎么配、依赖有哪些、构建失败怎么查 |
| [docs/TESTING.md](docs/TESTING.md) | 没有自动化测试时怎么验证一个改动、装机手测清单、回归重点 |
| [docs/VERSIONING.md](docs/VERSIONING.md) | 版本号怎么递增、哪些改动算破坏性、升级与回滚会发生什么 |
| [docs/RELEASING.md](docs/RELEASING.md) | 从改版本号到 GitHub Release 的完整发布流程、产物命名、令牌安全 |
| [docs/CHANGELOG.md](docs/CHANGELOG.md) | 每个版本具体改了什么（含问题根因） |
| [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) | 登录、同步、发送、翻译、分享、备份、构建的故障排查 |

---

## 二、功能范围

### 多账号
- 11 种服务商预设 + 自定义 IMAP/SMTP：Microsoft 365、Outlook.com、飞书（中国版）、飞书/Lark（国际版）、
  QQ 邮箱、腾讯企业邮、网易 163 / 126 / yeah.net、阿里邮箱、Zoho（国际版 / 中国版）。
- 每个账号可单独：修改显示名称、启用/停用（是否参与聚合）、设置签名、查看服务器参数、重新授权、删除。
- 凭据不落库：密码 / 授权码 / OAuth 刷新令牌写入 **Android Keystore（AES-256-GCM）** 加密的本地保险库。

### 认证
- **OAuth2 设备码流程**（微软）：无内嵌浏览器、无回调地址、公共客户端；客户端 ID 内置，安装即用。
- **授权码 / 应用专用密码**：QQ、网易、Zoho、飞书、腾讯企业邮。
- **账号密码**：阿里邮箱、自建服务器。
- 网易系 IMAP 必须先发 `ID` 命令（否则 `Unsafe Login`），已由协议层自动完成。
- 微软 Access Token 过期自动用 refresh token 续期，失败时给「重新授权」入口而不是直接报错。

### 收件与阅读
- **聚合收件箱 / 聚合已发送**：全部启用账号的收件箱、已发送分别合并（按文件夹角色匹配，不依赖服务商命名），
  按 今天 / 昨天 / 本周 / 今年 / 更早 分组。
- **分组聚合视图**：自定义分组（与账号多对多），同样可切收件箱 / 已发送。
- **单邮箱视图**：账号 → 文件夹（收件箱 / 已发送 / 草稿 / 垃圾 / 归档 / 自建）。
- 快速筛选：全部 / 未读 / 有附件 / 星标；本地搜索（主题、发件人、摘要）。
- 邮件详情：HTML 正文（WebView 沙箱、禁 JS、默认阻止远程图片）、纯文本回退、附件、星标、标为未读、回复。
- **正文缓存**：打开过的正文写入本地，再次打开不联网；超过保留期（默认 30 天）且期间未打开会被清理，
  最近 300 封始终保留。
- **删除 / 批量删除**：先对服务器执行 `\Deleted` + `UID EXPUNGE`，成功后才删本地缓存。
- **移动 / 归档**：`UID COPY` + `\Deleted` + EXPUNGE；跨邮箱多选时禁用移动并说明原因。
- **同步范围**：逐文件夹勾选是否参与自动同步（收件箱固定开启）。
- **附件中心**：全账号附件索引，按账号 / 图片筛选，下载后可预览或用其他应用打开。
- **分享到「邮集」**：任意应用分享文件 → 复制到缓存并打开已带附件的草稿（多选分享，单次上限 20 个）。

### 写信与联系人
- 收件人聚焦即显示常用联系人，输入任意片段实时过滤，前缀命中优先，选中后自动补全并接逗号。
- 通讯录：写信页多选面板；发送成功后收件人自动入库；未收录的完整地址可一键「加入联系人」。
- 「从邮件导入」先列候选再勾选（按来信数量排序、显示邮件数与最近时间，跳过垃圾邮件 / 已删除 / 草稿 / 自己）。
- 草稿：以 MIME APPEND 到服务器草稿文件夹，本地同步落一份；再次保存替换同一份；草稿可「继续编辑」。

### 数据
- **WebDAV 备份 / 恢复**：账号 + 分组与成员 + 联系人 + 每账号同步范围 + 全部偏好（含翻译通道与目标语言）；
  可选包含登录凭据（邮箱授权码 / 令牌、DeepL 密钥）。
- 文件格式：`PBKDF2-HMAC-SHA256(120,000 次) + AES-256-GCM`，口令错误在 GCM 校验阶段失败。
- 兼容坚果云（需应用密码）、Nextcloud、Synology、Alist 等标准 WebDAV 服务。

### 界面
- 遵循 Apple HIG 的本地化实现：系统分组列表、SF 字阶、44dp 最小触控高度、导航栏大标题滚动折叠、
  发丝分隔线、分段控件、按压高亮（无 Material 水波纹）、深浅色跟随系统。
- 可访问性：Tab / 分段控件带 selected 语义，图标有 contentDescription，触控区不小于 44dp。

**已知不做的事**（诚实清单见 [README 第七节](#七已知限制)）：列表不分页、删除不提供软删除与撤销、
正文内联 `cid:` 图片不内嵌、OAuth 仅实现微软、不发系统通知。

---

## 三、快速开始

### 环境
JDK 17、Android SDK（`platforms;android-34`、`build-tools;34.0.0`）。完整清单与版本矩阵见
[docs/BUILD.md](docs/BUILD.md)。

### 构建与安装

日常开发不需要在本机跑完整构建：推送到 `main` 或提 PR 后，GitHub Actions 会编译并产出 debug 包
（见下方「持续集成」）。本机只保留「写代码 → 装包验证」这一步。

```bash
# 1. 指向本机 SDK（该文件不入库）
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 2. Debug 包（本地快速自测；CI 也会产出同样的包）
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3. Release 包：keystore 存在且两项签名口令都提供时才会签名（CI 由 Secrets 提供）
./gradlew :app:assembleRelease
```

`local.properties`、`keystore/`、`dist/` 均已在 `.gitignore` 中排除。签名口令不入库：本机放在
`~/.gradle/gradle.properties`，CI 放在仓库 Secrets（见 [docs/RELEASING.md](docs/RELEASING.md) 第 4 节）。
`keystore/mailhub-release.jks` 不存在，或 `MAILHUB_STORE_PASSWORD` / `MAILHUB_KEY_PASSWORD` 未提供时，
`assembleRelease` 产出的是**未签名** APK，不会构建失败。

### 验证一次构建

```bash
$ANDROID_HOME/build-tools/34.0.0/aapt2 dump badging app/build/outputs/apk/release/app-release.apk \
  | grep -E "^package|application-label:"
# 期望：versionCode='13' versionName='1.8.1'，application-label:'邮集'
```

更完整的验证方式（含装机手测清单）见 [docs/TESTING.md](docs/TESTING.md)。

### 已构建的产物

`dist/` 下按 `<产品名>-<版本>-<变体>.apk` 命名，并附 `SHA256SUMS.txt`：

| 文件 | 说明 |
|---|---|
| `Youji-1.8.1-release.apk` | 已签名，可直接安装（versionCode 13 / 1.8.1） |
| `Youji-1.8.1-debug.apk` | debug 签名，applicationId 带 `.debug` 后缀，可与 release 版共存 |
| `SHA256SUMS.txt` | 上述两个包的 SHA-256 |

### 持续集成

`.github/workflows/android.yml` 承担全部编译工作，本机不再需要为「检查能不能编译」跑一次 Gradle。

| 触发 | 做什么 | 产物 |
|---|---|---|
| 推送到 `main`、任何 PR、手动 dispatch | JDK 17 + SDK 34 → `compileDebugKotlin` + `compileReleaseKotlin` → `assembleDebug` | Actions Artifacts 里的 `Youji-<版本>-debug.apk`（保留 30 天） |
| 推送 `v*` 标签 | 同上，再用 Secrets 里的 keystore 签名 `assembleRelease`，跑 `apksigner verify` 与 `aapt2 dump badging`，然后建/更新 GitHub Release 并附上两个 APK 与 `SHA256SUMS.txt` | Release 附件 |

需要一次性配置的 4 个 Secrets 与失败排查见 [docs/BUILD.md](docs/BUILD.md) 第 8 节。

---

## 四、目录结构

```
Youji/
├─ build.gradle.kts                 # 根构建脚本（AGP 8.5.2 / Kotlin 2.0.21 / KSP 2.0.21-1.0.28）
├─ settings.gradle.kts
├─ gradle.properties                # JVM 参数（不含任何签名口令）
├─ local.properties                 # sdk.dir（本机路径，不入库）
├─ keystore/                        # 本地签名库（不入库，口令由本机 Gradle 属性提供）
├─ docs/                            # 本套维护文档
└─ app/
   ├─ build.gradle.kts              # 版本号、依赖、签名、Compose、KSP(Room)
   ├─ proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml        # 单 Activity + FileProvider + 分享入口
      ├─ res/                       # 主题、自适应图标、FileProvider 路径、网络安全配置
      └─ java/com/mailhub/app/
         ├─ YoujiApp.kt             # Application + AppContainer（手写 DI）
         ├─ MainActivity.kt         # 单 Activity 宿主
         ├─ core/                   # AppResult/AppError、诊断日志（令牌脱敏）、Intent 工具
         ├─ data/                   # Room 实体/DAO/数据库、DataStore 偏好、Keystore 保险库、仓库层
         ├─ mail/                   # IMAP/SMTP、账号预设、文件夹角色、正文解析、OAuth、翻译、后台同步
         ├─ backup/                 # 加密文件格式、WebDAV 客户端、备份/恢复编排
         └─ ui/                     # Compose 页面、ViewModel、设计系统组件、分享入口
```

模块职责与数据流见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 五、版本与发布

- 版本号 `MAJOR.MINOR.PATCH`，`versionCode` 每次发版单调 +1（当前 13）。规则与破坏性变更判定见
  [docs/VERSIONING.md](docs/VERSIONING.md)。
- 每个版本改了什么（含问题根因）见 [docs/CHANGELOG.md](docs/CHANGELOG.md)。
- 发布流程、标签规范、GitHub Release 步骤见 [docs/RELEASING.md](docs/RELEASING.md)。
- 发版的编译与上传由 Actions 完成；未配置签名 Secrets 时按 [docs/RELEASING.md](docs/RELEASING.md) 第 3 节在本机用旧 keystore 签名并创建 Release：本地只需推标签 `v1.8.1`，或走本机兜底流程。

---

## 六、安全设计

- 凭据、OAuth 令牌：Android Keystore 生成不可导出的 AES-256-GCM 密钥加密后存于私有文件；
  数据库 / 备份中不含明文。
- 备份：PBKDF2-HMAC-SHA256（120,000 次迭代，16 字节盐）+ AES-256-GCM；文件头 `MHBK` + 版本号。
- 网络安全：IMAP/SMTP 默认强制 TLS 并校验主机名；HTML 邮件禁 JS、禁文件访问、默认阻止远程资源。
- 日志：诊断日志对 `password / token / bearer / ghp_*` 等模式脱敏，限制 256 KB。
- `allowBackup=false`，避免系统云备份带走保险库密文。

---

## 七、已知限制

1. 列表不分页：单账号单目录只保留「同步时间范围 + 单次上限」内的邮件。
2. 删除是 `\Deleted` + EXPUNGE 的彻底删除，无软删除与撤销；列表无滑动删除。
3. 移动用 `UID COPY` + EXPUNGE 而非 RFC 6851 `MOVE`：COPY 成功而 EXPUNGE 失败时目标文件夹会多一份副本
   （源邮件保留，不丢件）。
4. HTML 正文用 WebView 渲染，内联 `cid:` 图片未内嵌；远程图片默认阻止，可手动显示。
5. OAuth2 仅实现微软；Gmail 未纳入预设（基本认证已下线，需自有 OAuth 客户端）。
6. 附件按整封邮件流式读取，超大附件在弱网下较慢。
7. 不发系统通知，只有角标与列表状态。
8. 归档依赖服务器上的归档文件夹；服务商不允许 `CREATE` 时只能改用「移动」。
9. 草稿是服务器草稿箱的副本：保存需联网；密送地址不写本地缓存，重新编辑需再填一次。
10. 「同步范围」只影响自动同步：手动打开未勾选的文件夹会拉取一次，之后不再自动刷新。

排查「为什么这样表现」见 [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)。

---

## 八、服务商接入要点

| 服务商 | IMAP | SMTP | 认证 | 关键前提 |
|---|---|---|---|---|
| Microsoft 365 | outlook.office365.com:993 SSL | smtp.office365.com:587 STARTTLS | OAuth2 设备码 | 基本认证已停用；**SMTP AUTH 默认关闭**，需管理员勾选「经过身份验证的 SMTP」 |
| Outlook.com | **outlook.office365.com:993 SSL** | smtp.office365.com:587 STARTTLS | OAuth2 设备码 | IMAP 默认关闭，需在网页版打开；`imap-mail.outlook.com` 不支持 OAuth2 |
| 飞书（CN） | imap.feishu.cn:993 SSL | smtp.feishu.cn:465 SSL | 客户端专用密码 | 邮箱设置里开启第三方客户端 |
| 飞书 / Lark（国际） | imap.larksuite.com:993 SSL | smtp.larksuite.com:465 SSL | 专用密码 | 企业域名可能是 `imap.<你的域名>` |
| QQ 邮箱 | imap.qq.com:993 SSL | smtp.qq.com:465 SSL | 16 位授权码 | 网页版开启 IMAP/SMTP |
| 腾讯企业邮 | imap.exmail.qq.com:993 SSL | smtp.exmail.qq.com:465 SSL | 客户端专用密码 | 管理后台开启 IMAP/SMTP |
| 163 / 126 / yeah | imap.163.com 等 :993 SSL | smtp.163.com 等 :465 SSL | 客户端授权密码 | **必须发送 IMAP ID**（已自动处理） |
| 阿里邮箱 | imap.aliyun.com:993 SSL | smtp.aliyun.com:465 SSL | 密码 / 专用密码 | 管理员允许客户端登录 |
| Zoho 国际版 | imap.zoho.com:993 SSL | smtp.zoho.com:465 SSL | App Password | 管理员允许 IMAP |
| Zoho 中国版 | imap.zoho.com.cn:993 SSL | smtp.zoho.com.cn:465 SSL | 应用专用密码 | 同上 |
| 自定义 | 自填 | 自填 | 密码 | 需受信任证书 |

### 微软 OAuth2（默认零配置）

内置公共客户端 ID `8fba8718-62c5-4862-8f22-4557e51c6950`，安装后即可走设备码流程。
只有在想用自己的 Azure 应用时才需要注册：

1. Azure 门户 → 应用注册 → 新注册（账户类型选「任何组织目录中的账户和个人 Microsoft 账户」）。
2. 平台 → 添加平台 → 「移动和桌面应用」。
3. 身份验证 → 启用「允许公共客户端流」（设备码流程必需）。
4. 复制「应用程序(客户端) ID」，填到「设置 → Microsoft 应用 ID」。
5. 权限：`IMAP.AccessAsUser.All`、`SMTP.Send`、`offline_access`。
6. **权限必须加在「Office 365 Exchange Online」这个 API 下，加在 Microsoft Graph 下无效** ——
   这是「授权成功但 IMAP/SMTP 认证失败」的头号原因。加完点「代表组织授予管理员同意」。

客户端 ID 也可改回内置值（设置页弹窗内有「恢复内置」）。

---

## 九、同步策略

一次账号级同步的协议开销（1.8.0 起）：

| 步骤 | 连接数 | 每文件夹命令数 |
|---|---|---|
| `LIST` 文件夹索引 | 1 条（`withStore`） | — |
| 批量增量拉取 | 1 条（复用同一条，最多重连 1 次） | 1×`SELECT` + 1×`UID FETCH`（增量范围）+ 1×`FETCH`（FLAGS/ENVELOPE/SIZE 合并）+ 0～1×`UID FETCH <set>`（删除核对） |
| flags 回填 | 0 条（无待回填消息时）、否则 1 条 | 只在「本地有、且不在本次增量窗口内」的消息存在时才跑 |

- **全文件夹同步**：每次同步重列文件夹索引，在同一条连接上依次 SELECT 并增量拉取已勾选的文件夹；
  单账号时间预算 150 秒，超时的文件夹保留旧水位线，下次继续。连接中断只影响剩余文件夹，
  已同步的照常落库。
- **全量 vs 增量**：首次同步（或 `UIDVALIDITY` 变化、或缓存被确认清空）取最新 `limit` 封，
  **不套用日期窗口**；日期窗口只用于增量尾部。
- **头部优先**：首次同步只拉 `ENVELOPE / FLAGS / SIZE / BODYSTRUCTURE`；收件箱最新 12 封额外拉正文，
  **只补本地还没有的**（正文已缓存的跳过），其余打开时按需拉取。
- **增量**：以 UID 水位线推进；`UIDVALIDITY` 变化时整目录重建；增量时做一次删除核对，探针是
  `UID FETCH <本地持有 UID 集合>`（不再按 `[min, highest]` 全范围扫），候选再逐条复核，读取不完整则整轮跳过。
- **自愈**：服务器有邮件、本地缓存为 0、且此前同步过的文件夹，下次同步强制全量重拉一次。
- **状态回填**：只覆盖本次没有读到的消息（窗口外的旧邮件），因此绝大多数同步不再额外建连；
  写入按「已读/星标」四态合并成至多 4 条 `UPDATE`，不再逐封两条。
- **后台**：WorkManager 周期任务，最短 15 分钟，支持仅 Wi-Fi 与指数退避（首次 10 分钟）。
- **会话复用**：读信、取附件、回写 `\Seen` 共用一条热会话（同账号 90 秒内复用，最多 3 条）。

每个步骤为什么这样设计、以及 1.8.0 之前慢在哪里，见
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 第 4 节与 [docs/CHANGELOG.md](docs/CHANGELOG.md) 1.8.0 条目。

---

## 十、扩展点

- **新增服务商**：在 `mail/AccountType.kt` 增加枚举项（服务器、端口、认证方式、帮助步骤自动进入 UI）。
- **新增 OAuth 服务商**：实现与 `MicrosoftAuth` 同构的 provider，在 `MailEngine.credentialFor` 里按
  `authKind` 分支。
- **新增备份字段**：`backup/BackupModels.kt` 加字段并给默认值，`schema` 递增（旧备份仍可恢复，
  见 [docs/VERSIONING.md](docs/VERSIONING.md)）。

---

## 十一、许可

本仓库尚未声明开源许可，默认保留所有权利。若要对外开源，请先添加 `LICENSE` 并同步本节。
