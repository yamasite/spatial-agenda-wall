package com.bytedance.spatialagendawall.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bytedance.spatialagendawall.R
import com.bytedance.spatialagendawall.domain.*
import com.bytedance.spatialagendawall.data.NoteCodec
import com.bytedance.spatialagendawall.data.NoteMediaStore
import com.bytedance.spatialagendawall.platform.MediaImport
import com.bytedance.spatialagendawall.ui.theme.AgendaPalette
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import kotlinx.coroutines.delay

@Composable
fun AgendaPanel(
    notes: List<SavedNote>, today: String, ready: Boolean, busy: Boolean, message: String,
    paletteName: String, palette: AgendaPalette, undoAvailable: Boolean,
    onClose: () -> Unit, onRetry: () -> Unit, onPalette: (String) -> Unit,
    onSave: (NoteDraft, Boolean, () -> Unit) -> Unit,
    onComplete: (SavedNote) -> Unit, onTrash: (SavedNote) -> Unit, onRestore: (SavedNote) -> Unit,
    onPlace: (SavedNote) -> Unit, onMyDay: (SavedNote) -> Unit, onUndo: () -> Unit, onPurge: () -> Unit,
    isVisible: Boolean = true,
    feedbackSound: Boolean = true, feedbackMotion: Boolean = true,
    onFeedbackSound: (Boolean) -> Unit = {}, onFeedbackMotion: (Boolean) -> Unit = {},
) {
    val c = LocalContext.current
    val timer = rememberFocusTimer()
    fun s(id: Int) = c.getString(id)
    var destination by rememberSaveable { mutableStateOf("MY_DAY") }
    var query by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(NoteDraft()) }
    var bodyInput by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(draft.body)) }
    var importToken by rememberSaveable { mutableStateOf("") }
    var mediaMessage by rememberSaveable { mutableStateOf("") }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    var viewingId by rememberSaveable { mutableStateOf("") }
    val imported by MediaImport.result.collectAsState()
    LaunchedEffect(draft.id, draft.body) {
        if (bodyInput.text != draft.body) bodyInput = TextFieldValue(draft.body, TextRange(bodyInput.selection.end.coerceAtMost(draft.body.length)))
    }
    LaunchedEffect(imported) {
        imported?.let { result ->
            if (result.token == importToken) {
                result.attachment?.let { attachment ->
                    draft = draft.copy(attachments = draft.attachments.orEmpty() + attachment)
                    mediaMessage = ""
                }
                if (result.failed) mediaMessage = c.getString(R.string.media_import_failed)
                importToken = ""
                MediaImport.consume(result.token)
            }
        }
    }
    var checked by remember { mutableStateOf(false) }
    var purgeConfirm by remember { mutableStateOf(false) }
    var discardConfirm by remember { mutableStateOf(false) }
    val active = notes.filter { it.deletedAt == 0L }
    val filter = runCatching { AgendaFilter.valueOf(destination) }.getOrDefault(AgendaFilter.ALL)
    val visible = selectNotes(notes, filter, query, today)
    val selected = active.filter { it.myDay == today }
    val done = selected.count { it.completed }
    val fields = TextFieldDefaults.textFieldColors(textColor = palette.fieldText, backgroundColor = palette.fieldSurface,
        focusedColor = palette.accent, placeholderColor = palette.secondaryText, errorColor = Color(0xFFB43435))
    val primary = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.primaryText)
    val secondary = ButtonDefaults.buttonColors(containerColor = Color(0xFFE6E8EB), contentColor = palette.primaryText)
    val names = listOf("MY_DAY" to R.string.my_day, "ALL" to R.string.all_tasks, "TODAY" to R.string.today,
        "OVERDUE" to R.string.overdue, "PRIORITY" to R.string.high_priority, "COMPLETED" to R.string.completed_tasks,
        "TRASH" to R.string.trash, "SETTINGS" to R.string.settings)
    Box(Modifier.width(960.dp).height(700.dp).clip(RoundedCornerShape(32.dp)).backgroundMaterial(style = Material.Thick)) {
        Row(Modifier.fillMaxSize()) {
            SideNavigation(modifier = Modifier.width(228.dp).fillMaxHeight().background(Color(0xBBE4E9E5)),
                header = { Column(Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 8.dp)) {
                    Text(s(R.string.app_title), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                    Text(s(R.string.sidebar_tagline), fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = palette.secondaryText)
                } }) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    names.forEach { (id, label) ->
                        SideNavigationItem(selected = destination == id, modifier = Modifier.heightIn(min = 48.dp)
                            .clickable { destination = id; query = ""; purgeConfirm = false },
                            contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            colors = SideNavigationItemDefaults.colors(selectedContainerColor = palette.accent,
                                selectedContentColor = palette.primaryText, unselectedContentColor = palette.primaryText)) {
                            Text(s(label), fontSize = 20.sp, maxLines = 2)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(c.getString(R.string.capacity_label, active.size, MAX_NOTES), fontSize = 17.sp, color = palette.secondaryText,
                        modifier = Modifier.padding(start = 16.dp))
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(if (destination == "EDITOR") s(if (draft.id == null) R.string.new_note else R.string.edit_note)
                            else s(if (destination == "READER") R.string.view_content else names.firstOrNull { it.first == destination }?.second ?: R.string.my_day),
                            style = PicoTheme.typography.headlineLarge, color = palette.primaryText)
                        Text(today, style = PicoTheme.typography.labelLarge, color = palette.secondaryText)
                    }
                    if (destination != "EDITOR") Button(enabled = ready && !busy && importToken.isEmpty(), colors = primary, onClick = {
                        if (draft.title.isNotBlank() || draft.body.isNotBlank() || !draft.attachments.isNullOrEmpty()) discardConfirm = true
                        else { draft = NoteDraft(); checked = false; destination = "EDITOR" }
                    }) { Text(s(R.string.new_note)) }
                    Button(colors = secondary, onClick = onClose) { Text(s(R.string.close)) }
                }
                if (discardConfirm) {
                    Text(s(R.string.draft_retained), color = palette.primaryText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { discardConfirm = false; destination = "EDITOR" }) { Text(s(R.string.resume_draft)) }
                        Button(onClick = { discardConfirm = false; draft = NoteDraft(); destination = "EDITOR" }) { Text(s(R.string.discard_draft)) }
                    }
                }
                if (!ready) {
                    Text(if (message.isEmpty()) s(R.string.loading_notes) else message, color = palette.primaryText)
                    Button(onClick = onRetry) { Text(s(R.string.retry)) }
                }
                else when (destination) {
                    "EDITOR" -> {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(s(R.string.title), color = palette.primaryText)
                            TextField(draft.title, { draft = draft.copy(title = it.take(48)) }, colors = fields, singleLine = true,
                                placeholder = { Text(s(R.string.title)) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = s(R.string.title) })
                            Text(s(R.string.details_optional), color = palette.primaryText)
                            TextField(bodyInput, { value ->
                                val text = value.text.take(5000)
                                bodyInput = value.copy(text = text, selection = TextRange(value.selection.start.coerceAtMost(text.length), value.selection.end.coerceAtMost(text.length)))
                                draft = draft.copy(body = text)
                            }, colors = fields, singleLine = false, minLines = 3, maxLines = 5,
                                placeholder = { Text(s(R.string.body_placeholder)) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = s(R.string.details_optional) })
                            Text(s(R.string.rich_text_styles), color = palette.primaryText)
                            val styles = listOf(
                                Triple(R.string.rich_bold, "**", "**"), Triple(R.string.rich_italic, "*", "*"), Triple(R.string.rich_underline, "__", "__"),
                                Triple(R.string.rich_strike, "~~", "~~"), Triple(R.string.rich_highlight, "==", "=="), Triple(R.string.rich_code, "`", "`"),
                                Triple(R.string.rich_heading, "# ", ""), Triple(R.string.rich_list, "- ", ""), Triple(R.string.rich_quote, "> ", ""))
                            styles.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (label, before, after) -> Button(colors = secondary, onClick = {
                                    val start = if (after.isEmpty()) bodyInput.text.lastIndexOf('\n', (bodyInput.selection.min - 1).coerceAtLeast(-1)) + 1 else bodyInput.selection.start
                                    val edit = formatSelection(bodyInput.text, start, if (after.isEmpty()) start else bodyInput.selection.end, before, after)
                                    if (edit.text.length <= 5000) {
                                        bodyInput = TextFieldValue(edit.text, TextRange(edit.selectionStart, edit.selectionEnd))
                                        draft = draft.copy(body = edit.text, bodyFormat = "markdown")
                                    }
                                }) { Text(s(label)) } }
                            } }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Option(selected = draft.bodyFormat == "markdown", onSelectChange = { draft = draft.copy(bodyFormat = if (it) "markdown" else "plain") }) { Text(s(R.string.rich_text_enabled), color = palette.primaryText) }
                                Button(onClick = { showPreview = !showPreview }, colors = secondary) { Text(s(R.string.preview_content)) }
                            }
                            if (showPreview) RichNoteBody(draft.toNote(null, s(R.string.untitled_note), 0), palette,
                                Modifier.fillMaxWidth().background(palette.noteSurface).padding(16.dp))
                            Text(s(R.string.attachments_label), color = palette.primaryText)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(R.string.add_image to "image/*", R.string.add_audio to "audio/*", R.string.add_video to "video/*").forEach { (label, mime) ->
                                    Button(enabled = importToken.isEmpty() && draft.attachments.orEmpty().size < NoteMediaStore.MAX_ATTACHMENTS, colors = secondary, onClick = {
                                        importToken = java.util.UUID.randomUUID().toString(); mediaMessage = ""
                                        MediaImport.request(c, importToken, mime)
                                    }) { Text(s(label)) }
                                }
                            }
                            Text(s(if (importToken.isNotEmpty()) R.string.importing_media else R.string.media_limit_hint), fontSize = 16.sp, color = palette.secondaryText)
                            if (mediaMessage.isNotEmpty()) Text(mediaMessage, color = Color(0xFFB43435))
                            NoteMediaGallery(draft.attachments.orEmpty(), active = isVisible, onRemove = { attachment -> draft = draft.copy(attachments = draft.attachments.orEmpty().filterNot { it.id == attachment.id }) })
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(s(R.string.due_date_label), color = palette.primaryText)
                                    TextField(draft.dueDate, { draft = draft.copy(dueDate = it.take(10)) }, colors = fields, singleLine = true,
                                        isError = checked && !validDueDate(draft.dueDate.trim()), placeholder = { Text("YYYY-MM-DD") },
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = s(R.string.due_date_label) })
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(s(R.string.tags_label), color = palette.primaryText)
                                    TextField(draft.tags, { draft = draft.copy(tags = it.take(64)) }, colors = fields, singleLine = true,
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = s(R.string.tags_label) })
                                }
                            }
                            Text(s(R.string.priority_label), color = palette.primaryText)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("low" to R.string.priority_low, "normal" to R.string.priority_normal, "high" to R.string.priority_high).forEach { (id, label) ->
                                    Option(selected = draft.priority == id, onSelectChange = { if (it) draft = draft.copy(priority = id) }) { Text(s(label), color = palette.primaryText) }
                                }
                            }
                            Text(s(R.string.whole_body_style), color = palette.primaryText)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(checked = draft.bold, onCheckedChange = { draft = draft.copy(bold = it) }); Text(s(R.string.bold), color = palette.primaryText)
                                Checkbox(checked = draft.italic, onCheckedChange = { draft = draft.copy(italic = it) }); Text(s(R.string.italic), color = palette.primaryText)
                                Checkbox(checked = draft.highlight, onCheckedChange = { draft = draft.copy(highlight = it) }); Text(s(R.string.highlight), color = palette.primaryText)
                            }
                            if (checked) draft.error(notes)?.let { err -> Text(s(when (err) { SaveError.DATE -> R.string.error_due_date; SaveError.LIMIT -> R.string.error_capacity; SaveError.MISSING -> R.string.error_missing_note; SaveError.ATTACHMENTS -> R.string.media_limit_hint; else -> R.string.status_generate_required }), color = Color(0xFFB43435)) }
                            Text(s(R.string.save_place_hint), fontSize = 17.sp, color = palette.secondaryText)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(enabled = !busy, colors = secondary, onClick = { destination = "ALL" }) { Text(s(R.string.cancel)) }
                            Spacer(Modifier.weight(1f))
                            Button(enabled = !busy && importToken.isEmpty(), colors = secondary, onClick = { checked = true; if (draft.error(notes) == null) onSave(draft, true) { draft = NoteDraft(); destination = "ALL" } }) { Text(s(R.string.save_and_place)) }
                            Button(enabled = !busy && importToken.isEmpty(), colors = primary, onClick = { checked = true; if (draft.error(notes) == null) onSave(draft, false) { draft = NoteDraft(); destination = "ALL" } }) { Text(s(if (draft.id == null) R.string.save_to_library else R.string.save_changes)) }
                        }
                    }
                    "READER" -> {
                        val note = notes.firstOrNull { it.uuid.toString() == viewingId && it.deletedAt == 0L }
                        Button(colors = secondary, onClick = { destination = "ALL" }) { Text(s(R.string.back_to_tasks)) }
                        if (note != null) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).background(palette.noteSurface).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(note.title, fontSize = 26.sp, color = palette.noteInk)
                            RichNoteBody(note, palette)
                            NoteMediaGallery(note.attachments, active = isVisible)
                            Button(onClick = { onComplete(note) }) { Text(s(if (note.completed) R.string.restore else R.string.complete)) }
                        }
                    }
                    "SETTINGS" -> {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text(s(R.string.appearance), style = PicoTheme.typography.titleLarge, color = palette.primaryText)
                            listOf("midnight" to R.string.theme_midnight, "warm" to R.string.theme_warm, "ocean" to R.string.theme_ocean).forEach { (id, label) ->
                                Option(selected = paletteName == id, onSelectChange = { if (it) onPalette(id) }) { Text(s(label), color = palette.primaryText) }
                            }
                            Text(s(R.string.interaction_feedback), style = PicoTheme.typography.titleLarge, color = palette.primaryText)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(checked = feedbackSound, onCheckedChange = onFeedbackSound)
                                Text(s(R.string.feedback_sound), color = palette.primaryText)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(checked = feedbackMotion, onCheckedChange = onFeedbackMotion)
                                Text(s(R.string.feedback_motion), color = palette.primaryText)
                            }
                            FocusTimer(palette, timer)
                            Text(s(R.string.spatial_actions), style = PicoTheme.typography.titleLarge, color = palette.primaryText)
                            Text(s(R.string.spatial_instructions), color = palette.secondaryText)
                        }
                    }
                    else -> {
                        if (filter == AgendaFilter.MY_DAY) {
                            Column(Modifier.fillMaxWidth().background(Color(0xFFE6F0D9), RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(s(if (selected.isNotEmpty() && done == selected.size) R.string.garden_complete else R.string.garden_title),
                                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                                Text(c.getString(R.string.day_progress, done, selected.size), color = palette.secondaryText)
                                GardenProgress(done, selected.size)

                                Text(s(R.string.my_day_hint), fontSize = 17.sp, color = palette.secondaryText)
                            }
                        }
                        TextField(query, { query = it }, colors = fields, singleLine = true, placeholder = { Text(s(R.string.search_placeholder)) },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = s(R.string.search_placeholder) })
                        if (visible.isEmpty()) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                Text(s(if (query.isNotBlank()) R.string.no_search_results else R.string.empty_view), style = PicoTheme.typography.titleLarge, color = palette.primaryText)
                                Text(s(if (filter == AgendaFilter.MY_DAY) R.string.empty_my_day else R.string.empty_view_hint), color = palette.secondaryText)
                                if (filter == AgendaFilter.MY_DAY) Button(onClick = { destination = "ALL" }) { Text(s(R.string.browse_tasks)) }
                            }
                        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(visible, key = { it.uuid }) { note ->
                                Column(Modifier.fillMaxWidth().background(Color(0xDDFFFFFF), RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        if (filter != AgendaFilter.TRASH) Checkbox(checked = note.completed, onCheckedChange = { onComplete(note) }, enabled = !busy,
                                            modifier = Modifier.semantics { contentDescription = c.getString(R.string.complete_task_label, note.title) })
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(note.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = palette.primaryText,
                                                textDecoration = if (note.completed) TextDecoration.LineThrough else TextDecoration.None, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            if (note.body != note.title && note.body.isNotBlank()) Text(if (note.bodyFormat == "markdown") richBlocks(note.body).joinToString("\n") { block -> block.prefix + block.segments.joinToString("") { it.text } } else note.body,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 18.sp, color = palette.secondaryText)
                                            if (note.attachments.isNotEmpty()) Text("${s(R.string.attachments_label)} · ${note.attachments.size}", fontSize = 16.sp, color = palette.secondaryText)
                                            val meta = listOfNotNull(note.dueDate.takeIf(String::isNotBlank), note.tags.takeIf(String::isNotBlank),
                                                if (note.priority == "high") s(R.string.high_priority) else null,
                                                if (note.isOverdue(today)) s(R.string.overdue) else null)
                                            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), maxLines = 2, fontSize = 16.sp,
                                                color = if (note.isOverdue(today)) Color(0xFF9B3C32) else palette.secondaryText)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        if (filter == AgendaFilter.TRASH) Button(enabled = !busy, colors = secondary, modifier = Modifier.semantics { contentDescription = s(R.string.restore) + ": " + note.title }, onClick = { onRestore(note) }) { Text(s(R.string.restore)) }
                                        else {
                                            Button(enabled = !busy, colors = secondary, modifier = Modifier.semantics { contentDescription = s(R.string.edit) + ": " + note.title }, onClick = {
                                                if (draft.id != note.uuid && (draft.title.isNotBlank() || draft.body.isNotBlank() || !draft.attachments.isNullOrEmpty())) discardConfirm = true
                                                else { draft = NoteDraft.from(note); checked = false; destination = "EDITOR" }
                                            }) { Text(s(R.string.edit)) }
                                            Button(colors = secondary, modifier = Modifier.semantics { contentDescription = s(R.string.view_content) + ": " + note.title }, onClick = { viewingId = note.uuid.toString(); destination = "READER" }) { Text(s(R.string.view_content)) }
                                            Button(enabled = !busy, colors = secondary, modifier = Modifier.semantics { contentDescription = s(if (note.myDay == today) R.string.remove_my_day else R.string.add_my_day) + ": " + note.title }, onClick = { onMyDay(note) }) { Text(s(if (note.myDay == today) R.string.remove_my_day else R.string.add_my_day)) }
                                            Button(enabled = !busy, colors = secondary, modifier = Modifier.semantics { contentDescription = s(R.string.place) + ": " + note.title }, onClick = { onPlace(note) }) { Text(s(if (note.anchorUuid == null) R.string.place else R.string.reposition)) }
                                            Spacer(Modifier.weight(1f))
                                            Button(enabled = !busy, colors = secondary, modifier = Modifier.semantics { contentDescription = s(R.string.delete) + ": " + note.title }, onClick = { onTrash(note) }) { Text(s(R.string.delete)) }
                                        }
                                    }
                                }
                            }
                        }
                        if (filter == AgendaFilter.TRASH && visible.isNotEmpty()) {
                            if (purgeConfirm) {
                                Text(s(R.string.purge_confirmation), color = palette.primaryText)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { purgeConfirm = false }) { Text(s(R.string.cancel)) }
                                    Button(enabled = !busy, onClick = { purgeConfirm = false; onPurge() }) { Text(s(R.string.permanent_delete)) }
                                }
                            } else Button(enabled = !busy, colors = secondary, onClick = { purgeConfirm = true }) { Text(s(R.string.empty_trash)) }
                        }
                    }
                }
                if (message.isNotBlank() || busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (busy) s(R.string.saving) else message, fontSize = 17.sp, color = palette.secondaryText, modifier = Modifier.weight(1f))
                    if (undoAvailable && !busy) Button(onClick = onUndo, colors = secondary) { Text(s(R.string.undo)) }
                }
            }
        }
    }
}

private val DraftSaver = listSaver<NoteDraft, Any>(
    save = { listOf(it.id?.toString().orEmpty(), NoteCodec.encode(it.toNote(null, "", 0)), it.attachments != null) },
    restore = { values ->
        val id = (values[0] as String).takeIf(String::isNotBlank)?.let(java.util.UUID::fromString)
        NoteCodec.decode(id ?: java.util.UUID.randomUUID(), values[1] as String)?.let { NoteDraft.from(it).copy(id = id, attachments = if (values[2] as Boolean) it.attachments else null) }
    })

private class FocusState(var seconds: Int, var running: Boolean, val toggle: () -> Unit, val reset: () -> Unit)

@Composable
private fun rememberFocusTimer(): FocusState {
    var seconds by rememberSaveable { mutableIntStateOf(25 * 60) }
    var running by rememberSaveable { mutableStateOf(false) }
    var endAt by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(running) {
        while (running) {
            seconds = ((endAt - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
            if (seconds == 0) running = false else delay(250)
        }
    }
    return FocusState(seconds, running,
        toggle = { if (!running) endAt = SystemClock.elapsedRealtime() + seconds * 1000L; running = !running },
        reset = { running = false; seconds = 25 * 60 })
}

@Composable
private fun FocusTimer(palette: AgendaPalette, timer: FocusState) {
    val c = LocalContext.current
    val seconds = timer.seconds
    val running = timer.running
    Column(Modifier.fillMaxWidth().background(Color(0xFFE6F0D9), RoundedCornerShape(20.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(c.getString(R.string.focus_title), style = PicoTheme.typography.titleLarge, color = palette.primaryText)
        Text("%02d:%02d".format(seconds / 60, seconds % 60), fontSize = 42.sp, fontWeight = FontWeight.SemiBold, color = palette.primaryText)
        if (seconds == 0) Text(c.getString(R.string.focus_complete), color = palette.primaryText)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = seconds > 0, onClick = timer.toggle) { Text(c.getString(if (running) R.string.pause else R.string.start_focus)) }
            Button(onClick = timer.reset) { Text(c.getString(R.string.reset)) }
        }
        Text(c.getString(R.string.focus_hint), fontSize = 17.sp, color = palette.secondaryText)
    }
}

@Composable
fun NoteSurface(note: SavedNote, palette: AgendaPalette, preview: Boolean = false, onComplete: (() -> Unit)? = null) {
    val c = LocalContext.current
    val alpha by animateFloatAsState(if (note.completed) 0.78f else 1f, label = "note completion")
    Column(Modifier.width(430.dp).height(280.dp).clip(RoundedCornerShape(16.dp)).background(
        (if (note.completed) Color(0xFFCEE5BB) else palette.noteSurface).copy(alpha = alpha)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(note.title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = palette.noteInk,
            textDecoration = if (note.completed) TextDecoration.LineThrough else TextDecoration.None, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (note.body != note.title) RichNoteBody(note, palette)
            NoteMediaGallery(note.attachments, compact = true)
        }
        if (note.dueDate.isNotBlank()) Text(note.dueDate, fontSize = 17.sp, color = palette.noteInk)
        if (!preview) Text(c.getString(R.string.note_drag_hint), fontSize = 15.sp, color = palette.noteInk)
        if (preview) Text(c.getString(R.string.preview_hint), fontSize = 17.sp, color = palette.noteInk)
        else onComplete?.let { Button(onClick = it) { Text(c.getString(if (note.completed) R.string.restore else R.string.complete)) } }
    }
}

@Composable
private fun GardenProgress(done: Int, total: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        repeat(5) { i ->
            val bloom by animateFloatAsState(if (total > 0 && done.toFloat() / total >= (i + 1) / 5f) 1f else 0f, label = "garden bloom")
            Canvas(Modifier.width(56.dp).height(48.dp)) {
                val x = size.width / 2
                val y = size.height * 0.34f
                val stem = Color(0xFF64844F)
                drawLine(stem.copy(alpha = .45f + bloom * .55f), Offset(x, y), Offset(x, size.height * .85f), strokeWidth = 3.dp.toPx())
                drawOval(stem.copy(alpha = .4f + bloom * .6f), topLeft = Offset(x - 16.dp.toPx(), size.height * .54f), size = androidx.compose.ui.geometry.Size(16.dp.toPx(), 7.dp.toPx()))
                if (bloom > 0f) {
                    repeat(5) { petal ->
                        val angle = petal * 2.0 * Math.PI / 5
                        drawCircle(Color(0xFFFFF8DE).copy(alpha = bloom), radius = 7.dp.toPx(), center = Offset(x + kotlin.math.cos(angle).toFloat() * 8.dp.toPx(), y + kotlin.math.sin(angle).toFloat() * 8.dp.toPx()))
                    }
                    drawCircle(Color(0xFFEFBF50).copy(alpha = bloom), 6.dp.toPx(), Offset(x, y))
                } else drawCircle(Color(0xFFAEC296), 5.dp.toPx(), Offset(x, y))
            }
        }
    }
}
