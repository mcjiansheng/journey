package wang.jscloud.journey

import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject

const val NOTE_HTML_MAX_LEN = 8000

data class NoteTextColorSpec(
    val id: String,
    val name: String,
    val value: String,
)

/** Mirror of `NOTE_TEXT_COLORS` in `app/src/rich-text.js`. */
val NOTE_TEXT_COLORS: List<NoteTextColorSpec> =
    listOf(
        NoteTextColorSpec("ink", "默认", "var(--text)"),
        NoteTextColorSpec("red", "红", "var(--ink-red)"),
        NoteTextColorSpec("orange", "橙", "var(--ink-orange)"),
        NoteTextColorSpec("blue", "蓝", "var(--ink-blue)"),
        NoteTextColorSpec("purple", "紫", "var(--ink-purple)"),
        NoteTextColorSpec("accent", "主题色", "var(--ink-accent)"),
    )

val NOTE_TEXT_COLOR_IDS: Set<String> = NOTE_TEXT_COLORS.map { it.id }.toSet()

val NOTE_FONT_SIZES: List<Pair<String, String>> =
    listOf(
        "s" to "小字",
        "m" to "中字",
        "l" to "大字",
    )

fun noteFontSizeSp(sizeKey: String?): Float =
    when (sizeKey) {
        "s" -> 13f
        "l" -> 21f
        else -> 16f
    }

private val RICH_BLOCK_TAGS = setOf("div", "p", "ul", "ol", "li")
private val RICH_INLINE_TAGS = setOf("b", "strong", "i", "em", "u", "s", "strike", "span", "font", "br")
private val RICH_RENAME_TAGS =
    mapOf(
        "strong" to "b",
        "em" to "i",
        "strike" to "s",
        "p" to "div",
        "font" to "span",
    )
private val RICH_VOID_TAGS = setOf("br")
private val RICH_SKIP_TAGS = setOf("script", "style", "template", "iframe")

private val RICH_AMP_ESCAPE_REGEX = Regex("&(?!(?:[a-z]+|#\\d+|#x[0-9a-f]+);)", RegexOption.IGNORE_CASE)
private val RICH_ATTR_REGEX =
    Regex("""([a-zA-Z:-]+)\s*(?:=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")
private val RICH_STYLE_ALIGN_REGEX = Regex("""text-align:\s*(left|center|right)""", RegexOption.IGNORE_CASE)
private val RICH_ALIGN_VALUE_REGEX = Regex("""^(left|center|right)$""", RegexOption.IGNORE_CASE)
private val RICH_TOKEN_REGEX =
    Regex("""<!--[\s\S]*?-->|</?([a-zA-Z][a-zA-Z0-9]*)\b([^>]*)>|([^<]+)|(<)""")
private val RICH_CLOSE_BLOCK_REGEX = Regex("""</(div|li)>""")
private val RICH_ANY_TAG_REGEX = Regex("""<[^>]+>""")
private val RICH_TRIPLE_NEWLINE_REGEX = Regex("""\n{3,}""")

internal fun escapeRichText(t: String): String =
    t.replace(RICH_AMP_ESCAPE_REGEX, "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

private fun attrsOf(raw: String): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (m in RICH_ATTR_REGEX.findAll(raw)) {
        val key = m.groupValues[1].lowercase()
        val v = m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: ""
        out[key] = v
    }
    return out
}

private fun keptAttrs(tag: String, attrs: Map<String, String>): String {
    val parts = mutableListOf<String>()
    val color = attrs["data-color"]
    if (color != null && color in NOTE_TEXT_COLOR_IDS && (tag == "span" || tag == "font")) {
        parts.add("""data-color="$color"""")
    }
    val styleAlign = attrs["style"]?.let { RICH_STYLE_ALIGN_REGEX.find(it)?.groupValues?.get(1) }
    val align = attrs["data-align"]?.takeIf { it.isNotEmpty() } ?: styleAlign
    if (align != null && RICH_ALIGN_VALUE_REGEX.matches(align) && (tag == "div" || tag == "p" || tag == "li")) {
        parts.add("""data-align="${align.lowercase()}"""")
    }
    if (tag == "ul" && attrs["data-list"] == "check") {
        parts.add("""data-list="check"""")
    }
    if (tag == "li" && attrs["data-checked"] == "true") {
        parts.add("""data-checked="true"""")
    }
    return if (parts.isEmpty()) "" else " " + parts.joinToString(" ")
}

/** Port of `sanitizeRichText` in `app/src/rich-text.js`. */
fun sanitizeRichText(html: String = ""): String {
    if (html.isEmpty()) return ""
    val out = StringBuilder()
    val open = mutableListOf<String>()
    var skipDepth = 0
    for (m in RICH_TOKEN_REGEX.findAll(html)) {
        if (m.groups[3] != null || m.groups[4] != null) {
            if (skipDepth == 0) {
                out.append(escapeRichText(m.groups[3]?.value ?: "<"))
            }
            continue
        }
        val rawName = m.groups[1]?.value ?: continue
        val isClose = m.value.startsWith("</")
        val raw = rawName.lowercase()
        if (raw in RICH_SKIP_TAGS) {
            if (!isClose && !m.value.endsWith("/>")) skipDepth++
            else if (isClose && skipDepth > 0) skipDepth--
            continue
        }
        if (skipDepth > 0) continue
        if (raw !in RICH_BLOCK_TAGS && raw !in RICH_INLINE_TAGS) continue
        val tag = RICH_RENAME_TAGS[raw] ?: raw
        if (tag in RICH_VOID_TAGS) {
            if (!isClose) out.append("<br>")
            continue
        }
        if (isClose) {
            val idx = open.lastIndexOf(tag)
            if (idx == -1) continue
            while (open.size > idx) {
                out.append("</").append(open.removeAt(open.lastIndex)).append(">")
            }
        } else {
            val attrTag = if (raw == "font") "span" else tag
            val attrStr = keptAttrs(attrTag, attrsOf(m.groupValues[2]))
            out.append("<").append(tag).append(attrStr).append(">")
            open.add(tag)
        }
    }
    while (open.isNotEmpty()) {
        out.append("</").append(open.removeAt(open.lastIndex)).append(">")
    }
    return out.toString()
}

/** Port of `richTextToPlain` in `app/src/rich-text.js`. */
fun richTextToPlain(html: String = ""): String =
    sanitizeRichText(html)
        .replace("<br>", "\n")
        .replace(RICH_CLOSE_BLOCK_REGEX, "\n")
        .replace(RICH_ANY_TAG_REGEX, "")
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .replace(RICH_TRIPLE_NEWLINE_REGEX, "\n\n")
        .trim()

/** Port of `plainToRichText` in `app/src/rich-text.js`. */
fun plainToRichText(text: String = ""): String = escapeRichText(text).replace("\n", "<br>")

/** Resolves the sanitized rich HTML for a note item (`BoardItem.jsx:95-99`). */
fun noteSourceHtml(content: JSONObject?): String {
    val rawHtml = content?.s("html").orEmpty()
    return if (rawHtml.isNotEmpty()) sanitizeRichText(rawHtml) else plainToRichText(content?.s("text").orEmpty())
}

// ---- Structured Rich Note Document & Lossless HTML Round-Trip ----

data class RichInlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val color: String? = null,
) {
    fun normalized(): RichInlineStyle =
        copy(color = color?.takeIf { it != "ink" && it in NOTE_TEXT_COLOR_IDS })
}

data class RichTextRun(
    val text: String,
    val style: RichInlineStyle = RichInlineStyle(),
)

enum class RichBlockKind {
    PARAGRAPH,
    BULLET,
    ORDERED,
    CHECK,
}

data class RichNoteBlock(
    val kind: RichBlockKind = RichBlockKind.PARAGRAPH,
    val align: String? = null,
    val checked: Boolean = false,
    val runs: List<RichTextRun> = emptyList(),
) {
    val plainText: String
        get() = runs.joinToString("") { it.text }
}

data class RichNoteDocument(
    val blocks: List<RichNoteBlock> = emptyList(),
) {
    fun isEmpty(): Boolean =
        blocks.isEmpty() ||
            (blocks.size == 1 &&
                blocks[0].kind == RichBlockKind.PARAGRAPH &&
                blocks[0].align == null &&
                blocks[0].plainText.isEmpty())

    fun plainText(): String = blocks.joinToString("\n") { it.plainText }.trim()
}

private fun decodeRichEntities(raw: String): String =
    raw.replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

private fun coalesceRuns(runs: List<RichTextRun>): List<RichTextRun> {
    if (runs.isEmpty()) return emptyList()
    val out = mutableListOf<RichTextRun>()
    for (run in runs) {
        if (run.text.isEmpty()) continue
        val normStyle = run.style.normalized()
        val last = out.lastOrNull()
        if (last != null && last.style == normStyle) {
            out[out.lastIndex] = last.copy(text = last.text + run.text)
        } else {
            out.add(RichTextRun(run.text, normStyle))
        }
    }
    return out
}

/** Parses sanitized note HTML into structured blocks and styled runs. */
fun parseRichNoteHtml(html: String): RichNoteDocument {
    val clean = sanitizeRichText(html)
    if (clean.isEmpty()) return RichNoteDocument(emptyList())

    val blocks = mutableListOf<RichNoteBlock>()
    val listStack = mutableListOf<RichBlockKind>()
    val styleStack = mutableListOf<Pair<String, RichInlineStyle>>()
    var currentKind: RichBlockKind? = null
    var currentAlign: String? = null
    var currentChecked = false
    var currentExplicit = false
    var currentHadBr = false
    var pendingImplicitLine = false
    var currentRuns = mutableListOf<RichTextRun>()

    fun activeStyle(): RichInlineStyle =
        styleStack.lastOrNull()?.second ?: RichInlineStyle()

    fun resetCurrent() {
        currentKind = null
        currentAlign = null
        currentChecked = false
        currentExplicit = false
        currentHadBr = false
        currentRuns = mutableListOf()
    }

    fun flushCurrent(force: Boolean = false) {
        if (currentExplicit || currentRuns.isNotEmpty() || force) {
            blocks.add(
                RichNoteBlock(
                    kind = currentKind ?: RichBlockKind.PARAGRAPH,
                    align = currentAlign,
                    checked = if (currentKind == RichBlockKind.CHECK) currentChecked else false,
                    runs = coalesceRuns(currentRuns),
                )
            )
            pendingImplicitLine = false
        }
        resetCurrent()
    }

    fun ensureBlock(kind: RichBlockKind = RichBlockKind.PARAGRAPH, align: String? = null, checked: Boolean = false, explicit: Boolean = false) {
        if (currentKind == null) {
            currentKind = kind
            currentAlign = align
            currentChecked = checked
            currentExplicit = explicit
            currentHadBr = false
            pendingImplicitLine = false
        }
    }

    for (m in RICH_TOKEN_REGEX.findAll(clean)) {
        if (m.groups[3] != null || m.groups[4] != null) {
            val txt = decodeRichEntities(m.groups[3]?.value ?: "<")
            if (txt.isNotEmpty()) {
                ensureBlock(kind = listStack.lastOrNull() ?: RichBlockKind.PARAGRAPH, explicit = false)
                currentRuns.add(RichTextRun(txt, activeStyle()))
            }
            continue
        }
        val tag = m.groups[1]?.value?.lowercase() ?: continue
        val isClose = m.value.startsWith("</")
        val attrs = if (isClose) emptyMap() else attrsOf(m.groupValues[2])

        when (tag) {
            "br" -> {
                if (isClose) continue
                if (currentExplicit) {
                    if (currentRuns.isEmpty() && !currentHadBr) {
                        currentHadBr = true
                    } else {
                        val savedKind = currentKind ?: RichBlockKind.PARAGRAPH
                        val savedAlign = currentAlign
                        flushCurrent(force = true)
                        ensureBlock(kind = savedKind, align = savedAlign, checked = false, explicit = true)
                    }
                } else {
                    if (currentRuns.isNotEmpty() || pendingImplicitLine) {
                        flushCurrent(force = true)
                    }
                    pendingImplicitLine = true
                }
            }
            "ul" -> {
                if (!isClose) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    pendingImplicitLine = false
                    listStack.add(if (attrs["data-list"] == "check") RichBlockKind.CHECK else RichBlockKind.BULLET)
                } else if (listStack.isNotEmpty()) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    listStack.removeAt(listStack.lastIndex)
                }
            }
            "ol" -> {
                if (!isClose) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    pendingImplicitLine = false
                    listStack.add(RichBlockKind.ORDERED)
                } else if (listStack.isNotEmpty()) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    listStack.removeAt(listStack.lastIndex)
                }
            }
            "li" -> {
                if (!isClose) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    val listKind = listStack.lastOrNull() ?: RichBlockKind.BULLET
                    val align = attrs["data-align"]?.takeIf { it == "center" || it == "right" }
                    val checked = listKind == RichBlockKind.CHECK && attrs["data-checked"] == "true"
                    ensureBlock(kind = listKind, align = align, checked = checked, explicit = true)
                } else {
                    flushCurrent(force = true)
                }
            }
            "div" -> {
                if (!isClose) {
                    if (currentRuns.isNotEmpty() || currentExplicit) flushCurrent()
                    pendingImplicitLine = false
                    val align = attrs["data-align"]?.takeIf { it == "center" || it == "right" }
                    ensureBlock(kind = RichBlockKind.PARAGRAPH, align = align, checked = false, explicit = true)
                } else {
                    flushCurrent(force = true)
                }
            }
            "b", "i", "u", "s", "span" -> {
                if (!isClose) {
                    val prev = activeStyle()
                    val next =
                        when (tag) {
                            "b" -> prev.copy(bold = true)
                            "i" -> prev.copy(italic = true)
                            "u" -> prev.copy(underline = true)
                            "s" -> prev.copy(strike = true)
                            "span" -> {
                                val c = attrs["data-color"]?.takeIf { it != "ink" && it in NOTE_TEXT_COLOR_IDS }
                                if (c != null) prev.copy(color = c) else prev
                            }
                            else -> prev
                        }
                    styleStack.add(tag to next)
                } else {
                    val idx = styleStack.indexOfLast { it.first == tag }
                    if (idx != -1) {
                        while (styleStack.size > idx) styleStack.removeAt(styleStack.lastIndex)
                    }
                }
            }
        }
    }
    if (currentRuns.isNotEmpty() || currentExplicit) {
        flushCurrent()
    }
    return RichNoteDocument(blocks)
}

private fun serializeInlineRuns(runs: List<RichTextRun>): String {
    val cleanRuns = coalesceRuns(runs)
    if (cleanRuns.isEmpty()) return ""
    val sb = StringBuilder()
    for (run in cleanRuns) {
        val st = run.style.normalized()
        if (st.color != null) sb.append("""<span data-color="${st.color}">""")
        if (st.bold) sb.append("<b>")
        if (st.italic) sb.append("<i>")
        if (st.underline) sb.append("<u>")
        if (st.strike) sb.append("<s>")
        sb.append(escapeRichText(run.text))
        if (st.strike) sb.append("</s>")
        if (st.underline) sb.append("</u>")
        if (st.italic) sb.append("</i>")
        if (st.bold) sb.append("</b>")
        if (st.color != null) sb.append("</span>")
    }
    return sb.toString()
}

private fun serializeDocumentUnbounded(doc: RichNoteDocument): String {
    if (doc.isEmpty()) return ""
    val blocks = doc.blocks
    if (blocks.size == 1 && blocks[0].kind == RichBlockKind.PARAGRAPH && blocks[0].align == null) {
        return serializeInlineRuns(blocks[0].runs)
    }

    val out = StringBuilder()
    var i = 0
    while (i < blocks.size) {
        val block = blocks[i]
        if (block.kind == RichBlockKind.PARAGRAPH) {
            val alignAttr =
                if (block.align == "center" || block.align == "right") {
                    """ data-align="${block.align}""""
                } else {
                    ""
                }
            val inner = serializeInlineRuns(block.runs)
            out.append("<div").append(alignAttr).append(">")
            out.append(inner.ifEmpty { "<br>" })
            out.append("</div>")
            i++
        } else {
            val listKind = block.kind
            val openTag =
                when (listKind) {
                    RichBlockKind.BULLET -> "<ul>"
                    RichBlockKind.ORDERED -> "<ol>"
                    RichBlockKind.CHECK -> """<ul data-list="check">"""
                    RichBlockKind.PARAGRAPH -> ""
                }
            val closeTag = if (listKind == RichBlockKind.ORDERED) "</ol>" else "</ul>"
            out.append(openTag)
            while (i < blocks.size && blocks[i].kind == listKind) {
                val item = blocks[i]
                val attrs = StringBuilder()
                if (item.align == "center" || item.align == "right") {
                    attrs.append(""" data-align="${item.align}"""")
                }
                if (listKind == RichBlockKind.CHECK && item.checked) {
                    attrs.append(""" data-checked="true"""")
                }
                out.append("<li").append(attrs).append(">")
                out.append(serializeInlineRuns(item.runs))
                out.append("</li>")
                i++
            }
            out.append(closeTag)
        }
    }
    return sanitizeRichText(out.toString())
}

/** Serializes a [RichNoteDocument] to sanitized HTML within [NOTE_HTML_MAX_LEN]. */
fun serializeRichNoteHtml(doc: RichNoteDocument): String {
    val full = serializeDocumentUnbounded(doc)
    if (full.length <= NOTE_HTML_MAX_LEN) return full

    // Progressively drop trailing characters from the last block if HTML exceeds server limit.
    val trimmedBlocks = doc.blocks.map { it.copy(runs = it.runs.toList()) }.toMutableList()
    while (trimmedBlocks.isNotEmpty()) {
        val candidate = serializeDocumentUnbounded(RichNoteDocument(trimmedBlocks))
        if (candidate.length <= NOTE_HTML_MAX_LEN) return candidate
        val lastIdx = trimmedBlocks.lastIndex
        val last = trimmedBlocks[lastIdx]
        if (last.runs.isEmpty()) {
            trimmedBlocks.removeAt(lastIdx)
        } else {
            val runs = last.runs.toMutableList()
            val lastRun = runs.last()
            if (lastRun.text.length <= 16) {
                runs.removeAt(runs.lastIndex)
            } else {
                runs[runs.lastIndex] = lastRun.copy(text = lastRun.text.dropLast(max(8, lastRun.text.length / 4)))
            }
            if (runs.isEmpty() && trimmedBlocks.size > 1) {
                trimmedBlocks.removeAt(lastIdx)
            } else {
                trimmedBlocks[lastIdx] = last.copy(runs = runs)
            }
        }
    }
    return ""
}

/**
 * Toggles a checklist `<li>` block directly on the canvas (`BoardItem.jsx:188-196`) without
 * entering edit mode. Returns the updated `content` JSONObject, or null if not toggleable.
 */
fun toggleNoteChecklistBlock(content: JSONObject, blockIndex: Int): JSONObject? {
    val doc = parseRichNoteHtml(noteSourceHtml(content))
    if (blockIndex !in doc.blocks.indices) return null
    val target = doc.blocks[blockIndex]
    if (target.kind != RichBlockKind.CHECK) return null
    val updatedBlocks =
        doc.blocks.mapIndexed { idx, block ->
            if (idx == blockIndex) block.copy(checked = !block.checked) else block
        }
    val nextHtml = serializeRichNoteHtml(RichNoteDocument(updatedBlocks))
    val nextText = richTextToPlain(nextHtml).take(BOARD_TEXT_MAX_LEN)
    return content.copyJson().apply {
        put("text", nextText)
        put("html", nextHtml)
    }
}

// ---- Pure-Kotlin Rich Note Editor State Machine ----

data class EditableRichBlock(
    val id: String = UUID.randomUUID().toString(),
    val kind: RichBlockKind = RichBlockKind.PARAGRAPH,
    val align: String? = null,
    val checked: Boolean = false,
    val text: String = "",
    val charStyles: List<RichInlineStyle> = emptyList(),
    val selStart: Int = 0,
    val selEnd: Int = 0,
) {
    init {
        require(charStyles.size == text.length) {
            "charStyles.size (${charStyles.size}) must equal text.length (${text.length})"
        }
    }

    fun toRichNoteBlock(): RichNoteBlock {
        if (text.isEmpty()) return RichNoteBlock(kind = kind, align = align, checked = checked, runs = emptyList())
        val runs = mutableListOf<RichTextRun>()
        var start = 0
        var curStyle = charStyles[0].normalized()
        for (i in 1 until text.length) {
            val nextStyle = charStyles[i].normalized()
            if (nextStyle != curStyle) {
                runs.add(RichTextRun(text.substring(start, i), curStyle))
                start = i
                curStyle = nextStyle
            }
        }
        runs.add(RichTextRun(text.substring(start), curStyle))
        return RichNoteBlock(kind = kind, align = align, checked = checked, runs = runs)
    }
}

data class RichNoteEditorState(
    val blocks: List<EditableRichBlock>,
    val focusedIndex: Int = 0,
    val pendingStyle: RichInlineStyle = RichInlineStyle(),
    val fontSize: String = "m",
) {
    companion object {
        fun fromNote(content: JSONObject?, style: JSONObject?): RichNoteEditorState {
            val doc = parseRichNoteHtml(noteSourceHtml(content))
            val editableBlocks =
                if (doc.blocks.isEmpty()) {
                    listOf(EditableRichBlock())
                } else {
                    doc.blocks.map { block ->
                        val sb = StringBuilder()
                        val styles = mutableListOf<RichInlineStyle>()
                        for (run in block.runs) {
                            val st = run.style.normalized()
                            sb.append(run.text)
                            repeat(run.text.length) { styles.add(st) }
                        }
                        val str = sb.toString()
                        EditableRichBlock(
                            kind = block.kind,
                            align = block.align,
                            checked = block.checked,
                            text = str,
                            charStyles = styles,
                            selStart = str.length,
                            selEnd = str.length,
                        )
                    }
                }
            val lastIdx = editableBlocks.lastIndex
            val lastStyles = editableBlocks[lastIdx].charStyles
            val initPending = lastStyles.lastOrNull() ?: RichInlineStyle()
            val sz = style?.s("fontSize").orEmpty().let { if (it in setOf("s", "m", "l")) it else "m" }
            return RichNoteEditorState(
                blocks = editableBlocks,
                focusedIndex = lastIdx,
                pendingStyle = initPending,
                fontSize = sz,
            )
        }
    }

    private fun safeFocus(): Int = focusedIndex.coerceIn(0, blocks.lastIndex)

    private fun totalPlainLength(candidateBlocks: List<EditableRichBlock>): Int =
        candidateBlocks.sumOf { it.text.length } + max(0, candidateBlocks.size - 1)

    fun activeBlock(): EditableRichBlock = blocks[safeFocus()]

    fun activeInlineStyle(): RichInlineStyle {
        val block = activeBlock()
        val lo = min(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        val hi = max(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        if (hi > lo) {
            return block.charStyles[lo]
        }
        return pendingStyle
    }

    fun activeBlockKind(): RichBlockKind = activeBlock().kind

    fun activeAlign(): String = activeBlock().align ?: "left"

    private fun styleAtCursor(block: EditableRichBlock, selStart: Int, selEnd: Int): RichInlineStyle? {
        if (block.text.isEmpty()) return null
        val lo = min(selStart, selEnd).coerceIn(0, block.text.length)
        val hi = max(selStart, selEnd).coerceIn(0, block.text.length)
        return when {
            hi > lo -> block.charStyles[lo]
            lo > 0 -> block.charStyles[lo - 1]
            else -> block.charStyles[0]
        }
    }

    fun focusBlock(index: Int, selStart: Int? = null, selEnd: Int? = null): RichNoteEditorState {
        if (index !in blocks.indices) return this
        val block = blocks[index]
        val nextS = (selStart ?: block.selStart).coerceIn(0, block.text.length)
        val nextE = (selEnd ?: block.selEnd).coerceIn(0, block.text.length)
        val updated =
            blocks.mapIndexed { i, b ->
                if (i == index) b.copy(selStart = nextS, selEnd = nextE) else b
            }
        val nextPending = styleAtCursor(block, nextS, nextE) ?: pendingStyle
        return copy(blocks = updated, focusedIndex = index, pendingStyle = nextPending)
    }

    fun selectCurrentBlock(): RichNoteEditorState {
        val idx = safeFocus()
        val block = blocks[idx]
        val updated =
            blocks.mapIndexed { i, b ->
                if (i == idx) b.copy(selStart = 0, selEnd = b.text.length) else b
            }
        val nextPending = block.charStyles.firstOrNull() ?: pendingStyle
        return copy(blocks = updated, pendingStyle = nextPending)
    }

    fun updateBlockText(index: Int, rawNewText: String, rawSelStart: Int, rawSelEnd: Int): RichNoteEditorState {
        if (index !in blocks.indices) return this
        val oldBlock = blocks[index]
        val newText = rawNewText.replace("\r\n", "\n").replace('\r', '\n')
        val clampedSelStart = rawSelStart.coerceIn(0, newText.length)
        val clampedSelEnd = rawSelEnd.coerceIn(0, newText.length)

        if (newText == oldBlock.text) {
            val updated =
                blocks.mapIndexed { i, b ->
                    if (i == index) b.copy(selStart = clampedSelStart, selEnd = clampedSelEnd) else b
                }
            val nextPending = styleAtCursor(oldBlock, clampedSelStart, clampedSelEnd) ?: pendingStyle
            return copy(blocks = updated, focusedIndex = index, pendingStyle = nextPending)
        }

        // Compute common prefix & suffix to preserve inline styles on untouched characters.
        val oldText = oldBlock.text
        var prefix = 0
        val minLen = min(oldText.length, newText.length)
        while (prefix < minLen && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        var oldSuffix = oldText.length
        var newSuffix = newText.length
        while (oldSuffix > prefix && newSuffix > prefix && oldText[oldSuffix - 1] == newText[newSuffix - 1]) {
            oldSuffix--
            newSuffix--
        }

        val otherCharsCount = totalPlainLength(blocks) - oldBlock.text.length
        val maxForBlock = max(0, BOARD_TEXT_MAX_LEN - otherCharsCount)
        val insertedCount = newSuffix - prefix
        val keptPrefixCount = prefix
        val keptSuffixCount = oldText.length - oldSuffix
        val allowedInsert = max(0, maxForBlock - keptPrefixCount - keptSuffixCount)
        val effectiveNewText: String
        val effectiveInsertedLen: Int
        val effectiveSelStart: Int
        val effectiveSelEnd: Int
        if (insertedCount > allowedInsert) {
            val truncatedInsert = newText.substring(prefix, prefix + allowedInsert)
            effectiveNewText = oldText.substring(0, prefix) + truncatedInsert + oldText.substring(oldSuffix)
            effectiveInsertedLen = allowedInsert
            effectiveSelStart = min(clampedSelStart, prefix + allowedInsert)
            effectiveSelEnd = min(clampedSelEnd, prefix + allowedInsert)
        } else {
            effectiveNewText = newText
            effectiveInsertedLen = insertedCount
            effectiveSelStart = clampedSelStart
            effectiveSelEnd = clampedSelEnd
        }

        val effectiveStyles = ArrayList<RichInlineStyle>(effectiveNewText.length)
        for (i in 0 until prefix) effectiveStyles.add(oldBlock.charStyles[i])
        repeat(effectiveInsertedLen) { effectiveStyles.add(pendingStyle.normalized()) }
        for (i in oldSuffix until oldText.length) effectiveStyles.add(oldBlock.charStyles[i])

        // If no newline was typed, simply update the block in place.
        if ('\n' !in effectiveNewText) {
            val updatedBlock =
                oldBlock.copy(
                    text = effectiveNewText,
                    charStyles = effectiveStyles,
                    selStart = effectiveSelStart,
                    selEnd = effectiveSelEnd,
                )
            val updated = blocks.mapIndexed { i, b -> if (i == index) updatedBlock else b }
            return copy(blocks = updated, focusedIndex = index)
        }

        // Pressing Enter on an empty list item exits the list to a plain paragraph.
        if (effectiveNewText == "\n" && oldBlock.kind != RichBlockKind.PARAGRAPH) {
            val exited =
                oldBlock.copy(
                    kind = RichBlockKind.PARAGRAPH,
                    checked = false,
                    text = "",
                    charStyles = emptyList(),
                    selStart = 0,
                    selEnd = 0,
                )
            val updated = blocks.mapIndexed { i, b -> if (i == index) exited else b }
            return copy(blocks = updated, focusedIndex = index)
        }

        // Split by '\n' into consecutive blocks inheriting kind and align.
        val parts = mutableListOf<Pair<String, List<RichInlineStyle>>>()
        var segStart = 0
        for (pos in effectiveNewText.indices) {
            if (effectiveNewText[pos] == '\n') {
                parts.add(effectiveNewText.substring(segStart, pos) to effectiveStyles.subList(segStart, pos).toList())
                segStart = pos + 1
            }
        }
        parts.add(effectiveNewText.substring(segStart) to effectiveStyles.subList(segStart, effectiveNewText.length).toList())

        val newBlocks =
            parts.mapIndexed { partIdx, (partText, partStyles) ->
                if (partIdx == 0) {
                    oldBlock.copy(
                        text = partText,
                        charStyles = partStyles,
                        selStart = partText.length,
                        selEnd = partText.length,
                    )
                } else {
                    EditableRichBlock(
                        kind = oldBlock.kind,
                        align = oldBlock.align,
                        checked = false,
                        text = partText,
                        charStyles = partStyles,
                        selStart = 0,
                        selEnd = 0,
                    )
                }
            }

        val merged =
            buildList {
                addAll(blocks.subList(0, index))
                addAll(newBlocks)
                addAll(blocks.subList(index + 1, blocks.size))
            }
        val targetFocus = (index + newBlocks.size - 1).coerceIn(0, merged.lastIndex)
        return copy(blocks = merged, focusedIndex = targetFocus)
    }

    fun handleBackspaceAtStart(index: Int): RichNoteEditorState {
        if (index !in blocks.indices) return this
        val cur = blocks[index]
        if (cur.kind != RichBlockKind.PARAGRAPH) {
            val updated =
                blocks.mapIndexed { i, b ->
                    if (i == index) b.copy(kind = RichBlockKind.PARAGRAPH, checked = false) else b
                }
            return copy(blocks = updated, focusedIndex = index)
        }
        if (index == 0) return this
        val prev = blocks[index - 1]
        val joinOffset = prev.text.length
        val mergedPrev =
            prev.copy(
                text = prev.text + cur.text,
                charStyles = prev.charStyles + cur.charStyles,
                selStart = joinOffset,
                selEnd = joinOffset,
            )
        val mergedList =
            buildList {
                addAll(blocks.subList(0, index - 1))
                add(mergedPrev)
                addAll(blocks.subList(index + 1, blocks.size))
            }
        return copy(blocks = mergedList, focusedIndex = index - 1)
    }

    private fun updateInlineFormatting(
        selector: (RichInlineStyle) -> Boolean,
        mutator: (RichInlineStyle, Boolean) -> RichInlineStyle,
    ): RichNoteEditorState {
        val idx = safeFocus()
        val block = blocks[idx]
        val lo = min(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        val hi = max(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        if (hi > lo) {
            val allOn = (lo until hi).all { selector(block.charStyles[it]) }
            val nextStyles =
                block.charStyles.mapIndexed { pos, st ->
                    if (pos in lo until hi) mutator(st, !allOn).normalized() else st
                }
            val nextPending = mutator(pendingStyle, !allOn).normalized()
            val updated =
                blocks.mapIndexed { i, b ->
                    if (i == idx) b.copy(charStyles = nextStyles) else b
                }
            return copy(blocks = updated, pendingStyle = nextPending)
        }
        val curOn = selector(pendingStyle)
        return copy(pendingStyle = mutator(pendingStyle, !curOn).normalized())
    }

    fun toggleBold(): RichNoteEditorState =
        updateInlineFormatting({ it.bold }) { st, on -> st.copy(bold = on) }

    fun toggleItalic(): RichNoteEditorState =
        updateInlineFormatting({ it.italic }) { st, on -> st.copy(italic = on) }

    fun toggleUnderline(): RichNoteEditorState =
        updateInlineFormatting({ it.underline }) { st, on -> st.copy(underline = on) }

    fun toggleStrike(): RichNoteEditorState =
        updateInlineFormatting({ it.strike }) { st, on -> st.copy(strike = on) }

    fun setTextColor(colorId: String): RichNoteEditorState {
        val normColor = colorId.takeIf { it != "ink" && it in NOTE_TEXT_COLOR_IDS }
        val idx = safeFocus()
        val block = blocks[idx]
        val lo = min(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        val hi = max(block.selStart, block.selEnd).coerceIn(0, block.text.length)
        val nextPending = pendingStyle.copy(color = normColor).normalized()
        if (hi > lo) {
            val nextStyles =
                block.charStyles.mapIndexed { pos, st ->
                    if (pos in lo until hi) st.copy(color = normColor).normalized() else st
                }
            val updated =
                blocks.mapIndexed { i, b ->
                    if (i == idx) b.copy(charStyles = nextStyles) else b
                }
            return copy(blocks = updated, pendingStyle = nextPending)
        }
        return copy(pendingStyle = nextPending)
    }

    fun toggleListKind(target: RichBlockKind): RichNoteEditorState {
        if (target == RichBlockKind.PARAGRAPH) return this
        val idx = safeFocus()
        val block = blocks[idx]
        val nextKind = if (block.kind == target) RichBlockKind.PARAGRAPH else target
        val updated =
            blocks.mapIndexed { i, b ->
                if (i == idx) b.copy(kind = nextKind, checked = false) else b
            }
        return copy(blocks = updated)
    }

    fun toggleBlockChecked(index: Int): RichNoteEditorState {
        if (index !in blocks.indices || blocks[index].kind != RichBlockKind.CHECK) return this
        val updated =
            blocks.mapIndexed { i, b ->
                if (i == index) b.copy(checked = !b.checked) else b
            }
        return copy(blocks = updated)
    }

    fun setAlign(align: String): RichNoteEditorState {
        val nextAlign = when (align) {
            "center" -> "center"
            "right" -> "right"
            else -> null
        }
        val idx = safeFocus()
        val updated =
            blocks.mapIndexed { i, b ->
                if (i == idx) b.copy(align = nextAlign) else b
            }
        return copy(blocks = updated)
    }

    fun setFontSize(sizeKey: String): RichNoteEditorState =
        copy(fontSize = if (sizeKey in setOf("s", "m", "l")) sizeKey else "m")

    fun toDocument(): RichNoteDocument = RichNoteDocument(blocks.map { it.toRichNoteBlock() })

    fun toCommitResult(): Pair<String, String> {
        val html = serializeRichNoteHtml(toDocument())
        val plain = richTextToPlain(html).take(BOARD_TEXT_MAX_LEN)
        return plain to html
    }
}
