package com.example.collagemaker

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.example.collagemaker.export.CollageExporter
import com.example.collagemaker.export.VideoCollageExporter
import com.example.collagemaker.export.VideoCompositionBuilder
import com.example.collagemaker.history.CollageDatabase
import com.example.collagemaker.history.CollageDraftRepository
import com.example.collagemaker.history.DraftMediaStore
import com.example.collagemaker.layout.LayoutTemplateRepository
import com.example.collagemaker.media.PreviewBitmapCache
import com.example.collagemaker.media.PreviewImageLoader
import com.example.collagemaker.ui.navigation.PhotoPickHandoffStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@OptIn(UnstableApi::class)
class CollageApplication : Application() {

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var database: CollageDatabase
        private set
    lateinit var draftMediaStore: DraftMediaStore
        private set
    lateinit var layoutRepository: LayoutTemplateRepository
        private set
    lateinit var previewBitmapCache: PreviewBitmapCache
        private set
    lateinit var previewImageLoader: PreviewImageLoader
        private set
    lateinit var draftRepository: CollageDraftRepository
        private set
    lateinit var collageExporter: CollageExporter
        private set
    lateinit var videoCompositionBuilder: VideoCompositionBuilder
        private set
    lateinit var videoCollageExporter: VideoCollageExporter
        private set
    lateinit var photoPickHandoffStore: PhotoPickHandoffStore
        private set

    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {
            previewBitmapCache.evictAll()
        }

        override fun onTrimMemory(level: Int) {
            previewBitmapCache.onTrimMemory(level)
        }
    }

    override fun onCreate() {
        super.onCreate()
        database = CollageDatabase.create(this)
        draftMediaStore = DraftMediaStore(this)
        layoutRepository = LayoutTemplateRepository(assets)
        previewBitmapCache = PreviewBitmapCache()
        previewImageLoader = PreviewImageLoader(this, previewBitmapCache)
        draftRepository = CollageDraftRepository(
            dao = database.draftDao(),
            mediaStore = draftMediaStore,
            layoutRepository = layoutRepository,
            previewImageLoader = previewImageLoader
        )
        collageExporter = CollageExporter(
            context = this,
            layoutRepository = layoutRepository
        )
        videoCompositionBuilder = VideoCompositionBuilder(
            context = this,
            layoutRepository = layoutRepository
        )
        videoCollageExporter = VideoCollageExporter(
            context = this,
            layoutRepository = layoutRepository
        )
        photoPickHandoffStore = PhotoPickHandoffStore()

        registerComponentCallbacks(memoryCallbacks)
    }

    override fun onTerminate() {
        unregisterComponentCallbacks(memoryCallbacks)
        super.onTerminate()
    }
}
