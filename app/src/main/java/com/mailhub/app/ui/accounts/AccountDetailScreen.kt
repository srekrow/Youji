package com.mailhub.app.ui.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.core.openUrl
import com.mailhub.app.mail.FolderRoles
import com.mailhub.app.mail.accountType
import com.mailhub.app.mail.auth
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.InfoBanner
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosRow
import com.mailhub.app.ui.components.IosSwitchRow
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.PrimaryButton
import com.mailhub.app.ui.components.iosClickable
import com.mailhub.app.ui.components.KeyValueRow
import com.mailhub.app.ui.components.SectionLabel

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    accountId: String,
    onBack: () -> Unit,
    onOpenFolder: (String, String) -> Unit
) {
    val vm: AccountDetailViewModel = viewModel(
        key = "account-$accountId",
        factory = viewModelFactory {
            initializer {
                AccountDetailViewModel(AppGraph.container.repo, accountId, AppGraph.container.microsoft)
            }
        }
    )
    val account by vm.account.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val reauth by vm.reauth.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var editSignature by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showServers by remember { mutableStateOf(false) }
    var signatureDraft by remember { mutableStateOf("") }
    var editName by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf("") }
    var folderSheet by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            IosToolbar(
                title = account?.displayName ?: "账号",
                onBack = onBack,
                actions = {
                    IconButton(onClick = vm::sync, enabled = !syncState.isSyncing) {
                        Icon(Icons.Filled.Refresh, contentDescription = "立即同步")
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除账号")
                    }
                }
            )
        }
    ) { padding ->
        val current = account
        if (current == null) {
            Column(Modifier.padding(padding).fillMaxSize().padding(16.dp)) {
                Text("账号不存在或已被删除。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }

        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AccountAvatar(current.displayName, current.colorSeed, size = 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(current.displayName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        current.email,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${current.accountType.label} · ${current.auth.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = {
                    nameDraft = current.displayName
                    editName = true
                }) {
                    Icon(Icons.Filled.Edit, contentDescription = "修改显示名称")
                }
            }

            current.lastSyncError?.let { error ->
                Spacer(Modifier.height(12.dp))
                ErrorBanner(
                    error = com.mailhub.app.core.AppError(
                        title = "上次同步失败",
                        message = error,
                        hint = "点右上角刷新重试；若仍失败，请检查授权码是否被重置。"
                    ),
                    onRetry = vm::sync,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            SectionLabel("常规")
            GroupedCard {
                IosSwitchRow(
                    title = "参与聚合收件箱",
                    subtitle = "关闭后不出现在「全部」与分组视图",
                    checked = current.isEnabled,
                    onChange = vm::setEnabled
                )
                IosDivider()
                IosRow(
                    title = "签名",
                    subtitle = current.signature.ifBlank { "未设置" },
                    showChevron = true,
                    onClick = {
                        signatureDraft = current.signature
                        editSignature = true
                    }
                )
                IosDivider()
                IosRow(
                    title = "同步状态",
                    subtitle = if (syncState.isSyncing) syncState.label
                    else "上次同步 ${TimeFmt.relative(current.lastSyncAt ?: 0L)}",
                    trailing = if (syncState.isSyncing) {
                        { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                    } else null
                )
            }

            if (current.auth == com.mailhub.app.mail.AuthKind.OAUTH2_DEVICE_CODE) {
                Spacer(Modifier.height(14.dp))
                PrimaryButton(
                    text = "重新授权 Microsoft",
                    onClick = vm::startReauth,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("文件夹", Modifier.weight(1f))
                TextButton(
                    onClick = { folderSheet = true },
                    enabled = folders.isNotEmpty(),
                    modifier = Modifier.padding(end = 8.dp)
                ) { Text("同步范围") }
            }
            GroupedCard {
            folders.forEachIndexed { index, folder ->
                val label = FolderRoles.labelOf(folder.role, folder.displayName)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .iosClickable { onOpenFolder(current.id, folder.path) }
                        .heightIn(min = 54.dp)
                        .padding(start = 16.dp, top = 10.dp, end = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = if (folder.isSubscribed) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (folder.isSubscribed) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            if (folder.isSubscribed) {
                                "${folder.messageCount} 封 · ${folder.path}"
                            } else {
                                "不同步 · ${folder.path}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (folder.unreadCount > 0) {
                        Text(
                            "${folder.unreadCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(14.dp)
                    )
                }
                if (index != folders.lastIndex) IosDivider(startInset = 46.dp)
            }
            }
            if (folders.isEmpty()) {
                Text(
                    "同步后显示文件夹。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
                )
            }

            Spacer(Modifier.height(20.dp))
            TextButton(onClick = { showServers = !showServers }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showServers) "收起服务器设置" else "服务器设置")
            }
            if (showServers) {
                GroupedCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        KeyValueRow("登录账号", current.userName)
                        KeyValueRow("IMAP", "${current.imapHost}:${current.imapPort} · ${current.imapSecurity}")
                        KeyValueRow("SMTP", "${current.smtpHost}:${current.smtpPort} · ${current.smtpSecurity}")
                        KeyValueRow("认证", current.auth.label)
                        KeyValueRow("添加时间", TimeFmt.fullTime(current.createdAt))
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            InfoBanner("凭据存于系统密钥库，不写入数据库；仅在勾选「包含登录凭据」时随备份导出。")
            Spacer(Modifier.height(32.dp))
        }

        if (editName) {
            AlertDialog(
                onDismissRequest = { editName = false },
                title = { Text("显示名称") },
                text = {
                    Column {
                        Text(
                            "仅影响本机显示，不改服务器名称。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(current.email.substringBefore('@')) }
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            vm.saveDisplayName(nameDraft)
                            editName = false
                        },
                        enabled = nameDraft.isNotBlank()
                    ) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { editName = false }) { Text("取消") } }
            )
        }

        if (folderSheet) {
            AlertDialog(
                onDismissRequest = { folderSheet = false },
                title = { Text("同步哪些文件夹") },
                text = {
                    Column {
                        Text(
                            "关闭后不再自动同步，已下载邮件仍可查看；收件箱始终同步。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row {
                            TextButton(onClick = { vm.setAllFoldersSubscribed(true) }) { Text("全选") }
                            TextButton(onClick = { vm.setAllFoldersSubscribed(false) }) { Text("全不选") }
                        }
                        Column(
                            Modifier
                                .heightIn(max = 380.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            folders.forEach { folder ->
                                val isInbox = folder.role == FolderRoles.INBOX
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isInbox) {
                                            vm.setFolderSubscribed(folder.path, !folder.isSubscribed)
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = folder.isSubscribed || isInbox,
                                        onCheckedChange = if (isInbox) null else { checked ->
                                            vm.setFolderSubscribed(folder.path, checked)
                                        },
                                        enabled = !isInbox
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            FolderRoles.labelOf(folder.role, folder.displayName),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            folder.path,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { folderSheet = false }) { Text("完成") }
                }
            )
        }

        if (editSignature) {
            AlertDialog(
                onDismissRequest = { editSignature = false },
                title = { Text("编辑签名") },
                text = {
                    OutlinedTextField(
                        value = signatureDraft,
                        onValueChange = { signatureDraft = it },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("例如：\n张三\n产品部 · 13800000000") }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        vm.saveSignature(signatureDraft)
                        editSignature = false
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { editSignature = false }) { Text("取消") } }
            )
        }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("删除 ${current.displayName}？") },
                text = {
                    Text(
                        "将删除本机缓存、文件夹索引与凭据；服务器邮件不受影响。"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        vm.delete(onBack)
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
            )
        }

        val state = reauth
        // Auto-open the verification page the moment the device code arrives. Signing in should
        // cost the user one code, not a hunt for the URL — and when no browser can be launched
        // the dialog keeps a manual "打开登录页面" / "复制链接" path instead of dead ending.
        var browserBlocked by remember { mutableStateOf(false) }
        LaunchedEffect(state.code?.userCode) {
            val code = state.code ?: return@LaunchedEffect
            browserBlocked = !openUrl(context, code.verificationUri)
        }
        if (state.busy || state.error != null || state.done) {
            AlertDialog(
                onDismissRequest = vm::cancelReauth,
                title = { Text(if (state.done) "授权完成" else "重新授权") },
                text = {
                    Column(
                        Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        // Between "重新授权" being tapped and the device code arriving the dialog
                        // used to be completely blank, which read as a frozen screen.
                        if (state.busy && state.code == null && state.error == null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("正在获取登录代码…", style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "会先向微软申请一次性设备码，随后自动打开登录页面。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        state.code?.let { code ->
                            Text(                                if (browserBlocked) {
                                    "没有自动打开浏览器，请手动打开下面的链接并输入代码。"
                                } else {
                                    "已在浏览器中打开登录页面，输入下面的代码即可。"
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                code.userCode,
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                code.verificationUri,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        browserBlocked = !openUrl(context, code.verificationUri)
                                    }
                                ) { Text("打开登录页面") }
                                TextButton(
                                    onClick = { clipboard.setText(AnnotatedString(code.userCode)) }
                                ) { Text("复制代码") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        clipboard.setText(
                                            AnnotatedString(
                                                "${code.verificationUri}\n${code.userCode}"
                                            )
                                        )
                                    }
                                ) { Text("复制链接和代码") }
                                if (state.secondsLeft > 0) {
                                    Text(
                                        "剩余 ${state.secondsLeft / 60}:" +
                                            (state.secondsLeft % 60).toString().padStart(2, '0'),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 14.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("等待确认…", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        state.error?.let {
                            Text(it.title, style = MaterialTheme.typography.titleSmall)
                            Text(it.message, style = MaterialTheme.typography.bodySmall)
                            it.hint?.let { hint ->
                                Text(
                                    hint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (state.done) {
                            Text("新的授权已保存，并已开始同步。", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    if (state.error != null && !state.done) {
                        TextButton(onClick = vm::startReauth) { Text("重试") }
                    } else {
                        TextButton(onClick = vm::cancelReauth) { Text("关闭") }
                    }
                },
                dismissButton = if (state.error != null && !state.done) {
                    { TextButton(onClick = vm::cancelReauth) { Text("取消") } }
                } else {
                    null
                }
            )
        }
    }
}
