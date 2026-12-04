package wang.jscloud.journey

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardRichNoteAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitText(text: String, substring: Boolean = false, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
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
            setRequestProperty("Connection", "close")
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
            setRequestProperty("Connection", "close")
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
    fun boardRichNoteFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val stylesNoteId = args.getString("stylesNoteId")
        val checklistNoteId = args.getString("checklistNoteId")
        val interopNoteId = args.getString("interopNoteId")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        // 1. Verify rich notes seeded from Web render and format bar screenshot
        waitText("粗体", substring = true)
        waitText("订酒店", substring = true)
        waitText("大字牛皮纸", substring = true)

        if (!stylesNoteId.isNullOrBlank()) {
            // Open rich note directly via Edit (proving B3 guard is removed)
            performCustomAction("board-item-$stylesNoteId", "编辑")
            waitTag("board-edit-note-dialog")
            waitTag("board-note-format-bar")
            // Open color picker row for format bar screenshot
            compose.onNodeWithTag("board-fmt-color").performClick()
            waitTag("board-fmt-color-red")
            compose.waitForIdle()
            SystemClock.sleep(250)
            capture("android-board-note-format-bar")
            compose.onNodeWithTag("board-fmt-color").performClick()
            compose.onNodeWithTag("board-edit-note-cancel").performClick()
            waitTagGone("board-edit-note-dialog")
        }

        // 2. Bidirectional SSE interop with Playwright Web
        if (!coordUrl.isNullOrBlank()) {
            clearBoardSelection()
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Create note with bold + red color + fontSize 'l'
            val a2w1Cmd = coordWait(coordUrl, "go_a2w_1")!!
            val a2w1Text = a2w1Cmd.getJSONObject("data").getString("text")
            compose.onNodeWithTag("board-tool-sticker").performClick()
            waitTag("board-sticker-sheet")
            compose.onNodeWithTag("board-panel-tab-note").performClick()
            compose.onNodeWithTag("board-add-note-yellow").performClick()
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-fmt-bold").performClick()
            compose.onNodeWithTag("board-fmt-color").performClick()
            waitTag("board-fmt-color-red")
            compose.onNodeWithTag("board-fmt-color-red").performClick()
            compose.onNodeWithTag("board-fmt-size-l").performClick()
            compose.onNodeWithTag("board-edit-note-input").performTextInput(a2w1Text)
            coordPost(coordUrl, "a2w_1_commit")
            compose.onNodeWithTag("board-edit-note-save").performClick()
            waitTagGone("board-edit-note-dialog")
            waitText(a2w1Text, substring = true)
            coordPost(coordUrl, "a2w_1_done")

            // A->W #2: Edit interopNote to checklist + center alignment
            val a2w2Cmd = coordWait(coordUrl, "go_a2w_2")!!
            val a2w2Text = a2w2Cmd.getJSONObject("data").getString("text")
            performCustomAction("board-item-$interopNoteId", "编辑")
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-fmt-check").performClick()
            compose.onNodeWithTag("board-fmt-align-center").performClick()
            compose.onNodeWithTag("board-edit-note-input").performTextInput("：$a2w2Text")
            coordPost(coordUrl, "a2w_2_commit")
            compose.onNodeWithTag("board-edit-note-save").performClick()
            waitTagGone("board-edit-note-dialog")
            waitText(a2w2Text, substring = true)
            coordPost(coordUrl, "a2w_2_done")

            // A->W #3: Toggle 2nd checklist item ("买车票") directly on canvas without editing
            coordWait(coordUrl, "go_a2w_3")
            clearBoardSelection()
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            val checkTag = "board-note-check-$checklistNoteId-1"
            waitTag(checkTag)
            coordPost(coordUrl, "a2w_3_commit")
            compose.onNodeWithTag(checkTag).performClick()
            compose.waitUntil(10000) {
                compose.onNodeWithTag(checkTag).fetchSemanticsNode()
                    .config[SemanticsProperties.StateDescription] == "已完成"
            }
            coordPost(coordUrl, "a2w_3_done")

            // A->W #4: Edit existing rich stylesNote appending italic + underline text
            val a2w4Cmd = coordWait(coordUrl, "go_a2w_4")!!
            val a2w4Text = a2w4Cmd.getJSONObject("data").getString("text")
            performCustomAction("board-item-$stylesNoteId", "编辑")
            waitTag("board-edit-note-dialog")
            compose.onNodeWithTag("board-edit-note-input-1").performClick()
            compose.onNodeWithTag("board-fmt-italic").performClick()
            compose.onNodeWithTag("board-fmt-underline").performClick()
            compose.onNodeWithTag("board-edit-note-input-1").performTextInput(" $a2w4Text")
            coordPost(coordUrl, "a2w_4_commit")
            compose.onNodeWithTag("board-edit-note-save").performClick()
            waitTagGone("board-edit-note-dialog")
            waitText(a2w4Text, substring = true)
            coordPost(coordUrl, "a2w_4_done")

            // Prepare for Web -> Android
            clearBoardSelection()
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1: bold + purple + large size
            val w1 = coordWait(coordUrl, "w2a_1_saved")!!
            val t1a = SystemClock.uptimeMillis()
            waitText(w1.getJSONObject("data").getString("text"), substring = true, timeoutMillis = 15000)
            val t1b = SystemClock.uptimeMillis()
            coordPost(coordUrl, "w2a_1_seen")
            android.util.Log.i("B4Timing", "W2A #1 waitText=${t1b - t1a}ms post=${SystemClock.uptimeMillis() - t1b}ms")

            // W->A #2: checklist
            val w2 = coordWait(coordUrl, "w2a_2_saved")!!
            val t2a = SystemClock.uptimeMillis()
            val w2Text = w2.getJSONObject("data").getString("text")
            val w2ItemId = w2.getJSONObject("data").getString("itemId")
            waitText(w2Text, substring = true, timeoutMillis = 15000)
            waitTag("board-note-check-$w2ItemId-0", timeoutMillis = 15000)
            val t2b = SystemClock.uptimeMillis()
            coordPost(coordUrl, "w2a_2_seen")
            android.util.Log.i("B4Timing", "W2A #2 wait=${t2b - t2a}ms post=${SystemClock.uptimeMillis() - t2b}ms")

            // W->A #3: canvas checklist toggle on 3rd item ("换日元")
            val w3 = coordWait(coordUrl, "w2a_3_saved")!!
            val t3a = SystemClock.uptimeMillis()
            val w3ItemId = w3.getJSONObject("data").getString("itemId")
            val w3Idx = w3.getJSONObject("data").getInt("blockIdx")
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("board-note-check-$w3ItemId-$w3Idx")
                    .fetchSemanticsNodes()
                    .firstOrNull()
                    ?.config
                    ?.get(SemanticsProperties.StateDescription) == "已完成"
            }
            val t3b = SystemClock.uptimeMillis()
            coordPost(coordUrl, "w2a_3_seen")
            android.util.Log.i("B4Timing", "W2A #3 wait=${t3b - t3a}ms post=${SystemClock.uptimeMillis() - t3b}ms")

            // W->A #4: right align + strike
            val w4 = coordWait(coordUrl, "w2a_4_saved")!!
            val t4a = SystemClock.uptimeMillis()
            waitText(w4.getJSONObject("data").getString("text"), substring = true, timeoutMillis = 15000)
            val t4b = SystemClock.uptimeMillis()
            coordPost(coordUrl, "w2a_4_seen")
            android.util.Log.i("B4Timing", "W2A #4 wait=${t4b - t4a}ms post=${SystemClock.uptimeMillis() - t4b}ms")
        }

        // 3. Light & Dark screenshots in same fit viewport
        clearBoardSelection()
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
    fun talkbackRichNoteWorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)

        // 1. Create a note via sticker panel (no drag)
        compose.onNodeWithContentDescription("贴纸").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-note").performClick()
        compose.onNodeWithContentDescription("添加暖黄便签").performClick()
        waitTag("board-edit-note-dialog")

        // 2. Verify all format bar controls have accessible descriptions
        listOf(
            "粗体",
            "斜体",
            "下划线",
            "删除线",
            "项目符号列表",
            "编号列表",
            "勾选清单",
            "左对齐",
            "居中",
            "右对齐",
            "小字",
            "中字",
            "大字",
            "文字颜色",
            "全选当前段落",
        ).forEach { desc ->
            waitDesc(desc, substring = false)
        }

        // 3. Type plain text, select whole paragraph via accessible button, apply checklist + bold + blue + large size
        val label = "无障碍富文本${SystemClock.uptimeMillis()}"
        compose.onNodeWithTag("board-edit-note-input").performTextInput(label)
        compose.onNodeWithContentDescription("全选当前段落").performClick()
        compose.onNodeWithContentDescription("粗体").performClick()
        compose.onNodeWithContentDescription("勾选清单").performClick()
        compose.onNodeWithContentDescription("大字").performClick()
        compose.onNodeWithContentDescription("文字颜色").performClick()
        waitDesc("文字颜色：蓝", substring = false)
        compose.onNodeWithContentDescription("文字颜色：蓝").performClick()
        compose.onNodeWithTag("board-edit-note-save").performClick()
        waitTagGone("board-edit-note-dialog")

        // 4. Verify note appears, clear selection so handles don't cover checkbox, and toggle checklist on canvas
        waitDesc("便签：$label", substring = true)
        clearBoardSelection()
        compose.onNodeWithContentDescription(label, substring = false).performClick()
        compose.waitUntil(10000) {
            compose.onNodeWithContentDescription(label, substring = false)
                .fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "已完成"
        }

        // 5. Undo checklist toggle via toolbar Undo button
        compose.onNodeWithContentDescription("撤销").performClick()
        compose.waitUntil(10000) {
            compose.onNodeWithContentDescription(label, substring = false)
                .fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "未完成"
        }

        // 6. Re-open rich note via custom accessibility action "编辑", toggle italic + center, and save
        val createdNoteTag =
            compose.onAllNodes(
                androidx.compose.ui.test.SemanticsMatcher("tbNote") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                        it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains(label)
                }
            ).fetchSemanticsNodes().first().config[SemanticsProperties.TestTag]
        performCustomAction(createdNoteTag, "编辑")
        waitTag("board-edit-note-dialog")
        compose.onNodeWithContentDescription("全选当前段落").performClick()
        compose.onNodeWithContentDescription("斜体").performClick()
        compose.onNodeWithContentDescription("居中").performClick()
        compose.onNodeWithTag("board-edit-note-save").performClick()
        waitTagGone("board-edit-note-dialog")
        waitDesc("便签：$label", substring = true)
    }
}
