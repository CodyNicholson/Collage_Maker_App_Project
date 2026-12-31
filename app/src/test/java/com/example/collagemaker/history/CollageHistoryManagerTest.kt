package com.example.collagemaker.history

import com.example.collagemaker.canvas.CellTransform
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CollageHistoryManagerTest {

    private fun sampleDoc(
        uri: String = "content://media/picker/1",
        localPath: String? = null,
        scale: Float = 1f
    ): CollageDocument = CollageDocument(
        templateId = "grid_2_editorial_stack",
        slotMedia = listOf(
            SlotMedia(sourceUri = uri, localFilePath = localPath),
            SlotMedia(sourceUri = "content://media/picker/2")
        ),
        cellTransforms = mapOf(0 to CellTransform(scale = scale))
    )

    @Test
    fun discreteEditsUndoRedoAndClearRedoOnNewCommit() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f))
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 2f))) }
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 3f))) }

        assertEquals(3f, manager.current.transformFor(0).scale)
        assertTrue(manager.undo())
        assertEquals(2f, manager.current.transformFor(0).scale)
        assertTrue(manager.undo())
        assertEquals(1f, manager.current.transformFor(0).scale)
        assertFalse(manager.undo())

        assertTrue(manager.redo())
        assertEquals(2f, manager.current.transformFor(0).scale)

        // New edit clears redo stack
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 4f))) }
        assertFalse(manager.canRedo.value)
        assertEquals(4f, manager.current.transformFor(0).scale)
    }

    @Test
    fun boundedRingBufferEvictsOldestEntriesAt50() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f), maxEntries = 50)
        repeat(75) { i ->
            manager.commitDiscrete {
                it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 1f + (i + 1) * 0.05f)))
            }
        }
        assertEquals(50, manager.undoCount)

        var undos = 0
        while (manager.undo()) undos++
        assertEquals(50, undos)
        // Oldest retained anchor is edit #25 (scale = 1 + 25 * 0.05 = 2.25)
        assertEquals(2.25f, manager.current.transformFor(0).scale, 1e-4f)
    }

    @Test
    fun coalesces120FrameGestureIntoSingleUndoEntry() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f))
        manager.beginTransaction()
        assertTrue(manager.isInGestureTransaction)

        repeat(120) { frame ->
            manager.updateInTransaction {
                it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 1f + (frame + 1) * 0.02f)))
            }
        }
        assertEquals(0, manager.undoCount)
        manager.commitTransaction()

        assertFalse(manager.isInGestureTransaction)
        assertEquals(1, manager.undoCount)
        assertEquals(3.4f, manager.current.transformFor(0).scale, 1e-4f)

        assertTrue(manager.undo())
        assertEquals(1f, manager.current.transformFor(0).scale, 1e-4f)
    }

    @Test
    fun noOpDiscreteAndNoOpTransactionDoNotPushUndo() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f))
        manager.commitDiscrete { it }
        assertEquals(0, manager.undoCount)

        manager.beginTransaction()
        manager.updateInTransaction { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 2.5f))) }
        manager.updateInTransaction { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 1f))) }
        manager.commitTransaction()
        assertEquals(0, manager.undoCount)
    }

    @Test
    fun rollbackTransactionRestoresAnchorWithoutUndoEntry() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f))
        manager.beginTransaction()
        manager.updateInTransaction { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 3.2f))) }
        manager.rollbackTransaction()

        assertFalse(manager.isInGestureTransaction)
        assertEquals(1f, manager.current.transformFor(0).scale)
        assertEquals(0, manager.undoCount)
    }

    @Test
    fun midTransactionDiscreteEditSealsTransactionCleanly() {
        val manager = CollageHistoryManager(sampleDoc(scale = 1f))
        manager.beginTransaction()
        manager.updateInTransaction { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 2f))) }

        // Interrupted by a discrete edit before commitTransaction()
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 4f))) }

        assertFalse(manager.isInGestureTransaction)
        assertEquals(2, manager.undoCount)
        assertEquals(4f, manager.current.transformFor(0).scale)

        manager.undo()
        assertEquals(2f, manager.current.transformFor(0).scale)
        manager.undo()
        assertEquals(1f, manager.current.transformFor(0).scale)
    }

    @Test
    fun syncSystemMetadataRewritesAllStacksWithoutChangingDepth() {
        val manager = CollageHistoryManager(sampleDoc(localPath = null, scale = 1f))
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 2f))) }
        manager.commitDiscrete { it.copy(cellTransforms = mapOf(0 to CellTransform(scale = 3f))) }
        manager.undo() // current=2, undo=[1], redo=[3]

        val updates = mapOf(
            "content://media/picker/1" to SlotMedia(
                sourceUri = "content://media/picker/1",
                localFilePath = "/files/draft_media/abc.img",
                assetHash = "abc"
            )
        )
        manager.syncSystemMetadata { it.withUpdatedMedia(updates) }

        assertEquals(1, manager.undoCount)
        assertEquals(1, manager.redoCount)
        assertEquals("/files/draft_media/abc.img", manager.current.slotMedia[0].localFilePath)

        manager.undo()
        assertEquals("/files/draft_media/abc.img", manager.current.slotMedia[0].localFilePath)

        manager.redo()
        manager.redo()
        assertEquals("/files/draft_media/abc.img", manager.current.slotMedia[0].localFilePath)
    }
}
