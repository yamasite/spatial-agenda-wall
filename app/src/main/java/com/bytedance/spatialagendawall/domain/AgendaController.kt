package com.bytedance.spatialagendawall.domain

import com.bytedance.spatialagendawall.data.AgendaStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Serializes all mutations. UI sees a candidate only after the storage commit succeeds. */
class AgendaController(private val store: AgendaStore, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val mutex = Mutex()
    private val mutableNotes = MutableStateFlow<List<SavedNote>>(emptyList())
    val notes = mutableNotes.asStateFlow()

    suspend fun load() = mutex.withLock { mutableNotes.value = withContext(io) { store.load() } }

    suspend fun save(draft: NoteDraft, fallbackTitle: String): SavedNote = mutex.withLock {
        draft.error(mutableNotes.value)?.let { throw ValidationException(it) }
        val old = mutableNotes.value.firstOrNull { it.uuid == draft.id }
        val saved = draft.toNote(old, fallbackTitle, System.currentTimeMillis())
        persist(mutableNotes.value.filterNot { it.uuid == saved.uuid } + saved)
        saved
    }

    suspend fun change(id: UUID, transform: (SavedNote) -> SavedNote): SavedNote = mutex.withLock {
        val old = mutableNotes.value.firstOrNull { it.uuid == id } ?: throw ValidationException(SaveError.MISSING)
        val changed = transform(old).copy(updatedAt = System.currentTimeMillis())
        require(changed.uuid == old.uuid) { "Task identity must remain stable" }
        if (old.deletedAt > 0 && changed.deletedAt == 0L && mutableNotes.value.count { it.deletedAt == 0L } >= MAX_NOTES)
            throw ValidationException(SaveError.LIMIT)
        persist(mutableNotes.value.map { if (it.uuid == id) changed else it })
        changed
    }

    suspend fun removePermanently(id: UUID) = mutex.withLock {
        val note = mutableNotes.value.firstOrNull { it.uuid == id } ?: return@withLock
        require(note.deletedAt > 0) { "Only trashed tasks can be permanently removed" }
        persist(mutableNotes.value.filterNot { it.uuid == id })
    }

    private suspend fun persist(candidate: List<SavedNote>) {
        withContext(io) { store.write(candidate) }
        mutableNotes.value = candidate
    }
}

class ValidationException(val reason: SaveError) : IllegalArgumentException(reason.name)
