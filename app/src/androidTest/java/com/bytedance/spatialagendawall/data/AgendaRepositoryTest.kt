package com.bytedance.spatialagendawall.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bytedance.spatialagendawall.domain.SavedNote
import com.bytedance.spatialagendawall.domain.NoteAttachment
import com.bytedance.spatialagendawall.domain.AttachmentKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgendaRepositoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun roundTripKeepsAllFieldsIncludingAnchorAndTrash() {
        val media = listOf(
            NoteAttachment(kind = AttachmentKind.IMAGE, relativePath = "media/photo.png", mimeType = "image/png", displayName = "Photo", width = 800, height = 600),
            NoteAttachment(kind = AttachmentKind.AUDIO, relativePath = "media/audio.m4a", mimeType = "audio/mp4", displayName = "Audio", durationMillis = 1200),
            NoteAttachment(kind = AttachmentKind.VIDEO, relativePath = "media/video.mp4", mimeType = "video/mp4", displayName = "Video", durationMillis = 2400))
        val n = SavedNote(attachments = media, title = "保存", body = "Note", anchorUuid = UUID.randomUUID(), offsetX = .2f,
            offsetY = -.5f, myDay = "2026-12-01", completed = true, completedAt = 10, deletedAt = 20, tags = "tag", priority = "high")
        assertEquals(n, NoteCodec.decode(n.uuid, NoteCodec.encode(n)))
        assertNull(NoteCodec.decode(n.uuid, "{broken"))
    }

    @Test fun migrationSeparatesDraftAndLegacyAnchor() {
        val id = UUID.randomUUID()
        val legacy = NoteCodec.decode(id, "{\"title\":\"old\",\"priority\":\"高\",\"offsetX\":0.2}")!!
        assertEquals(id, legacy.anchorUuid); assertEquals("high", legacy.priority); assertEquals(.2f, legacy.offsetX)
        val draft = SavedNote(uuid = id, title = "draft")
        assertNull(NoteCodec.decode(id, NoteCodec.encode(draft))!!.anchorUuid)
        assertEquals("plain text", NoteCodec.decode(id, "plain text")!!.body)
    }

    @Test fun atomicSnapshotRestoresAfterInterruptedWrite() {
        val dir = File(context.cacheDir, "agenda-test-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val store = AgendaRepository(context, dir, "isolated-test-${UUID.randomUUID()}")
            val n = SavedNote(title = "original")
            store.write(listOf(n))
            val atomic = android.util.AtomicFile(File(dir, "agenda-v2.json"))
            val stream = atomic.startWrite(); stream.write("{incomplete".toByteArray()); atomic.failWrite(stream)
            assertEquals(listOf(n), store.load())
            store.write(listOf(n.copy(title = "updated")))
            assertEquals("updated", AgendaRepository(context, dir).load().single().title)
        } finally { dir.deleteRecursively() }
    }

    @Test fun legacyPreferencesArePreservedAfterMigration() {
        val dir = File(context.cacheDir, "agenda-test-${UUID.randomUUID()}").apply { mkdirs() }
        val name = "isolated-test-${UUID.randomUUID()}"; val prefs = context.getSharedPreferences(name, 0)
        val id = UUID.randomUUID(); prefs.edit().putString("note_$id", "legacy content").commit()
        try {
            val store = AgendaRepository(context, dir, name)
            val old = store.load().single(); store.write(listOf(old.copy(title = "migrated")))
            assertEquals("migrated", store.load().single().title)
            assertEquals("legacy content", prefs.getString("note_$id", null))
        } finally { dir.deleteRecursively(); prefs.edit().clear().commit() }
    }
}
