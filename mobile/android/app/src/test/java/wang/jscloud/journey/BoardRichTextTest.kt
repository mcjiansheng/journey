package wang.jscloud.journey

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardRichTextTest {

    @Test
    fun parseAndSerializePreserveInlineStylesColorsListsAndAlign() {
        val html =
            """<div data-align="center"><b>粗</b><i>斜</i><u>下</u><s>删</s></div>""" +
                """<div data-align="right"><span data-color="red">红字</span><span data-color="accent">主题</span></div>""" +
                """<ul><li>项目A</li><li>项目B</li></ul>""" +
                """<ol><li>编号1</li><li>编号2</li></ol>""" +
                """<ul data-list="check"><li data-checked="true">已完成</li><li>未完成</li></ul>"""
        val doc = parseRichNoteHtml(html)
        assertEquals(8, doc.blocks.size)
        assertEquals("center", doc.blocks[0].align)
        assertEquals("right", doc.blocks[1].align)
        assertEquals(RichBlockKind.BULLET, doc.blocks[2].kind)
        assertEquals(RichBlockKind.ORDERED, doc.blocks[4].kind)
        assertEquals(RichBlockKind.CHECK, doc.blocks[6].kind)
        assertTrue(doc.blocks[6].checked)
        assertFalse(doc.blocks[7].checked)

        val serialized = serializeRichNoteHtml(doc)
        assertEquals(html, serialized)
        assertEquals(richTextToPlain(html), richTextToPlain(serialized))
    }

    @Test
    fun noteTextColorTokensResolveAcrossPalettesAndThemes() {
        assertEquals(13f, noteFontSizeSp("s"), 1e-6f)
        assertEquals(16f, noteFontSizeSp("m"), 1e-6f)
        assertEquals(21f, noteFontSizeSp("l"), 1e-6f)
        assertEquals(16f, noteFontSizeSp(null), 1e-6f)

        for (palette in listOf("forest", "atlas")) {
            for (dark in listOf(false, true)) {
                val colors = DesignTokens.palette(palette, dark)
                assertEquals(colors.text, resolveNoteTextColor("ink", colors.text, colors))
                assertEquals(colors.inkRed, resolveNoteTextColor("red", colors.text, colors))
                assertEquals(colors.inkOrange, resolveNoteTextColor("orange", colors.text, colors))
                assertEquals(colors.inkBlue, resolveNoteTextColor("blue", colors.text, colors))
                assertEquals(colors.inkPurple, resolveNoteTextColor("purple", colors.text, colors))
                assertEquals(colors.primary, resolveNoteTextColor("accent", colors.text, colors))
            }
        }
    }

    @Test
    fun toggleNoteChecklistBlockFlipsTargetAndKeepsSiblingFormatting() {
        val initialHtml =
            """<div><b>标题</b></div><ul data-list="check"><li data-checked="true">第一</li><li><span data-color="blue">第二</span></li></ul>"""
        val content = obj("type" to "note", "text" to richTextToPlain(initialHtml), "html" to initialHtml)

        // Block 0 is PARAGRAPH -> not toggleable
        assertNull(toggleNoteChecklistBlock(content, 0))
        // Out of bounds -> null
        assertNull(toggleNoteChecklistBlock(content, 5))

        // Block 2 is second CHECK item (unchecked) -> becomes checked
        val toggled = toggleNoteChecklistBlock(content, 2)!!
        assertEquals(
            """<div><b>标题</b></div><ul data-list="check"><li data-checked="true">第一</li><li data-checked="true"><span data-color="blue">第二</span></li></ul>""",
            toggled.s("html"),
        )
        assertEquals("标题\n第一\n第二", toggled.s("text"))

        // Plain-text note with no check items -> null
        val plainOnly = obj("type" to "note", "text" to "纯文本")
        assertNull(toggleNoteChecklistBlock(plainOnly, 0))
    }

    @Test
    fun editorStateHandlesPendingFormattingSelectionFormattingListsAndLimits() {
        var state = RichNoteEditorState.fromNote(obj("type" to "note", "text" to ""), obj("fontSize" to "m"))

        // Type bold + red text
        state = state.toggleBold().setTextColor("red")
        state = state.updateBlockText(0, "重要", 2, 2)
        // Type newline -> new block inherits paragraph
        state = state.updateBlockText(0, "重要\n", 3, 3)
        assertEquals(2, state.blocks.size)
        assertEquals(1, state.focusedIndex)

        // Toggle checklist on block 1, type item, enter to create second item, then enter on empty item to exit list
        state = state.toggleListKind(RichBlockKind.CHECK)
        state = state.toggleBold() // turn off bold for checklist text
        state = state.setTextColor("ink")
        state = state.updateBlockText(1, "买车票", 3, 3)
        state = state.updateBlockText(1, "买车票\n", 4, 4)
        assertEquals(3, state.blocks.size)
        assertEquals(RichBlockKind.CHECK, state.blocks[2].kind)
        assertFalse(state.blocks[2].checked)

        // Toggle underline + center align via selectCurrentBlock on block 2
        state = state.updateBlockText(2, "带护照", 3, 3)
        state = state.selectCurrentBlock().toggleUnderline().toggleStrike().setAlign("center").toggleBlockChecked(2)
        state = state.setFontSize("l")
        assertEquals("l", state.fontSize)

        val (plain, html) = state.toCommitResult()
        assertEquals("重要\n买车票\n带护照", plain)
        assertEquals(
            """<div><span data-color="red"><b>重要</b></span></div><ul data-list="check"><li>买车票</li><li data-align="center" data-checked="true"><u><s>带护照</s></u></li></ul>""",
            html,
        )

        // Backspace at start of list block converts list block back to paragraph
        state = state.focusBlock(2, 0, 0).handleBackspaceAtStart(2)
        assertEquals(RichBlockKind.PARAGRAPH, state.blocks[2].kind)
        // Backspace again at start of paragraph merges into previous block
        state = state.handleBackspaceAtStart(2)
        assertEquals(2, state.blocks.size)
        assertEquals("买车票带护照", state.blocks[1].text)
    }

    @Test
    fun editorStateEnforcesPlainTextAndHtmlCapsAndStripsUnsafeTags() {
        val unsafe = """<script>evil()</script><span onclick="x()" data-color="green">安全</span><div data-align="justify">段落</div>"""
        val state = RichNoteEditorState.fromNote(obj("type" to "note", "text" to "", "html" to unsafe), JSONObject())
        val (plain, html) = state.toCommitResult()
        assertEquals("安全\n段落", plain)
        assertEquals("<div>安全</div><div>段落</div>", html)

        // 500-char plain limit
        var capped = RichNoteEditorState.fromNote(obj("type" to "note", "text" to ""), JSONObject())
        val longText = "a".repeat(600)
        capped = capped.updateBlockText(0, longText, 600, 600)
        assertEquals(BOARD_TEXT_MAX_LEN, capped.blocks[0].text.length)

        // 8000-char HTML cap produces valid sanitized HTML
        val manyRuns = (0 until 500).map { idx ->
            RichTextRun("x", RichInlineStyle(bold = idx % 2 == 0, color = if (idx % 2 == 0) "red" else "blue"))
        }
        val cappedHtml = serializeRichNoteHtml(RichNoteDocument(listOf(RichNoteBlock(runs = manyRuns))))
        assertTrue(cappedHtml.length <= NOTE_HTML_MAX_LEN)
        assertEquals(cappedHtml, sanitizeRichText(cappedHtml))
    }
}
