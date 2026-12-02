package com.mailhub.app.ui.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.data.entity.ContactEntity
import com.mailhub.app.data.repo.MailRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ContactsViewModel(private val repo: MailRepository) : ViewModel() {

    val contacts: StateFlow<List<ContactEntity>> = repo.contactList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Returns the problem to show inside the dialog, or null when the row was written. */
    fun save(id: String?, name: String?, email: String, onProblem: (String?) -> Unit) {
        viewModelScope.launch {
            val problem = repo.saveContact(id, name, email)
            onProblem(problem)
            if (problem == null) _message.value = if (id == null) "已添加联系人" else "已保存修改"
        }
    }

    fun delete(id: String, onDone: () -> Unit) {
        viewModelScope.launch {
            repo.deleteContact(id)
            onDone()
            _message.value = "已删除联系人"
        }
    }

    fun postMessage(value: String) {
        _message.value = value
    }

    fun dismissMessage() {
        _message.value = null
    }
}
