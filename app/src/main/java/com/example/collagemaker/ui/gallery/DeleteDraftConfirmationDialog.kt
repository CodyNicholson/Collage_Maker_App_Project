package com.example.collagemaker.ui.gallery

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
fun DeleteDraftConfirmationDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val noun = if (count == 1) "draft" else "$count drafts"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete $noun?") },
        text = {
            Text(
                "This permanently deletes the selected $noun and removes any unused cached photos from this device. Your original gallery photos are untouched."
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        }
    )
}
