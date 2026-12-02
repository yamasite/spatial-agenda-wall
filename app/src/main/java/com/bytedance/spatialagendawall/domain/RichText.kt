package com.bytedance.spatialagendawall.domain

enum class InlineStyle { BOLD, ITALIC, UNDERLINE, STRIKE, HIGHLIGHT, CODE }
data class RichSegment(val text: String, val styles: Set<InlineStyle> = emptySet())
data class RichBlock(val segments: List<RichSegment>, val heading: Int = 0, val prefix: String = "", val quote: Boolean = false)

/** A deliberately bounded Markdown subset. Unsupported syntax stays readable literal text. */
fun richBlocks(text: String): List<RichBlock> = text.lines().map { line ->
    val heading = Regex("^(#{1,3}) (.*)$").matchEntire(line)
    when {
        heading != null -> RichBlock(richInline(heading.groupValues[2]), heading.groupValues[1].length)
        line.startsWith("> ") -> RichBlock(richInline(line.drop(2)), quote = true)
        line.startsWith("- [x] ", true) -> RichBlock(richInline(line.drop(6)), prefix = "☑ ")
        line.startsWith("- [ ] ") -> RichBlock(richInline(line.drop(6)), prefix = "☐ ")
        line.startsWith("- ") -> RichBlock(richInline(line.drop(2)), prefix = "• ")
        else -> RichBlock(richInline(line))
    }
}

fun richInline(text: String, active: Set<InlineStyle> = emptySet(), depth: Int = 0): List<RichSegment> {
    if (depth > 8) return listOf(RichSegment(text, active))
    val markers = listOf("**" to InlineStyle.BOLD, "__" to InlineStyle.UNDERLINE, "~~" to InlineStyle.STRIKE,
        "==" to InlineStyle.HIGHLIGHT, "`" to InlineStyle.CODE, "*" to InlineStyle.ITALIC)
    val result = mutableListOf<RichSegment>()
    val plain = StringBuilder()
    fun flush() { if (plain.isNotEmpty()) { result += RichSegment(plain.toString(), active); plain.clear() } }
    var i = 0
    while (i < text.length) {
        if (text[i] == '\\' && i + 1 < text.length) { plain.append(text[i + 1]); i += 2; continue }
        val marker = markers.firstOrNull { (token, _) -> text.startsWith(token, i) && text.indexOf(token, i + token.length + 1) >= 0 }
        if (marker == null) { plain.append(text[i]); i++; continue }
        val (token, style) = marker
        var end = text.indexOf(token, i + token.length)
        if (token == "**") while (end + token.length < text.length && text[end + token.length] == '*') end++
        if (end <= i + token.length) { plain.append(text[i]); i++; continue }
        flush()
        val inside = text.substring(i + token.length, end)
        if (style == InlineStyle.CODE) result += RichSegment(inside, active + style)
        else result += richInline(inside, active + style, depth + 1)
        i = end + token.length
    }
    flush()
    return result.ifEmpty { listOf(RichSegment("", active)) }
}

data class TextEdit(val text: String, val selectionStart: Int, val selectionEnd: Int)
fun formatSelection(text: String, start: Int, end: Int, before: String, after: String = before): TextEdit {
    val low = minOf(start, end).coerceIn(0, text.length)
    val high = maxOf(start, end).coerceIn(low, text.length)
    val result = text.take(low) + before + text.substring(low, high) + after + text.drop(high)
    return TextEdit(result, low + before.length, high + before.length)
}
