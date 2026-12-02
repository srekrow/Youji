package com.mailhub.app.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.FolderEntity
import com.mailhub.app.data.entity.GroupWithCount
import com.mailhub.app.data.entity.MessageRow
import com.mailhub.app.data.repo.MailRepository
import com.mailhub.app.mail.BatchOutcome
import com.mailhub.app.mail.FolderRoles
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface InboxScope {
    data object All : InboxScope
    data class Account(val accountId: String) : InboxScope
    data class Group(val groupId: String, val name: String) : InboxScope
}

/** Aggregate views are organised by folder *role*, not by a provider-specific path. */
enum class AggregateFolder(val label: String, val role: String) {
    INBOX("收件箱", FolderRoles.INBOX),
    SENT("已发送", FolderRoles.SENT)
}

enum class QuickFilter(val label: String) {
    ALL("全部"),
    UNREAD("未读"),
    ATTACHMENTS("有附件"),
    FLAGGED("星标")
}

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val repo: MailRepository,
    initialAccountId: String?,
    initialFolder: String?,
    initialGroupId: String?
) : ViewModel() {

    private val _scope = MutableStateFlow<InboxScope>(
        when {
            initialGroupId != null -> InboxScope.Group(initialGroupId, "")
            initialAccountId != null -> InboxScope.Account(initialAccountId)
            else -> InboxScope.All
        }
    )
    val scope: StateFlow<InboxScope> = _scope.asStateFlow()

    private val _folderPath = MutableStateFlow(initialFolder ?: FolderRoles.INBOX)
    val folderPath: StateFlow<String> = _folderPath.asStateFlow()

    private val _aggregateFolder = MutableStateFlow(AggregateFolder.INBOX)
    val aggregateFolder: StateFlow<AggregateFolder> = _aggregateFolder.asStateFlow()

    private val _filter = MutableStateFlow(QuickFilter.ALL)
    val filter: StateFlow<QuickFilter> = _filter.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _localError = MutableStateFlow<AppError?>(null)
    val localError: StateFlow<AppError?> = _localError.asStateFlow()

    /** One-line confirmation after a batch action ("已删除 3 封"). Cleared by the screen. */
    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Raw ids the user tapped. Stale ids (message deleted elsewhere) are filtered out below. */
    private val _selection = MutableStateFlow<Set<String>>(emptySet())

    /** Folders we already tried to pull on first open, so a failing folder is not retried per tap. */
    private val autoSynced = mutableSetOf<String>()

    val accounts: StateFlow<List<AccountEntity>> = repo.enabledAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allAccounts: StateFlow<List<AccountEntity>> = repo.accounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val groups: StateFlow<List<GroupWithCount>> = repo.groups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState = repo.syncState

    val folders: StateFlow<List<FolderEntity>> = _scope
        .flatMapLatest { scope ->
            when (scope) {
                is InboxScope.Account -> repo.folders(scope.accountId)
                else -> flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The folder currently open in 单邮箱视图; null in the aggregated scopes. */
    val currentFolder: StateFlow<FolderEntity?> = combine(folders, _folderPath) { list, path ->
        list.firstOrNull { it.path == path }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val messages: StateFlow<List<MessageRow>> = combine(
        _scope, _folderPath, _aggregateFolder, _filter, _query
    ) { scope, folder, aggregate, filter, query ->
        ScopeQuery(scope, folder, aggregate, filter, query.trim())
    }.flatMapLatest { q ->
        if (q.query.isNotEmpty()) {
            repo.search(q.query, q.filter == QuickFilter.UNREAD)
        } else {
            val unread = q.filter == QuickFilter.UNREAD
            val flagged = q.filter == QuickFilter.FLAGGED
            val withAttachments = q.filter == QuickFilter.ATTACHMENTS
            when (val scope = q.scope) {
                InboxScope.All -> repo.unifiedByRole(
                    role = q.aggregate.role,
                    onlyUnread = unread,
                    onlyFlagged = flagged,
                    onlyAttachments = withAttachments
                )
                is InboxScope.Account -> repo.forAccount(
                    accountId = scope.accountId,
                    folderPath = q.folder,
                    onlyUnread = unread,
                    onlyFlagged = flagged,
                    onlyAttachments = withAttachments
                )
                is InboxScope.Group -> repo.forGroupByRole(
                    groupId = scope.groupId,
                    role = q.aggregate.role,
                    onlyUnread = unread,
                    onlyFlagged = flagged,
                    onlyAttachments = withAttachments
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The selected rows that are still on screen. Deriving from [messages] instead of trusting
     * the raw id set keeps the counter honest when a sync removes one of them.
     */
    val selectedRows: StateFlow<List<MessageRow>> = combine(messages, _selection) { rows, ids ->
        if (ids.isEmpty()) emptyList() else rows.filter { it.message.id in ids }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Derived from rows that are actually on screen, so a message removed by a background sync
     * cannot leave the bar showing "已选 0 封".
     */
    val selectionMode: StateFlow<Boolean> = selectedRows
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * The account a move would target — null when the selection spans several mailboxes.
     * IMAP can only move within one account, so the UI blocks 移动 in that case rather than
     * silently dropping half the selection.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectionAccountId: StateFlow<String?> = selectedRows
        .map { rows -> rows.map { it.message.accountId }.distinct().singleOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Folders available as move targets for the current selection (same-account only). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val moveFolders: StateFlow<List<FolderEntity>> = selectionAccountId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repo.folders(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val title: StateFlow<String> = combine(_scope, allAccounts, groups) { scope, accounts, groups ->
        when (scope) {
            InboxScope.All -> "收件箱"
            is InboxScope.Account ->
                accounts.firstOrNull { it.id == scope.accountId }?.displayName ?: "邮箱"
            is InboxScope.Group ->
                groups.firstOrNull { it.id == scope.groupId }?.name ?: "分组"
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "收件箱")

    fun selectScope(scope: InboxScope) {
        _scope.value = scope
        _query.value = ""
        clearSelection()
        if (scope is InboxScope.Account) _folderPath.value = FolderRoles.INBOX
    }

    fun selectFolder(path: String) {
        _folderPath.value = path
        clearSelection()
        // A folder that has never been synced should show mail the first time it is opened —
        // whether it was excluded from automatic sync ("同步范围") or simply never reached the
        // per-account time budget. Pulling one folder once is cheaper than showing an empty list
        // with no explanation. Guarded so repeatedly tapping a folder that keeps failing does not
        // queue up a sync per tap.
        val accountId = (_scope.value as? InboxScope.Account)?.accountId ?: return
        val folder = folders.value.firstOrNull { it.path == path } ?: return
        if (folder.lastSyncAt == null && autoSynced.add(path)) {
            viewModelScope.launch {
                when (val result = repo.syncFolder(accountId, path)) {
                    is AppResult.Err -> _localError.value = result.error
                    is AppResult.Ok -> Unit
                }
            }
        }
    }

    /** Manual refresh of just the open folder — used by the empty state. */
    fun syncCurrentFolder() {
        val accountId = (_scope.value as? InboxScope.Account)?.accountId ?: return
        viewModelScope.launch {
            _localError.value = null
            when (val result = repo.syncFolder(accountId, _folderPath.value)) {
                is AppResult.Err -> _localError.value = result.error
                is AppResult.Ok -> Unit
            }
        }
    }

    fun selectAggregateFolder(folder: AggregateFolder) {
        _aggregateFolder.value = folder
        clearSelection()
    }

    fun selectFilter(filter: QuickFilter) {
        _filter.value = filter
        clearSelection()
    }

    fun setQuery(value: String) {
        _query.value = value
        // Search results come and go; a selection made under one query must not leak into another.
        if (value.isBlank()) clearSelection()
    }

    fun clearError() {
        _localError.value = null
    }

    fun refresh() {
        viewModelScope.launch {
            _localError.value = null
            when (val scope = _scope.value) {
                InboxScope.All -> repo.syncAll()
                is InboxScope.Account -> when (val result = repo.syncAccount(scope.accountId)) {
                    is AppResult.Err -> _localError.value = result.error
                    is AppResult.Ok -> Unit
                }
                is InboxScope.Group -> repo.syncAll()
            }
        }
    }

    fun toggleStar(row: MessageRow) {
        viewModelScope.launch { repo.setFlagged(row.message.id, !row.message.isFlagged) }
    }

    fun markRead(row: MessageRow, read: Boolean) {
        viewModelScope.launch { repo.setRead(row.message.id, read) }
    }

    fun markFolderRead() {
        val scope = _scope.value
        if (scope !is InboxScope.Account) return
        viewModelScope.launch { repo.markFolderRead(scope.accountId, _folderPath.value) }
    }

    // ------------------------------------------------------------------ selection

    fun toggleSelection(messageId: String) {
        _selection.value = _selection.value.let { current ->
            if (messageId in current) current - messageId else current + messageId
        }
    }

    /** Selects every message currently visible (not just the loaded page). */
    fun selectAllVisible() {
        _selection.value = messages.value.map { it.message.id }.toSet()
    }

    fun clearSelection() {
        if (_selection.value.isNotEmpty()) _selection.value = emptySet()
    }

    fun consumeToast() {
        _toast.value = null
    }

    fun markSelectedRead(read: Boolean) {
        perform { ids ->
            val outcome = repo.setReadMany(ids, read)
            report(
                outcome = outcome,
                successText = if (read) "已标记 ${outcome.succeeded} 封为已读" else "已标记 ${outcome.succeeded} 封为未读",
                failureTitle = if (read) "部分邮件未标记为已读" else "部分邮件未标记为未读",
                keepSelectionOnFailure = false
            )
        }
    }

    fun deleteSelected() {
        perform { ids ->
            val outcome = repo.deleteMessages(ids)
            report(
                outcome = outcome,
                successText = "已删除 ${outcome.succeeded} 封邮件",
                failureTitle = "部分邮件未删除",
                keepSelectionOnFailure = true
            )
        }
    }

    fun moveSelected(targetFolder: String) {
        perform { ids ->
            val outcome = repo.moveMessages(ids, targetFolder)
            report(
                outcome = outcome,
                successText = "已移动 ${outcome.succeeded} 封邮件",
                failureTitle = "部分邮件未移动",
                keepSelectionOnFailure = true
            )
        }
    }

    /** Archive goes to the account's `\Archive` folder, created on first use if missing. */
    fun archiveSelected() {
        perform { ids ->
            val outcome = repo.archiveMessages(ids)
            report(
                outcome = outcome,
                successText = "已归档 ${outcome.succeeded} 封邮件",
                failureTitle = "部分邮件未归档",
                keepSelectionOnFailure = true
            )
        }
    }

    private fun perform(block: suspend (List<String>) -> Unit) {
        if (_busy.value) return
        val ids = selectedRows.value.map { it.message.id }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            _localError.value = null
            runCatching { block(ids) }
                .onFailure { t ->
                    _localError.value = AppError(
                        "操作未完成",
                        t.message?.take(120) ?: "发生未知错误。",
                        "请检查网络后重试。"
                    )
                }
            _busy.value = false
        }
    }

    /**
     * Turns a [BatchOutcome] into either a one-line confirmation or an error banner plus a
     * partial-success count. Selections are only cleared when everything actually went through,
     * so a failed batch can be retried without re-picking the messages.
     */
    private fun report(
        outcome: BatchOutcome,
        successText: String,
        failureTitle: String,
        keepSelectionOnFailure: Boolean
    ) {
        val error = outcome.error
        if (outcome.failed > 0 && error != null) {
            // No generic 重试 here: the banner's retry button runs a sync, and retrying a batch
            // is just pressing the same action again — the selection is still there for that.
            _localError.value = error.copy(title = failureTitle, retryable = false)
            _toast.value = if (outcome.succeeded > 0) {
                "${outcome.succeeded} 封已完成，${outcome.failed} 封失败"
            } else {
                null
            }
            if (!keepSelectionOnFailure && outcome.succeeded > 0) clearSelection()
        } else {
            clearSelection()
            if (outcome.succeeded > 0) _toast.value = successText
        }
    }

    private data class ScopeQuery(
        val scope: InboxScope,
        val folder: String,
        val aggregate: AggregateFolder,
        val filter: QuickFilter,
        val query: String
    )
}
