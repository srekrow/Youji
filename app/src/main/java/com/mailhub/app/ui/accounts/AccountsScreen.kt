package com.mailhub.app.ui.accounts

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.mail.accountType
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.LargeTitleBlock
import com.mailhub.app.ui.components.iosClickable

@Composable
fun AccountsScreen(
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit
) {
    val vm: AccountsViewModel = viewModel(
        factory = viewModelFactory { initializer { AccountsViewModel(AppGraph.container.repo) } }
    )
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                IosToolbar(
                    title = "邮箱",
                    showTitle = collapsed,
                    actions = {
                        IconButton(onClick = vm::syncAll, enabled = !syncState.isSyncing) {
                            Icon(Icons.Filled.Refresh, contentDescription = "同步全部")
                        }
                        IconButton(onClick = onAddAccount) {
                            Icon(Icons.Filled.Add, contentDescription = "添加邮箱")
                        }
                    }
                )
                if (syncState.isSyncing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(1.5.dp))
                }
            }
        }
    ) { padding ->
        if (accounts.isEmpty()) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                LargeTitleBlock("邮箱", "尚未添加账号")
                EmptyState(
                    icon = Icons.Filled.MailOutline,
                    title = "添加邮箱",
                    message = "支持 Microsoft 365、QQ、网易、飞书、Zoho 和任意 IMAP。",
                    primaryLabel = "添加邮箱",
                    onPrimary = onAddAccount
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                item(key = "accounts-title") {
                    LargeTitleBlock(
                        title = "邮箱",
                        subtitle = "${accounts.size} 个账号 · ${accounts.count { it.account.isEnabled }} 个参与聚合"
                    )
                }
                item(key = "accounts-list") {
                    GroupedCard {
                        accounts.forEachIndexed { index, card ->
                            AccountRow(
                                card = card,
                                onClick = { onOpenAccount(card.account.id) },
                                onToggleEnabled = { vm.setEnabled(card.account.id, it) }
                            )
                            if (index != accounts.lastIndex) IosDivider(startInset = 68.dp)
                        }
                    }
                }
                item {
                    if (syncState.isSyncing) {
                        Text(
                            text = syncState.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp)
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun AccountRow(card: AccountCard, onClick: () -> Unit, onToggleEnabled: (Boolean) -> Unit) {
    val account = card.account
    Row(
        Modifier
            .fillMaxWidth()
            .iosClickable(onClick = onClick)
            .heightIn(min = 68.dp)
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(account.displayName, account.colorSeed, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    account.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (card.unread > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${card.unread}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .backgroundCapsule(MaterialTheme.colorScheme.error)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
                if (account.lastSyncError != null) {
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = "同步异常",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                account.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                buildString {
                    append(account.accountType.shortLabel)
                    append(" · ")
                    append(
                        if (account.lastSyncAt != null) "同步于 ${TimeFmt.relative(account.lastSyncAt)}"
                        else "尚未同步"
                    )
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
            Switch(
                checked = account.isEnabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedThumbColor = Color.White
                )
            )
        }
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(14.dp)
        )
    }
}

private fun Modifier.backgroundCapsule(color: Color): Modifier =
    this.then(
        Modifier
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(color)
    )
