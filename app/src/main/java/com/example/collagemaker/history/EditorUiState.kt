package com.example.collagemaker.history

import com.example.collagemaker.layout.LayoutTemplate

enum class EditorTrayTab(val label: String) {
    LAYOUT("Layout"),
    RATIO("Ratio"),
    BORDERS("Borders"),
    COLOR("Color")
}

data class EditorUiState(
    val draftId: String? = null,
    val title: String = DEFAULT_DRAFT_TITLE,
    val activeTab: EditorTrayTab = EditorTrayTab.LAYOUT,
    val selectedSlotIndex: Int? = null,
    val availableTemplates: List<LayoutTemplate> = emptyList(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isSaving: Boolean = false,
    val showExportSheet: Boolean = false,
    val statusMessage: String? = null
) {
    companion object {
        const val DEFAULT_DRAFT_TITLE = "Untitled Collage"
    }
}
