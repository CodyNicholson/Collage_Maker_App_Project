package com.example.collagemaker.ui.navigation

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.collagemaker.CollageApplication
import com.example.collagemaker.export.ExportViewModel
import com.example.collagemaker.ui.editor.CollageEditorScreen
import com.example.collagemaker.ui.editor.CollageEditorViewModel
import com.example.collagemaker.ui.gallery.DraftsGalleryScreen
import com.example.collagemaker.ui.gallery.DraftsGalleryViewModel

@OptIn(UnstableApi::class)
@Composable
fun CollageNavHost(
    app: CollageApplication,
    pendingSharedHandoffId: String? = null,
    onSharedHandoffConsumed: () -> Unit = {},
    onRegisterStopFlush: (((() -> Unit)?) -> Unit)
) {
    val navController = rememberNavController()

    LaunchedEffect(pendingSharedHandoffId) {
        val handoffId = pendingSharedHandoffId ?: return@LaunchedEffect
        navController.navigate(EditorRoute(draftId = null, pickHandoffId = handoffId)) {
            popUpTo<DraftsGalleryRoute> { inclusive = false }
            launchSingleTop = false
        }
        onSharedHandoffConsumed()
    }

    NavHost(
        navController = navController,
        startDestination = DraftsGalleryRoute
    ) {
        composable<DraftsGalleryRoute> {
            val galleryViewModel: DraftsGalleryViewModel = viewModel(
                factory = DraftsGalleryViewModel.Factory(app.draftRepository)
            )
            DraftsGalleryScreen(
                viewModel = galleryViewModel,
                onOpenDraft = { draftId ->
                    navController.navigate(EditorRoute(draftId = draftId))
                },
                onCreateNewCollage = { pickedUris ->
                    val handoffId = app.photoPickHandoffStore.stash(pickedUris)
                    navController.navigate(EditorRoute(draftId = null, pickHandoffId = handoffId))
                }
            )
        }

        composable<EditorRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<EditorRoute>()
            val editorViewModel: CollageEditorViewModel = viewModel(
                factory = CollageEditorViewModel.Factory(
                    appContext = app,
                    applicationScope = app.applicationScope,
                    draftRepository = app.draftRepository,
                    draftMediaStore = app.draftMediaStore,
                    layoutRepository = app.layoutRepository,
                    previewImageLoader = app.previewImageLoader,
                    handoffStore = app.photoPickHandoffStore,
                    initialDraftId = route.draftId,
                    initialPickHandoffId = route.pickHandoffId
                )
            )
            val exportViewModel: ExportViewModel = viewModel(
                factory = ExportViewModel.Factory(
                    exporter = app.collageExporter,
                    videoExporter = app.videoCollageExporter
                )
            )

            DisposableEffect(editorViewModel) {
                onRegisterStopFlush {
                    editorViewModel.pausePlayback()
                    editorViewModel.flushDraftOnStop()
                }
                onDispose {
                    editorViewModel.pausePlayback()
                    onRegisterStopFlush(null)
                }
            }

            CollageEditorScreen(
                editorViewModel = editorViewModel,
                exportViewModel = exportViewModel,
                compositionBuilder = app.videoCompositionBuilder,
                onNavigateBack = {
                    editorViewModel.pausePlayback()
                    editorViewModel.flushDraftOnStop()
                    navController.popBackStack()
                }
            )
        }
    }
}
