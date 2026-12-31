package com.example.collagemaker.layout

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

object AutoGridGenerator {

    const val AUTO_TEMPLATE_ID_PREFIX = "auto_"
    private const val GRID_PREFIX = "auto_grid_"
    private const val HERO_TOP_PREFIX = "auto_hero_top_"
    private const val HERO_LEFT_PREFIX = "auto_hero_left_"
    private const val MASONRY_PREFIX = "auto_masonry_"
    private const val WIDE_PREFIX = "auto_wide_"
    private const val TALL_PREFIX = "auto_tall_"

    fun templateIdFor(photoCount: Int, aspectRatio: CollageAspectRatio): String =
        "${GRID_PREFIX}${photoCount}_${aspectRatio.name.lowercase()}"

    fun isAutoTemplateId(templateId: String): Boolean =
        templateId.startsWith(AUTO_TEMPLATE_ID_PREFIX)

    fun extractAutoVariantPrefix(templateId: String): String? = when {
        templateId.startsWith(HERO_TOP_PREFIX) -> HERO_TOP_PREFIX
        templateId.startsWith(HERO_LEFT_PREFIX) -> HERO_LEFT_PREFIX
        templateId.startsWith(MASONRY_PREFIX) -> MASONRY_PREFIX
        templateId.startsWith(WIDE_PREFIX) -> WIDE_PREFIX
        templateId.startsWith(TALL_PREFIX) -> TALL_PREFIX
        templateId.startsWith(GRID_PREFIX) -> GRID_PREFIX
        else -> null
    }

    fun resolveByAutoId(
        templateId: String,
        photoCount: Int,
        aspectRatio: CollageAspectRatio
    ): LayoutTemplate? {
        val prefix = extractAutoVariantPrefix(templateId) ?: return null
        return when (prefix) {
            GRID_PREFIX -> generate(photoCount, aspectRatio)
            HERO_TOP_PREFIX -> if (photoCount >= 3) generateHeroTop(photoCount, aspectRatio) else null
            HERO_LEFT_PREFIX -> if (photoCount >= 3) generateHeroLeft(photoCount, aspectRatio) else null
            MASONRY_PREFIX -> if (photoCount >= 4) generateMasonry(photoCount, aspectRatio) else null
            WIDE_PREFIX -> if (photoCount >= 4) generateWithColumnBias(photoCount, aspectRatio, WIDE_PREFIX, "Wide Grid", +1, LayoutOrientation.LANDSCAPE) else null
            TALL_PREFIX -> if (photoCount >= 4) generateWithColumnBias(photoCount, aspectRatio, TALL_PREFIX, "Tall Grid", -1, LayoutOrientation.PORTRAIT) else null
            else -> null
        }
    }

    fun generate(
        photoCount: Int,
        aspectRatio: CollageAspectRatio
    ): LayoutTemplate {
        require(photoCount >= 1) { "photoCount must be >= 1, got $photoCount" }

        val id = templateIdFor(photoCount, aspectRatio)
        if (photoCount == 1) {
            return LayoutTemplate(
                id = id,
                displayName = "Single",
                slotCount = 1,
                category = "auto",
                geometry = LayoutGeometry.SplitTree(SplitNode.Leaf(slotIndex = 0)),
                defaultStyle = LayoutStyle(
                    outerMarginFactor = 0.015f,
                    innerGutterFactor = 0.0f,
                    cornerRadiusFactor = 0.016f
                )
            )
        }

        val cols = idealColumns(photoCount, aspectRatio)
        val root = buildRowMajorSplitTree(
            photoCount = photoCount,
            cols = cols,
            startSlot = 0,
            idPrefix = "root",
            staggerWeights = false
        )

        return LayoutTemplate(
            id = id,
            displayName = "Auto Grid",
            slotCount = photoCount,
            category = "auto",
            geometry = LayoutGeometry.SplitTree(root),
            defaultStyle = defaultStyleForCount(photoCount),
            preferredOrientation = LayoutOrientation.ANY
        )
    }

    fun generateVariants(
        photoCount: Int,
        aspectRatio: CollageAspectRatio
    ): List<LayoutTemplate> {
        if (photoCount <= 1) return listOf(generate(photoCount.coerceAtLeast(1), aspectRatio))
        val variants = ArrayList<LayoutTemplate>(6)
        val balancedCols = idealColumns(photoCount, aspectRatio)

        variants.add(generate(photoCount, aspectRatio))
        if (photoCount >= 3) {
            variants.add(generateHeroTop(photoCount, aspectRatio))
            variants.add(generateHeroLeft(photoCount, aspectRatio))
        }
        if (photoCount >= 4) {
            variants.add(generateMasonry(photoCount, aspectRatio))
            val wideCols = (balancedCols + 1).coerceAtMost(photoCount)
            if (wideCols != balancedCols) {
                variants.add(
                    generateWithColumnBias(
                        photoCount, aspectRatio, WIDE_PREFIX, "Wide Grid", +1, LayoutOrientation.LANDSCAPE
                    )
                )
            }
            val tallCols = (balancedCols - 1).coerceAtLeast(1)
            if (tallCols != balancedCols) {
                variants.add(
                    generateWithColumnBias(
                        photoCount, aspectRatio, TALL_PREFIX, "Tall Grid", -1, LayoutOrientation.PORTRAIT
                    )
                )
            }
        }
        return variants
    }

    private fun generateHeroTop(photoCount: Int, aspectRatio: CollageAspectRatio): LayoutTemplate {
        val remaining = photoCount - 1
        val subCols = idealColumns(remaining, aspectRatio).coerceIn(1, remaining)
        val subNode = buildRowMajorSplitTree(
            photoCount = remaining,
            cols = subCols,
            startSlot = 1,
            idPrefix = "sub",
            staggerWeights = false
        )
        val root = SplitNode.Split(
            id = "root",
            axis = SplitAxis.VERTICAL,
            weights = listOf(0.42f, 0.58f),
            children = listOf(SplitNode.Leaf(0), subNode),
            minWeightFraction = 0.12f
        )
        return LayoutTemplate(
            id = "${HERO_TOP_PREFIX}${photoCount}_${aspectRatio.name.lowercase()}",
            displayName = "Hero Top",
            slotCount = photoCount,
            category = "auto",
            geometry = LayoutGeometry.SplitTree(root),
            defaultStyle = defaultStyleForCount(photoCount),
            preferredOrientation = LayoutOrientation.PORTRAIT
        )
    }

    private fun generateHeroLeft(photoCount: Int, aspectRatio: CollageAspectRatio): LayoutTemplate {
        val remaining = photoCount - 1
        val subCols = idealColumns(remaining, aspectRatio).coerceIn(1, remaining)
        val subNode = buildRowMajorSplitTree(
            photoCount = remaining,
            cols = subCols,
            startSlot = 1,
            idPrefix = "sub",
            staggerWeights = false
        )
        val root = SplitNode.Split(
            id = "root",
            axis = SplitAxis.HORIZONTAL,
            weights = listOf(0.42f, 0.58f),
            children = listOf(SplitNode.Leaf(0), subNode),
            minWeightFraction = 0.12f
        )
        return LayoutTemplate(
            id = "${HERO_LEFT_PREFIX}${photoCount}_${aspectRatio.name.lowercase()}",
            displayName = "Hero Left",
            slotCount = photoCount,
            category = "auto",
            geometry = LayoutGeometry.SplitTree(root),
            defaultStyle = defaultStyleForCount(photoCount),
            preferredOrientation = LayoutOrientation.LANDSCAPE
        )
    }

    private fun generateMasonry(photoCount: Int, aspectRatio: CollageAspectRatio): LayoutTemplate {
        val cols = idealColumns(photoCount, aspectRatio).coerceIn(2, photoCount)
        val root = buildRowMajorSplitTree(
            photoCount = photoCount,
            cols = cols,
            startSlot = 0,
            idPrefix = "masonry",
            staggerWeights = true
        )
        return LayoutTemplate(
            id = "${MASONRY_PREFIX}${photoCount}_${aspectRatio.name.lowercase()}",
            displayName = "Editorial",
            slotCount = photoCount,
            category = "auto",
            geometry = LayoutGeometry.SplitTree(root),
            defaultStyle = defaultStyleForCount(photoCount),
            preferredOrientation = LayoutOrientation.ANY
        )
    }

    private fun generateWithColumnBias(
        photoCount: Int,
        aspectRatio: CollageAspectRatio,
        prefix: String,
        displayName: String,
        colDelta: Int,
        orientation: LayoutOrientation
    ): LayoutTemplate {
        val cols = (idealColumns(photoCount, aspectRatio) + colDelta).coerceIn(1, photoCount)
        val root = buildRowMajorSplitTree(
            photoCount = photoCount,
            cols = cols,
            startSlot = 0,
            idPrefix = "bias",
            staggerWeights = false
        )
        return LayoutTemplate(
            id = "${prefix}${photoCount}_${aspectRatio.name.lowercase()}",
            displayName = displayName,
            slotCount = photoCount,
            category = "auto",
            geometry = LayoutGeometry.SplitTree(root),
            defaultStyle = defaultStyleForCount(photoCount),
            preferredOrientation = orientation
        )
    }

    private fun idealColumns(photoCount: Int, aspectRatio: CollageAspectRatio): Int =
        round(sqrt(photoCount.toDouble() * aspectRatio.ratio.toDouble()))
            .toInt()
            .coerceIn(1, photoCount)

    private fun buildRowMajorSplitTree(
        photoCount: Int,
        cols: Int,
        startSlot: Int,
        idPrefix: String,
        staggerWeights: Boolean
    ): SplitNode {
        val safeCols = cols.coerceIn(1, photoCount)
        val rows = ceil(photoCount.toDouble() / safeCols.toDouble()).toInt().coerceAtLeast(1)
        val basePerRow = photoCount / rows
        val remainder = photoCount % rows

        var nextSlot = startSlot
        val rowNodes = ArrayList<SplitNode>(rows)

        for (r in 0 until rows) {
            val countInRow = basePerRow + if (r < remainder) 1 else 0
            if (countInRow == 1) {
                rowNodes.add(SplitNode.Leaf(nextSlot++))
            } else {
                val cellNodes = List(countInRow) { SplitNode.Leaf(nextSlot++) }
                val cellWeights = if (staggerWeights) {
                    staggeredWeights(countInRow, rowIndex = r)
                } else {
                    List(countInRow) { 1f / countInRow }
                }
                val minFrac = minOf(0.12f, 0.4f / countInRow)
                rowNodes.add(
                    SplitNode.Split(
                        id = "${idPrefix}_row_$r",
                        axis = SplitAxis.HORIZONTAL,
                        weights = cellWeights,
                        children = cellNodes,
                        minWeightFraction = minFrac
                    )
                )
            }
        }

        return if (rowNodes.size == 1) {
            rowNodes.first()
        } else {
            val minFrac = minOf(0.12f, 0.4f / rowNodes.size)
            val rowWeights = if (staggerWeights) {
                staggeredWeights(rowNodes.size, rowIndex = 0)
            } else {
                List(rowNodes.size) { 1f / rowNodes.size }
            }
            SplitNode.Split(
                id = "${idPrefix}_root",
                axis = SplitAxis.VERTICAL,
                weights = rowWeights,
                children = rowNodes,
                minWeightFraction = minFrac
            )
        }
    }

    private fun staggeredWeights(count: Int, rowIndex: Int): List<Float> {
        if (count <= 1) return listOf(1f)
        val raw = List(count) { i ->
            val phase = (i + rowIndex) % 3
            when (phase) {
                0 -> 1.28f
                1 -> 0.86f
                else -> 1.0f
            }
        }
        val sum = raw.sum()
        return raw.map { it / sum }
    }

    private fun defaultStyleForCount(photoCount: Int): LayoutStyle {
        val gutterScale = when {
            photoCount >= 16 -> 0.008f
            photoCount >= 10 -> 0.010f
            else -> 0.012f
        }
        return LayoutStyle(
            outerMarginFactor = 0.015f,
            innerGutterFactor = gutterScale,
            cornerRadiusFactor = 0.012f
        )
    }

    private fun round(value: Double): Double = value.roundToInt().toDouble()
}
