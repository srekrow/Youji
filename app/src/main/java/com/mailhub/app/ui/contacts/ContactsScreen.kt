package com.mailhub.app.ui.contacts

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.repo.ContactStore
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosSearchField
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.iosClickable

/**
 * Local address book.
 *
 * Everything here also feeds the compose screen, so the screen is deliberately boring: search,
 * add, edit, delete, and one import that turns mail you already have into a usable list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    onBack: () -> Unit,
    onImport: () -> Unit,
    importedCount: Int? = null,
    onImportHandled: () -> Unit = {}
) {
    val vm: ContactsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ContactsViewModel(AppGraph.container.repo) }
        }
    )
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ContactEntity?>(null) }
    var deleting by remember { mutableStateOf<ContactEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.dismissMessage()
        }
    }

    // Result of the import screen, handed back through the navigation saved-state handle.
    LaunchedEffect(importedCount) {
        if (importedCount != null) {
            vm.postMessage(
                if (importedCount == 0) "没有新增联系人" else "已导入 $importedCount 位联系人"
            )
            onImportHandled()
        }
    }

    val filtered = remember(contacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) contacts
        else contacts.filter { it.emailLower.contains(q) || it.label.lowercase().contains(q) }
    }

    Scaffold(
        topBar = {
            Column {
                IosToolbar(
                    title = "联系人",
                    onBack = onBack,
                    actions = {
                        IconButton(onClick = { adding = true }) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = "新增联系人")
                        }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            IosSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索姓名或邮箱",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 32.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${contacts.size} 位联系人",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onImport) { Text("导入") }
            }

            if (filtered.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.PersonAdd,
                    title = if (contacts.isEmpty()) "通讯录为空" else "没有匹配的联系人",
                    message = if (contacts.isEmpty()) "写信用过的地址会自动收下，也可以从邮件导入。"
                    else "换个关键词试试。",
                    primaryLabel = if (contacts.isEmpty()) "从邮件导入" else null,
                    onPrimary = if (contacts.isEmpty()) onImport else null,
                    secondaryLabel = if (contacts.isEmpty()) "手动添加" else null,
                    onSecondary = if (contacts.isEmpty()) ({ adding = true }) else null
                )
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    item(key = "contacts-card") {
                        GroupedCard {
                            filtered.forEachIndexed { index, contact ->
                                ContactRow(contact = contact, onClick = { editing = contact })
                                if (index != filtered.lastIndex) IosDivider(startInset = 62.dp)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    if (adding) {
        ContactDialog(
            contact = null,
            onDismiss = { adding = false },
            onSubmit = { name, email, onProblem ->
                vm.save(null, name, email) { problem ->
                    onProblem(problem)
                    if (problem == null) adding = false
                }
            }
        )
    }

    editing?.let { contact ->
        ContactDialog(
            contact = contact,
            onDismiss = { editing = null },
            onSubmit = { name, email, onProblem ->
                vm.save(contact.id, name, email) { problem ->
                    onProblem(problem)
                    if (problem == null) editing = null
                }
            },
            onDelete = {
                editing = null
                deleting = contact
            }
        )
    }

    deleting?.let { contact ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除联系人") },
            text = { Text("将从通讯录移除「${contact.label}」。") },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(contact.id) { deleting = null }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ContactRow(contact: ContactEntity, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .iosClickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(
            label = contact.label,
            colorSeed = contact.emailLower.hashCode(),
            size = 38.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                contact.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                contact.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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

@Composable
private fun ContactDialog(
    contact: ContactEntity?,
    onDismiss: () -> Unit,
    onSubmit: (name: String?, email: String, onProblem: (String?) -> Unit) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var name by remember(contact) { mutableStateOf(contact?.name.orEmpty()) }
    var email by remember(contact) { mutableStateOf(contact?.email.orEmpty()) }
    var problem by remember(contact) { mutableStateOf<String?>(null) }
    val valid = ContactStore.isPlausibleEmail(email.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (contact == null) "新增联系人" else "编辑联系人") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("姓名（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        problem = null
                    },
                    label = { Text("邮箱") },
                    singleLine = true,
                    isError = problem != null || (email.isNotBlank() && !valid),
                    supportingText = {
                        val hint = problem ?: if (email.isNotBlank() && !valid) "邮箱地址格式不正确" else null
                        if (hint != null) Text(hint)
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                if (onDelete != null) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onDelete) {
                        Text("删除联系人", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSubmit(
                        name.trim().takeIf { it.isNotBlank() },
                        email.trim()
                    ) { p -> problem = p }
                },
                enabled = valid
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        containerColor = MaterialTheme.colorScheme.surface
    )
}
