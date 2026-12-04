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
import androidx.compose.ui.test.moveTo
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
class BoardDrawAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitTag(tag: String, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTagGone(tag: String, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitText(text: String, substring: Boolean = false, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "acceptance").apply { mkdirs() }
        val file = File(dir, "$name.png")
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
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

    private fun performStageCustomAction(label: String) {
        val node = compose.onNodeWithTag("board-stage").fetchSemanticsNode()
        val act = node.config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { act.action() }
        compose.waitForIdle()
    }

    private fun boardItemCount(): Int =
        compose.onAllNodes(
            SemanticsMatcher("boardItemTag") {
                it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-")
            }
        ).fetchSemanticsNodes().size

    private fun strokeNodesWithStatePrefix(prefix: String) =
        compose.onAllNodes(
            SemanticsMatcher("strokeState:$prefix") { node ->
                val tag = node.config.getOrElse(SemanticsProperties.TestTag) { "" }
                val st = node.config.getOrElse(SemanticsProperties.StateDescription) { "" }
                tag.startsWith("board-item-") && st.startsWith(prefix)
            }
        ).fetchSemanticsNodes()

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
    fun boardDrawFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val seedNoteId = args.getString("seedNoteId")
        val seedUnlockedStrokeId = args.getString("seedUnlockedStrokeId")
        val seedLockedStrokeId = args.getString("seedLockedStrokeId")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        waitTag("board-item-${seedNoteId!!}")
        waitTag("board-item-${seedUnlockedStrokeId!!}")
        waitTag("board-item-${seedLockedStrokeId!!}")

        val initialCount = boardItemCount()
        assertTrue("Expected at least 3 seeded items", initialCount >= 3)

        // Single tap (<2 points) and 2-finger pan/zoom in PEN tool must NOT save strokes
        compose.onNodeWithTag("board-tool-pen").performClick()
        waitTag("board-draw-options")
        val stageBoundsInit = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("board-stage").performTouchInput {
            click(Offset(stageBoundsInit.width * 0.72f, stageBoundsInit.height * 0.25f))
        }
        compose.waitForIdle()
        SystemClock.sleep(250)
        assertEquals("Single tap must not create a stroke", initialCount, boardItemCount())

        compose.onNodeWithTag("board-stage").performTouchInput {
            val p1 = Offset(stageBoundsInit.width * 0.35f, stageBoundsInit.height * 0.40f)
            val p2 = Offset(stageBoundsInit.width * 0.65f, stageBoundsInit.height * 0.50f)
            down(0, p1)
            down(1, p2)
            moveTo(0, p1 + Offset(22f, 18f))
            moveTo(1, p2 + Offset(22f, 18f))
            up(0)
            up(1)
        }
        compose.waitForIdle()
        SystemClock.sleep(250)
        assertEquals("Two-finger pan must not create a stroke", initialCount, boardItemCount())

        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        if (!coordUrl.isNullOrBlank()) {
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Draw red 8px pen stroke passing through its own center in clear space
            coordWait(coordUrl, "go_a2w_1")
            compose.onNodeWithTag("board-tool-pen").performClick()
            waitTag("board-draw-options")
            compose.onNodeWithTag("board-pen-color-red").performClick()
            compose.onNodeWithTag("board-pen-size-8").performClick()
            compose.waitForIdle()
            SystemClock.sleep(200)
            capture("android-pen-options")

            val stageBounds = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
            val noteBounds = compose.onNodeWithTag("board-item-$seedNoteId").fetchSemanticsNode().boundsInRoot
            val unlockedBounds = compose.onNodeWithTag("board-item-$seedUnlockedStrokeId").fetchSemanticsNode().boundsInRoot
            val lockedBounds = compose.onNodeWithTag("board-item-$seedLockedStrokeId").fetchSemanticsNode().boundsInRoot

            val gapY = (noteBounds.bottom + unlockedBounds.top) / 2f - stageBounds.top
            val redLeft = noteBounds.left + 12f - stageBounds.left
            val redRight = noteBounds.left + noteBounds.width * 0.45f - stageBounds.left
            val redMidX = (redLeft + redRight) / 2f
            compose.onNodeWithTag("board-stage").performTouchInput {
                down(Offset(redLeft, gapY - 22f))
                moveTo(Offset(redMidX, gapY))
                moveTo(Offset(redRight, gapY + 22f))
                up()
            }
            coordPost(coordUrl, "a2w_1_commit")
            compose.waitUntil(15000) { strokeNodesWithStatePrefix("笔迹:pen,red,8").isNotEmpty() }
            coordPost(coordUrl, "a2w_1_done")

            // A->W #2: Draw yellow highlighter stroke across top half of seedNote
            coordWait(coordUrl, "go_a2w_2")
            compose.onNodeWithTag("board-tool-highlighter").performClick()
            waitTag("board-draw-options")
            compose.onNodeWithTag("board-hl-color-yellow").performClick()
            compose.waitForIdle()
            val hlY = noteBounds.top + noteBounds.height * 0.32f - stageBounds.top
            val hlStartX = noteBounds.left + 20f - stageBounds.left
            val hlEndX = noteBounds.right - 20f - stageBounds.left
            compose.onNodeWithTag("board-stage").performTouchInput {
                down(Offset(hlStartX, hlY))
                moveTo(Offset((hlStartX + hlEndX) / 2f, hlY + 6f))
                moveTo(Offset(hlEndX, hlY - 4f))
                up()
            }
            coordPost(coordUrl, "a2w_2_commit")
            compose.waitUntil(15000) { strokeNodesWithStatePrefix("笔迹:highlighter,yellow,16").isNotEmpty() }
            coordPost(coordUrl, "a2w_2_done")

            // A->W #3: Sweep eraser vertically across both seedUnlockedStroke and seedLockedStroke
            coordWait(coordUrl, "go_a2w_3")
            compose.onNodeWithTag("board-tool-eraser").performClick()
            compose.waitForIdle()
            val sweepX = unlockedBounds.center.x - stageBounds.left
            val sweepStartY = unlockedBounds.top - 24f - stageBounds.top
            val sweepEndY = lockedBounds.bottom + 24f - stageBounds.top
            compose.onNodeWithTag("board-stage").performTouchInput {
                down(Offset(sweepX, sweepStartY))
                moveTo(Offset(sweepX, unlockedBounds.center.y - stageBounds.top))
                moveTo(Offset(sweepX, lockedBounds.center.y - stageBounds.top))
                moveTo(Offset(sweepX, sweepEndY))
                up()
            }
            coordPost(coordUrl, "a2w_3_commit")
            waitTagGone("board-item-$seedUnlockedStrokeId", timeoutMs = 15000)
            waitTag("board-item-$seedLockedStrokeId", timeoutMs = 5000)
            // Restore erased stroke in 1 undo step
            SystemClock.sleep(300)
            compose.onNodeWithTag("board-tool-undo").performClick()
            waitTag("board-item-$seedUnlockedStrokeId", timeoutMs = 15000)
            coordPost(coordUrl, "a2w_3_done")

            // A->W #4: Switch to SELECT, select red pen stroke by tapping its center, resize via SE handle
            val a4 = coordWait(coordUrl, "go_a2w_4")
            val redStrokeId = a4!!.getJSONObject("data").getString("strokeId")
            compose.onNodeWithTag("board-tool-select").performClick()
            compose.waitForIdle()
            val redBounds = compose.onNodeWithTag("board-item-$redStrokeId").fetchSemanticsNode().boundsInRoot
            compose.onNodeWithTag("board-stage").performTouchInput {
                click(Offset(redBounds.center.x - stageBounds.left, redBounds.center.y - stageBounds.top))
            }
            waitTag("board-handle-se")
            compose.onNodeWithTag("board-handle-se", useUnmergedTree = true).performTouchInput {
                down(center)
                moveBy(Offset(48f, 36f))
                up()
            }
            coordPost(coordUrl, "a2w_4_commit")
            clearBoardSelection()
            coordPost(coordUrl, "a2w_4_done")

            // --- Phase B: Web -> Android (3 timed SSE steps) ---
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1: Web draws blue 4px pen stroke
            coordWait(coordUrl, "w2a_1_saved")
            compose.waitUntil(20000) { strokeNodesWithStatePrefix("笔迹:pen,blue,4").isNotEmpty() }
            coordPost(coordUrl, "w2a_1_seen")

            // W->A #2: Web draws pink highlighter across seedNote
            coordWait(coordUrl, "w2a_2_saved")
            compose.waitUntil(20000) { strokeNodesWithStatePrefix("笔迹:highlighter,pink,16").isNotEmpty() }
            coordPost(coordUrl, "w2a_2_seen")

            // W->A #3: Web erases seedUnlockedStroke
            coordWait(coordUrl, "w2a_3_saved")
            waitTagGone("board-item-$seedUnlockedStrokeId", timeoutMs = 20000)
            coordPost(coordUrl, "w2a_3_seen")

            // --- Phase C: Light & Dark same-viewport screenshots ---
            coordPost(coordUrl, "android_ready_for_screenshots")
            setTheme("浅色")
            compose.onNodeWithTag("board-tool-select").performClick()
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
    }

    @Test
    fun talkbackDrawWorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        // 1. Draw purple 8px pen stroke using stage custom action (no drag)
        compose.onNodeWithContentDescription("画笔").performClick()
        waitTag("board-draw-options")
        compose.onNodeWithContentDescription("画笔颜色：紫").performClick()
        compose.onNodeWithContentDescription("粗细 8 像素").performClick()
        performStageCustomAction("在画布中央用画笔画一笔")
        compose.waitUntil(15000) { strokeNodesWithStatePrefix("笔迹:pen,purple,8").isNotEmpty() }

        // 2. Draw green highlighter stroke using stage custom action (no drag)
        compose.onNodeWithContentDescription("荧光笔").performClick()
        waitTag("board-draw-options")
        compose.onNodeWithContentDescription("荧光笔颜色：绿").performClick()
        performStageCustomAction("在画布中央用荧光笔画一笔")
        compose.waitUntil(15000) { strokeNodesWithStatePrefix("笔迹:highlighter,green,16").isNotEmpty() }

        // 3. Erase top-most stroke via eraser custom action, then undo
        val beforeErase = boardItemCount()
        compose.onNodeWithContentDescription("橡皮").performClick()
        performStageCustomAction("擦除最上层笔迹")
        compose.waitUntil(15000) { boardItemCount() == beforeErase - 1 }

        compose.onNodeWithContentDescription("撤销").performClick()
        compose.waitUntil(15000) { boardItemCount() == beforeErase }
    }
}
