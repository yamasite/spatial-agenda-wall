package com.bytedance.spatialagendawall.domain

import com.bytedance.spatialagendawall.data.AgendaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.UUID

class AgendaTest {
    private val today = "2026-12-01"
    private class MemoryStore(var value: List<SavedNote> = emptyList()) : AgendaStore {
        var fail = false
        override fun load() = value
        override fun write(notes: List<SavedNote>) { if (fail) throw IOException("disk full"); value = notes }
    }

    @Test fun strictCalendarDatesIncludeLeapYears() {
        listOf("", "2024-02-29", "2026-12-31").forEach { assertTrue(it, validDueDate(it)) }
        listOf("2026-02-29", "2026-13-01", "2026-04-31", "2026-2-01", "2026-00-01", "anything").forEach { assertFalse(it, validDueDate(it)) }
    }

    @Test fun editingPreservesIdentityAnchorOffsetsAndCompletion() {
        val media = NoteAttachment(kind = AttachmentKind.IMAGE, relativePath = "media/photo.png", mimeType = "image/png", displayName = "Photo")
        val old = SavedNote(attachments = listOf(media), title = "old", body = "old", anchorUuid = UUID.randomUUID(), offsetX = .2f, offsetY = -.1f,
            offsetZ = .03f, completed = true, completedAt = 42, myDay = today, createdAt = 10)
        val edited = NoteDraft.from(old).copy(title = "new").toNote(old, "Untitled", 99)
        assertEquals(old.attachments, edited.attachments)
        assertEquals(old.uuid, edited.uuid); assertEquals(old.anchorUuid, edited.anchorUuid)
        assertEquals(old.offsetX, edited.offsetX); assertEquals(old.offsetY, edited.offsetY); assertEquals(old.offsetZ, edited.offsetZ)
        assertEquals(10L, edited.createdAt); assertEquals(42L, edited.completedAt); assertTrue(edited.completed)
        assertEquals(today, edited.myDay); assertEquals(99L, edited.updatedAt)
    }

    @Test fun titleOnlyTasksAreValidAndTagsNormalize() {
        val draft = NoteDraft(title = " Read ", tags = "home， home, study, ")
        assertNull(draft.error(emptyList()))
        val note = draft.toNote(null, "Untitled", 100)
        assertEquals("Read", note.body); assertEquals("home, study", note.tags)
        assertEquals(SaveError.EMPTY, NoteDraft().error(emptyList()))
    }

    @Test fun fullCapacityAllowsEditsButRejectsCreation() {
        val notes = (1..MAX_NOTES).map { SavedNote(title = "$it") }
        assertEquals(SaveError.LIMIT, NoteDraft(title = "extra").error(notes))
        assertNull(NoteDraft.from(notes.last()).error(notes))
        assertNull(NoteDraft(title = "new").error(notes.dropLast(1)))
    }

    @Test fun filteringIncludesAllFortyRecordsAndResetsMyDayWithoutLosingTasks() {
        val notes = (1..40).map { SavedNote(title = "task $it", myDay = today) }
        assertEquals(40, selectNotes(notes, AgendaFilter.ALL, "", today).size)
        assertEquals(40, selectNotes(notes, AgendaFilter.MY_DAY, "", today).size)
        assertTrue(selectNotes(notes, AgendaFilter.MY_DAY, "", "2026-12-02").isEmpty())
        assertEquals(40, selectNotes(notes, AgendaFilter.ALL, "", "2026-12-02").size)
    }

    @Test fun overdueSearchAndCompletedAreDistinct() {
        val late = SavedNote(title = "Review", dueDate = "2026-11-30", tags = "Work", priority = "high")
        val done = late.copy(uuid = UUID.randomUUID(), completed = true)
        val due = late.copy(uuid = UUID.randomUUID(), dueDate = today)
        val bad = late.copy(uuid = UUID.randomUUID(), dueDate = "2026-02-31")
        assertEquals(listOf(late), selectNotes(listOf(late, done, due, bad), AgendaFilter.OVERDUE, " work ", today))
        assertEquals(listOf(done), selectNotes(listOf(late, done), AgendaFilter.COMPLETED, "review", today))
        assertEquals(listOf(due), selectNotes(listOf(due, done), AgendaFilter.TODAY, "", today))
    }

    @Test fun failedCommitDoesNotPublishUnpersistedState() = runBlocking {
        val store = MemoryStore(); val controller = AgendaController(store, Dispatchers.Unconfined)
        controller.load(); val note = controller.save(NoteDraft(title = "kept"), "Untitled")
        store.fail = true
        try { controller.change(note.uuid) { it.copy(title = "lost") }; fail("must fail") } catch (_: IOException) { }
        assertEquals("kept", controller.notes.value.single().title)
        assertEquals(controller.notes.value, store.value)
    }

    @Test fun concurrentMutationsDoNotLoseRecords() = runBlocking {
        val store = MemoryStore(); val controller = AgendaController(store, Dispatchers.Unconfined)
        (1..20).map { async { controller.save(NoteDraft(title = "Task $it"), "Untitled") } }.awaitAll()
        assertEquals(20, controller.notes.value.size)
        assertEquals(20, controller.notes.value.map { it.uuid }.distinct().size)
    }

    @Test fun trashSurvivesReloadAndRestoreChecksCapacity() = runBlocking {
        val store = MemoryStore(); val controller = AgendaController(store, Dispatchers.Unconfined)
        val note = controller.save(NoteDraft(title = "restore me"), "Untitled")
        controller.change(note.uuid) { it.copy(deletedAt = 12) }
        val reloaded = AgendaController(store, Dispatchers.Unconfined); reloaded.load()
        assertEquals(note.uuid, selectNotes(reloaded.notes.value, AgendaFilter.TRASH, "", today).single().uuid)
        repeat(40) { reloaded.save(NoteDraft(title = "fill"), "Untitled") }
        try { reloaded.change(note.uuid) { it.copy(deletedAt = 0) }; fail("capacity must apply to restore") }
        catch (e: ValidationException) { assertEquals(SaveError.LIMIT, e.reason) }
        assertEquals(12L, reloaded.notes.value.first { it.uuid == note.uuid }.deletedAt)
    }

    @Test fun attachmentPathsCannotEscapePrivateStorage() {
        listOf("../photo.png", "/sdcard/photo.png", "media/../photo.png", "media//photo.png").forEach { path ->
            try { NoteAttachment(kind = AttachmentKind.IMAGE, relativePath = path, mimeType = "image/png", displayName = "photo"); fail(path) }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun permanentlyDeletingActiveTaskIsRejected() = runBlocking {
        val controller = AgendaController(MemoryStore(), Dispatchers.Unconfined)
        val note = controller.save(NoteDraft(title = "active"), "Untitled")
        try { controller.removePermanently(note.uuid); fail("must be trashed first") } catch (_: IllegalArgumentException) { }
        assertEquals(1, controller.notes.value.size)
    }
}
