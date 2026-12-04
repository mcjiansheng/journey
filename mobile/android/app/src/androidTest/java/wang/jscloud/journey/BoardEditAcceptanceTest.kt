package wang.jscloud.journey

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardEditAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitText(text: String, substring: Boolean = false, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTextGone(text: String, substring: Boolean = true, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitTag(tag: String, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTagGone(tag: String, timeoutMillis: Long = 10000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitDesc(desc: String, substring: Boolean = true, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithContentDescription(desc, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitDescGone(desc: String, substring: Boolean = true, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithContentDescription(desc, substring = substring).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory =
            File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance")
                .apply { mkdirs() }
        val shot = instrumentation.uiAutomation.takeScreenshot()
        FileOutputStream(File(directory, "$name.png")).use {
            shot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        shot.recycle()
    }

    private fun setTheme(label: String) {
        compose.onNodeWithContentDescription("我的设置").performClick()
        waitText("外观")
        compose.onNodeWithText("外观").performClick()
        compose.onAllNodesWithText(label, substring = false).onLast().performClick()
        waitText("完成")
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("外观").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun loginAndOpenBoard(identifier: String, password: String, tripName: String) {
        compose.waitUntil(30000) {
            compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("我的设置").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("邮箱或手机号").performTextInput(identifier)
            compose.onNodeWithText("密码").performTextInput(password)
            compose.onAllNodesWithText("登录").onLast().performClick()
        }
        if (compose.onAllNodesWithText("白板", substring = false).fetchSemanticsNodes().isEmpty()) {
            waitText(tripName)
            compose.onNodeWithText(tripName).performClick()
            waitText("白板")
        }
        compose.onNodeWithText("白板", substring = false).performClick()
        waitTag("board-title-chip")
        waitTag("board-zoom-bar")
        waitTag("board-toolbar")
    }

    private fun clearBoardSelection() {
        val stageBounds = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        val safePt = Offset(stageBounds.width - 24f, 140f)
        compose.onNodeWithTag("board-stage").performTouchInput {
            click(safePt)
        }
        compose.waitForIdle()
    }

    private fun toStageLocal(rootOffset: Offset): Offset {
        val stageBounds = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        return rootOffset - stageBounds.topLeft
    }

    private fun performCustomAction(tag: String, label: String) {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val act = node.config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { act.action() }
        compose.waitForIdle()
    }

    private fun coordPost(coordUrl: String?, name: String, data: JSONObject = JSONObject()) {
        if (coordUrl.isNullOrBlank()) return
        val conn = (URL("${coordUrl.trimEnd('/')}/event").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 5000
            readTimeout = 10000
        }
        val payload = JSONObject().apply {
            put("name", name)
            put("data", data)
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        assertTrue("coordPost($name) failed with HTTP $code", code in 200..299)
    }

    private fun coordWait(coordUrl: String?, name: String, timeoutMs: Long = 120000): JSONObject? {
        if (coordUrl.isNullOrBlank()) return null
        val url = URL("${coordUrl.trimEnd('/')}/wait?name=$name&timeoutMs=$timeoutMs")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = (timeoutMs + 5000).toInt()
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        conn.disconnect()
        assertTrue("coordWait($name) failed ($code): $body", code in 200..299)
        return JSONObject(body)
    }

    @Test
    fun boardEditFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val plainNoteId = args.getString("plainNoteId")
        val alignTargetId = args.getString("alignTargetId")
        val richNoteId = args.getString("richNoteId")
        val todoId = args.getString("todoId")
        val sectionId = args.getString("sectionId")
        val lockedNoteId = args.getString("lockedNoteId")
        val strokeId = args.getString("strokeId")
        val deletedSeedId = args.getString("deletedSeedId")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        waitText("普通便签", substring = true)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        // 1. Five creations + three editors + empty text discard
        // 1a. Note (auto opens note editor)
        compose.onNodeWithTag("board-tool-sticker").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-note").performClick()
        compose.onNodeWithTag("board-add-note-yellow").performClick()
        waitTag("board-edit-note-dialog")
        compose.onNodeWithTag("board-edit-note-input").performTextInput("B3新建便签")
        compose.onNodeWithTag("board-edit-note-save").performClick()
        waitTagGone("board-edit-note-dialog")
        waitText("B3新建便签", substring = true)

        // 1b. Todo (auto opens todo editor sheet: title, add items, reorder)
        compose.onNodeWithTag("board-tool-sticker").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-note").performClick()
        compose.onNodeWithTag("board-add-todo").performClick()
        waitTag("board-edit-todo-sheet")
        compose.onNodeWithTag("board-edit-todo-title").performTextClearance()
        compose.onNodeWithTag("board-edit-todo-title").performTextInput("B3清单")
        compose.onNodeWithTag("board-edit-todo-new-input").performTextInput("机票")
        compose.onNodeWithTag("board-edit-todo-add-btn").performClick()
        compose.onNodeWithTag("board-edit-todo-new-input").performTextInput("酒店")
        compose.onNodeWithTag("board-edit-todo-add-btn").performClick()
        compose.onAllNodesWithContentDescription("上移").onLast().performClick()
        compose.onNodeWithTag("board-edit-todo-done").performClick()
        waitTagGone("board-edit-todo-sheet")
        waitText("B3清单", substring = true)

        // 1c. Section (auto opens section rename dialog)
        compose.onNodeWithTag("board-tool-sticker").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-note").performClick()
        compose.onNodeWithTag("board-add-section").performClick()
        waitTag("board-edit-section-dialog")
        compose.onNodeWithTag("board-edit-section-input").performTextInput("B3新分区")
        compose.onNodeWithTag("board-edit-section-save").performClick()
        waitTagGone("board-edit-section-dialog")
        waitText("B3新分区", substring = true)

        // 1d. Emoji (Chinese search -> add -> verify recorded in 最近)
        compose.onNodeWithTag("board-tool-sticker").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-emoji").performClick()
        waitTag("board-emoji-search")
        compose.onNodeWithTag("board-emoji-search").performTextInput("太阳")
        waitTag("board-emoji-☀️")
        compose.onNodeWithTag("board-emoji-☀️").performClick()
        waitTagGone("board-sticker-sheet")
        waitDesc("表情：☀️", substring = true)
        compose.onNodeWithTag("board-tool-sticker").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-emoji").performClick()
        waitText("最近")
        compose.onNodeWithContentDescription("关闭").performClick()
        waitTagGone("board-sticker-sheet")

        // 1e. Text tool: empty text auto-discards without Undo / Recent Deletions; non-empty saves
        val stageBounds0 = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        val emptyTapPt = Offset(stageBounds0.width - 36f, 160f)
        compose.onNodeWithTag("board-tool-text").performClick()
        compose.onNodeWithTag("board-stage").performTouchInput { click(emptyTapPt) }
        waitTag("board-edit-text-dialog")
        compose.onNodeWithTag("board-edit-text-save").performClick()
        waitTagGone("board-edit-text-dialog")

        compose.onNodeWithTag("board-tool-text").performClick()
        compose.onNodeWithTag("board-stage").performTouchInput { click(emptyTapPt) }
        waitTag("board-edit-text-dialog")
        compose.onNodeWithTag("board-edit-text-input").performTextInput("B3新增文字")
        compose.onNodeWithTag("board-edit-text-save").performClick()
        waitTagGone("board-edit-text-dialog")
        waitText("B3新增文字", substring = true)

        // 2. Rich-HTML note is directly editable in native editor (B4 removed B3 plain-only guard)
        if (!richNoteId.isNullOrBlank()) {
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("board-item-$richNoteId").performClick()
            SystemClock.sleep(320)
            compose.onNodeWithTag("board-item-$richNoteId").performClick()
            waitTag("board-actions-bar")
            compose.onNodeWithTag("board-action-edit").performClick()
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-edit-note-cancel").performClick()
            waitTagGone("board-edit-note-dialog")
        }

        // 3. Todo non-selected toggle
        if (!todoId.isNullOrBlank()) {
            clearBoardSelection()
            compose.onNodeWithContentDescription("带护照").performClick()
            compose.waitUntil(10000) {
                val node = compose.onNodeWithContentDescription("带护照").fetchSemanticsNode()
                node.config[SemanticsProperties.StateDescription] == "已完成"
            }
        }

        // 4. Selection -> Re-tap action bar & arrange rail -> Capture selected-actions screenshot
        val targetId = plainNoteId ?: ""
        assertTrue("plainNoteId arg required", targetId.isNotBlank())
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("board-item-$targetId").performClick()
        waitTag("board-handle-se")
        assertTrue(
            "Action bar should NOT open on first tap",
            compose.onAllNodesWithTag("board-actions-bar").fetchSemanticsNodes().isEmpty(),
        )
        SystemClock.sleep(320)
        compose.onNodeWithTag("board-item-$targetId").performClick()
        waitTag("board-actions-bar")
        waitTag("board-arrange-rail")
        SystemClock.sleep(200)
        capture("android-board-selected-actions")

        // Color & Style variant & Arrange rail
        compose.onNodeWithTag("board-action-color").performClick()
        waitTag("board-color-pink")
        compose.onNodeWithTag("board-color-pink").performClick()
        compose.onNodeWithTag("board-action-style").performClick()
        waitTag("board-variant-tape")
        compose.onNodeWithTag("board-variant-tape").performClick()
        compose.onNodeWithTag("board-arrange-front").performClick()
        compose.onNodeWithTag("board-arrange-back").performClick()

        // Duplicate, delete via arrange rail (toast undo), undo restore, then delete duplicate again
        compose.onNodeWithTag("board-arrange-duplicate").performClick()
        var dupTag: String? = null
        compose.waitUntil(10000) {
            val found =
                compose.onAllNodes(
                    SemanticsMatcher("selectedDup") {
                        val tag = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                        val desc = it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()
                        tag.startsWith("board-item-") && tag != "board-item-$targetId" && desc.contains("已选中")
                    }
                ).fetchSemanticsNodes().firstOrNull()
            dupTag = found?.config?.getOrElse(SemanticsProperties.TestTag) { "" }
            !dupTag.isNullOrBlank()
        }
        val duplicateTag = dupTag!!
        SystemClock.sleep(320)
        compose.onNodeWithTag(duplicateTag).performClick()
        waitTag("board-arrange-delete")
        compose.onNodeWithTag("board-arrange-delete").performClick()
        waitTag("board-toast-banner")
        waitTag("board-toast-undo")
        compose.onNodeWithTag("board-toast-undo").performClick()
        waitTagGone("board-toast-banner")
        waitTag(duplicateTag)
        performCustomAction(duplicateTag, "删除")

        // Lock badge shown ONLY when selected
        if (!lockedNoteId.isNullOrBlank()) {
            clearBoardSelection()
            assertTrue(compose.onAllNodesWithTag("board-lock-$lockedNoteId").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("board-item-$lockedNoteId").performClick()
            waitTag("board-lock-$lockedNoteId")
            clearBoardSelection()
            waitTagGone("board-lock-$lockedNoteId")
        }

        // 5. Canvas long-press context menu
        val stageB = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("board-stage").performTouchInput {
            down(Offset(stageB.width - 26f, 150f))
            advanceEventTime(550)
            up()
        }
        waitTag("board-context-menu")
        waitText("在这里贴便签")
        waitText("全选")
        waitText("适应全板")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        waitTagGone("board-context-menu")

        // 6. Drag with Snap Guides -> capture android-board-guides while holding
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        if (!alignTargetId.isNullOrBlank()) {
            val plainRect = compose.onNodeWithTag("board-item-$targetId").fetchSemanticsNode().boundsInRoot
            val targetRect = compose.onNodeWithTag("board-item-$alignTargetId").fetchSemanticsNode().boundsInRoot
            val startPt = toStageLocal(plainRect.center)
            val dx = maxOf(28f, (targetRect.left - plainRect.right) * 0.25f)
            compose.onNodeWithTag("board-item-$targetId").performClick()
            waitTag("board-handle-se")
            compose.onNodeWithTag("board-stage").performTouchInput {
                down(startPt)
                moveBy(Offset(dx, 2f), delayMillis = 80)
            }
            compose.waitUntil(5000) {
                compose.onAllNodesWithTag("board-snap-guides").fetchSemanticsNodes().isNotEmpty()
            }
            capture("android-board-guides")
            compose.onNodeWithTag("board-stage").performTouchInput { up() }
            compose.waitForIdle()
        }

        // Stroke resize + Note side resize & rotate
        if (!strokeId.isNullOrBlank()) {
            compose.onNodeWithTag("board-item-$strokeId").performClick()
            waitTag("board-handle-se")
            compose.onNodeWithTag("board-handle-se").performTouchInput {
                down(center)
                moveBy(Offset(28f, 18f), delayMillis = 60)
                up()
            }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("board-item-$targetId").performClick()
        waitTag("board-handle-side-e")
        compose.onNodeWithTag("board-handle-side-e").performTouchInput {
            down(center)
            moveBy(Offset(24f, 0f), delayMillis = 60)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("board-handle-rotate").performTouchInput {
            down(center)
            moveBy(Offset(24f, 10f), delayMillis = 60)
            up()
        }
        compose.waitForIdle()

        // 7. Marquee multi-select -> capture android-board-marquee while dragging -> align & wrap in section
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        val pRect = compose.onNodeWithTag("board-item-$targetId").fetchSemanticsNode().boundsInRoot
        val aRect =
            if (!alignTargetId.isNullOrBlank()) compose.onNodeWithTag("board-item-$alignTargetId").fetchSemanticsNode().boundsInRoot
            else pRect
        val pLocal = toStageLocal(pRect.topLeft)
        val aBottomRightLocal = toStageLocal(aRect.bottomRight)
        val mStart = Offset((pLocal.x - 14f).coerceAtLeast(10f), (pLocal.y - 14f).coerceAtLeast(64f))
        val mEnd =
            Offset(
                (aBottomRightLocal.x + 14f).coerceAtMost(stageB.width - 10f),
                (aBottomRightLocal.y + 14f).coerceAtMost(stageB.height - 130f),
            )
        compose.onNodeWithTag("board-tool-marquee").performClick()
        compose.onNodeWithTag("board-stage").performTouchInput {
            down(mStart)
            moveTo(mEnd, delayMillis = 120)
        }
        waitTag("board-marquee-rect")
        compose.waitForIdle()
        SystemClock.sleep(250)
        capture("android-board-marquee")
        compose.onNodeWithTag("board-stage").performTouchInput { up() }
        waitTag("board-group-box")

        // Open action bar on selection via accessibility click or re-tap, align & wrap
        SystemClock.sleep(320)
        compose.onNodeWithTag("board-item-$targetId").performSemanticsAction(SemanticsActions.OnClick)
        waitTag("board-actions-bar")
        compose.onNodeWithTag("board-action-align").performClick()
        waitTag("board-align-top")
        compose.onNodeWithTag("board-align-top").performClick()
        compose.onNodeWithTag("board-action-wrap-section").performClick()
        waitTag("board-edit-section-dialog")
        compose.onNodeWithTag("board-edit-section-input").performTextInput("框选合集")
        compose.onNodeWithTag("board-edit-section-save").performClick()
        waitTagGone("board-edit-section-dialog")
        waitText("框选合集", substring = true)

        // 8. Recent deletions sheet + restore + capture android-board-recent-deletions
        if (!deletedSeedId.isNullOrBlank()) {
            compose.onNodeWithTag("board-more-btn").performClick()
            waitTag("board-more-recent-deletions")
            compose.onNodeWithTag("board-more-recent-deletions").performClick()
            waitTag("board-recent-deletions-sheet")
            waitTag("board-restore-$deletedSeedId")
            SystemClock.sleep(200)
            capture("android-board-recent-deletions")
            compose.onNodeWithTag("board-restore-$deletedSeedId").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("board-recent-deletions-close").performClick()
            waitTagGone("board-recent-deletions-sheet")
            waitText("初始已删便签", substring = true)
        }

        // Toolbar Undo & Redo
        compose.onNodeWithTag("board-tool-undo").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("board-tool-redo").performClick()
        compose.waitForIdle()

        // 9. Bidirectional SSE interop with Playwright Web (port 4339 coord server)
        if (!coordUrl.isNullOrBlank()) {
            clearBoardSelection()
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Create note
            val a2w1Cmd = coordWait(coordUrl, "go_a2w_1")!!
            val a2w1Text = a2w1Cmd.getJSONObject("data").getString("text")
            compose.onNodeWithTag("board-tool-sticker").performClick()
            waitTag("board-sticker-sheet")
            compose.onNodeWithTag("board-panel-tab-note").performClick()
            compose.onNodeWithTag("board-add-note-yellow").performClick()
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-edit-note-input").performTextInput(a2w1Text)
            coordPost(coordUrl, "a2w_1_commit")
            compose.onNodeWithTag("board-edit-note-save").performClick()
            waitTagGone("board-edit-note-dialog")
            waitText(a2w1Text, substring = true)
            coordPost(coordUrl, "a2w_1_done", JSONObject().put("text", a2w1Text))

            // A->W #2: Edit that note text
            val a2w2Cmd = coordWait(coordUrl, "go_a2w_2")!!
            val a2w2Text = a2w2Cmd.getJSONObject("data").getString("text")
            val createdNoteNode =
                compose.onAllNodes(
                    SemanticsMatcher("a2w1") {
                        it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                            it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains(a2w1Text)
                    }
                ).fetchSemanticsNodes().first()
            val createdNoteTag = createdNoteNode.config[SemanticsProperties.TestTag]
            performCustomAction(createdNoteTag, "编辑")
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-edit-note-input").performTextClearance()
            compose.onNodeWithTag("board-edit-note-input").performTextInput(a2w2Text)
            coordPost(coordUrl, "a2w_2_commit")
            compose.onNodeWithTag("board-edit-note-save").performClick()
            waitTagGone("board-edit-note-dialog")
            waitText(a2w2Text, substring = true)
            coordPost(coordUrl, "a2w_2_done", JSONObject().put("text", a2w2Text))

            // A->W #3: Rename section
            val a2w3Cmd = coordWait(coordUrl, "go_a2w_3")!!
            val a2w3Text = a2w3Cmd.getJSONObject("data").getString("text")
            val secTag = if (!sectionId.isNullOrBlank()) "board-item-$sectionId" else createdNoteTag
            performCustomAction(secTag, "编辑")
            waitTag("board-edit-section-dialog")
            compose.onNodeWithTag("board-edit-section-input").performTextClearance()
            compose.onNodeWithTag("board-edit-section-input").performTextInput(a2w3Text)
            coordPost(coordUrl, "a2w_3_commit")
            compose.onNodeWithTag("board-edit-section-save").performClick()
            waitTagGone("board-edit-section-dialog")
            waitText(a2w3Text, substring = true)
            coordPost(coordUrl, "a2w_3_done", JSONObject().put("text", a2w3Text))

            // A->W #4: Delete created note
            coordWait(coordUrl, "go_a2w_4")
            coordPost(coordUrl, "a2w_4_commit")
            performCustomAction(createdNoteTag, "删除")
            waitTextGone(a2w2Text, substring = true)
            coordPost(coordUrl, "a2w_4_done")

            // Prepare for W->A (stay continuously on 白板)
            clearBoardSelection()
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1..4
            val w1 = coordWait(coordUrl, "w2a_1_saved")!!
            waitText(w1.getJSONObject("data").getString("text"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_1_seen")

            val w2 = coordWait(coordUrl, "w2a_2_saved")!!
            waitText(w2.getJSONObject("data").getString("text"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_2_seen")

            val w3 = coordWait(coordUrl, "w2a_3_saved")!!
            waitText(w3.getJSONObject("data").getString("text"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_3_seen")

            val w4 = coordWait(coordUrl, "w2a_4_saved")!!
            waitTextGone(w4.getJSONObject("data").getString("deletedText"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_4_seen")
        }

        // 10. Final same-viewport Light & Dark screenshots with all panels/menus/selection closed
        clearBoardSelection()
        if (compose.onAllNodesWithTag("board-toast-banner").fetchSemanticsNodes().isNotEmpty()) {
            SystemClock.sleep(5200)
        }
        coordPost(coordUrl, "android_ready_for_screenshots")

        setTheme("浅色")
        clearBoardSelection()
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        SystemClock.sleep(800)
        capture("android-board-light")

        setTheme("深色")
        clearBoardSelection()
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        SystemClock.sleep(800)
        capture("android-board-dark")

        setTheme("浅色")
        coordPost(coordUrl, "android_done")
    }

    @Test
    fun talkbackAccessibleWorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)

        // Verify toolbar & menu accessibility labels
        listOf("撤销", "重做", "选择", "框选", "文字", "贴纸", "白板更多操作").forEach { desc ->
            waitDesc(desc, substring = false)
        }

        // 1. Create a note without dragging
        compose.onNodeWithContentDescription("贴纸").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-note").performClick()
        compose.onNodeWithContentDescription("添加暖黄便签").performClick()
        waitTag("board-edit-note-dialog")
        val uniqueLabel = "无障碍演练便签${SystemClock.uptimeMillis()}"
        compose.onNodeWithTag("board-edit-note-input").performTextInput(uniqueLabel)
        compose.onNodeWithTag("board-edit-note-save").performClick()
        waitTagGone("board-edit-note-dialog")
        waitDesc("便签：$uniqueLabel", substring = true)

        val matcher =
            SemanticsMatcher("a11yNote") {
                it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                    it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains(uniqueLabel)
            }
        val nodeTag = compose.onAllNodes(matcher).fetchSemanticsNodes().first().config[SemanticsProperties.TestTag]
        val beforeBounds = compose.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot

        // 2. Move via custom accessibility actions (no drag!)
        performCustomAction(nodeTag, "向右移动")
        compose.waitUntil(10000) {
            compose.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot.left > beforeBounds.left + 1f
        }
        performCustomAction(nodeTag, "向下移动")
        compose.waitUntil(10000) {
            val after = compose.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot
            after.left > beforeBounds.left + 1f && after.top > beforeBounds.top + 1f
        }

        // 3. Scale & Rotate & Lock/Unlock via custom accessibility actions
        val movedBounds = compose.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot
        performCustomAction(nodeTag, "放大")
        compose.waitUntil(10000) {
            val scaledBounds = compose.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot
            abs(scaledBounds.width - movedBounds.width) > 2f
        }
        performCustomAction(nodeTag, "顺时针旋转 15 度")
        performCustomAction(nodeTag, "锁定")
        compose.waitUntil(10000) {
            compose.onNodeWithTag(nodeTag).fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == "解锁" }
        }
        performCustomAction(nodeTag, "解锁")
        compose.waitUntil(10000) {
            compose.onNodeWithTag(nodeTag).fetchSemanticsNode().config[SemanticsActions.CustomActions].any { it.label == "锁定" }
        }

        // 4. Delete via custom accessibility action + Undo via toolbar button
        performCustomAction(nodeTag, "删除")
        waitTextGone(uniqueLabel, substring = true)
        compose.onNodeWithContentDescription("撤销").performClick()
        waitText(uniqueLabel, substring = true)
    }
}
