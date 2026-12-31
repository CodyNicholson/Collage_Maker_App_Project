package com.example.collagemaker.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class LayoutAssetValidationTest {

    private val repository = LayoutTemplateRepository(assetManager = null)

    private fun discoverLayoutJsonFiles(): List<File> {
        val resourceUrl = requireNotNull(javaClass.classLoader?.getResource("layouts")) {
            "layouts resource directory not found on test classpath"
        }
        val rootDir = File(resourceUrl.toURI())
        assertTrue(rootDir.exists() && rootDir.isDirectory, "layouts directory missing: $rootDir")
        return rootDir.walkTopDown()
            .filter { it.isFile && it.extension == "json" }
            .sortedBy { it.path }
            .toList()
    }

    @Test
    fun allCuratedLayoutAssetsAreValid() {
        val files = discoverLayoutJsonFiles()
        assertTrue(files.size >= 38, "Expected at least 38 curated layout assets, found ${files.size}")

        val seenTemplateIds = mutableSetOf<String>()
        val maxBorderStyle = LayoutStyle(
            outerMarginFactor = LayoutStyle.MAX_OUTER_MARGIN_FACTOR,
            innerGutterFactor = LayoutStyle.MAX_INNER_GUTTER_FACTOR,
            cornerRadiusFactor = LayoutStyle.MAX_CORNER_RADIUS_FACTOR
        )
        val testRatios = listOf(
            CollageAspectRatio.PHONE_9_20,
            CollageAspectRatio.STORY_9_16,
            CollageAspectRatio.SQUARE,
            CollageAspectRatio.WIDE_16_9,
            CollageAspectRatio.CINEMA_21_9
        )

        for (file in files) {
            val template = repository.parseTemplate(file.readText())
            assertTrue(
                seenTemplateIds.add(template.id),
                "Duplicate template id '${template.id}' in ${file.name}"
            )
            assertTrue(template.slotCount >= 2, "Template ${template.id} must have >= 2 slots")

            val slotIndices = mutableListOf<Int>()
            val splitIds = mutableSetOf<String>()

            when (val geometry = template.geometry) {
                is LayoutGeometry.SplitTree -> {
                    validateSplitNode(template.id, geometry.root, slotIndices, splitIds)
                }

                is LayoutGeometry.PolygonSet -> {
                    for (cell in geometry.cells) {
                        slotIndices.add(cell.slotIndex)
                        assertTrue(
                            cell.vertices.size >= 3,
                            "Polygon slot ${cell.slotIndex} in ${template.id} needs >= 3 vertices"
                        )
                        cell.vertices.forEach { v ->
                            assertTrue(
                                v.x in 0f..1f && v.y in 0f..1f,
                                "Out-of-bounds vertex $v in ${template.id} slot ${cell.slotIndex}"
                            )
                        }
                        val shoelace = CollageLayoutResolver.shoelaceSignedSum(cell.vertices)
                        assertTrue(
                            shoelace < 0f,
                            "Polygon slot ${cell.slotIndex} in ${template.id} must be clockwise in Y-down " +
                                "(negative shoelace sum), got $shoelace"
                        )
                    }
                }
            }

            assertEquals(
                (0 until template.slotCount).toList(),
                slotIndices.sorted(),
                "Template ${template.id} must cover exactly 0..${template.slotCount - 1}"
            )

            // Verify non-collapsing cell bounds under worst-case aspect ratios and max borders
            for (aspect in testRatios) {
                val (w, h) = aspect.dimensionsForLongEdge(1080)
                val resolved = CollageLayoutResolver.resolve(
                    template = template,
                    canvasWidth = w.toFloat(),
                    canvasHeight = h.toFloat(),
                    style = maxBorderStyle
                )
                assertEquals(template.slotCount, resolved.cells.size, "${template.id} cell count mismatch")
                if (template.geometry is LayoutGeometry.PolygonSet) {
                    assertTrue(
                        resolved.polygonEdges.isNotEmpty(),
                        "Polygon template ${template.id} should expose shared draggable edges"
                    )
                }
                for (cell in resolved.cells) {
                    assertTrue(
                        cell.bounds.width > 10f && cell.bounds.height > 10f,
                        "Collapsed cell ${cell.slotIndex} in ${template.id} at ${aspect.label}: ${cell.bounds}"
                    )
                    assertTrue(
                        cell.bounds.left >= -1f && cell.bounds.top >= -1f &&
                            cell.bounds.right <= w + 1f && cell.bounds.bottom <= h + 1f,
                        "Cell ${cell.slotIndex} in ${template.id} escaped canvas (${w}x$h): ${cell.bounds}"
                    )
                }
            }
        }
    }

    @Test
    fun autoGridVariantsValidForCounts2To25AcrossAll10Ratios() {
        val maxBorderStyle = LayoutStyle(
            outerMarginFactor = LayoutStyle.MAX_OUTER_MARGIN_FACTOR,
            innerGutterFactor = LayoutStyle.MAX_INNER_GUTTER_FACTOR,
            cornerRadiusFactor = LayoutStyle.MAX_CORNER_RADIUS_FACTOR
        )

        for (count in 2..25) {
            for (aspect in CollageAspectRatio.entries) {
                val variants = AutoGridGenerator.generateVariants(count, aspect)
                assertTrue(variants.isNotEmpty(), "No auto variants for count=$count aspect=${aspect.label}")

                for (template in variants) {
                    assertEquals(count, template.slotCount)

                    val resolvedById = AutoGridGenerator.resolveByAutoId(template.id, count, aspect)
                    assertEquals(template.id, resolvedById?.id, "resolveByAutoId failed for ${template.id}")

                    val slots = mutableListOf<Int>()
                    val splitIds = mutableSetOf<String>()
                    val tree = template.geometry as LayoutGeometry.SplitTree
                    validateSplitNode(template.id, tree.root, slots, splitIds)
                    assertEquals(
                        (0 until count).toList(),
                        slots.sorted(),
                        "Auto variant ${template.id} slot coverage failed for $count @ ${aspect.label}"
                    )

                    val (w, h) = aspect.dimensionsForLongEdge(2400)
                    val resolved = CollageLayoutResolver.resolve(
                        template = template,
                        canvasWidth = w.toFloat(),
                        canvasHeight = h.toFloat(),
                        style = maxBorderStyle
                    )
                    assertEquals(count, resolved.cells.size)
                    for (cell in resolved.cells) {
                        assertTrue(
                            cell.bounds.width > 10f && cell.bounds.height > 10f,
                            "Auto variant ${template.id} collapsed cell ${cell.slotIndex} for $count @ ${aspect.label}: ${cell.bounds}"
                        )
                    }
                }
            }
        }
    }

    @Test
    fun polygonEdgeDraggingResizesSafelyUnderExtremeDeltas() {
        val files = discoverLayoutJsonFiles()
        val polyTemplates = files
            .map { repository.parseTemplate(it.readText()) }
            .filter { it.geometry is LayoutGeometry.PolygonSet }

        assertTrue(polyTemplates.size >= 9, "Expected >= 9 polygon templates, got ${polyTemplates.size}")

        val extremeDeltas = listOf(
            0.2f to 0f,
            -0.2f to 0f,
            0f to 0.2f,
            0f to -0.2f,
            0.8f to 0.8f,
            -0.8f to -0.8f
        )

        for (template in polyTemplates) {
            val resolved = CollageLayoutResolver.resolve(template, 1080f, 1350f, template.defaultStyle)
            assertTrue(resolved.polygonEdges.isNotEmpty(), "${template.id} must have draggable polygon edges")

            for (edge in resolved.polygonEdges) {
                for ((dx, dy) in extremeDeltas) {
                    val overrides = CollageLayoutResolver.adjustPolygonEdge(
                        template = template,
                        startOverrides = emptyMap(),
                        handle = edge,
                        deltaNormX = dx,
                        deltaNormY = dy,
                        canvasWidth = 1080f,
                        canvasHeight = 1350f,
                        style = template.defaultStyle
                    )
                    val after = CollageLayoutResolver.resolve(
                        template = template,
                        canvasWidth = 1080f,
                        canvasHeight = 1350f,
                        style = template.defaultStyle,
                        polygonVertexOverrides = overrides
                    )
                    for (cell in after.cells) {
                        val poly = cell.shape as CellShape.RoundedPolygonShape
                        assertTrue(
                            CollageLayoutResolver.shoelaceSignedSum(poly.vertices) < 0f,
                            "Polygon inverted after dragging edge ${edge.edgeId} by ($dx,$dy) in ${template.id}"
                        )
                        assertTrue(
                            cell.bounds.width > 10f && cell.bounds.height > 10f,
                            "Polygon collapsed after dragging edge ${edge.edgeId} by ($dx,$dy) in ${template.id}"
                        )
                    }
                }
            }
        }
    }

    @Test
    fun splitTreeDividerAdjustmentRespectsMinWeightAndSum() {
        val weights = listOf(0.33f, 0.34f, 0.33f)
        val adjusted = CollageLayoutResolver.adjustDividerWeights(
            currentWeights = weights,
            dividerIndex = 0,
            deltaFraction = 0.5f,
            minWeightFraction = 0.12f
        )
        assertEquals(1f, adjusted.sum(), 1e-4f)
        assertTrue(adjusted[0] >= 0.12f - 1e-4f)
        assertTrue(adjusted[1] >= 0.12f - 1e-4f)
        assertEquals(0.33f, adjusted[2], 1e-4f)

        val snapped = CollageLayoutResolver.adjustDividerWeightsWithSnap(
            currentWeights = listOf(0.45f, 0.55f),
            dividerIndex = 0,
            deltaFraction = 0.042f,
            minWeightFraction = 0.12f,
            enableSnap = true
        )
        assertTrue(snapped.snappedToEqual)
        assertEquals(0.5f, snapped.weights[0], 1e-5f)
        assertEquals(0.5f, snapped.weights[1], 1e-5f)
    }

    private fun validateSplitNode(
        templateId: String,
        node: SplitNode,
        slotIndices: MutableList<Int>,
        splitIds: MutableSet<String>
    ) {
        when (node) {
            is SplitNode.Leaf -> slotIndices.add(node.slotIndex)
            is SplitNode.Split -> {
                assertTrue(
                    splitIds.add(node.id),
                    "Duplicate Split.id '${node.id}' in $templateId"
                )
                assertTrue(node.children.size >= 2, "Split '${node.id}' in $templateId must have >= 2 children")
                assertEquals(
                    node.children.size,
                    node.weights.size,
                    "Split '${node.id}' in $templateId weights count mismatch"
                )
                val sum = node.weights.sum()
                assertTrue(sum > 0f && sum.isFinite(), "Split '${node.id}' in $templateId has invalid weight sum $sum")
                val normWeights = node.weights.map { it / sum }
                for (i in 0 until normWeights.lastIndex) {
                    val pairSum = normWeights[i] + normWeights[i + 1]
                    assertTrue(
                        2f * node.minWeightFraction <= pairSum + 1e-4f,
                        "Split '${node.id}' in $templateId violates 2*minWeightFraction (${2f * node.minWeightFraction}) <= pairSum ($pairSum)"
                    )
                }
                node.children.forEach { child ->
                    validateSplitNode(templateId, child, slotIndices, splitIds)
                }
            }
        }
    }
}
