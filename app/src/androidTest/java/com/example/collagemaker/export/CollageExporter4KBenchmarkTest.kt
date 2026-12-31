package com.example.collagemaker.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Debug
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.collagemaker.history.CollageDocument
import com.example.collagemaker.history.SlotMedia
import com.example.collagemaker.layout.AutoGridGenerator
import com.example.collagemaker.layout.CollageAspectRatio
import com.example.collagemaker.layout.LayoutTemplateRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class CollageExporter4KBenchmarkTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fixturesDir = File(context.cacheDir, "benchmark_4k_fixtures")
    private var exportedUri: Uri? = null

    @After
    fun tearDown() {
        exportedUri?.let { uri ->
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
        fixturesDir.deleteRecursively()
    }

    @Test
    fun export20PhotoUltraHd9x16WithinMemoryBudget() = runBlocking {
        fixturesDir.deleteRecursively()
        fixturesDir.mkdirs()

        val slots = generate20PhotoFixtures()
        val aspect = CollageAspectRatio.STORY_9_16
        val template = AutoGridGenerator.generate(photoCount = slots.size, aspectRatio = aspect)
        val document = CollageDocument(
            templateId = template.id,
            aspectRatio = aspect,
            slotMedia = slots
        )

        val exporter = CollageExporter(
            context = context,
            layoutRepository = LayoutTemplateRepository(context.assets)
        )

        val baselinePssKb = sampleTotalPssKb()
        val peakPssKb = AtomicInteger(baselinePssKb)

        val result = coroutineScope {
            val sampler = launch {
                while (isActive) {
                    val current = sampleTotalPssKb()
                    peakPssKb.accumulateAndGet(current, ::maxOf)
                    delay(50L)
                }
            }
            try {
                exporter.export(
                    document = document,
                    config = ExportConfig(
                        tier = ExportQualityTier.ULTRA_HD,
                        format = ExportFormat.JPEG,
                        quality = 92
                    )
                )
            } finally {
                sampler.cancel()
            }
        }

        assertTrue("Expected ExportResult.Success, got $result", result is ExportResult.Success)
        val success = result as ExportResult.Success
        exportedUri = success.contentUri

        val peakDeltaMb = (peakPssKb.get() - baselinePssKb) / 1024f
        assertTrue(
            "Peak PSS delta exceeded 260 MB budget: ${peakDeltaMb} MB (baseline=${baselinePssKb}KB, peak=${peakPssKb.get()}KB)",
            peakDeltaMb < 260f
        )

        // Verify MediaStore row metadata
        val projection = arrayOf(
            MediaStore.Images.Media.IS_PENDING,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        context.contentResolver.query(success.contentUri, projection, null, null, null).use { cursor ->
            assertTrue("MediaStore row missing for ${success.contentUri}", cursor != null && cursor.moveToFirst())
            val c = cursor!!
            assertEquals(0, c.getInt(c.getColumnIndexOrThrow(MediaStore.Images.Media.IS_PENDING)))
            assertEquals("image/jpeg", c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)))
            assertEquals(2160, c.getInt(c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)))
            assertEquals(3840, c.getInt(c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)))
        }

        // Verify actual decoded bounds
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(success.contentUri).use { input ->
            BitmapFactory.decodeStream(input, null, opts)
        }
        assertEquals(2160, opts.outWidth)
        assertEquals(3840, opts.outHeight)
    }

    private fun generate20PhotoFixtures(): List<SlotMedia> {
        val random = Random(42L)
        val paint = Paint()
        return List(20) { index ->
            val file = File(fixturesDir, "photo_${index}.jpg")
            val bmp = Bitmap.createBitmap(FIXTURE_WIDTH, FIXTURE_HEIGHT, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                canvas.drawColor(Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)))
                repeat(24) {
                    paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
                    val x = random.nextFloat() * FIXTURE_WIDTH
                    val y = random.nextFloat() * FIXTURE_HEIGHT
                    val r = 80f + random.nextFloat() * 400f
                    canvas.drawCircle(x, y, r, paint)
                }
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
            } finally {
                bmp.recycle()
            }
            SlotMedia(
                sourceUri = Uri.fromFile(file).toString(),
                localFilePath = file.absolutePath,
                assetHash = "bench_$index",
                widthPx = FIXTURE_WIDTH,
                heightPx = FIXTURE_HEIGHT,
                mimeType = "image/jpeg"
            )
        }
    }

    private fun sampleTotalPssKb(): Int {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return info.totalPss
    }

    companion object {
        private const val FIXTURE_WIDTH = 3264
        private const val FIXTURE_HEIGHT = 2448
    }
}
