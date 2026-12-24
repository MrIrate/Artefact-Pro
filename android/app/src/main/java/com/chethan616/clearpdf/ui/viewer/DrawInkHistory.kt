package com.chethan616.clearpdf.ui.viewer

internal class DrawInkHistory<T>(private val onChange: () -> Unit = {}) {
    private data class Edit<T>(
        val added: T? = null,
        val before: List<T>? = null,
        val after: List<T>? = null,
        val documentEdit: Boolean = false,
    )

    private val undone = mutableListOf<Edit<T>>()
    private val redone = mutableListOf<Edit<T>>()

    val canUndo: Boolean get() = undone.isNotEmpty()
    val canRedo: Boolean get() = redone.isNotEmpty()

    fun recordAdded(item: T) {
        undone.add(Edit(added = item))
        redone.clear()
        onChange()
    }

    fun recordErase(before: List<T>, after: List<T>, documentEdit: Boolean) {
        if (before == after && !documentEdit) return
        undone.add(Edit(before = before.toList(), after = after.toList(), documentEdit = documentEdit))
        redone.clear()
        onChange()
    }

    fun undo(current: MutableList<T>, undoDocumentEdit: () -> Unit) {
        val edit = undone.removeLastOrNull() ?: return
        if (edit.added != null) current.remove(edit.added)
        else edit.before?.let { current.replaceWith(it) }
        if (edit.documentEdit) undoDocumentEdit()
        redone.add(edit)
        onChange()
    }

    fun redo(current: MutableList<T>, redoDocumentEdit: () -> Unit) {
        val edit = redone.removeLastOrNull() ?: return
        if (edit.added != null) current.add(edit.added)
        else edit.after?.let { current.replaceWith(it) }
        if (edit.documentEdit) redoDocumentEdit()
        undone.add(edit)
        onChange()
    }

    fun clear() {
        undone.clear()
        redone.clear()
        onChange()
    }

    private fun MutableList<T>.replaceWith(items: List<T>) {
        clear()
        addAll(items)
    }
}
