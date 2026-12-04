package wang.jscloud.journey

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardManagementAcceptanceTest {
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

    private fun acceptanceDir(): File {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        return File(ctx.getExternalFilesDir(null), "acceptance").apply { mkdirs() }
    }

    private fun capture(name: String) {
        val file = File(acceptanceDir(), "$name.png")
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

    private fun loginAndOpenTrip(identifier: String, password: String, tripName: String) {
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
    }

    private fun openBoardTab() {
        compose.onNodeWithText("白板", substring = false).performClick()
        waitTag("board-title-chip")
        waitTag("board-zoom-bar")
        waitTag("board-toolbar")
    }

    private fun boardItemCount(): Int =
        compose.onAllNodes(
            SemanticsMatcher("boardItemTag") {
                it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-")
            },
        ).fetchSemanticsNodes().size

    private fun coordPost(coordUrl: String?, name: String, data: JSONObject = JSONObject()) {
        if (coordUrl.isNullOrBlank()) return
        val conn = (URL("${coordUrl.trimEnd('/')}/event").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val payload = JSONObject().put("name", name).put("data", data).toString()
        conn.outputStream.use { it.write(payload.toByteArray()) }
        val code = conn.responseCode
        conn.disconnect()
        assertTrue("coordPost $name failed: HTTP $code", code in 200..299)
    }

    private fun coordWait(coordUrl: String?, name: String, timeoutMs: Long = 120000): JSONObject? {
        if (coordUrl.isNullOrBlank()) return null
        val url = URL("${coordUrl.trimEnd('/')}/wait?name=$name&timeoutMs=$timeoutMs")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = (timeoutMs + 5000).toInt()
        }
        val code = conn.responseCode
        val text =
            if (code in 200..299) conn.inputStream.bufferedReader().readText()
            else conn.errorStream?.bufferedReader()?.readText() ?: ""
        conn.disconnect()
        assertTrue("coordWait $name failed ($code): $text", code in 200..299)
        return JSONObject(text)
    }

    @Test
    fun boardManagementFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val tripName = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val activityId = args.getString("activityId")
        val favoriteName = args.getString("favoriteName") ?: "古鸡鸣寺"

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !tripName.isNullOrBlank(),
        )
        assertTrue("activityId arg required", !activityId.isNullOrBlank())

        loginAndOpenTrip(identifier!!, password!!, tripName!!)
        openBoardTab()

        if (!coordUrl.isNullOrBlank()) {
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Create new board & rename to "方案二"
            coordWait(coordUrl, "go_a2w_1")
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            compose.onNodeWithTag("board-switcher-create").performClick()
            waitTag("board-switcher-rename-input")
            compose.onNodeWithTag("board-switcher-rename-input").performTextReplacement("方案二")
            compose.onNodeWithTag("board-switcher-rename-save").performClick()
            coordPost(coordUrl, "a2w_1_commit")
            waitTagGone("board-switcher-dialog")
            waitText("方案二")
            coordPost(coordUrl, "a2w_1_done")

            // A->W #2a: Delete "方案二" (verify empty confirm copy) -> A->W #2b: Restore from 最近删除
            val go2a = coordWait(coordUrl, "go_a2w_2a")!!
            val newBoardId = go2a.getJSONObject("data").getString("boardId")
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            compose.onNodeWithTag("board-switcher-delete").performClick()
            waitTag("board-switcher-confirm-dialog")
            waitText("可以在「最近删除」中恢复。")
            compose.onNodeWithTag("board-switcher-confirm-delete").performClick()
            coordPost(coordUrl, "a2w_2a_commit")
            waitTagGone("board-switcher-dialog")

            coordWait(coordUrl, "go_a2w_2b")
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            compose.onNodeWithTag("board-switcher-deletions").performClick()
            waitTag("board-recent-deletions-sheet")
            waitTag("board-restore-board-$newBoardId")
            SystemClock.sleep(250)
            capture("android-recent-deletions-boards")
            compose.onNodeWithTag("board-restore-board-$newBoardId").performScrollTo().performClick()
            coordPost(coordUrl, "a2w_2b_commit")
            waitTagGone("board-recent-deletions-sheet")
            coordPost(coordUrl, "a2w_2_done")

            // Ensure 主白板 count baseline, then pin Activity + Day from 行程 (A->W #3)
            coordWait(coordUrl, "go_a2w_3")
            compose.onNodeWithText("行程", substring = false).performClick()
            waitTag("object-more-$activityId")
            compose.onNodeWithTag("object-more-$activityId").performScrollTo().performClick()
            waitTag("pin-activity-to-board-$activityId")
            compose.onNodeWithTag("pin-activity-to-board-$activityId").performClick()
            coordPost(coordUrl, "a2w_3_commit")
            waitTag("board-title-chip")
            waitText("主白板")
            val countAfterActivity = boardItemCount()
            coordPost(coordUrl, "a2w_3_done")

            // Also pin Day from 行程 day overflow menu
            compose.onNodeWithText("行程", substring = false).performClick()
            waitTag("day-menu-btn")
            compose.onNodeWithTag("day-menu-btn").performClick()
            waitTag("pin-day-to-board")
            compose.onNodeWithTag("pin-day-to-board").performClick()
            waitTag("board-title-chip")
            compose.waitUntil(15000) { boardItemCount() > countAfterActivity }
            val countAfterDay = boardItemCount()
            coordPost(coordUrl, "a2w_day_done")

            // A->W #4: Pin Favorite place from 地图 MapPlaceDetailSheet
            coordWait(coordUrl, "go_a2w_4")
            compose.onNodeWithText("地图", substring = false).performClick()
            waitText(favoriteName, substring = true)
            compose.onAllNodesWithText(favoriteName, substring = true).onFirst().performScrollTo().performClick()
            waitTag("pin-place-to-board")
            compose.onNodeWithTag("pin-place-to-board").performClick()
            coordPost(coordUrl, "a2w_4_commit")
            waitTag("board-title-chip")
            compose.waitUntil(15000) { boardItemCount() > countAfterDay }
            val countAfterPlace = boardItemCount()
            coordPost(coordUrl, "a2w_4_done")

            // A->W #5: Pin Expense from 费用 LedgerScreen
            coordWait(coordUrl, "go_a2w_5")
            compose.onNodeWithText("费用", substring = false).performClick()
            waitTag("pin-expense-to-board")
            compose.onNodeWithTag("pin-expense-to-board").performClick()
            coordPost(coordUrl, "a2w_5_commit")
            waitTag("board-title-chip")
            compose.waitUntil(15000) { boardItemCount() > countAfterPlace }
            coordPost(coordUrl, "a2w_5_done")

            // Android PNG Export: capture switcher menu, run full-board PNG export, verify non-blank PNG + Save to Gallery
            BoardExportTestHooks.lastExportFile = null
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            SystemClock.sleep(250)
            capture("android-board-switcher")
            compose.onNodeWithTag("board-switcher-export").performClick()
            waitTag("board-export-result-dialog", timeoutMs = 30000)

            val exportedFile = BoardExportTestHooks.lastExportFile
            assertNotNull("Expected BoardExportTestHooks.lastExportFile", exportedFile)
            assertTrue("Exported PNG file must exist and be non-empty", exportedFile!!.exists() && exportedFile.length() > 1024)
            assertTrue("Exported width >= 200", BoardExportTestHooks.lastExportWidth >= 200)
            assertTrue("Exported height >= 200", BoardExportTestHooks.lastExportHeight >= 200)
            val decoded = BitmapFactory.decodeFile(exportedFile.absolutePath)
            assertNotNull("Exported PNG must decode", decoded)
            assertFalse("Exported bitmap should be released cleanly", decoded == null)
            exportedFile.copyTo(File(acceptanceDir(), "android-exported-board.png"), overwrite = true)

            compose.onNodeWithTag("board-export-save-gallery").performClick()
            waitText("已存入相册")
            waitTagGone("board-export-result-dialog")

            // --- Phase B: Web -> Android (4 timed SSE steps) ---
            val beforeWebPinItems = boardItemCount()
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1: Web creates new board
            val w1 = coordWait(coordUrl, "w2a_1_saved")!!.getJSONObject("data")
            val webBoardId = w1.getString("boardId")
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            waitTag("board-switcher-item-$webBoardId")
            coordPost(coordUrl, "w2a_1_seen")

            // W->A #2: Web renames it to "网页路线板"
            coordWait(coordUrl, "w2a_2_saved")
            waitText("网页路线板")
            coordPost(coordUrl, "w2a_2_seen")
            // Switch/dismiss dialog back to 主白板
            compose.onNodeWithTag("board-switcher-item-default-board").performClick()
            waitTagGone("board-switcher-dialog")

            // W->A #3: Web pins expense -> Android sees pinned widget via SSE
            val w3 = coordWait(coordUrl, "w2a_3_saved")!!.getJSONObject("data")
            val webPinnedId = w3.getString("itemId")
            val webPinnedBoardId = w3.getString("boardId")
            if (webPinnedBoardId != "default-board") {
                compose.onNodeWithTag("board-title-chip").performClick()
                waitTag("board-switcher-dialog")
                waitTag("board-switcher-item-$webPinnedBoardId")
                compose.onNodeWithTag("board-switcher-item-$webPinnedBoardId").performClick()
                waitTagGone("board-switcher-dialog")
            }
            waitTag("board-item-$webPinnedId")
            coordPost(coordUrl, "w2a_3_seen")

            // W->A #4: Web deletes "网页路线板" -> Android removes active & lists in 最近删除
            coordWait(coordUrl, "w2a_4_saved")
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            waitTagGone("board-switcher-item-$webBoardId")
            compose.onNodeWithTag("board-switcher-deletions").performClick()
            waitTag("board-recent-deletions-sheet")
            waitTag("board-restore-board-$webBoardId")
            coordPost(coordUrl, "w2a_4_seen")
            compose.onNodeWithTag("board-recent-deletions-close").performClick()
            waitTagGone("board-recent-deletions-sheet")

            // Ensure 主白板 is open on Android for Light & Dark comparison screenshots
            compose.onNodeWithTag("board-title-chip").performClick()
            waitTag("board-switcher-dialog")
            compose.onNodeWithTag("board-switcher-item-default-board").performClick()
            waitTagGone("board-switcher-dialog")
            waitText("主白板")

            // --- Phase C: Same-viewport Light & Dark screenshots ---
            coordPost(coordUrl, "android_ready_for_screenshots")
            setTheme("浅色")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            SystemClock.sleep(800)
            capture("android-board-light")

            setTheme("深色")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            SystemClock.sleep(800)
            capture("android-board-dark")

            setTheme("浅色")
            coordPost(coordUrl, "android_done")
        }
    }

    @Test
    fun talkbackB9WorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val tripName = args.getString("tripName")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !tripName.isNullOrBlank(),
        )

        loginAndOpenTrip(identifier!!, password!!, tripName!!)
        openBoardTab()

        // 1. Open switcher via TalkBack contentDescription, create board & rename without dragging
        compose.onNodeWithContentDescription("当前白板：", substring = true).performClick()
        waitTag("board-switcher-dialog")
        compose.onNodeWithText("新建白板").performClick()
        waitTag("board-switcher-rename-input")
        compose.onNodeWithTag("board-switcher-rename-input").performTextReplacement("无障碍白板")
        compose.onNodeWithText("保存").performClick()
        waitTagGone("board-switcher-dialog")
        waitText("无障碍白板")

        // 2. Delete "无障碍白板"
        compose.onNodeWithContentDescription("当前白板：无障碍白板", substring = true).performClick()
        waitTag("board-switcher-dialog")
        compose.onNodeWithText("删除当前白板").performClick()
        waitTag("board-switcher-confirm-dialog")
        compose.onNodeWithText("删除").performClick()
        waitTagGone("board-switcher-dialog")

        // 3. Open 最近删除 from BoardSwitcher, restore deleted board, close
        compose.onNodeWithContentDescription("当前白板：", substring = true).performClick()
        waitTag("board-switcher-dialog")
        compose.onNodeWithText("最近删除…").performClick()
        waitTag("board-recent-deletions-sheet")
        waitText("无障碍白板")
        compose.onAllNodesWithText("恢复").onFirst().performClick()
        waitTagGone("board-recent-deletions-sheet")

        // 4. Switch back to "主白板" and export full board PNG without dragging
        compose.onNodeWithContentDescription("当前白板：", substring = true).performClick()
        waitTag("board-switcher-dialog")
        compose.onNodeWithText("主白板").performClick()
        waitTagGone("board-switcher-dialog")
        waitText("主白板")
        compose.onNodeWithContentDescription("当前白板：主白板", substring = true).performClick()
        waitTag("board-switcher-dialog")
        compose.onNodeWithText("导出为图片").performClick()
        waitTag("board-export-result-dialog", timeoutMs = 30000)
        compose.onNodeWithText("关闭").performClick()
        waitTagGone("board-export-result-dialog")

        // 5. Pin Expense widget from 费用 via button without dragging
        val beforeCount = boardItemCount()
        compose.onNodeWithText("费用", substring = false).performClick()
        waitText("贴到白板")
        compose.onNodeWithText("贴到白板").performClick()
        waitTag("board-title-chip")
        compose.waitUntil(15000) { boardItemCount() > beforeCount }
    }
}
