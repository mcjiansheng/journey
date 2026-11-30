package wang.jscloud.journey

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class BoardDisplayAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun waitText(text: String, substring: Boolean = false, timeoutMillis: Long = 30000) {
        compose.waitUntil(timeoutMillis) {
            compose
                .onAllNodesWithText(text, substring = substring, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun waitTag(tag: String, timeoutMillis: Long = 30000) {
        compose.waitUntil(timeoutMillis) {
            compose
                .onAllNodesWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(500)
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        val directory =
            java.io
                .File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance")
                .apply { mkdirs() }
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        java.io.FileOutputStream(java.io.File(directory, "$name.png")).use {
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }

    private fun setTheme(choice: String) {
        compose.onNodeWithContentDescription("我的设置").performClick()
        waitText("外观")
        compose.onNodeWithText("外观").performClick()
        compose.onAllNodesWithText(choice).onLast().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("完成").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun boardCanvasLightDarkViewportAndLiveUpdate() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val expectedItemText = args.getString("expectedItemText")
        val expectedWidgetLabel = args.getString("expectedWidgetLabel")
        val waitForLiveText = args.getString("waitForLiveText")
        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        compose.waitUntil(30000) {
            compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("我的设置").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("邮箱或手机号").performTextInput(identifier!!)
            compose.onNodeWithText("密码").performTextInput(password!!)
            compose.onAllNodesWithText("登录").onLast().performClick()
        }
        waitText(trip!!)
        compose.onNodeWithText(trip).performClick()
        waitText("白板")

        // Verify navigation bar shows all 5 tabs and open 白板.
        compose.onNodeWithText("白板", substring = false).performClick()
        waitTag("board-title-chip")
        waitTag("board-zoom-bar")
        if (!expectedItemText.isNullOrBlank()) {
            waitText(expectedItemText, substring = true)
        }
        if (!expectedWidgetLabel.isNullOrBlank()) {
            waitText(expectedWidgetLabel, substring = true)
        }

        // Capture light and dark screenshots at the auto-fitted board viewport.
        setTheme("浅色")
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        android.os.SystemClock.sleep(1000)
        capture("android-board-light")

        // Also capture 3 rapid frames ~450ms apart for GIF animation verification if requested.
        if (args.getString("captureGifFrames") == "true") {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val directory =
                java.io
                    .File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance")
                    .apply { mkdirs() }
            for (idx in 1..3) {
                val shot = instrumentation.uiAutomation.takeScreenshot()
                java.io.FileOutputStream(java.io.File(directory, "android-board-gif-frame$idx.png")).use {
                    shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                shot.recycle()
                if (idx < 3) android.os.SystemClock.sleep(450)
            }
        }

        setTheme("深色")
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        android.os.SystemClock.sleep(800)
        capture("android-board-dark")

        // Restore light mode and exercise zoom buttons + viewport persistence across tab switch.
        setTheme("浅色")
        compose.onNodeWithTag("board-zoom-100").performClick()
        compose.waitUntil(10000) {
            runCatching { compose.onNodeWithTag("board-zoom-value").assertTextEquals("100%") }.isSuccess
        }
        compose.onNodeWithTag("board-zoom-in").performClick()
        compose.waitUntil(10000) {
            runCatching { compose.onNodeWithTag("board-zoom-value").assertTextEquals("120%") }.isSuccess
        }
        compose.onNodeWithText("行程", substring = false).performClick()
        waitText("添加活动")
        compose.onNodeWithText("白板", substring = false).performClick()
        compose.waitUntil(10000) {
            runCatching { compose.onNodeWithTag("board-zoom-value").assertTextEquals("120%") }.isSuccess
        }
        compose.onNodeWithTag("board-zoom-out").performClick()
        compose.waitUntil(10000) {
            runCatching { compose.onNodeWithTag("board-zoom-value").assertTextEquals("100%") }.isSuccess
        }
        compose.onNodeWithTag("board-zoom-fit").performClick()

        // Signal external acceptance runner that Android is back on 白板 waiting for SSE live update.
        if (!waitForLiveText.isNullOrBlank()) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val directory =
                java.io
                    .File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance")
                    .apply { mkdirs() }
            java.io.File(directory, "ready-for-live.txt").writeText("ready\n")
            waitText(waitForLiveText, substring = true, timeoutMillis = 45000)
            capture("android-board-live-updated")
        }
    }
}
