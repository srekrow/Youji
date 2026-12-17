# 变更记录

按版本倒序。每个版本记录「问题 / 需求 → 根因（若适用）→ 处理」，便于回溯为什么这样改。
版本号规则见 [VERSIONING.md](VERSIONING.md)；发布操作见 [RELEASING.md](RELEASING.md)。

---

## 1.8.1 — 2026-12-17（versionCode 13）

修复 1.8.0 代码审查发现的同步、草稿附件、批量操作、签名与正文渲染问题；无数据库结构变更，
无备份格式变更，沿用同一签名证书（旧 keystore），可直接覆盖升级。

### 修复

| 级别 | 问题 | 处理 |
|---|---|---|
| 高 | 服务器重置 UIDVALIDITY 且新 UID 小于旧水位时，该文件夹增量同步永久停滞 | 全量轮次（含 UIDVALIDITY 变化 / 强制全量）水位从 0 起算，取本次实际读到的最大 UID；增量轮次仍从上次水位起算（`ImapClient.syncOne`） |
| 高 | 「全部标为已读」先改本地再查未读，导致从不推送服务器；聚合 / 分组视图点击无反应 | 先取未读 UID 列表（`unreadUidsInFolder`，只读 uid 列），本地批量更新后再用 `setSeenMany` 分批推送；该菜单只在单邮箱视图显示（`MailEngine.markFolderRead`、`InboxScreen`） |
| 高 | 冷启动把自动同步重置为每 15 分钟、不限网络并重新启用；设置页切换后仍按旧值调度 | 启动读取持久化设置后再调用 `SyncScheduler.schedule`；设置页写入后重新读取快照再调度（`YoujiApp`、`SettingsViewModel`、`SettingsStore`） |
| 高 | 保存含附件草稿会删除新旧草稿共用的本地附件文件，紧接着发送失败 | 删除旧草稿时只删服务器副本与数据库行，不再删除本地文件（`deleteMessage` / `dropLocalCopy` 增加 `deleteFiles` 开关） |
| 中 | 本地草稿附件的列表下标被当作 MIME `partIndex`，文件缺失后按错误 part 下载 | 本地草稿附件 `partIndex` 使用负占位值；首次回源下载时重新解析邮件，按文件名匹配真实叶子 part 并回写（`persistLocalDraft`、`downloadAttachment`） |
| 中 | 正文缓存设为「不清理」仍会删除附件缓存 | `bodyCacheDays <= 0` 时跳过正文淘汰与附件清理（`sweepCache`） |
| 中 | 搜索结果包含已停用账号的邮件 | 搜索查询补 `a.isEnabled = 1`（`MessageDao.search`） |
| 中 | 公开仓库的构建脚本保留默认签名口令 | 移除硬编码默认口令；keystore 存在且 `MAILHUB_STORE_PASSWORD`、`MAILHUB_KEY_PASSWORD` 均非空时才挂载 release 签名，否则产出未签名 APK；CI `preflight` 同时检查 keystore 与两项口令 |
| 中 | `message/rfc822` 内嵌邮件在附件解析与下载两处计数规则不一致 | `findLeafPart` 与 `MessageBodyParser.walk` 统一为相同递归、深度限制与槽位规则 |
| 中 | 纯文本正文直接拼 HTML 未转义；阅读页点击链接会在 WebView 内替换邮件页面 | 正文与签名先转义再换行转 `<br/>`；WebView 设置 `WebViewClient`，`http/https/mailto/tel` 交给系统打开，其余拦截 |
| 低 | `DiagLog` 共享 `SimpleDateFormat` 在锁外格式化，多线程写日志可能异常或时间错乱 | 时间格式化移入 `synchronized(lock)` 内 |
| 低 | 路由参数被手工二次解码，文件夹名或主题含 `%` 时可能崩溃 | `Routes` 改用 `Uri.encode`，移除 NavHost 中的手工二次解码 |
| 优化 | `refreshFlags` / `refreshFlagsMany` 按 UID 区间扫描；`setReadMany` 缺账号分支无错误信息 | 改为按 UID 集合查询；缺账号分支补 `firstError` |

### 兼容性

| 项 | 状态 |
|---|---|
| 数据库 | v4，**未变更**（无迁移） |
| 备份格式 | schema 3，**未变更**（新旧备份互认） |
| applicationId | `com.mailhub.app`，**未变更** |
| 签名 | 沿用旧 keystore，证书 SHA-256 `5F:53:1B:…:09:63`，与 1.7.0 / 1.8.0 一致，可直接覆盖升级 |
| 最低系统 | Android 8.0（API 26） |
| 设置项 | 未新增、未改名；已保存的同步间隔 / 自动同步 / 仅 Wi‑Fi / 正文缓存设置升级后保持 |

### 升级

直接覆盖安装即可。若此前关闭了自动同步或调整过同步间隔，1.8.1 会按已保存的设置调度，
不再在冷启动时恢复默认值。升级前仍建议在 设置 → 备份与恢复 做一次 WebDAV 备份。

### 回滚

如需回退到 1.8.0，可使用 `adb install -r -d` 保留数据降级（签名与应用相同）。
数据库与备份格式本版未变，回滚不需要重建数据库；回滚前建议先做 WebDAV 备份。
详见 [VERSIONING.md](VERSIONING.md) 第 5 节。

### 验证

```bash
python3 scripts/verify_sync_queries.py
$ANDROID_HOME/build-tools/34.0.0/aapt2 dump badging dist/Youji-1.8.1-release.apk \
  | grep -E "^package|application-label:|sdkVersion|targetSdkVersion"
$ANDROID_HOME/build-tools/34.0.0/apksigner verify --print-certs dist/Youji-1.8.1-release.apk
(cd dist && sha256sum -c SHA256SUMS.txt)
```

结果：

| 项 | 结果 |
|---|---|
| 编译 / 打包 | `compileDebugKotlin`、`compileReleaseKotlin`、`assembleDebug`、`assembleRelease` 全部 `BUILD SUCCESSFUL`（本地 Gradle 8.9，离线） |
| APK 元数据 | `versionCode='13'`、`versionName='1.8.1'`、`application-label:'邮集'`、`sdkVersion:'26'`、`targetSdkVersion:'34'`；debug 包 `versionName='1.8.1-debug'` |
| 签名 | `apksigner verify` 通过；证书 SHA-256 `5f531bf22c9cc9b52cc89f710203db34dc5a0e0e61b55558a2cc85b1e07d0963`，与 1.7.0 / 1.8.0 一致 |
| 产物校验 | `verify_sync_queries.py` 退出码 0，id 集合一致；`sha256sum -c` 两个 APK 均 `OK`（校验值见 `dist/SHA256SUMS.txt`） |

说明：本版未连接真机 / 模拟器，需按 [TESTING.md](TESTING.md) 7.3 节核对同步结果与界面回归。

---

## 1.8.0 — 2026-12-08（versionCode 12）

同步链路提速、编译迁到 GitHub Actions、仓库转为公开。**同步结果不变**：消息集合、已读/星标状态、
服务器端删除的清理范围、UID 水位线、文件夹计数与 1.7.0 完全一致。无数据库结构变更。

### 为什么同步变慢

慢在「每轮固定重复的开销」，不是网络本身：账号越多、文件夹越多、历史越长，代价线性叠加。

| 现象 / 问题 | 根因（1.7.0 及以前） | 处理 |
|---|---|---|
| 一次同步要等很久才出第一封新邮件 | 每个账号每轮开 **3 条 TLS 连接**：`listFolders`、`syncFolders`、`refreshFlagsMany` 各自 `withStore`。移动网络一次握手 0.8–2 s | flags 回填改为「只补窗口外的消息」，常见情况下目标集为空、整条连接被跳过（`MailEngine.reconcileFlags` 的 `freshUids` 过滤）。连接数 3 → 1～2 |
| 文件夹多的账号特别慢 | 每个文件夹 **3 次 FETCH**：`getMessagesByUID` 一次、FLAGS/UID 一次、ENVELOPE/SIZE/CONTENT_INFO 一次 | 合并成一个 `FetchProfile`，一次 `UID FETCH` 取全；服务器拒绝合并项时自动回落为原来的拆分两段（`ImapClient.syncOne`）。3 → 2 |
| 收件箱没有新邮件，流量也在走 | 每轮都给最新 12 封**重新下载并解析整封 MIME**（含附件结构），不看本地是否已有 | `FolderSyncRequest.cachedBodyUids` 带上本地已缓存正文的 UID，只补缺口（`ImapClient` 预取段）。无新邮件时 12 → 0 |
| 大文件夹同步越来越卡 | 删除核对用 `getMessagesByUID(min, highest)`，会为区间内**每一封**建 stub；3000 封的目录 = 每轮每目录数百 KB 响应 | 改为 `getMessagesByUID(long[])` 只问本地持有的 ~80 个 UID，仍逐条复核候选（`ImapClient.detectRemoved`）。响应量按目录规模脱钩 |
| 每轮都有明显的「写库卡顿」 | flags 回填逐封两条 `UPDATE`：30 封 × 8 目录 = 480 条语句；每次同步还要把整个目录的正文快照读进内存 | 回填按「已读/星标」四态合并为至多 4 条 `setFlagsBulk`；正文快照改成 `uid IN (:uids)` 只读本次要 upsert 的行 |

### 保持不变的同步结果

- 拉取的消息集合与排序、`limit` / 日期窗口规则、`UIDVALIDITY` 重建行为均未改。
- 已读 / 星标：本次同步从服务器读到的 flags 本来就最新，回填只补「本次没读到的旧消息」，
  两者合并后覆盖的也是同一批消息。
- 删除核对：仍然只在增量、且 UID 跨度 ≤ 5000 时进行；候选 > 20 或超过已知集合 1/4 时整轮跳过
  （行为与 1.7.0 一致，没趁机放宽）。
- 正文缓存：仍然保证「收件箱最新 12 封有正文」，只是不再重复下载已有的。

### 工程化

- **编译迁到 GitHub Actions**：`.github/workflows/android.yml`。推送 `main` / PR 触发编译 + debug 包上传；
  推送 `v*` 标签触发签名 release、`apksigner verify`、`aapt2` 元数据核对、创建或更新 Release。
  本机不再需要为「确认能不能编译」跑 Gradle。
- **签名配置改为可选**：`keystore/mailhub-release.jks` 不存在时 `assembleRelease` 产出未签名 APK 而不是构建失败，
  使新克隆的仓库与不持有密钥的 CI 也能编译。
- **仓库可见性**：`srekrow/Youji` 由 private 改为 public。
- 新增 `scripts/changelog_section.py`（发布说明取自本文件，避免第二份副本）与
  `scripts/verify_sync_queries.py`（同步查询的等价性与扫描量验证）。

### 兼容性

| 项 | 状态 |
|---|---|
| 数据库 | v4，**未变更**（无迁移） |
| 备份格式 | schema 3，**未变更**（新旧备份互认） |
| applicationId | `com.mailhub.app`，**未变更** |
| 签名 | 未变更，可直接覆盖升级 |
| 最低系统 | Android 8.0（API 26） |
| 设置项 | 未新增、未改名 |

### 升级

直接覆盖安装。本地账号、分组、联系人、已同步邮件与全部偏好保留；升级后首轮同步会重新计算
「正文缺口」，因此第一轮可能比之后几轮略慢，属正常。

### 回滚

回滚到 1.7.0 需 `adb install -r -d`（或先卸载）。**回滚前先做 WebDAV 备份**：旧版本打开新版本数据库会触发
破坏性重建，本地缓存、联系人、分组与账号配置会被清空（服务器邮件不受影响）。详见
[VERSIONING.md](VERSIONING.md) 第 5 节。

### 验证

```bash
python3 scripts/verify_sync_queries.py            # 5000 封 / 200 封窗口
python3 scripts/verify_sync_queries.py 20000 200  # 放大到 2 万封
$ANDROID_HOME/build-tools/34.0.0/aapt2 dump badging dist/Youji-1.8.0-release.apk \
  | grep -E "^package|application-label:"
sha256sum -c dist/SHA256SUMS.txt
```

结果：

| 项 | 结果 |
|---|---|
| 编译 | 本地 `compileDebugKotlin` 与 CI `Compile Kotlin (debug + release)` 均通过 |
| 数据库扫描量 | 5000 封目录：5000 行 / 14.3 ms → 200 行 / 4.3 ms；20000 封：20000 行 / 48.8 ms → 200 行 / 4.3 ms（`verify_sync_queries.py`，内存库） |
| 查询等价性 | 两种写法在本次窗口上返回的 id 集合完全一致（脚本断言） |
| APK 元数据 | `versionCode='12'`、`versionName='1.8.0'`、`application-label:'邮集'` |
| 签名 | `apksigner verify` 通过，证书与 1.7.0 同一把（覆盖升级可行） |
| CI `build` job | 绿灯，产出 `Youji-1.8.0-debug`（18.6 MB，Artifact） |
| CI 标签 job | 绿灯；未配置签名 Secrets 时 `Sign & publish` 为 skipped（见 [BUILD.md](BUILD.md) 8.2） |

仍未做真机长跑测量：收益以协议往返数与本地扫描量计，装机观感需按 [TESTING.md](TESTING.md) 7.3 核对
「同步结果没变」。

---

## 1.7.0 — 2026-12-02（versionCode 11）

应用更名、界面按 Apple HIG 重做、图标重绘、全站文案精简。**无数据库结构变更，升级无需迁移。**

| 需求 / 问题 | 处理 |
|---|---|
| 应用改名为「邮集」 | `app_name` 是唯一展示名来源，改一处即覆盖启动器、最近任务、设置页、分享面板。设置页副标题与页脚、备份校验提示、启动日志同步改口 |
| 改名后不能变成两个 App | `applicationId` 与包名 `com.mailhub.app` **保持不变**；`MailHubApp` → `YoujiApp`、`MailHubTheme` → `YoujiTheme`、`Theme.MailHub` → `Theme.Youji` 只是内部标识 |
| IMAP 协议字段不能放中文 | `ID` 命令的 `name` / `vendor` 改为 ASCII `Youji`（该字段会发给服务器） |
| 界面不像 iOS / 控件风格混杂 | 重建设计系统：iOS 系统色板（#007AFF，深色 #0A84FF）、SF 字阶（34/22/17/15/13/11）、分组背景 + 白色卡片、12/14dp 圆角、44dp 最小触控高度、0.5dp 发丝分隔线、分段控件、胶囊筛选、iOS 搜索框与表单行 |
| Material 观感残留 | 新增 `IosToolbar`（44dp 居中标题 + 大标题滚动折叠）、`IosTabBar`、`IosTextField`、`PrimaryButton/SecondaryButton`；按压反馈改为 6% 灰底高亮并关闭水波纹；加账号向导、写信页、详情页附件全部改用同一套组件 |
| 可访问性 | Tab 与分段控件补 `selected` 语义、`role=Tab`；图标补 contentDescription；长按进入多选时给触感反馈 |
| 图标 | 自适应图标改为蓝色渐变底 + 白色信封（后方 45% 白卡片形成「一叠信」），前景收敛在 66dp 安全圆内；新增 Android 13 单色图层（`mipmap-anydpi-v33`） |
| 文案啰嗦 | 统一改短句，如「Android 后台任务最短间隔为 15 分钟。」→「系统后台任务最短 15 分钟。」；错误提示保留可展开的「技术详情」，不把 HTTP 原文丢给用户 |
| 深浅色 | 新增 `values-night` 主题与配色，状态栏 / 导航栏跟随明暗 |

---

## 1.6.0 — 2026-11-26（versionCode 10）

| 需求 / 问题 | 处理 |
|---|---|
| 翻译依赖 Azure 订阅密钥，必须注册资源才能用 | 实测旧免密令牌端点 `edge.microsoft.com/translate/auth` 已下线（换 UA、换路径均 404）；改走 Edge 浏览器自身调用的 `POST https://edge.microsoft.com/translate/translatetext?to=<lang>`：请求体是 JSON 字符串数组，省略 `from` 时自动识别语种，必须带浏览器 UA（否则 400）。默认通道因此**无密钥、无注册、无配额** |
| 通道不可用 / 需要更强译文 | 新增 **DeepL 免费版**作为备用：设置里选通道、填 API Key（存 Keystore）与可选服务地址（留空时按密钥是否以 `:fx` 结尾自动选 api-free / api）。微软通道失败且已配 DeepL 时自动重试，并在提示条说明「已自动改用 DeepL」；两者都失败时合并展示两条原因 |
| 错误处理 | 按类型给可操作建议：401/403/404/410/5xx、429（按来源 IP 限流）、返回 HTML（被中间设备劫持）、条目数不符或 JSON 异常、DeepL 403（`:fx` 与主机不匹配）/400（目标语言不支持）/413/429/456（额度用完）分别提示 |
| 备份 | schema 升到 **3**：翻译偏好改为「通道 + DeepL 服务地址 + 目标语言」，移除 Azure 的 region/endpoint；DeepL 密钥按凭据处理，仅在勾选「包含登录凭据」时导出。旧备份（schema 1/2）可直接恢复，未知字段忽略；旧备份里的 Azure 密钥不再恢复 |

无数据库结构变更。

---

## 1.5.0 — 2026-11-25（versionCode 9）

| 需求 / 问题 | 处理 |
|---|---|
| 新增邮件翻译 | 接入 Azure Translator v3（`/translate`）：密钥存 Keystore，区域与服务地址存偏好，设置页可「测试连接」。正文按行分块（4500 字符/块）逐块翻译再拼回，段落结构不变；默认目标语言简体中文，可改 12 种，详情页可对单封换语言。译文以纯文本呈现（整篇 HTML 机翻会破坏排版），顶部提示条标明源语言，可切换原文 |
| 「从邮件导入」只能一键全量 | 改为**先列候选再勾选**：按来信数量排序，显示每人邮件数与最近时间，支持搜索、全选/全不选；只写入勾选行 |

无数据库结构变更（`contacts` 表 1.4.0 已建好）。

---

## 1.4.0 — 2026-11-25（versionCode 8）

| 需求 / 问题 | 根因 | 处理 |
|---|---|---|
| 希望有通讯录，写收件人能快速添加 | 收件人只是一行纯文本：地址全靠手打，打过的也不记住 | 新增本地通讯录（Room 表 + 小写地址唯一索引）。收件人聚焦即列常用联系人，输入实时匹配，点选替换为完整地址；右侧按钮打开多选面板；完整但未收录的地址可一键「加入联系人」；发送成功自动记录 To/Cc/Bcc（只累加次数与时间，不覆盖手工改过的姓名）。设置页支持搜索、增删改、从邮件导入 |
| 正文写长后看不到附件，页面不能下滑 | 写信页是固定高度 `Column`：正文框 `minLines = 8` 随内容无限增高，把附件、提示、发送按钮全挤出可视区，外层又没有滚动容器 | 整页改 `verticalScroll`；正文框限高 180–320dp（超出在框内滚动）；附件区改为「附件（N）+ 每行（名称 + 大小 + 移除）+ 全部移除」，修掉文件名被截断、看不到大小的问题 |

新增 `contacts` 表（数据库 v4）。

---

## 1.3.1 — 2026-11-24（versionCode 7）

| 问题 / 优化 | 根因 | 处理 |
|---|---|---|
| 微软邮箱「重新授权」不拉起浏览器，也没有复制链接入口 | 弹窗只显示代码和地址，从未调用 `ACTION_VIEW` | 拿到设备码后**自动打开**验证页；新增「打开登录页面 / 复制代码 / 复制链接和代码」；无浏览器时提示手动打开；接上验证码倒计时；失败可「重试」 |
| Zoho 文件夹有计数、打开却为空（收件箱/已发送/已删除正常） | **日期窗口（默认 30 天）被套用到首次/全量拉取**：Zoho 自建文件夹、归档里多是旧邮件，全被 `sentAt < 30 天前` 过滤，而 UID 水位线照样前进，之后每次增量都「没有新邮件」 | 日期窗口只用于增量尾部，全量永远取最新 `limit` 封；另加自愈：服务器有邮件而本地为空且同步过的文件夹，下次强制全量重拉 |
| 同上，若失败原因是路径写法 | 直接 `getFolder(path).open()`，失败就整目录跳过 | 打开失败时重新 LIST，按全名/叶子名（忽略大小写）重定位后再打开，并写诊断日志 |
| 「保存草稿」报「发送失败 NetworkOnMainThreadException」 | ① 构建 MIME（读附件）与 APPEND 没整体切 IO；② 错误一律映射为 `FailureStage.SEND` | `saveDraft` 整体进 `Dispatchers.IO`；新增 `FailureStage.DRAFT` →「草稿未保存」；`NetworkOnMainThreadException` 译为「操作被系统拦截」 |
| 草稿失败时横幅的「重试」会真的把邮件发出去 | `onRetry` 直接绑定 `vm::send` | ViewModel 记住最后一次动作，只重跑失败的那个 |
| 同步中途断线会丢掉已同步的文件夹 | 整批共用一个连接，异常直接抛出，已拿到的结果从未落库 | 每个连接只负责队列剩余文件夹；传输层异常自动重连一次并从断点继续 |
| （性能）每个文件夹多做 2–3 次 SELECT | `listFolders` 读计数时 JavaMail 会对未打开的文件夹各自 open→读→close | LIST 不再打开文件夹，计数与 UIDVALIDITY 由批量同步的 SELECT 写回 |
| （数据安全）删除检测可能误删整个文件夹缓存 | 批量 `UID FETCH` 只回来一部分时，缺失 UID 会被当成「已在别处删除」 | 候选 UID 逐个复核；候选 > 20 条或 > 本地 1/4 判定为读取不完整，整轮跳过 |
| 同步失败只看到「部分文件夹同步失败」 | 失败列表只保留字符串 | `FolderSyncFailure` 带原始异常，状态栏点名失败文件夹 |
| 打开从未同步的文件夹没有提示 | 只对「取消自动同步且从未同步」的做一次性拉取 | 任何 `lastSyncAt == null` 的文件夹首次打开都单独同步一次；空列表显示「服务器上有 N 封，本机无缓存」+「同步此文件夹」 |

---

## 1.3.0 — 2026-11-24（versionCode 6）

| 需求 / 问题 | 处理 |
|---|---|
| Outlook 子文件夹全显示成「收件箱」，还多出一个「已发送」 | 角色识别对**完整路径**做 `contains("inbox")`，`INBOX/项目A` 全部命中。改为只匹配叶子名，INBOX 只认协议规定的 `INBOX`；优先采用 LIST 的 SPECIAL-USE（`\Sent` `\Drafts` `\Trash` `\Junk` `\Archive` `\All`）；同角色只保留层级最浅者 |
| 希望选择哪些文件夹不同步 | 账号详情 → 文件夹 → 同步范围，逐项勾选；收件箱固定同步。关闭后不参与自动同步，已下载邮件仍可读 |
| 增量同步 | 补齐两处缺口：服务端删除检测（缓存窗口内 UID 存在性核对）、旗标校对扩展到所有文件夹 |
| 邮件归档 | 多选与详情页新增「归档」，走向 `\Archive` / Gmail「所有邮件」；无归档文件夹时创建 `Archive` 一次，被拒则提示改用「移动」 |
| 保存草稿 | 写信页「保存草稿」以 MIME APPEND 到服务器草稿箱（含附件），本地同步落一份；再次保存替换同一份；草稿可「继续编辑」，发送/再存后旧草稿自动删除 |

数据库升到 **v3**（一条迁移：把被误判为系统角色的收件箱子文件夹重置为普通文件夹）。

---

## 1.2.2 — 2026-11-24（versionCode 5）

| 问题 | 原因 | 处理 |
|---|---|---|
| 微信里「选择文件 → 分享」到应用没反应（文件管理器正常） | 微信以额外标志启动目标，可能产生第二个 Activity 实例；分享请求放在进程级单例队列，可能被后台实例取走 | 分享队列改为**按 Activity 实例**（`ShareInbox`） |
| 单次分享失败会让之后所有分享失效 | 复制/解析抛异常会终止整个收集协程 | 每条请求独立 `runCatching`；失败也照常打开写信页并提示「N 个文件无法读取」 |
| 微信的文件读不到 | 各家对 `EXTRA_STREAM` 填法不一致 | 五种来源（Uri / String / 数组 / ClipData / data）全部尝试，并把 intent 结构写进诊断日志 |
| 发送失败 `NetworkOnMainThreadException` | SMTP 是阻塞 socket，没有切到 IO | SMTP 移入 `Dispatchers.IO`；「存入已发送」改后台尽力而为 |
| 读信慢（每次 0.8–2 秒） | 每打开一封都要重新 TLS + LOGIN + SELECT | 新增 IMAP 会话池：同账号 90 秒内复用已登录会话（最多 3 条） |
| 偶发 `Software caused connection abort` | 移动网络/服务器掐断空闲 socket | 传输层失败时关闭会话、换新连接重试一次；仍失败才提示 |

---

## 1.2.1 — 2026-11-24

| 问题 | 原因 | 处理 |
|---|---|---|
| 多选后「已读/未读/移动/删除」全灰 | 底部操作栏把 `busy` 当成 `enabled` 传入 | 传 `!busy`；移动另加 `canMove` |
| 跨邮箱多选时按钮也变灰 | 同一处错误连累四个按钮 | 同上，跨邮箱只禁用「移动」 |
| 分享面板能选应用，点完没反应 | 分享请求用 `StateFlow`，消费方清空它导致 `LaunchedEffect` key 变化，拷贝中途被取消 | 改为 `Channel` 队列（1.2.2 进一步按 Activity 实例） |
| 每次都要手填 Microsoft 应用 ID | 默认为空 | 内置公共客户端 ID，仅设置页可改 |
| 「诊断日志」弹窗卡在「加载中…」 | 关闭按钮只清了日志，没清可见性 | 关闭时同时置 `dialog = NONE`；日志改为同步预加载 |

---

## 1.2.0 — 2026-11-24

- 批量多选（长按进入）：批量已读 / 未读、删除、移动；跨邮箱禁用移动并说明原因。
- 移动邮件：`UID COPY` + `\Deleted` + EXPUNGE，目标列表按账号过滤、常用文件夹优先。
- 分享文件到应用作为邮件附件。
- 正文缓存 + 自动清理；聚合视图增加「已发送」；全文件夹同步。

---

## 1.0.0 / 1.1.0 — 早期版本

初始版本即包含多账号 IMAP/SMTP、OAuth2 设备码登录与 WebDAV 加密备份（见初始提交
`feat: multi-account Android mail client (IMAP/SMTP, OAuth2 device code, WebDAV backup)`）。
1.1.0 期间的文件夹级同步、正文缓存、服务器删除检测等改动已并入 1.2.0 的说明，
这两个版本没有单独的发布说明，也不在 `dist/` 中单独归档。
