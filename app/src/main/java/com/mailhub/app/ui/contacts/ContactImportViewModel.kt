package com.mailhub.app.ui.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mailhub.app.core.DiagLog
import com.mailhub.app.data.entity.ContactCandidate
import com.mailhub.app.data.repo.MailRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ImportUi(
    val loading: Boolean = true,
    val candidates: List<ContactCandidate> = emptyList(),
    val selected: Set<String> = emptySet(),
    val importing: Boolean = false,
    val imported: Int? = null,
    val error: String? = null
) {
    val allSelected: Boolean
        get() = candidates.isNotEmpty() && selected.size == candidates.size
}

class ContactImportViewModel(private val repo: MailRepository) : ViewModel() {

    private val _ui = MutableStateFlow(ImportUi())
    val ui: StateFlow<ImportUi> = _ui.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(loading = true, error = null)
            val list = runCatching { repo.contactImportCandidates() }
                .onFailure { DiagLog.w("Contacts", "import candidates failed", it) }
                .getOrDefault(emptyList())
            _ui.value = _ui.value.copy(loading = false, candidates = list)
        }
    }

    fun toggle(address: String) {
        val current = _ui.value.selected
        _ui.value = _ui.value.copy(
            selected = if (address in current) current - address else current + address
        )
    }

    fun toggleAll() {
        val ui = _ui.value
        _ui.value = ui.copy(
            selected = if (ui.allSelected) emptySet() else ui.candidates.map { it.address }.toSet()
        )
    }

    /** Only the ticked rows are written — an unchecked newsletter stays out of the book. */
    fun importSelected(onDone: (Int) -> Unit) {
        val ui = _ui.value
        if (ui.importing || ui.selected.isEmpty()) return
        val picked = ui.candidates.filter { it.address in ui.selected }
        viewModelScope.launch {
            _ui.value = ui.copy(importing = true, error = null)
            val added = runCatching { repo.importContacts(picked) }.getOrElse { -1 }
            if (added < 0) {
                _ui.value = _ui.value.copy(importing = false, error = "导入失败，请稍后再试")
            } else {
                _ui.value = _ui.value.copy(
                    importing = false,
                    imported = added,
                    candidates = _ui.value.candidates.filterNot { it.address in ui.selected },
                    selected = emptySet()
                )
                onDone(added)
            }
        }
    }
}
