package com.mailhub.app.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mailhub.app.AppGraph
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.entity.GroupWithCount
import com.mailhub.app.data.entity.MessageRow
import com.mailhub.app.data.prefs.AppSettings
import com.mailhub.app.mail.FolderRoles
import com.mailhub.app.ui.TimeFmt
import com.mailhub.app.ui.components.ConfirmDeleteDialog
import com.mailhub.app.ui.components.EmptyState
import com.mailhub.app.ui.components.ErrorBanner
import com.mailhub.app.ui.components.IosDivider
import com.mailhub.app.ui.components.IosSearchField
import com.mailhub.app.ui.components.IosToolbar
import com.mailhub.app.ui.components.LargeTitleBlock
import com.mailhub.app.ui.components.LoadingList
import com.mailhub.app.ui.components.MessageListItem
import com.mailhub.app.ui.components.MoveToSheet
import com.mailhub.app.ui.components.PillTab
import com.mailhub.app.ui.components.SegmentedControl
import com.mailhub.app.ui.components.iosClickable

@Composable
fun InboxScreen(
    accountId: String?,
    initialFolder: String?,
    groupId: String?,
    onOpenMessage: (String) -> Unit,
    onCompose: (String?) -> Unit,
    onManageGroups: () -> Unit,
    onAddAccount: () -> Unit
) {
    val vm: InboxViewModel = viewModel(
        key = "inbox-${accountId ?: groupId ?: "all"}",
        factory = viewModelFactory {
            initializer {
                InboxViewModel(AppGraph.container.repo, accountId, initialFolder, groupId)
            }
        }
    )

    val messages by vm.messages.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val allAccounts by vm.allAccounts.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val currentFolder by vm.currentFolder.collectAsStateWithLifecycle()
    val scope by vm.scope.collectAsStateWithLifecycle()
    val folderPath by vm.folderPath.collectAsStateWithLifecycle()
    val aggregateFolder by vm.aggregateFolder.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val localError by vm.localError.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val settings by AppGraph.container.settings.settings
        .collectAsStateWithLifecycle(initialValue = AppSettings())

    val selectionMode by vm.selectionMode.collectAsStateWithLifecycle()
    val selectedRows by vm.selectedRows.collectAsStateWithLifecycle()
    val selectionAccountId by vm.selectionAccountId.collectAsStateWithLifecycle()
    val moveFolders by vm.moveFolders.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()

    var searchOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moveOpen by remember { mutableStateOf(false) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            vm.consumeToast()
        }
    }

    val syncing = syncState.isSyncing
    val syncError = localError ?: syncState.lastError.takeIf { !syncing && scope is InboxScope.Account }

    val selectedIds = remember(selectedRows) { selectedRows.map { it.message.id }.toSet() }
    val selectedFolderPaths = remember(selectedRows) { selectedRows.map { it.message.folderPath }.toSet() }
    val canMove = selectionAccountId != null && moveFolders.isNotEmpty()
    val crossAccount = selectedRows.isNotEmpty() && selectionAccountId == null

    val listState = rememberLazyListState()
    // The large title is the first list item; once it scrolls away the toolbar takes over the
    // same words. A fixed-height toolbar means this swap never shifts the list itself.
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 36
        }
    }

    val subtitle = when (val s = scope) {
        is InboxScope.Account -> accounts.firstOrNull { it.id == s.accountId }?.email
        is InboxScope.Group -> "${groups.firstOrNull { it.id == s.groupId }?.accountCount ?: 0} 个邮箱"
        else -> if (accounts.isEmpty()) "还没有邮箱" else "${accounts.size} 个邮箱"
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                when {
                    selectionMode -> IosToolbar(
                        title = "已选 ${selectedRows.size} 封",
                        onBack = vm::clearSelection,
                        actions = {
                            IconButton(onClick = vm::selectAllVisible) {
                                Icon(Icons.Filled.SelectAll, contentDescription = "全选")
                            }
                        }
                    )

                    searchOpen -> {
                        IosToolbar(
                            title = "搜索",
                            actions = {
                                TextButton(onClick = {
                                    vm.setQuery("")
                                    searchOpen = false
                                }) { Text("取消") }
                            }
                        )
                        IosSearchField(
                            value = query,
                            onValueChange = vm::setQuery,
                            placeholder = "主题、发件人或摘要",
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                        )
                    }

                    else -> IosToolbar(
                        title = title,
                        showTitle = collapsed,
                        actions = {
                            IconButton(onClick = { searchOpen = true }) {
                                Icon(Icons.Filled.Search, contentDescription = "搜索")
                            }
                            IconButton(onClick = vm::refresh, enabled = !syncing) {
                                Icon(Icons.Filled.Refresh, contentDescription = "同步")
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Filled.MoreHoriz, contentDescription = "更多")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("全部邮箱聚合") },
                                        onClick = {
                                            menuOpen = false
                                            vm.selectScope(InboxScope.All)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("管理分组") },
                                        onClick = {
                                            menuOpen = false
                                            onManageGroups()
                                        }
                                    )
                                    if (scope is InboxScope.Account) {
                                        DropdownMenuItem(
                                            text = { Text("全部标为已读") },
                                            onClick = {
                                                menuOpen = false
                                                vm.markFolderRead()
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("添加邮箱") },
                                        onClick = {
                                            menuOpen = false
                                            onAddAccount()
                                        }
                                    )
                                }
                            }
                        }
                    )
                }

                if (!selectionMode) {
                    // Four filters as one segmented control instead of four chips: same reach,
                    // one row, and the selection reads as a single state.
                    SegmentedControl(
                        options = QuickFilter.entries.map { it.label },
                        selectedIndex = QuickFilter.entries.indexOf(filter),
                        onSelect = { vm.selectFilter(QuickFilter.entries[it]) },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)
                    )
                }

                when {
                    syncing && !selectionMode -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(1.5.dp))
                        Text(
                            text = syncState.label.ifBlank { "正在同步…" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
                        )
                    }
                    selectionMode -> Unit
                    else -> HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
            }
        },
        bottomBar = {
            if (selectionMode) {
                SelectionActionBar(
                    busy = busy,
                    canMove = canMove,
                    canArchive = selectionAccountId != null,
                    crossAccount = crossAccount,
                    onRead = { vm.markSelectedRead(true) },
                    onUnread = { vm.markSelectedRead(false) },
                    onMove = { moveOpen = true },
                    onArchive = vm::archiveSelected,
                    onDelete = { confirmDelete = true }
                )
            }
        },
        floatingActionButton = {
            if (!selectionMode && allAccounts.isNotEmpty() && !searchOpen) {
                FloatingActionButton(
                    onClick = { onCompose((scope as? InboxScope.Account)?.accountId) },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = "写邮件", modifier = Modifier.size(22.dp))
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            syncError?.let { error ->
                ErrorBanner(
                    error = error,
                    onRetry = vm::refresh,
                    onDismiss = vm::clearError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            when {
                allAccounts.isEmpty() -> EmptyState(
                    icon = Icons.Filled.Inbox,
                    title = "还没有邮箱",
                    message = "添加邮箱后，所有来信会汇总到这里。",
                    primaryLabel = "添加邮箱",
                    onPrimary = onAddAccount
                )

                messages.isEmpty() && syncing -> Column {
                    LargeTitleBlock(title, subtitle)
                    LoadingList(rows = 8)
                }

                messages.isEmpty() -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    LargeTitleBlock(title, subtitle)
                    InboxScopeHeader(
                        scope = scope,
                        groups = groups,
                        accounts = accounts,
                        folders = folders,
                        folderPath = folderPath,
                        aggregateFolder = aggregateFolder,
                        onSelectScope = vm::selectScope,
                        onSelectAggregate = vm::selectAggregateFolder,
                        onSelectFolder = vm::selectFolder
                    )
                    val folder = currentFolder
                    val folderName = folder?.let {
                        if (it.role == FolderRoles.OTHER) it.displayName else FolderRoles.label(it.role)
                    }
                    val serverHasMail = (folder?.messageCount ?: 0) > 0
                    EmptyState(
                        icon = Icons.Filled.Inbox,
                        title = when {
                            query.isNotBlank() -> "没有搜索结果"
                            filter != QuickFilter.ALL -> "没有${filter.label}邮件"
                            folderName != null -> "「$folderName」暂无邮件"
                            else -> "${aggregateFolder.label}为空"
                        },
                        message = when {
                            query.isNotBlank() -> "换个关键词试试。"
                            filter != QuickFilter.ALL -> "切换到「全部」查看所有邮件。"
                            folder != null && serverHasMail ->
                                "服务器上有 ${folder.messageCount} 封，尚未同步到本机。"
                            folder != null -> "这个文件夹是空的。"
                            else -> "点「同步」获取最新邮件。"
                        },
                        primaryLabel = if (scope is InboxScope.Account) "同步此文件夹" else "同步",
                        onPrimary = if (scope is InboxScope.Account) vm::syncCurrentFolder else vm::refresh
                    )
                }

                else -> MessageList(
                    state = listState,
                    header = {
                        LargeTitleBlock(title, subtitle)
                        InboxScopeHeader(
                            scope = scope,
                            groups = groups,
                            accounts = accounts,
                            folders = folders,
                            folderPath = folderPath,
                            aggregateFolder = aggregateFolder,
                            onSelectScope = vm::selectScope,
                            onSelectAggregate = vm::selectAggregateFolder,
                            onSelectFolder = vm::selectFolder
                        )
                    },
                    messages = messages,
                    showAccountBadge = (scope is InboxScope.All || scope is InboxScope.Group) &&
                        settings.showAccountBadges,
                    compact = settings.compactList,
                    selectionMode = selectionMode,
                    selectedIds = selectedIds,
                    onOpen = onOpenMessage,
                    onStar = vm::toggleStar,
                    onToggleSelect = vm::toggleSelection
                )
            }
        }
    }

    if (confirmDelete) {
        ConfirmDeleteDialog(
            count = selectedRows.size,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                vm.deleteSelected()
            }
        )
    }

    if (moveOpen) {
        MoveToSheet(
            folders = moveFolders,
            currentPaths = selectedFolderPaths,
            busy = busy,
            title = if (selectedRows.size > 1) "移动 ${selectedRows.size} 封到" else "移动到",
            onDismiss = { moveOpen = false },
            onPick = { folder ->
                moveOpen = false
                vm.moveSelected(folder.path)
            }
        )
    }
}

/**
 * Scope and mailbox rows: 全部 → 分组 → 账号 reads left to right from broad to narrow.
 * Only shown when there is a choice to make.
 */
@Composable
private fun InboxScopeHeader(
    scope: InboxScope,
    groups: List<GroupWithCount>,
    accounts: List<AccountEntity>,
    folders: List<FolderEntity>,
    folderPath: String?,
    aggregateFolder: AggregateFolder,
    onSelectScope: (InboxScope) -> Unit,
    onSelectAggregate: (AggregateFolder) -> Unit,
    onSelectFolder: (String) -> Unit
) {
    if (accounts.size + groups.size > 1) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PillTab(
                label = "全部",
                selected = scope is InboxScope.All,
                onClick = { onSelectScope(InboxScope.All) }
            )
            groups.forEach { group ->
                PillTab(
                    label = group.name,
                    selected = (scope as? InboxScope.Group)?.groupId == group.id,
                    onClick = { onSelectScope(InboxScope.Group(group.id, group.name)) }
                )
            }
            accounts.forEach { account ->
                PillTab(
                    label = account.displayName,
                    selected = (scope as? InboxScope.Account)?.accountId == account.id,
                    onClick = { onSelectScope(InboxScope.Account(account.id)) }
                )
            }
        }
    }

    if (scope !is InboxScope.Account) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AggregateFolder.entries.forEach { item ->
                PillTab(
                    label = item.label,
                    selected = aggregateFolder == item,
                    onClick = { onSelectAggregate(item) }
                )
            }
        }
    }

    if (scope is InboxScope.Account && folders.isNotEmpty()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            folders.forEach { folder ->
                val label = if (folder.role == FolderRoles.OTHER) folder.displayName
                else FolderRoles.label(folder.role)
                PillTab(
                    label = label,
                    selected = folderPath == folder.path,
                    onClick = { onSelectFolder(folder.path) }
                )
            }
        }
    } else {
        Spacer(Modifier.height(4.dp))
    }
}

/** Bottom action bar for multi-select; destructive action separated from reversible ones. */
@Composable
private fun SelectionActionBar(
    busy: Boolean,
    canMove: Boolean,
    canArchive: Boolean,
    crossAccount: Boolean,
    onRead: () -> Unit,
    onUnread: () -> Unit,
    onMove: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(1.5.dp))
            }
            if (crossAccount) {
                Text(
                    text = "跨邮箱选择：移动与归档不可用",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp)
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SelectionAction(Icons.Filled.MarkEmailRead, "已读", !busy, onRead)
                SelectionAction(Icons.Filled.MarkEmailUnread, "未读", !busy, onUnread)
                SelectionAction(Icons.Filled.DriveFileMove, "移动", !busy && canMove, onMove)
                SelectionAction(Icons.Filled.Archive, "归档", !busy && canArchive, onArchive)
                Spacer(Modifier.weight(1f))
                SelectionAction(
                    Icons.Filled.DeleteOutline,
                    "删除",
                    !busy,
                    onDelete,
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun SelectionAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(
        modifier = Modifier
            .width(64.dp)
            .iosClickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.3f),
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        )
    }
}

@Composable
private fun MessageList(
    state: LazyListState,
    header: @Composable () -> Unit,
    messages: List<MessageRow>,
    showAccountBadge: Boolean,
    compact: Boolean,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onOpen: (String) -> Unit,
    onStar: (MessageRow) -> Unit,
    onToggleSelect: (String) -> Unit
) {
    val grouped = remember(messages) {
        messages.groupBy { TimeFmt.dayBucket(it.message.receivedAt) }
    }

    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        item(key = "inbox-header") { header() }
        grouped.forEach { (bucket, rows) ->
            item(key = "header-$bucket") {
                Text(
                    text = bucket,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)
                )
            }
            items(rows, key = { it.message.id }) { row ->
                MessageListItem(
                    row = row,
                    showAccountBadge = showAccountBadge,
                    compact = compact,
                    selectionMode = selectionMode,
                    selected = row.message.id in selectedIds,
                    onClick = {
                        if (selectionMode) onToggleSelect(row.message.id) else onOpen(row.message.id)
                    },
                    onLongClick = if (selectionMode) null else ({ onToggleSelect(row.message.id) }),
                    onToggleStar = { onStar(row) }
                )
                IosDivider()
            }
        }
        item { Spacer(Modifier.height(88.dp)) }
    }
}
