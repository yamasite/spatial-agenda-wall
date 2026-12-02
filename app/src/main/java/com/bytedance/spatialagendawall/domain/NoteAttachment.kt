package com.bytedance.spatialagendawall.domain

import java.util.UUID

/** Media files belong to app-private storage; metadata belongs to a note's atomic snapshot. */
enum class AttachmentKind { IMAGE, AUDIO, VIDEO }

data class NoteAttachment(
    val id: UUID = UUID.randomUUID(),
    val kind: AttachmentKind,
    val relativePath: String,
    val mimeType: String,
    val displayName: String,
    val durationMillis: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    init {
        require(relativePath.isNotBlank() && !relativePath.startsWith('/') && '\\' !in relativePath &&
            relativePath.split('/').none { it == ".." || it == "." || it.isEmpty() }) { "Attachment path must stay inside app-private media storage" }
        require(mimeType.startsWith(when (kind) { AttachmentKind.IMAGE -> "image/"; AttachmentKind.AUDIO -> "audio/"; AttachmentKind.VIDEO -> "video/" }))
        require(durationMillis == null || durationMillis >= 0)
        require(width == null || width > 0)
        require(height == null || height > 0)
    }
}
