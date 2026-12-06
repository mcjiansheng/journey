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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardPresenceAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitTag(tag: String, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTagGone(tag: String, timeoutMs: Long = 25000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun waitText(text: String, substring: Boolean = false, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitPeerState(itemId: String, state: String, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            val nodes = compose.onAllNodesWithTag("board-peer-ring-$itemId", useUnmergedTree = true).fetchSemanticsNodes()
            nodes.any { it.config.getOrElse(SemanticsProperties.StateDescription) { "" } == state }
        }
    }

    private fun waitTopBarPeerOnBoard(peerUserId: String, onBoard: Boolean, timeoutMs: Long = 20000) {
        compose.waitUntil(timeoutMs) {
            val nodes = compose.onAllNodesWithTag("topbar-peer-avatar-$peerUserId", useUnmergedTree = true).fetchSemanticsNodes()
            if (nodes.isEmpty()) false
            else {
                val desc =
                    nodes.first().config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()
                if (onBoard) "正在看这块白板" in desc else "正在看这块白板" !in desc
            }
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

    private fun performItemCustomAction(itemId: String, label: String) {
        val node = compose.onNodeWithTag("board-item-$itemId").fetchSemanticsNode()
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
    fun boardPresenceFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val tripName = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val noteAId = args.getString("noteAId")
        val noteBId = args.getString("noteBId")
        val peerUserId = args.getString("peerUserId")

        assumeTrue(
            "Pass fixture args",
            !identifier.isNullOrBlank() &&
                !password.isNullOrBlank() &&
                !tripName.isNullOrBlank() &&
                !noteAId.isNullOrBlank() &&
                !noteBId.isNullOrBlank() &&
                !peerUserId.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, tripName!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        waitTag("board-item-$noteAId")
        waitTag("board-item-$noteBId")

        if (!coordUrl.isNullOrBlank()) {
            coordPost(coordUrl, "android_ready_on_board")

            // W->A #1: Web selects noteA -> Android shows solid peer ring + topbar avatar ring
            coordWait(coordUrl, "w2a_1_sent")
            waitPeerState(noteAId!!, "已选中")
            waitTopBarPeerOnBoard(peerUserId!!, true)
            coordPost(coordUrl, "w2a_1_seen")

            // W->A #2: Web edits noteA -> Android shows dashed editing ring
            coordWait(coordUrl, "w2a_2_sent")
            waitTag("board-peer-editing-$noteAId")
            waitPeerState(noteAId, "正在编辑")
            coordPost(coordUrl, "w2a_2_seen")

            // W->A #3: Web drags noteB mid-gesture BEFORE release -> Android moves live bounds
            val beforeB = compose.onNodeWithTag("board-item-$noteBId").fetchSemanticsNode().boundsInRoot
            coordWait(coordUrl, "w2a_3_live_sent")
            compose.waitUntil(20000) {
                val cur = compose.onNodeWithTag("board-item-$noteBId").fetchSemanticsNode().boundsInRoot
                abs(cur.left - beforeB.left) > 20f || abs(cur.top - beforeB.top) > 20f
            }
            coordPost(coordUrl, "w2a_3_seen")
            SystemClock.sleep(300)
            coordPost(coordUrl, "w2a_3_committed_seen")

            // W->A #4: Web navigates away -> peer ring & topbar avatar ring cleared
            coordWait(coordUrl, "w2a_4_left")
            waitTagGone("board-peer-ring-$noteAId")
            waitTopBarPeerOnBoard(peerUserId, false)
            coordPost(coordUrl, "w2a_4_seen")

            // W->A Silent 15s Expiry
            coordPost(coordUrl, "android_ready_for_expiry")
            waitTag("board-peer-ring-$noteAId")
            coordPost(coordUrl, "w2a_expiry_appeared")
            waitTagGone("board-peer-ring-$noteAId", timeoutMs = 26000)
            coordPost(coordUrl, "w2a_expiry_gone")

            // === Phase B: Android -> Web ===

            // A->W #1: Android selects noteA -> Web renders .box.peer + .avatar.on-board
            coordWait(coordUrl, "go_a2w_1")
            compose.onNodeWithTag("board-item-$noteAId").performClick()
            waitTag("board-handle-se")
            coordPost(coordUrl, "a2w_1_commit")

            // A->W #2: Android opens note editor on noteA -> Web renders .box.peer.editing
            coordWait(coordUrl, "go_a2w_2")
            performItemCustomAction(noteAId, "编辑")
            waitTag("board-edit-note-dialog")
            coordPost(coordUrl, "a2w_2_commit")
            compose.onNodeWithText("取消").performClick()
            waitTagGone("board-edit-note-dialog")
            coordPost(coordUrl, "a2w_2_done")

            // A->W #3: Android drags noteB mid-gesture BEFORE lifting pointer -> Web moves live!
            coordWait(coordUrl, "go_a2w_3")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("board-item-$noteBId").performClick()
            waitTag("board-handle-se")
            val stageBounds = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
            val noteBRoot = compose.onNodeWithTag("board-item-$noteBId").fetchSemanticsNode().boundsInRoot
            val dragStart = Offset(noteBRoot.center.x - stageBounds.left, noteBRoot.center.y - stageBounds.top)
            compose.onNodeWithTag("board-stage").performTouchInput {
                down(dragStart)
                moveBy(Offset(95f, 75f), delayMillis = 120)
            }
            compose.waitUntil(5000) {
                val cur = compose.onNodeWithTag("board-item-$noteBId").fetchSemanticsNode().boundsInRoot
                abs(cur.left - noteBRoot.left) > 20f || abs(cur.top - noteBRoot.top) > 20f
            }
            coordPost(coordUrl, "a2w_3_holding")
            coordWait(coordUrl, "a2w_3_seen")
            compose.onNodeWithTag("board-stage").performTouchInput { up() }
            compose.waitForIdle()
            coordPost(coordUrl, "a2w_3_released")

            // A->W #4: Android leaves 白板 -> Web removes peer box & avatar ring
            coordWait(coordUrl, "go_a2w_4")
            compose.onNodeWithText("行程", substring = false).performClick()
            waitTagGone("board-title-chip")
            coordPost(coordUrl, "a2w_4_commit")

            // === Phase C: Simultaneous peer presence in Light & Dark screenshots ===
            coordWait(coordUrl, "web_editing_for_screenshots")
            compose.onNodeWithText("白板", substring = false).performClick()
            waitTag("board-title-chip")
            waitTag("board-peer-editing-$noteAId")
            compose.onNodeWithTag("board-item-$noteBId").performTouchInput { click(center) }
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()

            coordPost(coordUrl, "android_ready_for_screenshots")
            setTheme("浅色")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            waitTag("board-peer-editing-$noteAId")
            SystemClock.sleep(600)
            capture("android-board-light")

            setTheme("深色")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            waitTag("board-peer-editing-$noteAId")
            SystemClock.sleep(600)
            capture("android-board-dark")

            setTheme("浅色")
            coordPost(coordUrl, "android_done")
        }
    }

    @Test
    fun talkbackB8WorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val tripName = args.getString("tripName")
        val peerIdentifier = args.getString("peerIdentifier")
        val peerPassword = args.getString("peerPassword")
        val tripId = args.getString("tripId")
        val peerUserId = args.getString("peerUserId")
        val noteAId = args.getString("noteAId")
        val noteBId = args.getString("noteBId")

        assumeTrue(
            "Pass fixture and peer credentials",
            !identifier.isNullOrBlank() &&
                !password.isNullOrBlank() &&
                !tripName.isNullOrBlank() &&
                !peerIdentifier.isNullOrBlank() &&
                !peerPassword.isNullOrBlank() &&
                !tripId.isNullOrBlank() &&
                !peerUserId.isNullOrBlank() &&
                !noteAId.isNullOrBlank() &&
                !noteBId.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, tripName!!)
        waitTag("board-item-$noteAId")

        // Peer client posts selection+editing presence over HTTP API (zero drag)
        var cookies = "[]"
        val peerApi = JourneyApi(BuildConfig.BASE_URL, SessionCookies({ cookies }, { cookies = it }))
        peerApi.csrf =
            peerApi.request(
                "/api/auth/login",
                "POST",
                obj("identifier" to peerIdentifier!!, "password" to peerPassword!!),
            ).s("csrfToken")
        peerApi.postBoardPresence(
            tripId!!,
            DEFAULT_BOARD_ID,
            obj(
                "deviceId" to "talkback-peer-dev",
                "selected" to JSONArray(listOf(noteAId)),
                "editing" to noteAId,
                "live" to JSONObject.NULL,
            ),
        )

        // Verify TalkBack accessibility announcements on top-bar avatar & peer ring item
        waitTopBarPeerOnBoard(peerUserId!!, true)
        compose.waitUntil(15000) {
            compose.onAllNodesWithContentDescription("林小满 正在编辑", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Select & edit noteB purely via TalkBack CustomActions without dragging, then leave cleanly
        performItemCustomAction(noteBId!!, "编辑")
        waitTag("board-edit-note-dialog")
        compose.onNodeWithText("取消").performClick()
        waitTagGone("board-edit-note-dialog")

        peerApi.postBoardPresence(
            tripId,
            DEFAULT_BOARD_ID,
            obj(
                "deviceId" to "talkback-peer-dev",
                "selected" to JSONArray(),
                "editing" to JSONObject.NULL,
                "live" to JSONObject.NULL,
                "leave" to true,
            ),
        )
        waitTagGone("board-peer-ring-$noteAId")
        waitTopBarPeerOnBoard(peerUserId, false)

        compose.onNodeWithText("行程", substring = false).performClick()
        waitTagGone("board-title-chip")
    }
}
