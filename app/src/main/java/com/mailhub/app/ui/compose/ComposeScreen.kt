package com.mailhub.app.ui.compose

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.core.prettyName
import com.mailhub.app.core.readableSize
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.repo.ContactStore
import com.mailhub.app.ui.components.AccountAvatar
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.GroupedCard
import com.mailhub.app.ui.components.IosSearchField
import com.mailhub.app.ui.components.IosTextField
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.iosClickable
import com.mailhub.app.ui.components.PillTab
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(
    initialAccountId: String?,
    initialTo: String?,
    initialSubject: String?,
    onBack: () -> Unit,
    onSent: () -> Unit
) {
    val vm: ComposeViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                ComposeViewModel(AppGraph.container.repo, initialAccountId, initialTo, initialSubject)
            }
        }
    )
    val ui by vm.ui.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val addressBook by vm.allContacts.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pickerOpen by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
                val target = File(File(context.cacheDir, "outbox").apply { mkdirs() }, "${UUID.randomUUID()}-$name")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                if (target.exists()) vm.attach(target)
            }
        }
    }

    LaunchedEffect(ui.sent) { if (ui.sent) onSent() }

    Scaffold(
        topBar = {
            Column {
                IosToolbar(
                    title = "新邮件",
                    onBack = onBack,
                    actions = {
                        IconButton(
                            onClick = vm::saveDraft,
                            enabled = !ui.savingDraft && !ui.sending
                        ) {
                            if (ui.savingDraft) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Save, contentDescription = "保存草稿")
                            }
                        }
                        IconButton(onClick = { picker.launch("*/*") }) {
                            Icon(Icons.Filled.AttachFile, contentDescription = "添加附件")
                        }
                        TextButton(onClick = vm::send, enabled = !ui.sending) {
                            if (ui.sending) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("发送", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { padding ->
        if (accounts.isEmpty()) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                EmptyState(
                    icon = Icons.Filled.MailOutline,
                    title = "还没有发件账号",
                    message = "添加邮箱后即可从这里发信。",
                    primaryLabel = "返回",
                    onPrimary = onBack
                )
            }
            return@Scaffold
        }

        // The whole form scrolls. It used to be a fixed Column: once the body grew past the
        // screen the attachment list and the send button were simply unreachable — no scroll,
        // no clue that anything was below the fold.
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 16.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "发件人",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                accounts.forEach { account ->
                    PillTab(
                        label = account.email,
                        selected = (ui.accountId.ifBlank { accounts.first().id }) == account.id,
                        onClick = { vm.selectAccount(account.id) }
                    )
                }
            }

            // Header block: recipient, cc/bcc and subject share one grouped card, the way iOS
            // Mail keeps the addressing rows together and the body separate.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column {
                    RecipientField(
                        value = ui.to,
                        onChange = vm::setTo,
                        suggestions = suggestions,
                        knownEmails = remember(addressBook) { addressBook.map { it.emailLower }.toSet() },
                        onPick = { vm.addRecipient(it.email) },
                        onSaveTyped = { vm.rememberAddress(it) },
                        onOpenPicker = { pickerOpen = true }
                    )

                    if (ui.showCcBcc) {
                        IosDivider()
                        IosTextField(
                            value = ui.cc,
                            onValueChange = vm::setCc,
                            label = "抄送",
                            placeholder = "多个地址用逗号分隔",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                        )
                        IosDivider()
                        IosTextField(
                            value = ui.bcc,
                            onValueChange = vm::setBcc,
                            label = "密送",
                            placeholder = "多个地址用逗号分隔",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                        )
                    } else {
                        IosDivider()
                        Text(
                            "添加抄送/密送",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .iosClickable(onClick = vm::toggleCcBcc)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }

                    IosDivider()
                    IosTextField(
                        value = ui.subject,
                        onValueChange = vm::setSubject,
                        label = "主题",
                        placeholder = "无主题"
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            // Height-capped on purpose: an unbounded body would push everything below it out of
            // the viewport. Past 320dp the card scrolls internally instead of growing.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .heightIn(min = 180.dp, max = 320.dp)
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                    IosTextField(
                        value = ui.body,
                        onValueChange = vm::setBody,
                        label = "正文",
                        placeholder = "写点什么…",
                        singleLine = false,
                        minLines = 6
                    )
                }
            }

            if (ui.attachments.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "附件（${ui.attachments.size}）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = vm::removeAllAttachments) { Text("全部移除") }
                }
                GroupedCard {
                    ui.attachments.forEachIndexed { index, file ->
                        if (index > 0) IosDivider(startInset = 16.dp)
                        AttachmentRow(file = file, onRemove = { vm.removeAttachment(file) })
                    }
                }
            }

            ui.notice?.let { notice ->
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            notice,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = vm::dismissNotice, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "关闭提示",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            ui.error?.let {
                Spacer(Modifier.height(8.dp))
                // Retry re-runs whichever action failed (send *or* save draft) — never send a
                // message the user only tried to save.
                Box(Modifier.padding(horizontal = 16.dp)) {
                    ErrorBanner(error = it, onRetry = vm::retryLastAction, onDismiss = vm::dismissError)
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }

    if (pickerOpen) {
        ContactPickerSheet(
            contacts = addressBook,
            onDismiss = { pickerOpen = false },
            onConfirm = { picked ->
                pickerOpen = false
                vm.addRecipients(picked)
            }
        )
    }
}

/**
 * 收件人 field with inline completion.
 *
 * Two ways to address a mail without typing a full address:
 * - focus the field → recently used contacts appear immediately (even when it is empty);
 * - type → matches on name or address replace the half-typed fragment in place.
 * A complete address that is not in the book yet offers "加入联系人", so the address book
 * grows from real use instead of from a separate data-entry chore.
 */
@Composable
private fun RecipientField(
    value: String,
    onChange: (String) -> Unit,
    suggestions: List<ContactEntity>,
    knownEmails: Set<String>,
    onPick: (ContactEntity) -> Unit,
    onSaveTyped: (String) -> Unit,
    onOpenPicker: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val token = recipientToken(value)
    val tokenLower = token.lowercase()
    val committed = remember(value, tokenLower) {
        splitAddresses(value).map { it.lowercase() }.filter { it != tokenLower }.toSet()
    }
    val shown = suggestions
        .filter { it.emailLower !in committed && it.emailLower != tokenLower }
        .take(6)
    val canSaveTyped = ContactStore.isPlausibleEmail(token) &&
        tokenLower !in knownEmails &&
        tokenLower !in committed

    Column {
        Box(Modifier.onFocusChanged { focused = it.isFocused }) {
            IosTextField(
                value = value,
                onValueChange = onChange,
                label = "收件人",
                placeholder = "姓名或邮箱，多个用逗号分隔",
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next
                ),
                trailing = {
                    IconButton(onClick = onOpenPicker, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Filled.Contacts,
                            contentDescription = "从通讯录选择",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        }

        if (focused && (shown.isNotEmpty() || canSaveTyped)) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(
                        if (token.isBlank()) "常用联系人" else "匹配的联系人",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                    shown.forEach { contact ->
                        ContactSuggestionRow(contact = contact, onClick = { onPick(contact) })
                    }
                    if (canSaveTyped) {
                        if (shown.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSaveTyped(token) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.PersonAdd,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "把 $token 加入联系人",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactSuggestionRow(contact: ContactEntity, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccountAvatar(
            label = contact.label,
            colorSeed = contact.emailLower.hashCode(),
            size = 30.dp
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                contact.label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!contact.name.isNullOrBlank()) {
                Text(
                    contact.email,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            Icons.Filled.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun AttachmentRow(file: File, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Filled.AttachFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                file.prettyName(),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                file.readableSize(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "移除附件", modifier = Modifier.size(16.dp))
        }
    }
}

/** Multi-select address book. Ticked rows are appended to 收件人 on confirm. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactPickerSheet(
    contacts: List<ContactEntity>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    val visible = remember(contacts, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) contacts
        else contacts.filter {
            it.emailLower.contains(q) || it.label.lowercase().contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .padding(horizontal = 16.dp)
        ) {
            Text("选择联系人", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            IosSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索姓名或邮箱",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )
            if (contacts.isEmpty()) {
                Text(
                    "还没有联系人，输入完整地址后可一键加入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            } else {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(visible, key = { it.id }) { contact ->
                        val checked = selected.contains(contact.email)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selected.remove(contact.email)
                                    else selected.add(contact.email)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    if (checked) selected.remove(contact.email)
                                    else selected.add(contact.email)
                                }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    contact.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!contact.name.isNullOrBlank()) {
                                    Text(
                                        contact.email,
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
            }
            Button(
                onClick = { onConfirm(selected.toList()) },
                enabled = selected.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            ) {
                Text(if (selected.isEmpty()) "请选择联系人" else "添加 ${selected.size} 位收件人")
            }
        }
    }
}
