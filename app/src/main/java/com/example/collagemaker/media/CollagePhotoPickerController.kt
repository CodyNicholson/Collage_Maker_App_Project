package com.example.collagemaker.media

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

class CollagePhotoPickerController internal constructor(
    private val launchMulti: () -> Unit,
    private val launchSingle: () -> Unit
) {
    fun pickMultiplePhotos() = launchMulti()
    fun pickReplacementPhoto() = launchSingle()
}

@Composable
fun rememberCollagePhotoPickerController(
    onMultiplePicked: (List<Uri>) -> Unit,
    onSinglePicked: (Uri) -> Unit = {},
    maxItems: Int = MAX_COLLAGE_PHOTOS
): CollagePhotoPickerController {
    val currentMultiCallback = rememberUpdatedState(onMultiplePicked)
    val currentSingleCallback = rememberUpdatedState(onSinglePicked)

    val multiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = maxItems.coerceAtLeast(2))
    ) { uris ->
        if (uris.isNotEmpty()) {
            currentMultiCallback.value(uris)
        }
    }

    // Separate launcher for single-cell replacement (PickMultipleVisualMedia throws if maxItems < 2).
    val singleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            currentSingleCallback.value(uri)
        }
    }

    return remember(multiLauncher, singleLauncher) {
        CollagePhotoPickerController(
            launchMulti = {
                multiLauncher.launch(
                    PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        .setOrderedSelection(true)
                        .build()
                )
            },
            launchSingle = {
                singleLauncher.launch(
                    PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        .build()
                )
            }
        )
    }
}

const val MAX_COLLAGE_PHOTOS = 20
