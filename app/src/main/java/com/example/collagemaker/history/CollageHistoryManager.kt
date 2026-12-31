package com.example.collagemaker.history

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded Undo/Redo history manager supporting:
 * - Discrete edits (`commitDiscrete`)
 * - Continuous gesture transactions (`beginTransaction` -> `updateInTransaction` -> `commitTransaction` / `rollbackTransaction`)
 * - Out-of-band metadata rewriting (`syncSystemMetadata`) across current, anchor, undo, and redo entries
 */
class CollageHistoryManager<T>(
    initialState: T,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()
    private var transactionAnchor: T? = null

    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<T> = _state.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val _isInTransaction = MutableStateFlow(false)
    val isInTransaction: StateFlow<Boolean> = _isInTransaction.asStateFlow()

    val current: T
        get() = _state.value

    val isInGestureTransaction: Boolean
        get() = transactionAnchor != null

    val undoCount: Int
        get() = undoStack.size

    val redoCount: Int
        get() = redoStack.size

    @Synchronized
    fun reset(newInitialState: T) {
        undoStack.clear()
        redoStack.clear()
        transactionAnchor = null
        _state.value = newInitialState
        publishFlags()
    }

    @Synchronized
    fun commitDiscrete(transform: (T) -> T) {
        if (transactionAnchor != null) {
            commitTransaction()
        }
        val prev = _state.value
        val next = transform(prev)
        if (next == prev) return

        pushUndo(prev)
        redoStack.clear()
        _state.value = next
        publishFlags()
    }

    @Synchronized
    fun beginTransaction() {
        if (transactionAnchor != null) return
        transactionAnchor = _state.value
        _isInTransaction.value = true
    }

    @Synchronized
    fun updateInTransaction(transform: (T) -> T) {
        if (transactionAnchor == null) {
            beginTransaction()
        }
        val prev = _state.value
        val next = transform(prev)
        if (next != prev) {
            _state.value = next
        }
    }

    @Synchronized
    fun commitTransaction() {
        val anchor = transactionAnchor ?: return
        transactionAnchor = null
        val currentState = _state.value
        if (currentState != anchor) {
            pushUndo(anchor)
            redoStack.clear()
        }
        publishFlags()
    }

    @Synchronized
    fun rollbackTransaction() {
        val anchor = transactionAnchor ?: return
        transactionAnchor = null
        _state.value = anchor
        publishFlags()
    }

    @Synchronized
    fun undo(): Boolean {
        if (transactionAnchor != null) {
            rollbackTransaction()
            return true
        }
        if (undoStack.isEmpty()) return false
        val previous = undoStack.removeLast()
        redoStack.addLast(_state.value)
        trimToMax(redoStack)
        _state.value = previous
        publishFlags()
        return true
    }

    @Synchronized
    fun redo(): Boolean {
        if (transactionAnchor != null) {
            commitTransaction()
        }
        if (redoStack.isEmpty()) return false
        val next = redoStack.removeLast()
        pushUndo(_state.value)
        _state.value = next
        publishFlags()
        return true
    }

    /**
     * Rewrites non-editorial system metadata (such as durable `localFilePath` / `assetHash`)
     * across the current document, active transaction anchor, and both undo/redo stacks
     * without altering history depth or emitting an undo entry.
     */
    @Synchronized
    fun syncSystemMetadata(transform: (T) -> T) {
        val mappedUndo = undoStack.map(transform)
        undoStack.clear()
        undoStack.addAll(mappedUndo)

        val mappedRedo = redoStack.map(transform)
        redoStack.clear()
        redoStack.addAll(mappedRedo)

        transactionAnchor = transactionAnchor?.let(transform)
        _state.value = transform(_state.value)
    }

    private fun pushUndo(entry: T) {
        undoStack.addLast(entry)
        trimToMax(undoStack)
    }

    private fun trimToMax(deque: ArrayDeque<T>) {
        while (deque.size > maxEntries) {
            deque.removeFirst()
        }
    }

    private fun publishFlags() {
        _canUndo.value = undoStack.isNotEmpty() || transactionAnchor != null
        _canRedo.value = redoStack.isNotEmpty()
        _isInTransaction.value = transactionAnchor != null
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 50
    }
}
