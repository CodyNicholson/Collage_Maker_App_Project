package com.example.collagemaker.ui.gallery

import androidx.compose.animation.Crossfade
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import com.example.collagemaker.ui.theme.StudioBackdrop
import com.example.collagemaker.ui.theme.StudioSurfaceElevated
import com.example.collagemaker.ui.theme.StudioTextPrimary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftsGalleryTopBar(
    isSelectionMode: Boolean,
    selectedCount: Int,
    onClearSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Crossfade(targetState = isSelectionMode, label = "gallery_topbar") { selecting ->
        if (selecting) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioSurfaceElevated,
                    titleContentColor = StudioTextPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onClearSelection) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Cancel selection",
                            tint = StudioTextPrimary
                        )
                    }
                },
                title = {
                    Text(
                        text = "$selectedCount selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = onSelectAll) {
                        Icon(
                            imageVector = Icons.Outlined.SelectAll,
                            contentDescription = "Select all",
                            tint = StudioTextPrimary
                        )
                    }
                    IconButton(onClick = onDeleteSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Delete selected",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        } else {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioBackdrop,
                    titleContentColor = StudioTextPrimary
                ),
                title = {
                    Text(
                        text = "Collage Maker",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            )
        }
    }
}
