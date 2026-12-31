package com.example.collagemaker.layout

import android.content.res.AssetManager
import java.util.concurrent.ConcurrentHashMap

class LayoutTemplateRepository(
    private val assetManager: AssetManager? = null
) {
    private val cache = ConcurrentHashMap<Int, List<LayoutTemplate>>()

    fun parseTemplate(json: String): LayoutTemplate =
        LayoutJson.decodeFromString(LayoutTemplate.serializer(), json)

    /**
     * Returns curated templates merged with adaptive AutoGridGenerator variants,
     * sorted by orientation affinity so layouts matching the active aspect ratio appear first.
     */
    fun templatesFor(
        photoCount: Int,
        aspectRatio: CollageAspectRatio
    ): List<LayoutTemplate> {
        val curated = loadCuratedTemplates(photoCount)
        val autoVariants = if (curated.isEmpty()) {
            AutoGridGenerator.generateVariants(photoCount, aspectRatio)
        } else {
            // For curated counts (2..6), include balanced auto grid + editorial/staggered variant
            val all = AutoGridGenerator.generateVariants(photoCount, aspectRatio)
            all.filterIndexed { idx, tmpl -> idx == 0 || tmpl.id.startsWith("auto_masonry_") }
        }

        val combined = curated + autoVariants
        val targetOrientation = aspectRatio.orientation
        return combined.sortedWith(
            compareBy<LayoutTemplate> { affinityRank(it.preferredOrientation, targetOrientation) }
                .thenBy { if (it.category == "auto") 1 else 0 }
                .thenBy { if (it.category == "polygon") 1 else 0 }
                .thenBy { it.displayName }
        )
    }

    fun resolveTemplate(
        templateId: String?,
        photoCount: Int,
        aspectRatio: CollageAspectRatio
    ): LayoutTemplate {
        if (templateId != null) {
            if (AutoGridGenerator.isAutoTemplateId(templateId)) {
                AutoGridGenerator.resolveByAutoId(templateId, photoCount, aspectRatio)?.let { return it }
            } else {
                loadCuratedTemplates(photoCount).firstOrNull { it.id == templateId }?.let { return it }
            }
        }
        return templatesFor(photoCount, aspectRatio).firstOrNull()
            ?: AutoGridGenerator.generate(photoCount, aspectRatio)
    }

    fun loadCuratedTemplates(photoCount: Int): List<LayoutTemplate> {
        val manager = assetManager ?: return emptyList()
        return cache.getOrPut(photoCount) {
            val dir = "layouts/${photoCount}_photos"
            val files = runCatching { manager.list(dir)?.toList().orEmpty() }.getOrDefault(emptyList())
            files
                .filter { it.endsWith(".json") }
                .sorted()
                .mapNotNull { fileName ->
                    runCatching {
                        manager.open("$dir/$fileName").bufferedReader().use { reader ->
                            parseTemplate(reader.readText())
                        }
                    }.getOrNull()
                }
        }
    }

    private fun affinityRank(
        templateOrientation: LayoutOrientation,
        targetOrientation: LayoutOrientation
    ): Int = when {
        templateOrientation == targetOrientation -> 0
        templateOrientation == LayoutOrientation.ANY -> 1
        else -> 2
    }
}
