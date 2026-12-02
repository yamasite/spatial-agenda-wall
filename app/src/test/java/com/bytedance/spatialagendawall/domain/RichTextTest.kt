package com.bytedance.spatialagendawall.domain

import org.junit.Assert.*
import org.junit.Test

class RichTextTest {
    @Test fun selectedTextKeepsSuffixAndReversedSelection() {
        val edit = formatSelection("before chosen after", 13, 7, "**")
        assertEquals("before **chosen** after", edit.text)
        assertEquals("chosen", edit.text.substring(edit.selectionStart, edit.selectionEnd))
    }
    @Test fun nestedStylesAndEscapesPreserveText() {
        val segments = richInline("**bold *and italic*** then `**literal**` and \\*plain")
        assertTrue(segments.any { InlineStyle.BOLD in it.styles })
        assertTrue(segments.any { InlineStyle.BOLD in it.styles && InlineStyle.ITALIC in it.styles && it.text == "and italic" })
        assertTrue(segments.any { InlineStyle.CODE in it.styles && it.text == "**literal**" })
        assertTrue(segments.last().text.endsWith("*plain"))
        assertEquals("**unclosed", richInline("**unclosed").joinToString("") { it.text })
    }
    @Test fun headingsListsQuotesAndLiteralLegacyContent() {
        val blocks = richBlocks("## heading\n- entry\n> quote\n- [x] done\n__under__ ~~strike~~ ==mark==")
        assertEquals(2, blocks[0].heading)
        assertEquals("• ", blocks[1].prefix)
        assertTrue(blocks[2].quote)
        assertEquals("☑ ", blocks[3].prefix)
        assertTrue(blocks[4].segments.any { InlineStyle.UNDERLINE in it.styles })
        assertTrue(blocks[4].segments.any { InlineStyle.STRIKE in it.styles })
        assertTrue(blocks[4].segments.any { InlineStyle.HIGHLIGHT in it.styles })
    }
    @Test fun mediaOnlyDraftCanSaveAndEditingRetainsStylesAndAnchor() {
        val media = NoteAttachment(kind = AttachmentKind.IMAGE, relativePath = "media/photo", mimeType = "image/png", displayName = "photo")
        val draft = NoteDraft(attachments = listOf(media), bodyFormat = "markdown")
        assertNull(draft.error(emptyList()))
        val old = draft.toNote(null, "Photo", 1).copy(anchorUuid = java.util.UUID.randomUUID(), body = "# Heading")
        val saved = NoteDraft.from(old).copy(title = "Updated").toNote(old, "Note", 2)
        assertEquals(old.anchorUuid, saved.anchorUuid)
        assertEquals(old.attachments, saved.attachments)
        assertEquals("markdown", saved.bodyFormat)
        assertEquals("# Heading", saved.body)
    }
}
