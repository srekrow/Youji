package com.mailhub.app.ui.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.GroupWithCount
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.iosClickable
import com.mailhub.app.ui.theme.AccountPalette
import com.mailhub.app.ui.theme.accountColor

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(onBack: () -> Unit) {
    val vm: GroupsViewModel = viewModel(
        factory = viewModelFactory { initializer { GroupsViewModel(AppGraph.container.repo) } }
    )
    val groups by vm.groups.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<GroupWithCount?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<GroupWithCount?>(null) }

    Scaffold(
        topBar = {
            IosToolbar(
                title = "分组",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { creating = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "新建分组")
                    }
                }
            )
        },
    ) { padding ->
        if (groups.isEmpty()) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                EmptyState(
                    icon = Icons.Filled.Groups,
                    title = "用分组整理多个邮箱",
                    message = "例如把“工作”和“个人”的邮箱分别归组，收件箱里一键切换只看某一组。",
                    primaryLabel = "新建分组",
                    onPrimary = { creating = true }
                )
            }
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                item(key = "groups-card") {
                    GroupedCard {
                        groups.forEachIndexed { index, group ->
                            val memberIds = members[group.id].orEmpty()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .iosClickable { editing = group }
                                    .heightIn(min = 60.dp)
                                    .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(accountColor(group.colorSeed))
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(group.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${group.accountCount} 个邮箱",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                                    accounts.filter { it.id in memberIds }.take(3).forEach { account ->
                                        AccountAvatar(account.displayName, account.colorSeed, size = 26.dp)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Filled.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            if (index != groups.lastIndex) IosDivider(startInset = 38.dp)
                        }
                    }
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }

    val target = editing
    if (creating || target != null) {
        GroupEditorDialog(
            existing = target,
            accounts = accounts,
            initialMemberIds = target?.let { members[it.id].orEmpty() }.orEmpty(),
            onDismiss = { creating = false; editing = null },
            onDelete = target?.let { group -> { editing = null; deleting = group } },
            onSave = { name, colorSeed, ids ->
                vm.save(target?.id, name, colorSeed, ids) {
                    creating = false
                    editing = null
                }
            }
        )
    }

    deleting?.let { group ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除分组「${group.name}」？") },
            text = { Text("只会删除分组，邮箱和邮件不受影响。") },
            shape = RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(group.id)
                    deleting = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun GroupEditorDialog(
    existing: GroupWithCount?,
    accounts: List<com.mailhub.app.data.entity.AccountEntity>,
    initialMemberIds: List<String>,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onSave: (String, Int, List<String>) -> Unit
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var colorSeed by remember { mutableStateOf(existing?.colorSeed ?: 0) }
    var selected by remember { mutableStateOf(initialMemberIds.toSet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "新建分组" else "编辑分组") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Text("颜色", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountPalette.forEachIndexed { index, color ->
                        val active = colorSeed % AccountPalette.size == index
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(color)
                                .then(
                                    if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier
                                )
                                .clickable { colorSeed = index }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Text(
                    "包含的邮箱",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                if (accounts.isEmpty()) {
                    Text(
                        "还没有邮箱账号，请先添加。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                accounts.forEach { account ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (account.id in selected) selected - account.id
                                else selected + account.id
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = account.id in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + account.id else selected - account.id
                            }
                        )
                        AccountAvatar(account.displayName, account.colorSeed, size = 26.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                account.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                account.email,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (onDelete != null) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onDelete) {
                        Text("删除分组", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, colorSeed, selected.toList()) },
                enabled = name.isNotBlank(),
                shape = MaterialTheme.shapes.medium
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        shape = RoundedCornerShape(14.dp),
        containerColor = MaterialTheme.colorScheme.surface
    )
}
