package com.mailhub.app.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.data.entity.AccountCounters
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.repo.MailRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountCard(
    val account: AccountEntity,
    val unread: Int
)

class AccountsViewModel(private val repo: MailRepository) : ViewModel() {

    val accounts: StateFlow<List<AccountCard>> = combine(
        repo.accounts(),
        repo.counters()
    ) { accounts, counters ->
        val map: Map<String, AccountCounters> = counters.associateBy { it.accountId }
        accounts.map { AccountCard(it, map[it.id]?.unreadInbox ?: 0) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState = repo.syncState

    fun syncAll() {
        viewModelScope.launch { repo.syncAll() }
    }

    fun setEnabled(accountId: String, enabled: Boolean) {
        viewModelScope.launch { repo.setAccountEnabled(accountId, enabled) }
    }
}
