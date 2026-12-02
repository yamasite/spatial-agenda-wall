package com.bytedance.spatialagendawall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bytedance.spatialagendawall.domain.*
import com.bytedance.spatialagendawall.ui.theme.AgendaPalette
import com.pico.spatial.ui.design.Text

@Composable
fun RichNoteBody(note: SavedNote, palette: AgendaPalette, modifier: Modifier = Modifier) {
    val blocks = if (note.bodyFormat == "markdown") richBlocks(note.body) else note.body.lines().map { RichBlock(listOf(RichSegment(it))) }
    val content = buildAnnotatedString {
        blocks.forEachIndexed { index, block ->
            val size = when (block.heading) { 1 -> 26.sp; 2 -> 23.sp; 3 -> 20.sp; else -> 18.sp }
            withStyle(ParagraphStyle(lineHeight = if (block.heading > 0) 34.sp else 28.sp)) {
                if (block.quote) append("│ ")
                append(block.prefix)
                block.segments.forEach { segment ->
                    val styles = segment.styles
                    val decorations = listOfNotNull(
                        TextDecoration.Underline.takeIf { InlineStyle.UNDERLINE in styles },
                        TextDecoration.LineThrough.takeIf { InlineStyle.STRIKE in styles })
                    withStyle(SpanStyle(
                        fontSize = size,
                        fontWeight = if (note.bold || InlineStyle.BOLD in styles || block.heading > 0) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (note.italic || InlineStyle.ITALIC in styles) FontStyle.Italic else FontStyle.Normal,
                        fontFamily = if (InlineStyle.CODE in styles) FontFamily.Monospace else FontFamily.Default,
                        background = if (note.highlight || InlineStyle.HIGHLIGHT in styles) palette.noteHighlight
                            else if (InlineStyle.CODE in styles) Color(0xFFE7E6DE) else Color.Transparent,
                        textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
                    )) { append(segment.text) }
                }
                if (index < blocks.lastIndex) append("\n")
            }
        }
    }
    // One text layout keeps long multiline notes from creating thousands of UI nodes.
    Text(content, fontSize = 18.sp, color = palette.noteInk, modifier = modifier)
}
