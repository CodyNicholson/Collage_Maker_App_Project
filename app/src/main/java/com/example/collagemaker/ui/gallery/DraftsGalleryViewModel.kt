package com.example.collagemaker.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.collagemaker.history.CollageDraftEntity
import com.example.collagemaker.history.CollageDraftRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DraftsGalleryUiState(
    val drafts: List<CollageDraftEntity> = emptyList(),
    val isLoading: Boolean = true,
    val selectedDraftIds: Set<String> = emptySet(),
    val renameTarget: CollageDraftEntity? = null,
    val pendingDeleteIds: List<String> = emptyList()
) {
    val isSelectionMode: Boolean get() = selectedDraftIds.isNotEmpty()
    val isEmpty: Boolean get() = !isLoading && drafts.isEmpty()
}

private data class GallerySelectionState(
    val selectedDraftIds: Set<String> = emptySet(),
    val renameTarget: CollageDraftEntity? = null,
    val pendingDeleteIds: List<String> = emptyList()
)

class DraftsGalleryViewModel(
    private val draftRepository: CollageDraftRepository
) : ViewModel() {

    private val localState = MutableStateFlow(GallerySelectionState())

    val uiState: StateFlow<DraftsGalleryUiState> = combine(
        draftRepository.observeAllDrafts(),
        localState
    ) { drafts, local ->
        val validIds = drafts.map { it.draftId }.toSet()
        DraftsGalleryUiState(
            drafts = drafts,
            isLoading = false,
            selectedDraftIds = local.selectedDraftIds.intersect(validIds),
            renameTarget = local.renameTarget,
            pendingDeleteIds = local.pendingDeleteIds
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DraftsGalleryUiState()
    )

    fun enterSelectionMode(draftId: String) {
        localState.update { it.copy(selectedDraftIds = it.selectedDraftIds + draftId) }
    }

    fun toggleSelection(draftId: String) {
        localState.update { state ->
            val updated = if (draftId in state.selectedDraftIds) {
                state.selectedDraftIds - draftId
            } else {
                state.selectedDraftIds + draftId
            }
            state.copy(selectedDraftIds = updated)
        }
    }

    fun selectAll() {
        val allIds = uiState.value.drafts.map { it.draftId }.toSet()
        localState.update { it.copy(selectedDraftIds = allIds) }
    }

    fun clearSelection() {
        localState.update { it.copy(selectedDraftIds = emptySet()) }
    }

    fun requestRename(draft: CollageDraftEntity) {
        localState.update { it.copy(renameTarget = draft) }
    }

    fun dismissRename() {
        localState.update { it.copy(renameTarget = null) }
    }

    fun confirmRename(newTitle: String) {
        val target = localState.value.renameTarget ?: return
        localState.update { it.copy(renameTarget = null) }
        viewModelScope.launch {
            draftRepository.renameDraft(target.draftId, newTitle)
        }
    }

    fun duplicateDraft(draftId: String) {
        viewModelScope.launch {
            draftRepository.duplicateDraft(draftId)
        }
    }

    fun requestDeleteSingle(draftId: String) {
        localState.update { it.copy(pendingDeleteIds = listOf(draftId)) }
    }

    fun requestDeleteSelected() {
        val ids = uiState.value.selectedDraftIds.toList()
        if (ids.isNotEmpty()) {
            localState.update { it.copy(pendingDeleteIds = ids) }
        }
    }

    fun dismissDelete() {
        localState.update { it.copy(pendingDeleteIds = emptyList()) }
    }

    fun confirmDelete() {
        val ids = localState.value.pendingDeleteIds
        localState.update { it.copy(pendingDeleteIds = emptyList(), selectedDraftIds = emptySet()) }
        if (ids.isNotEmpty()) {
            viewModelScope.launch {
                draftRepository.deleteDraftsAndSweepOrphans(ids)
            }
        }
    }

    class Factory(private val draftRepository: CollageDraftRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DraftsGalleryViewModel(draftRepository) as T
        }
    }
}
