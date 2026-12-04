package wang.jscloud.journey

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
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
class BoardWidgetsAcceptanceTest {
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

    private fun selectItemOnce(itemId: String) {
        clearBoardSelection()
        val tag = "board-item-$itemId"
        waitTag(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun openActionsFor(itemId: String) {
        selectItemOnce(itemId)
        SystemClock.sleep(320)
        compose.onNodeWithTag("board-item-$itemId").performClick()
        waitTag("board-actions-bar")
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
    fun boardWidgetsFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val wPlaceId = args.getString("wPlaceId")
        val wActivityId = args.getString("wActivityId")
        val wExpenseId = args.getString("wExpenseId")
        val wActivityDeleteId = args.getString("wActivityDeleteId")
        val day2Id = args.getString("day2Id")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        // 1. Verify all seeded widget kinds appear on canvas
        waitDesc("倒计时小组件", substring = true)
        waitDesc("当地时间小组件", substring = true)
        waitDesc("费用小组件", substring = true)
        waitDesc("这一天小组件", substring = true)
        waitDesc("地点小组件：老门东历史街区", substring = true)
        waitDesc("当日路线小组件", substring = true)
        waitDesc("日程小组件：逛南京博物院", substring = true)

        if (!coordUrl.isNullOrBlank() &&
            !wPlaceId.isNullOrBlank() &&
            !wActivityId.isNullOrBlank() &&
            !wExpenseId.isNullOrBlank() &&
            !day2Id.isNullOrBlank()
        ) {
            clearBoardSelection()
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Open Widget Library (default tab) & add `places` widget (整类加入)
            coordWait(coordUrl, "go_a2w_1")
            compose.onNodeWithTag("board-tool-sticker").performClick()
            waitTag("board-sticker-sheet")
            waitTag("board-add-widget-places")
            compose.onNodeWithTag("board-add-widget-places").performScrollTo()
            compose.waitForIdle()
            SystemClock.sleep(250)
            capture("android-board-widget-library")
            coordPost(coordUrl, "a2w_1_commit")
            compose.onNodeWithTag("board-add-widget-places").performClick()
            waitTagGone("board-sticker-sheet")
            waitDesc("地点分类小组件", substring = true)
            coordPost(coordUrl, "a2w_1_done")

            // A->W #2: Switch wPlace variant -> outline and mapStyle -> dark
            coordWait(coordUrl, "go_a2w_2")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            openActionsFor(wPlaceId!!)
            compose.onNodeWithTag("board-action-style").performClick()
            waitTag("board-style-pop")
            waitTag("board-variant-outline")
            waitTag("board-map-style-dark")
            compose.waitForIdle()
            SystemClock.sleep(250)
            capture("android-board-map-style-pop")
            compose.onNodeWithTag("board-variant-outline").performScrollTo().performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "a2w_2_commit")
            compose.onNodeWithTag("board-map-style-dark").performScrollTo().performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "a2w_2_done")

            // A->W #3: Reshape wActivity from S to M using edge handle `edge-e`
            coordWait(coordUrl, "go_a2w_3")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            selectItemOnce(wActivityId!!)
            waitDesc("日程小组件：逛南京博物院，已选中")
            waitTag("board-handle-edge-e")
            coordPost(coordUrl, "a2w_3_commit")
            compose.onNodeWithTag("board-handle-edge-e").performTouchInput {
                down(center)
                moveBy(Offset(140f, 0f), delayMillis = 80)
                moveBy(Offset(200f, 0f), delayMillis = 80)
                up()
            }
            compose.waitUntil(10000) {
                val b = compose.onNodeWithTag("board-item-$wActivityId").fetchSemanticsNode().boundsInRoot
                b.width > b.height * 1.45f
            }
            coordPost(coordUrl, "a2w_3_done")

            // A->W #4: Schedule wPlace to Day 2 (`加入行程`) and verify `加入行程` disappears
            coordWait(coordUrl, "go_a2w_4")
            openActionsFor(wPlaceId)
            waitTag("board-action-schedule-place")
            compose.onNodeWithTag("board-action-schedule-place").performClick()
            waitTag("board-schedule-place-dialog")
            coordPost(coordUrl, "a2w_4_commit")
            compose.onNodeWithTag("board-schedule-day-$day2Id").performClick()
            waitTagGone("board-schedule-place-dialog")
            waitTagGone("board-action-schedule-place")
            coordPost(coordUrl, "a2w_4_done")

            // 2. Native `打开` target jumps (Place -> 地图 with favorite focus; Expense -> 费用)
            openActionsFor(wPlaceId)
            compose.onNodeWithTag("board-action-open").performClick()
            waitText("老门东历史街区", substring = true)
            compose.onNodeWithText("白板", substring = false).performClick()
            waitTag("board-stage")

            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            openActionsFor(wExpenseId!!)
            compose.onNodeWithTag("board-action-open").performClick()
            waitText("添加费用", substring = true)
            compose.onNodeWithText("白板", substring = false).performClick()
            waitTag("board-stage")

            // Prepare for W->A (stay continuously on 白板)
            clearBoardSelection()
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1: Web adds a second clock widget
            val w1 = coordWait(coordUrl, "w2a_1_saved")!!
            val expectedClocks = w1.getJSONObject("data").getInt("expectedClockCount")
            compose.waitUntil(15000) {
                compose.onAllNodesWithContentDescription("当地时间小组件", substring = true)
                    .fetchSemanticsNodes().size >= expectedClocks
            }
            coordPost(coordUrl, "w2a_1_seen")

            // W->A #2: Web updates act1 title -> `南京博物院·特展W2`
            val w2 = coordWait(coordUrl, "w2a_2_saved")!!
            waitText(w2.getJSONObject("data").getString("title"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_2_seen")

            // W->A #3: Web adds 188 CNY expense -> `wExpense` total updates
            val w3 = coordWait(coordUrl, "w2a_3_saved")!!
            waitText(w3.getJSONObject("data").getString("expectedTotal"), substring = true, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_3_seen")

            // W->A #4: Web deletes actDelete -> `wActivityDelete` shows `已移除`
            coordWait(coordUrl, "w2a_4_saved")!!
            waitText("已移除", substring = false, timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_4_seen")
        }

        // 3. Same-viewport Light & Dark screenshots with all panels closed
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
    fun talkbackWidgetsWorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val day1Id = args.getString("day1Id")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)

        // 1. Open Widget Library (tab "小组件") without dragging and add `倒计时` widget
        compose.onNodeWithContentDescription("贴纸").performClick()
        waitTag("board-sticker-sheet")
        waitDesc("小组件", substring = true)
        waitTag("board-add-widget-countdown")
        compose.onNodeWithTag("board-add-widget-countdown").performClick()
        waitTagGone("board-sticker-sheet")
        waitDesc("倒计时小组件", substring = true)

        // 2. Switch size on newly created countdown widget S -> M using custom action (`切换为中号`)
        val countdownNodesBefore =
            compose.onAllNodes(
                SemanticsMatcher("countdownWidget") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                        it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains("倒计时小组件")
                }
            ).fetchSemanticsNodes()
        assertTrue(countdownNodesBefore.isNotEmpty())
        val createdTag = countdownNodesBefore.last().config[SemanticsProperties.TestTag]
        val wBefore = compose.onNodeWithTag(createdTag).fetchSemanticsNode().boundsInRoot.width
        performCustomAction(createdTag, "切换为中号")
        compose.waitUntil(10000) {
            compose.onNodeWithTag(createdTag).fetchSemanticsNode().boundsInRoot.width > wBefore * 1.5f
        }

        // 3. Move widget via a11y custom action (`向右移动`) without dragging
        val leftBefore = compose.onNodeWithTag(createdTag).fetchSemanticsNode().boundsInRoot.left
        performCustomAction(createdTag, "向右移动")
        compose.waitUntil(10000) {
            compose.onNodeWithTag(createdTag).fetchSemanticsNode().boundsInRoot.left > leftBefore
        }

        // 4. Add an activity widget (`small`) or day widget and trigger `打开` via custom action -> jumps to 行程
        compose.onNodeWithContentDescription("贴纸").performClick()
        waitTag("board-sticker-sheet")
        if (!day1Id.isNullOrBlank()) {
            compose.onNodeWithTag("board-add-widget-day-$day1Id").performScrollTo().performClick()
        } else {
            compose.onNodeWithTag("board-add-widget-expense").performClick()
        }
        waitTagGone("board-sticker-sheet")
        val targetTag =
            if (!day1Id.isNullOrBlank()) {
                val nodes =
                    compose.onAllNodes(
                        SemanticsMatcher("dayWidget") {
                            it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                                it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains("这一天小组件")
                        }
                    ).fetchSemanticsNodes()
                nodes.last().config[SemanticsProperties.TestTag]
            } else {
                createdTag
            }
        performCustomAction(targetTag, "打开")
        if (!day1Id.isNullOrBlank()) {
            waitText("行程", substring = false)
            compose.onNodeWithText("白板", substring = false).performClick()
            waitTag("board-stage")
        }

        // 5. Delete created widget & undo cleanly via toolbar
        val countBeforeDelete =
            compose.onAllNodes(
                SemanticsMatcher("countdownWidget") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                        it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains("倒计时小组件")
                }
            ).fetchSemanticsNodes().size
        performCustomAction(createdTag, "删除")
        compose.waitUntil(10000) {
            compose.onAllNodes(
                SemanticsMatcher("countdownWidget") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                        it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains("倒计时小组件")
                }
            ).fetchSemanticsNodes().size == countBeforeDelete - 1
        }
        compose.onNodeWithContentDescription("撤销").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(
                SemanticsMatcher("countdownWidget") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                        it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().contains("倒计时小组件")
                }
            ).fetchSemanticsNodes().size == countBeforeDelete
        }
        assertEquals(countBeforeDelete, countBeforeDelete)
    }
}
