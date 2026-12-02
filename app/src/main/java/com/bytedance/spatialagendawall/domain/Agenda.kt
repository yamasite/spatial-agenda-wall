package com.bytedance.spatialagendawall.domain

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

const val MAX_NOTES = 40

data class SavedNote(
    val uuid: UUID = UUID.randomUUID(),
    val title: String = "",
    val body: String = "",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val highlight: Boolean = false,
    val checklist: Boolean = false,
    val completed: Boolean = false,
    val tags: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val offsetZ: Float = 0f,
    val dueDate: String = "",
    val priority: String = "normal",
    val anchorUuid: UUID? = null,
    val myDay: String = "",
    val completedAt: Long = 0,
    val deletedAt: Long = 0,
    val attachments: List<NoteAttachment> = emptyList(),
    val bodyFormat: String = "plain",
)

enum class AgendaFilter { MY_DAY, ALL, TODAY, OVERDUE, PRIORITY, COMPLETED, TRASH }
enum class SaveError { EMPTY, DATE, LIMIT, MISSING, ATTACHMENTS }

data class NoteDraft(
    val id: UUID? = null,
    val title: String = "",
    val body: String = "",
    val dueDate: String = "",
    val priority: String = "normal",
    val tags: String = "",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val highlight: Boolean = false,
    val checklist: Boolean = false,
    val attachments: List<NoteAttachment>? = null,
    val bodyFormat: String = "plain",
) {
    fun error(notes: List<SavedNote>): SaveError? = when {
        title.isBlank() && body.isBlank() && attachments.isNullOrEmpty() -> SaveError.EMPTY
        attachments.orEmpty().size > 8 -> SaveError.ATTACHMENTS
        !validDueDate(dueDate.trim()) -> SaveError.DATE
        id != null && notes.none { it.uuid == id && it.deletedAt == 0L } -> SaveError.MISSING
        id == null && notes.count { it.deletedAt == 0L } >= MAX_NOTES -> SaveError.LIMIT
        else -> null
    }

    fun toNote(old: SavedNote?, fallbackTitle: String, now: Long): SavedNote =
        (old ?: SavedNote(createdAt = now)).copy(
            title = title.trim().ifBlank { fallbackTitle },
            body = body.trim().ifBlank { title.trim() },
            dueDate = dueDate.trim(), priority = normalizePriority(priority),
            tags = tags.split(',', '，').map(String::trim).filter(String::isNotBlank).distinct().joinToString(", "),
            bold = bold, italic = italic, highlight = highlight, checklist = checklist, updatedAt = now,
            attachments = attachments ?: old?.attachments.orEmpty(), bodyFormat = bodyFormat,
        )

    companion object {
        fun from(note: SavedNote) = NoteDraft(note.uuid, note.title, note.body, note.dueDate,
            note.priority, note.tags, note.bold, note.italic, note.highlight, note.checklist, note.attachments, note.bodyFormat)
    }
}

fun validDueDate(value: String): Boolean {
    if (value.isBlank()) return true
    if (!Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(value)) return false
    return try { LocalDate.parse(value); true } catch (_: DateTimeParseException) { false }
}

fun normalizePriority(value: String): String = when (value) {
    "high", "高" -> "high"
    "low", "低" -> "low"
    else -> "normal"
}

fun SavedNote.isOverdue(today: String) = !completed && validDueDate(dueDate) && dueDate.isNotBlank() && dueDate < today

fun selectNotes(notes: List<SavedNote>, filter: AgendaFilter, query: String, today: String): List<SavedNote> {
    val term = query.trim()
    return notes.filter { n ->
        (if (filter == AgendaFilter.TRASH) n.deletedAt > 0 else n.deletedAt == 0L) &&
            when (filter) {
                AgendaFilter.MY_DAY -> n.myDay == today
                AgendaFilter.TODAY -> n.dueDate == today && !n.completed
                AgendaFilter.OVERDUE -> n.isOverdue(today)
                AgendaFilter.PRIORITY -> n.priority == "high" && !n.completed
                AgendaFilter.COMPLETED -> n.completed
                else -> true
            } && (term.isEmpty() || listOf(n.title, n.body, n.tags).any { it.contains(term, ignoreCase = true) })
    }.sortedWith(compareBy<SavedNote> { it.completed }
        .thenBy { if (it.isOverdue(today)) 0 else 1 }
        .thenBy { it.dueDate.ifBlank { "9999-12-31" } }
        .thenBy { when (it.priority) { "high" -> 0; "normal" -> 1; else -> 2 } }
        .thenByDescending { it.updatedAt }.thenBy { it.uuid.toString() })
}
