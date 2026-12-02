package com.mailhub.app.ui.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.data.entity.AccountEntity
import com.mailhub.app.data.entity.GroupWithCount
import com.mailhub.app.data.repo.MailRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class GroupsViewModel(private val repo: MailRepository) : ViewModel() {

    val groups: StateFlow<List<GroupWithCount>> = repo.groups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val accounts: StateFlow<List<AccountEntity>> = repo.accounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _members = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val members: StateFlow<Map<String, List<String>>> = _members.asStateFlow()

    init {
        refreshMembers()
    }

    fun refreshMembers() {
        viewModelScope.launch {
            _members.value = repo.groupsWithMembers().associate { (group, ids) -> group.id to ids }
        }
    }

    fun save(groupId: String?, name: String, colorSeed: Int, accountIds: List<String>, onSaved: () -> Unit) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.saveGroup(groupId, name, colorSeed, accountIds)
            refreshMembers()
            onSaved()
        }
    }

    fun delete(groupId: String) {
        viewModelScope.launch {
            repo.deleteGroup(groupId)
            refreshMembers()
        }
    }
}
