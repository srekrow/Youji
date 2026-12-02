package com.mailhub.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.core.openUrl
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.mail.AccountType
import com.mailhub.app.mail.AuthKind
import com.mailhub.app.mail.ProviderCategory
import com.mailhub.app.mail.TransportSecurity
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.InfoBanner
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosSwitchRow
import com.mailhub.app.ui.components.IosTextField
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.PrimaryButton
import com.mailhub.app.ui.components.SecondaryButton
import com.mailhub.app.ui.components.SectionLabel
import com.mailhub.app.ui.components.SegmentedControl
import com.mailhub.app.ui.components.StepDots
import com.mailhub.app.ui.components.iosClickable

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AddAccountScreen(onBack: () -> Unit, onDone: (String) -> Unit) {
    val vm: AddAccountViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                AddAccountViewModel(AppGraph.container.repo, AppGraph.container.microsoft)
            }
        }
    )
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(ui.savedAccountId) {
        ui.savedAccountId?.let(onDone)
    }

    // Same behaviour as 重新授权: a device code is useless until the user is on the page, so
    // open it once automatically and keep the manual buttons as the fallback.
    LaunchedEffect(ui.deviceCode?.userCode) {
        ui.deviceCode?.let { openUrl(context, it.verificationUri) }
    }

    val stepTitles = listOf("选择服务商", "填写账号", "服务器设置", "测试并保存")

    Scaffold(
        topBar = {
            Column {
                IosToolbar(
                    title = stepTitles[ui.step],
                    onBack = { if (ui.step == 0) onBack() else vm.back() },
                    actions = {
                        StepDots(current = ui.step, total = 4, modifier = Modifier.padding(end = 16.dp))
                    }
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            if (ui.step > 0) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SecondaryButton(
                                text = "上一步",
                                onClick = vm::back,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1.6f)) {
                                when (ui.step) {
                                    3 -> PrimaryButton(
                                        text = if (ui.saving) "正在同步…" else "保存并开始同步",
                                        onClick = vm::save,
                                        enabled = !ui.saving && ui.report?.allOk == true
                                    )
                                    else -> PrimaryButton(text = "下一步", onClick = vm::next)
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (ui.step) {
                0 -> ProviderStep(onSelect = vm::selectType)
                1 -> CredentialsStep(ui = ui, vm = vm, onOpenBrowser = { url ->
                    openUrl(context, url)
                }, onCopyCode = { code -> clipboard.setText(AnnotatedString(code)) })
                2 -> ServerStep(ui = ui, vm = vm)
                else -> TestStep(ui = ui, vm = vm)
            }
        }
    }
}

@Composable
private fun ProviderStep(onSelect: (AccountType) -> Unit) {
    val grouped = AccountType.entries.groupBy { it.category }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "服务器与认证方式会自动填好。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        ProviderCategory.entries.forEach { category ->
            val providers = grouped[category].orEmpty()
            if (providers.isEmpty()) return@forEach
            item { SectionLabel(category.label) }
            item(key = "provider-${category.name}") {
                GroupedCard {
                    providers.forEachIndexed { index, type ->
                        ProviderRow(type = type, onClick = { onSelect(type) })
                        if (index != providers.lastIndex) IosDivider(startInset = 16.dp)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ProviderRow(type: AccountType, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .iosClickable(onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(type.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                type.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (type.authKind == AuthKind.OAUTH2_DEVICE_CODE) "OAuth2" else type.credentialLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(14.dp)
        )
    }
}

@Composable
private fun CredentialsStep(
    ui: AddAccountUi,
    vm: AddAccountViewModel,
    onOpenBrowser: (String) -> Unit,
    onCopyCode: (String) -> Unit
) {
    val draft = ui.draft
    var passwordVisible by remember { mutableStateOf(false) }
    val oauthFlow = draft.authKind == AuthKind.OAUTH2_DEVICE_CODE && !ui.useAppPassword

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp)
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(draft.type.label, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                draft.type.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))
        GroupedCard {
            IosTextField(
                value = draft.email,
                onValueChange = vm::setEmail,
                label = "邮箱地址",
                placeholder = "name@example.com",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
            )
            IosDivider(startInset = 16.dp)
            IosTextField(
                value = draft.displayName,
                onValueChange = vm::setDisplayName,
                label = "显示名称（可选）",
                placeholder = draft.email.substringBefore('@')
            )
        }

        Spacer(Modifier.height(16.dp))

        if (draft.type.supportsOAuth) {
            GroupedCard {
                IosSwitchRow(
                    title = "使用应用密码",
                    subtitle = "仅在服务器仍支持基本认证时可用",
                    checked = ui.useAppPassword,
                    onChange = vm::toggleAppPassword
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        if (oauthFlow) {
            when {
                draft.oauthTokens != null -> {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Microsoft 账号已授权，可以继续下一步。", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                ui.deviceCode != null -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("在浏览器中输入此代码", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                ui.deviceCode!!.userCode,
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "剩余 ${ui.deviceSecondsLeft / 60}:${(ui.deviceSecondsLeft % 60).toString().padStart(2, '0')}",
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onOpenBrowser(ui.deviceCode!!.verificationUri) }) {
                                    Text("打开登录页面")
                                }
                                TextButton(onClick = { onCopyCode(ui.deviceCode!!.userCode) }) {
                                    Text("复制代码")
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("等待你在浏览器中确认…", style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = vm::cancelDeviceLogin) { Text("取消") }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                else -> {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        PrimaryButton(
                            text = "使用 Microsoft 账号登录",
                            onClick = vm::startDeviceLogin
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "已内置应用 ID，无需填写。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            GroupedCard {
                IosTextField(
                    value = draft.credential,
                    onValueChange = vm::setCredential,
                    label = draft.type.credentialLabel,
                    visualTransformation = if (passwordVisible) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    supporting = when (draft.type) {
                        AccountType.QQ_MAIL -> "QQ 邮箱请填写 16 位授权码，不是 QQ 密码。"
                        AccountType.NETEASE_163, AccountType.NETEASE_126, AccountType.NETEASE_YEAH ->
                            "网易邮箱请填写「客户端授权密码」。"
                        else -> "凭据以 AES-GCM 加密保存在系统密钥库。"
                    },
                    trailing = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(Modifier.padding(horizontal = 16.dp)) {
            InfoBanner("设置步骤：\n" + draft.type.setupSteps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n"))
        }

        ui.error?.let {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.padding(horizontal = 16.dp)) {
                ErrorBanner(error = it, onDismiss = vm::dismissError)
            }
        }
    }
}

@Composable
private fun ServerStep(ui: AddAccountUi, vm: AddAccountViewModel) {
    val draft = ui.draft
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp)
    ) {
        Box(Modifier.padding(horizontal = 16.dp)) {
            InfoBanner("已填入 ${draft.type.shortLabel} 的推荐值，通常无需修改。")
        }

        SectionLabel("收信（IMAP）")
        GroupedCard {
            IosTextField(
                value = draft.imapHost,
                onValueChange = vm::setImapHost,
                label = "服务器地址",
                placeholder = "imap.example.com"
            )
            IosDivider()
            IosTextField(
                value = draft.imapPort.toString(),
                onValueChange = vm::setImapPort,
                label = "端口",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            IosDivider()
            Column(Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 12.dp)) {
                Text(
                    "加密方式",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                SegmentedControl(
                    options = TransportSecurity.entries.map { it.name },
                    selectedIndex = TransportSecurity.entries.indexOf(draft.imapSecurity),
                    onSelect = { vm.setImapSecurity(TransportSecurity.entries[it]) }
                )
            }
        }

        SectionLabel("发信（SMTP）")
        GroupedCard {
            IosTextField(
                value = draft.smtpHost,
                onValueChange = vm::setSmtpHost,
                label = "服务器地址",
                placeholder = "smtp.example.com"
            )
            IosDivider()
            IosTextField(
                value = draft.smtpPort.toString(),
                onValueChange = vm::setSmtpPort,
                label = "端口",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            IosDivider()
            Column(Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 12.dp)) {
                Text(
                    "加密方式",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                SegmentedControl(
                    options = TransportSecurity.entries.map { it.name },
                    selectedIndex = TransportSecurity.entries.indexOf(draft.smtpSecurity),
                    onSelect = { vm.setSmtpSecurity(TransportSecurity.entries[it]) }
                )
            }
        }

        SectionLabel("签名")
        GroupedCard {
            IosTextField(
                value = draft.signature,
                onValueChange = vm::setSignature,
                label = "签名（可选）",
                placeholder = "自动加到每封新邮件末尾",
                singleLine = false,
                minLines = 2
            )
        }

        Box(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp)) {
            InfoBanner("不跳过证书校验；自签证书请联系管理员更换。")
        }
    }
}

@Composable
private fun TestStep(ui: AddAccountUi, vm: AddAccountViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp)
    ) {
        Text(
            "保存前先确认连接可用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(Modifier.height(12.dp))
        if (ui.testing) {
            Row(
                Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在连接服务器…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        ui.report?.let { report ->
            GroupedCard {
                report.steps.forEachIndexed { index, step ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            if (step.ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = if (step.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(step.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                step.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (index != report.steps.lastIndex) IosDivider(startInset = 44.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.padding(horizontal = 16.dp)) {
                if (report.allOk) {
                    Text(
                        "全部通过，可以保存。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    OutlinedButton(onClick = vm::test) { Text("重新测试") }
                }
            }
        }

        ui.error?.let {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.padding(horizontal = 16.dp)) {
                ErrorBanner(error = it, onRetry = vm::test, onDismiss = vm::dismissError)
            }
        }

        if (ui.report == null && !ui.testing) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                PrimaryButton(text = "开始测试", onClick = vm::test)
            }
        }
    }
}
