package com.bytedance.spatialagendawall.data

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bytedance.spatialagendawall.domain.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.After
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NoteMediaStoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val storageRoot = File(context.cacheDir, "isolated-media-${UUID.randomUUID()}").apply { mkdirs() }
    @After fun cleanIsolatedMedia() { storageRoot.deleteRecursively() }

    private fun importFixture(name: String, mime: String): NoteAttachment {
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "agenda-test-${UUID.randomUUID()}-$name")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })!!
        try {
            context.contentResolver.openOutputStream(uri)!!.use { output -> instrumentation.context.assets.open("media/$name").use { it.copyTo(output) } }
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return NoteMediaStore(context, storageRoot).import(uri)
        } finally { context.contentResolver.delete(uri, null, null) }
    }

    @Test fun imageAudioVideoSurviveSourceDeletionAndSnapshotRoundtrip() {
        val store = NoteMediaStore(context, storageRoot)
        val attachments = listOf(importFixture("sample.png", "image/png"), importFixture("sample.wav", "audio/wav"), importFixture("sample.mp4", "video/mp4"))
        try {
            val note = SavedNote(title = "Rich media", body = "# Heading\n**bold** and __underlined__", bodyFormat = "markdown", attachments = attachments)
            val directory = File(context.cacheDir, "media-roundtrip-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                val repository = AgendaRepository(context, directory, "media-test-${UUID.randomUUID()}")
                repository.write(listOf(note))
                val restored = repository.load().single()
                assertEquals(note, restored)
                assertNotNull(BitmapFactory.decodeFile(store.file(restored.attachments[0]).path))
                assertEquals(800, restored.attachments[0].width)
                restored.attachments.drop(1).forEach { media ->
                    assertTrue(media.durationMillis!! >= 5900)
                    val prepared = CountDownLatch(1)
                    val player = MediaPlayer()
                    try {
                        player.setOnPreparedListener { prepared.countDown() }
                        player.setDataSource(store.file(media).path); player.prepareAsync()
                        assertTrue("Local media prepares after original source deletion", prepared.await(8, TimeUnit.SECONDS))
                        assertTrue(player.duration >= 5900)
                    } finally { player.release() }
                }
            } finally { directory.deleteRecursively() }
        } finally { attachments.forEach { store.file(it).delete() } }
    }

    @Test fun corruptedImageDoesNotPublishOrLeavePartialFiles() {
        val store = NoteMediaStore(context, storageRoot)
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "bad-${UUID.randomUUID()}.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
        })!!
        try {
            context.contentResolver.openOutputStream(uri)!!.use { it.write("invalid image".toByteArray()) }
            val directory = File(storageRoot, "media")
            val before = directory.listFiles().orEmpty().map { it.name }.toSet()
            assertTrue(runCatching { store.import(uri) }.isFailure)
            assertEquals(before, directory.listFiles().orEmpty().map { it.name }.toSet())
        } finally { context.contentResolver.delete(uri, null, null) }
    }

    @Test fun garbageCollectionKeepsTrashedReferencesAndRecentDrafts() {
        val store = NoteMediaStore(context, storageRoot)
        val old = importFixture("sample.png", "image/png")
        val orphan = importFixture("sample.png", "image/png")
        val draft = importFixture("sample.png", "image/png")
        try {
            val now = System.currentTimeMillis()
            store.file(old).setLastModified(now - 8L * 24 * 60 * 60 * 1000)
            store.file(orphan).setLastModified(now - 8L * 24 * 60 * 60 * 1000)
            store.collectGarbage(listOf(SavedNote(deletedAt = 1, attachments = listOf(old))), now)
            assertTrue("Trash retains its media", store.file(old).exists())
            assertFalse("Expired orphan is collected", store.file(orphan).exists())
            assertTrue("Recent retained draft is protected", store.file(draft).exists())
        } finally { listOf(old, orphan, draft).forEach { store.file(it).delete() } }
    }
}
