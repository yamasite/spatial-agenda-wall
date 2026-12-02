package com.bytedance.spatialagendawall.data

import android.content.Context
import com.bytedance.spatialagendawall.domain.SavedNote
import com.bytedance.spatialagendawall.domain.NoteAttachment
import com.bytedance.spatialagendawall.domain.AttachmentKind
import com.bytedance.spatialagendawall.domain.normalizePriority
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

interface AgendaStore {
    fun load(): List<SavedNote>
    fun write(notes: List<SavedNote>)
}

/** Atomic JSON snapshots survive interrupted writes; original preferences are retained for migration recovery. */
class AgendaRepository(context: Context, directory: java.io.File = context.filesDir,
    legacyName: String = "agenda_wall_notes") : AgendaStore {
    private val prefs = context.applicationContext.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
    private val file = android.util.AtomicFile(java.io.File(directory, "agenda-v2.json"))

    override fun load(): List<SavedNote> {
        if (file.baseFile.exists() || java.io.File(file.baseFile.path + ".bak").exists()) {
            val raw = file.openRead().bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            require(root.getInt("schema") == 2) { "Unsupported agenda schema" }
            val rows = root.getJSONArray("notes")
            return (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                val id = UUID.fromString(row.getString("uuid"))
                NoteCodec.decode(id, row.getJSONObject("note").toString())
                    ?: throw IOException("Damaged note record")
            }
        }
        // Legacy preferences are preserved as a recovery source after migration.
        return prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith("note_")) return@mapNotNull null
            val uuid = runCatching { UUID.fromString(key.removePrefix("note_")) }.getOrNull() ?: return@mapNotNull null
            NoteCodec.decode(uuid, value as? String ?: return@mapNotNull null)
        }
    }

    override fun write(notes: List<SavedNote>) {
        val rows = org.json.JSONArray()
        notes.forEach { n -> rows.put(JSONObject().put("uuid", n.uuid.toString()).put("note", JSONObject(NoteCodec.encode(n)))) }
        val bytes = JSONObject().put("schema", 2).put("notes", rows).toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) }
        catch (e: Throwable) { file.failWrite(stream); throw e }
    }
}

object NoteCodec {
    fun encode(n: SavedNote): String = JSONObject().apply {
        put("schema", 2); put("title", n.title); put("body", n.body); put("bodyFormat", n.bodyFormat)
        put("bold", n.bold); put("italic", n.italic); put("highlight", n.highlight); put("checklist", n.checklist)
        put("completed", n.completed); put("tags", n.tags); put("dueDate", n.dueDate); put("priority", n.priority)
        put("createdAt", n.createdAt); put("updatedAt", n.updatedAt)
        put("offsetX", n.offsetX); put("offsetY", n.offsetY); put("offsetZ", n.offsetZ)
        put("anchorUuid", n.anchorUuid?.toString() ?: JSONObject.NULL)
        put("myDay", n.myDay); put("completedAt", n.completedAt); put("deletedAt", n.deletedAt)
        put("attachments", org.json.JSONArray().apply {
            n.attachments.forEach { a -> put(JSONObject().apply {
                put("id", a.id.toString()); put("kind", a.kind.name); put("relativePath", a.relativePath)
                put("mimeType", a.mimeType); put("displayName", a.displayName)
                a.durationMillis?.let { put("durationMillis", it) }; a.width?.let { put("width", it) }; a.height?.let { put("height", it) }
            }) }
        })
    }.toString()

    fun decode(id: UUID, raw: String): SavedNote? {
        // Original plain text notes are migrated; broken structured records are not rendered as text.
        if (!raw.trimStart().startsWith("{")) return SavedNote(id, body = raw, anchorUuid = id)
        return runCatching {
            val j = JSONObject(raw)
            val legacy = !j.has("anchorUuid")
            fun offset(key: String) = j.optDouble(key, 0.0).toFloat().takeIf { it.isFinite() } ?: 0f
            SavedNote(uuid = id, title = j.optString("title"), body = j.optString("body"),
                bodyFormat = j.optString("bodyFormat", "plain"), bold = j.optBoolean("bold"), italic = j.optBoolean("italic"), highlight = j.optBoolean("highlight"),
                checklist = j.optBoolean("checklist"), completed = j.optBoolean("completed"), tags = j.optString("tags"),
                dueDate = j.optString("dueDate"), priority = normalizePriority(j.optString("priority")),
                createdAt = j.optLong("createdAt"), updatedAt = j.optLong("updatedAt"),
                offsetX = offset("offsetX"), offsetY = offset("offsetY"), offsetZ = offset("offsetZ"),
                anchorUuid = if (legacy) id else j.optString("anchorUuid").takeIf { it.isNotBlank() && it != "null" }?.let(UUID::fromString),
                myDay = j.optString("myDay"), completedAt = j.optLong("completedAt"), deletedAt = j.optLong("deletedAt"),
                attachments = j.optJSONArray("attachments")?.let { array -> (0 until array.length()).map { i ->
                    val a = array.getJSONObject(i)
                    NoteAttachment(id = UUID.fromString(a.getString("id")), kind = AttachmentKind.valueOf(a.getString("kind")),
                        relativePath = a.getString("relativePath"), mimeType = a.getString("mimeType"), displayName = a.getString("displayName"),
                        durationMillis = if (a.has("durationMillis")) a.getLong("durationMillis") else null,
                        width = if (a.has("width")) a.getInt("width") else null,
                        height = if (a.has("height")) a.getInt("height") else null)
                } } ?: emptyList())
        }.getOrNull()
    }
}
