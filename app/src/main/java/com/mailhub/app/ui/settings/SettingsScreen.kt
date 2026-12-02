package com.mailhub.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.BuildConfig
import com.mailhub.app.core.AppDefaults
import com.mailhub.app.mail.translate.TranslationEngine
import com.mailhub.app.mail.translate.TranslationLanguages
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosRow
import com.mailhub.app.ui.components.IosSwitchRow
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.IosValueRow
import com.mailhub.app.ui.components.LargeTitleBlock
import com.mailhub.app.ui.components.SectionLabel

private enum class SettingsDialog {
    NONE, THEME, INTERVAL, WINDOW, LIMIT, CLIENT_ID, CACHE_DAYS, DIAGNOSTICS,
    TRANSLATOR, TRANSLATOR_LANG
}

// iOS grouped colours for the leading icon tiles.
private val Green = Color(0xFF34C759)
private val Orange = Color(0xFFFF9500)
private val Blue = Color(0xFF007AFF)
private val Purple = Color(0xFFAF52DE)
private val Grey = Color(0xFF8E8E93)
private val Teal = Color(0xFF30B0C7)

@Composable
fun SettingsScreen(onBackup: () -> Unit, onGroups: () -> Unit, onContacts: () -> Unit) {
    val vm: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SettingsViewModel(AppGraph.container.repo, AppGraph.container.appContext) }
        }
    )
    val settings by vm.settings.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val cacheCleared by vm.cacheCleared.collectAsStateWithLifecycle()
    val cachedBodies by vm.cachedBodies.collectAsStateWithLifecycle()

    var dialog by remember { mutableStateOf(SettingsDialog.NONE) }
    var clientIdDraft by remember { mutableStateOf("") }
    var engineDraft by remember { mutableStateOf(TranslationEngine.MICROSOFT_FREE) }
    var deepLKeyDraft by remember { mutableStateOf("") }
    var deepLEndpointDraft by remember { mutableStateOf("") }
    val deepLKey by vm.deepLKey.collectAsStateWithLifecycle()
    val deepLConfigured by vm.deepLConfigured.collectAsStateWithLifecycle()
    val translatorTest by vm.translatorTest.collectAsStateWithLifecycle()

    val scrollState = rememberScrollState()
    val collapsed by remember { derivedStateOf { scrollState.value > 36 } }

    LaunchedEffect(settings.msClientId) { clientIdDraft = settings.msClientId }
    // Keyed on the dialog too: reopening after 取消 must not resurrect an abandoned edit.
    LaunchedEffect(deepLKey, dialog) {
        if (dialog == SettingsDialog.TRANSLATOR) deepLKeyDraft = deepLKey
    }
    LaunchedEffect(Unit) {
        vm.refreshCacheStats()
        vm.loadDiagnostics()
    }

    fun closeDiagnostics() {
        vm.closeDiagnostics()
        dialog = SettingsDialog.NONE
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { IosToolbar(title = "设置", showTitle = collapsed) }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(scrollState)
        ) {
            LargeTitleBlock("设置", "邮集 ${BuildConfig.VERSION_NAME}")

            SectionLabel("整理")
            GroupedCard {
                IosRow(
                    title = "联系人",
                    subtitle = "写信时快速补全收件人",
                    icon = Icons.Filled.Contacts,
                    iconTint = Green,
                    showChevron = true,
                    onClick = onContacts
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "分组",
                    subtitle = "把多个邮箱归为一组",
                    icon = Icons.Filled.Groups,
                    iconTint = Orange,
                    showChevron = true,
                    onClick = onGroups
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "备份与恢复",
                    subtitle = if (settings.lastBackupAt > 0)
                        "上次备份 ${TimeFmt.relative(settings.lastBackupAt)}"
                    else "通过 WebDAV 备份",
                    icon = Icons.Filled.CloudUpload,
                    iconTint = Blue,
                    showChevron = true,
                    onClick = onBackup
                )
            }

            SectionLabel("同步")
            GroupedCard {
                IosSwitchRow(
                    title = "后台自动同步",
                    subtitle = "关闭后仅能手动同步",
                    checked = settings.autoSync,
                    onChange = vm::setAutoSync
                )
                IosDivider()
                IosValueRow(
                    title = "同步间隔",
                    value = "${settings.syncIntervalMinutes} 分钟",
                    onClick = { dialog = SettingsDialog.INTERVAL }
                )
                IosDivider()
                IosValueRow(
                    title = "同步范围",
                    value = "最近 ${settings.syncWindowDays} 天",
                    onClick = { dialog = SettingsDialog.WINDOW }
                )
                IosDivider()
                IosValueRow(
                    title = "单次上限",
                    value = "${settings.syncMessageLimit} 封",
                    onClick = { dialog = SettingsDialog.LIMIT }
                )
                IosDivider()
                IosSwitchRow(
                    title = "仅 Wi-Fi",
                    subtitle = "节省移动数据",
                    checked = settings.wifiOnly,
                    onChange = vm::setWifiOnly
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = if (syncState.isSyncing) "正在同步…" else "立即同步",
                    subtitle = syncState.lastCompletedAt?.let { "上次完成 ${TimeFmt.relative(it)}" }
                        ?: "尚未同步",
                    icon = Icons.Filled.Refresh,
                    iconTint = Teal,
                    enabled = !syncState.isSyncing,
                    onClick = vm::syncNow
                )
            }

            SectionLabel("阅读")
            GroupedCard {
                IosSwitchRow(
                    title = "打开即标为已读",
                    subtitle = "关闭后可手动标记",
                    checked = settings.markReadOnOpen,
                    onChange = vm::setMarkReadOnOpen
                )
                IosDivider()
                IosSwitchRow(
                    title = "阻止远程图片",
                    subtitle = "避免追踪像素",
                    checked = settings.blockRemoteImages,
                    onChange = vm::setBlockRemoteImages
                )
                IosDivider()
                IosSwitchRow(
                    title = "紧凑列表",
                    subtitle = "隐藏摘要，一屏显示更多",
                    checked = settings.compactList,
                    onChange = vm::setCompactList
                )
                IosDivider()
                IosSwitchRow(
                    title = "显示账号标识",
                    subtitle = "聚合视图标注所属邮箱",
                    checked = settings.showAccountBadges,
                    onChange = vm::setShowBadges
                )
            }

            SectionLabel("外观与登录")
            GroupedCard {
                IosValueRow(
                    title = "主题",
                    value = when (settings.themeMode) {
                        "light" -> "浅色"
                        "dark" -> "深色"
                        else -> "跟随系统"
                    },
                    onClick = { dialog = SettingsDialog.THEME }
                )
                IosDivider()
                IosValueRow(
                    title = "Microsoft 应用 ID",
                    value = if (settings.msClientId == AppDefaults.MS_CLIENT_ID) "内置" else "已修改",
                    onClick = { dialog = SettingsDialog.CLIENT_ID }
                )
            }

            SectionLabel("翻译")
            GroupedCard {
                IosValueRow(
                    title = "翻译成",
                    value = TranslationLanguages.label(settings.translatorTarget),
                    onClick = { dialog = SettingsDialog.TRANSLATOR_LANG }
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "翻译服务",
                    subtitle = when {
                        TranslationEngine.fromId(settings.translatorEngine) == TranslationEngine.DEEPL &&
                            deepLConfigured -> "DeepL · 已配置"
                        TranslationEngine.fromId(settings.translatorEngine) == TranslationEngine.DEEPL ->
                            "DeepL · 缺少密钥"
                        deepLConfigured -> "微软免费 · DeepL 备用已就绪"
                        else -> "微软免费 · 无需密钥"
                    },
                    icon = Icons.Filled.Translate,
                    iconTint = Purple,
                    showChevron = true,
                    onClick = {
                        engineDraft = TranslationEngine.fromId(settings.translatorEngine)
                        deepLEndpointDraft = settings.translatorDeepLEndpoint
                        vm.loadDeepLKey()
                        vm.resetTranslatorTest()
                        dialog = SettingsDialog.TRANSLATOR
                    }
                )
            }

            SectionLabel("存储与诊断")
            GroupedCard {
                IosRow(
                    title = "正文缓存保留",
                    value = if (settings.bodyCacheDays <= 0) "不清理" else "${settings.bodyCacheDays} 天",
                    showChevron = true,
                    onClick = { dialog = SettingsDialog.CACHE_DAYS }
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "清空正文缓存",
                    subtitle = "已缓存 $cachedBodies 封",
                    icon = Icons.Filled.DeleteSweep,
                    iconTint = Blue,
                    onClick = vm::clearBodyCache
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "清空附件缓存",
                    subtitle = if (cacheCleared) "已清空" else "释放预览文件占用的空间",
                    icon = Icons.Filled.DeleteSweep,
                    iconTint = Grey,
                    onClick = vm::clearAttachmentCache
                )
                IosDivider(startInset = 57.dp)
                IosRow(
                    title = "诊断日志",
                    subtitle = "不含密码与正文",
                    icon = Icons.Filled.BugReport,
                    iconTint = Grey,
                    showChevron = true,
                    onClick = {
                        vm.loadDiagnostics()
                        dialog = SettingsDialog.DIAGNOSTICS
                    }
                )
            }

            Text(
                text = "邮集 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n本地优先 · 凭据存于系统密钥库",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 24.dp)
            )
        }
    }

    when (dialog) {
        SettingsDialog.THEME -> ChoiceDialog(
            title = "主题",
            options = listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色"),
            selected = settings.themeMode,
            onSelect = { vm.setTheme(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE }
        )

        SettingsDialog.INTERVAL -> ChoiceDialog(
            title = "同步间隔",
            options = listOf(15, 30, 60, 120, 240).map { it to "$it 分钟" },
            selected = settings.syncIntervalMinutes,
            onSelect = { vm.setInterval(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE },
            footer = "系统后台任务最短 15 分钟。"
        )

        SettingsDialog.WINDOW -> ChoiceDialog(
            title = "同步范围",
            options = listOf(7, 30, 90, 180, 365).map { it to "最近 $it 天" },
            selected = settings.syncWindowDays,
            onSelect = { vm.setWindow(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE },
            footer = "范围越大，首次同步越慢。"
        )

        SettingsDialog.LIMIT -> ChoiceDialog(
            title = "单次上限",
            options = listOf(50, 100, 200, 500).map { it to "$it 封" },
            selected = settings.syncMessageLimit,
            onSelect = { vm.setLimit(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE }
        )

        SettingsDialog.CACHE_DAYS -> ChoiceDialog(
            title = "正文缓存保留",
            options = listOf(7, 15, 30, 90, 0).map { it to if (it == 0) "不清理" else "$it 天" },
            selected = settings.bodyCacheDays,
            onSelect = { vm.setBodyCacheDays(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE },
            footer = "超期且未打开的正文会被清理，最近 300 封始终保留。"
        )

        SettingsDialog.CLIENT_ID -> IosAlertDialog(
            onDismiss = { dialog = SettingsDialog.NONE },
            title = "Microsoft 应用 ID",
            body = {
                Text(
                    "已内置可用 ID，通常无需修改。使用自建应用时，需允许公共客户端流。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = clientIdDraft,
                    onValueChange = { clientIdDraft = it },
                    label = { Text("客户端 ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions.Default
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "内置：${AppDefaults.MS_CLIENT_ID}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmLabel = "保存",
            onConfirm = {
                vm.setMsClientId(clientIdDraft)
                dialog = SettingsDialog.NONE
            },
            extraAction = {
                TextButton(onClick = { clientIdDraft = AppDefaults.MS_CLIENT_ID }) {
                    Text("恢复内置")
                }
            }
        )

        SettingsDialog.TRANSLATOR_LANG -> ChoiceDialog(
            title = "翻译成",
            options = TranslationLanguages.options,
            selected = settings.translatorTarget,
            onSelect = { vm.setTranslatorTarget(it); dialog = SettingsDialog.NONE },
            onDismiss = { dialog = SettingsDialog.NONE },
            footer = "详情页底栏「翻译」使用此语言，单封邮件可临时切换。"
        )

        SettingsDialog.TRANSLATOR -> IosAlertDialog(
            onDismiss = { dialog = SettingsDialog.NONE },
            title = "翻译服务",
            body = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "微软免费通道无需密钥；网络不可达时可配置 DeepL 作为备用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))

                    TranslationEngine.entries.forEach { engine ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (engineDraft != engine) {
                                        engineDraft = engine
                                        vm.resetTranslatorTest()
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = engineDraft == engine,
                                onClick = {
                                    engineDraft = engine
                                    vm.resetTranslatorTest()
                                }
                            )
                            Spacer(Modifier.width(4.dp))
                            Column {
                                Text(engine.label, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    when {
                                        engine == TranslationEngine.MICROSOFT_FREE -> "无需密钥"
                                        deepLConfigured -> "已配置密钥"
                                        else -> "需要 API Key（每月 50 万字符）"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (engineDraft == TranslationEngine.DEEPL) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = deepLKeyDraft,
                            onValueChange = {
                                deepLKeyDraft = it
                                vm.resetTranslatorTest()
                            },
                            label = { Text("DeepL API Key") },
                            placeholder = { Text("免费版密钥以 :fx 结尾") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = deepLEndpointDraft,
                            onValueChange = {
                                deepLEndpointDraft = it
                                vm.resetTranslatorTest()
                            },
                            label = { Text("服务地址（可选）") },
                            placeholder = { Text("留空自动选择") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "密钥保存在系统密钥库；勾选「包含登录凭据」时才会随备份导出。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    when (val test = translatorTest) {
                        TranslatorTest.Idle -> Unit
                        TranslatorTest.Running -> {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("正在测试…", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        is TranslatorTest.Ok -> {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "连接正常：${test.sample}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        is TranslatorTest.Failed -> {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "测试失败：${test.reason}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            },
            confirmLabel = "保存",
            onConfirm = {
                vm.saveTranslationSettings(engineDraft.id, deepLKeyDraft, deepLEndpointDraft)
                dialog = SettingsDialog.NONE
            },
            extraAction = {
                TextButton(onClick = {
                    vm.saveTranslationSettings(engineDraft.id, deepLKeyDraft, deepLEndpointDraft)
                    vm.testTranslator(engineDraft.id, deepLKeyDraft, deepLEndpointDraft)
                }) { Text("测试") }
            }
        )

        SettingsDialog.DIAGNOSTICS -> IosAlertDialog(
            onDismiss = { closeDiagnostics() },
            title = "诊断日志",
            body = {
                Column(
                    Modifier
                        .height(360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = diagnostics.orEmpty().ifBlank { "暂无日志" },
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            },
            confirmLabel = "关闭",
            onConfirm = { closeDiagnostics() },
            extraAction = {
                TextButton(onClick = { vm.loadDiagnostics() }) { Text("刷新") }
            }
        )

        SettingsDialog.NONE -> Unit
    }
}

/** iOS-style alert: 14dp radius, title / body / actions. */
@Composable
private fun IosAlertDialog(
    onDismiss: () -> Unit,
    title: String,
    body: @Composable () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    extraAction: @Composable (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = { body() },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = {
            Row {
                extraAction?.invoke()
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        shape = RoundedCornerShape(14.dp),
        containerColor = MaterialTheme.colorScheme.surface
    )
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    footer: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(value) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = { onSelect(value) })
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (footer != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        footer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        shape = RoundedCornerShape(14.dp),
        containerColor = MaterialTheme.colorScheme.surface
    )
}
