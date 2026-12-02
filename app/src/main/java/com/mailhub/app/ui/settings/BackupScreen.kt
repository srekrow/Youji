package com.mailhub.app.ui.settings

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.backup.RemoteEntry
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.InfoBanner
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.LargeTitleBlock
import com.mailhub.app.ui.components.PrimaryButton
import com.mailhub.app.ui.components.SectionLabel

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val vm: BackupViewModel = viewModel(
        factory = viewModelFactory { initializer { BackupViewModel(AppGraph.container.repo) } }
    )
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val backups by vm.backups.collectAsStateWithLifecycle()
    var confirmRestore by remember { mutableStateOf<RemoteEntry?>(null) }

    Scaffold(
        topBar = {
            IosToolbar(title = "备份与恢复", onBack = onBack)
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            LargeTitleBlock(
                title = "备份与恢复",
                subtitle = if (settings.lastBackupAt > 0) "上次备份 ${TimeFmt.relative(settings.lastBackupAt)}"
                else "还没有备份过"
            )
            InfoBanner("包含账号、分组、联系人、同步范围与偏好；不含邮件正文。")

            SectionLabel("服务器")
            OutlinedTextField(
                value = ui.url,
                onValueChange = vm::setUrl,
                label = { Text("服务器地址") },
                placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ui.user,
                onValueChange = vm::setUser,
                label = { Text("用户名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ui.password,
                onValueChange = vm::setPassword,
                label = { Text("密码 / 应用密码") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ui.directory,
                onValueChange = vm::setDirectory,
                label = { Text("备份目录") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::testConnection, enabled = !ui.testing) {
                    if (ui.testing) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("测试连接")
                }
                OutlinedButton(onClick = vm::listBackups) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("刷新")
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("备份口令")
            OutlinedTextField(
                value = ui.passphrase,
                onValueChange = vm::setPassphrase,
                label = { Text("加密口令（至少 6 位）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("口令丢失后无法解密。", style = MaterialTheme.typography.labelSmall) }
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("备份中包含登录凭据", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "邮箱授权码、令牌与翻译密钥；泄露风险自负",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = ui.includeCredentials,
                    onCheckedChange = vm::setIncludeCredentials,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = androidx.compose.ui.graphics.Color.White
                    )
                )
            }

            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = if (ui.busy) "正在备份…" else "立即备份",
                onClick = vm::backup,
                enabled = !ui.busy && ui.url.isNotBlank()
            )

            ui.error?.let {
                Spacer(Modifier.height(12.dp))
                ErrorBanner(error = it, onDismiss = vm::dismissError)
            }
            ui.message?.let {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::dismissMessage) { Text("知道了") }
                    }
                }
            }

            SectionLabel("远端备份")
            if (backups.isEmpty()) {
                Text(
                    "点「刷新」读取备份文件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            } else {
                GroupedCard {
                    backups.forEachIndexed { index, entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    TimeFmt.fileSize(entry.size) + (entry.lastModified?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { confirmRestore = entry }) { Text("恢复") }
                        }
                        if (index != backups.lastIndex) IosDivider(startInset = 48.dp)
                    }
                }
            }

            Text(
                "支持坚果云（需应用密码）、Nextcloud、群晖与 Alist。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp)
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    confirmRestore?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("恢复这个备份？") },
            text = {
                Text("将从「${entry.name}」恢复账号、分组、联系人与设置。同地址邮箱会跳过，已有联系人不会覆盖。")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.restore(entry)
                    confirmRestore = null
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("取消") } },
            shape = RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.surface
        )
    }
}
