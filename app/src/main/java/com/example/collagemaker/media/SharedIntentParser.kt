package com.example.collagemaker.media

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * Extracts ordered, deduplicated image/video URIs from incoming `ACTION_SEND` / `ACTION_SEND_MULTIPLE`
 * share intents (supporting both `EXTRA_STREAM` and `ClipData` senders like Google Photos & Files).
 */
object SharedIntentParser {

    const val MAX_SHARED_ITEMS = 25

    fun extractImageUris(
        intent: Intent?,
        contentResolver: ContentResolver
    ): List<Uri> = extractMediaUris(intent, contentResolver)

    fun extractMediaUris(
        intent: Intent?,
        contentResolver: ContentResolver
    ): List<Uri> {
        if (intent == null) return emptyList()
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            return emptyList()
        }

        val candidates = LinkedHashSet<Uri>()

        when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let { candidates.add(it) }
                collectClipDataUris(intent, candidates)
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { uri -> candidates.add(uri) }
                collectClipDataUris(intent, candidates)
            }

            else -> return emptyList()
        }

        return candidates
            .asSequence()
            .filter { uri -> isSupportedMediaUri(uri, contentResolver) }
            .take(MAX_SHARED_ITEMS)
            .toList()
    }

    private fun collectClipDataUris(intent: Intent, out: MutableSet<Uri>) {
        val clip = intent.clipData ?: return
        for (i in 0 until clip.itemCount) {
            clip.getItemAt(i)?.uri?.let { out.add(it) }
        }
    }

    private fun isSupportedMediaUri(uri: Uri, contentResolver: ContentResolver): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != ContentResolver.SCHEME_CONTENT && scheme != ContentResolver.SCHEME_FILE) {
            return false
        }
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
        return mime == null ||
            mime.startsWith("image/", ignoreCase = true) ||
            mime.startsWith("video/", ignoreCase = true)
    }
}
