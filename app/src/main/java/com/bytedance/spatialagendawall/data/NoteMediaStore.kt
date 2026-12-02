package com.bytedance.spatialagendawall.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.bytedance.spatialagendawall.domain.*
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Copies provider streams before publishing metadata; saved notes never depend on a temporary URI grant. */
class NoteMediaStore(private val context: Context, private val storageRoot: File = context.filesDir) {
    private val directory = File(storageRoot, "media")

    fun file(attachment: NoteAttachment): File {
        val file = File(storageRoot, attachment.relativePath).canonicalFile
        require(file.parentFile == directory.canonicalFile) { "Invalid media location" }
        return file
    }

    fun import(uri: Uri): NoteAttachment {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)?.lowercase() ?: throw IOException("Unknown media type")
        val kind = when {
            mime.startsWith("image/") -> AttachmentKind.IMAGE
            mime.startsWith("audio/") -> AttachmentKind.AUDIO
            mime.startsWith("video/") -> AttachmentKind.VIDEO
            else -> throw IOException("Unsupported media type")
        }
        var name = "Media"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) name = cursor.getString(nameIndex)?.take(160) ?: name
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex) && cursor.getLong(sizeIndex) > MAX_FILE_BYTES)
                    throw IOException("Media exceeds 100 MB")
            }
        }
        check(directory.isDirectory || directory.mkdirs()) { "Media storage unavailable" }
        val storedBytes = directory.listFiles().orEmpty().sumOf { it.length() }
        if (storedBytes >= MAX_STORAGE_BYTES) throw IOException("Media storage is full")
        val id = UUID.randomUUID()
        val temporary = File(directory, "$id.part")
        val target = File(directory, id.toString())
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open selected media")
            input.use { source -> FileOutputStream(temporary).use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_FILE_BYTES) throw IOException("Media exceeds 100 MB")
                    if (storedBytes + total > MAX_STORAGE_BYTES) throw IOException("Media storage is full")
                    output.write(buffer, 0, read)
                }
                if (total == 0L) throw IOException("Selected media is empty")
                output.fd.sync()
            } }
            var width: Int? = null
            var height: Int? = null
            var duration: Long? = null
            if (kind == AttachmentKind.IMAGE) {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temporary.path, options)
                require(options.outWidth > 0 && options.outHeight > 0) { "Unsupported image" }
                width = options.outWidth; height = options.outHeight
            } else {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(temporary.path)
                    duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    require(duration != null && duration!! > 0) { "Unsupported audio or video" }
                    if (kind == AttachmentKind.VIDEO) {
                        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()?.takeIf { it > 0 }
                        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()?.takeIf { it > 0 }
                        require(width != null && height != null) { "Unsupported video" }
                    }
                }
            }
            check(temporary.renameTo(target)) { "Cannot finish media import" }
            return NoteAttachment(id, kind, "media/$id", mime, name, duration, width, height)
        } finally { temporary.delete() }
    }

    /** Only collect files absent from every persisted note, including Trash. A grace period protects retained drafts. */
    fun collectGarbage(notes: List<SavedNote>, now: Long = System.currentTimeMillis()) {
        val referenced = notes.flatMap { it.attachments }.map { file(it).name }.toSet()
        directory.listFiles().orEmpty().filter { it.isFile && it.name !in referenced && now - it.lastModified() > DRAFT_GRACE_MILLIS }
            .forEach { it.delete() }
    }

    companion object {
        const val MAX_ATTACHMENTS = 8
        const val MAX_FILE_BYTES = 100L * 1024 * 1024
        private const val MAX_STORAGE_BYTES = 1024L * 1024 * 1024
        private const val DRAFT_GRACE_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}
