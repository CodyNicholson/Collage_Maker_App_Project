package com.example.collagemaker.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object DraftsGalleryRoute

@Serializable
data class EditorRoute(
    val draftId: String? = null,
    val pickHandoffId: String? = null
)
