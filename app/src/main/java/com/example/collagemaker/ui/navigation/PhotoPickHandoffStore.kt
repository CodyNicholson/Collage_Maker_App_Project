package com.example.collagemaker.ui.navigation

import android.net.Uri
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory handoff store keyed by UUID so up to 20 picked Photo Picker URIs
 * are never serialized inside Navigation Compose route strings.
 */
class PhotoPickHandoffStore {
    private val pending = ConcurrentHashMap<String, List<Uri>>()

    fun stash(uris: List<Uri>): String {
        val key = UUID.randomUUID().toString()
        pending[key] = uris.toList()
        return key
    }

    fun consume(handoffId: String?): List<Uri>? {
        if (handoffId == null) return null
        return pending.remove(handoffId)
    }

    fun peek(handoffId: String?): List<Uri>? {
        if (handoffId == null) return null
        return pending[handoffId]
    }
}
