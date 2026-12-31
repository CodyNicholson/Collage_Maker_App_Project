package com.example.collagemaker.ui.gallery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.collagemaker.media.rememberCollagePhotoPickerController
import com.example.collagemaker.ui.theme.StudioBackdrop
import com.example.collagemaker.ui.theme.StudioTextPrimary
import com.example.collagemaker.ui.theme.StudioTextSecondary

@Composable
fun DraftsGalleryScreen(
    viewModel: DraftsGalleryViewModel,
    onOpenDraft: (String) -> Unit,
    onCreateNewCollage: (List<Uri>) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val picker = rememberCollagePhotoPickerController(
        onMultiplePicked = { uris ->
            onCreateNewCollage(uris)
        }
    )

    BackHandler(enabled = state.isSelectionMode) {
        viewModel.clearSelection()
    }

    Scaffold(
        containerColor = StudioBackdrop,
        topBar = {
            DraftsGalleryTopBar(
                isSelectionMode = state.isSelectionMode,
                selectedCount = state.selectedDraftIds.size,
                onClearSelection = viewModel::clearSelection,
                onSelectAll = viewModel::selectAll,
                onDeleteSelected = viewModel::requestDeleteSelected
            )
        },
        floatingActionButton = {
            // Hide Extended FAB when Empty or in multi-select mode
            if (!state.isEmpty && !state.isLoading && !state.isSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = { picker.pickMultiplePhotos() },
                    icon = { Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null) },
                    text = { Text("New Collage") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                state.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                state.isEmpty -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesomeMosaic,
                            contentDescription = null,
                            tint = StudioTextSecondary,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No collages yet",
                            style = MaterialTheme.typography.titleLarge,
                            color = StudioTextPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Pick 2–20 photos to craft a crisp, watermark-free collage completely offline.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextSecondary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(onClick = { picker.pickMultiplePhotos() }) {
                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Create Collage")
                        }
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = state.drafts,
                            key = { it.draftId }
                        ) { draft ->
                            val isSelected = draft.draftId in state.selectedDraftIds
                            DraftThumbnailCard(
                                draft = draft,
                                isSelectionMode = state.isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        viewModel.toggleSelection(draft.draftId)
                                    } else {
                                        onOpenDraft(draft.draftId)
                                    }
                                },
                                onLongClick = {
                                    if (state.isSelectionMode) {
                                        viewModel.toggleSelection(draft.draftId)
                                    } else {
                                        viewModel.enterSelectionMode(draft.draftId)
                                    }
                                },
                                onRename = { viewModel.requestRename(draft) },
                                onDuplicate = { viewModel.duplicateDraft(draft.draftId) },
                                onDelete = { viewModel.requestDeleteSingle(draft.draftId) }
                            )
                        }
                    }
                }
            }
        }
    }

    state.renameTarget?.let { target ->
        RenameDraftDialog(
            initialTitle = target.title,
            onDismiss = viewModel::dismissRename,
            onConfirm = viewModel::confirmRename
        )
    }

    if (state.pendingDeleteIds.isNotEmpty()) {
        DeleteDraftConfirmationDialog(
            count = state.pendingDeleteIds.size,
            onDismiss = viewModel::dismissDelete,
            onConfirm = viewModel::confirmDelete
        )
    }
}
