package wang.jscloud.journey

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardPresenceTest {
    private class RecordingPresenceApi : BoardPresenceApi {
        data class Call(val tripId: String, val boardId: String, val body: JSONObject)

        val calls = CopyOnWriteArrayList<Call>()
        var failWith: (() -> Throwable)? = null

        override fun postBoardPresence(tripId: String, boardId: String, body: JSONObject) {
            failWith?.invoke()?.let { throw it }
            calls.add(Call(tripId, boardId, JSONObject(body.toString())))
        }
    }

    @Test
    fun upstreamPreservesStateAcrossPartialUpdatesAndCapsListsAndStrictFrameKeys() {
        val api = RecordingPresenceApi()
        val events = TripEvents()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var now = 1_000L
        val controller =
            BoardPresenceController(
                api = api,
                events = events,
                deviceIdProvider = { "dev-1" },
                isForeground = { true },
                isLoading = { false },
                scope = scope,
                nowProvider = { now },
                scheduleTimer = { _, block -> { block() }.let { {} } },
            )
        controller.attach("trip-1", "board-1")

        val tooManySelected = (1..25).map { "item-$it" }
        controller.sendPresence(
            PresenceUpdate(selected = PresenceField.Set(tooManySelected)),
            immediate = true,
        )
        assertEquals(1, api.calls.size)
        val first = api.calls[0].body
        assertEquals("dev-1", first.s("deviceId"))
        assertEquals(PRESENCE_MAX_SELECTED, first.a("selected").length())
        assertTrue(first.isNull("editing"))
        assertTrue(first.isNull("live"))

        // Partial update with editing keeps selected intact
        now += 100
        controller.sendPresence(
            PresenceUpdate(editing = PresenceField.Set("item-2")),
            immediate = true,
        )
        val second = api.calls[1].body
        assertEquals(PRESENCE_MAX_SELECTED, second.a("selected").length())
        assertEquals("item-2", second.s("editing"))

        // Live frame map caps at 200 entries & emits strict 6 keys
        now += 100
        val tooManyLive = LinkedHashMap<String, BoardFrame>()
        for (i in 1..210) {
            tooManyLive["live-$i"] = BoardFrame(x = i.toDouble(), y = 50.0, w = 100.0, h = 80.0, rotation = 15.0, scale = 1.2)
        }
        controller.sendPresence(
            PresenceUpdate(live = PresenceField.Set(tooManyLive)),
            immediate = true,
        )
        val third = api.calls[2].body
        assertEquals(PRESENCE_MAX_SELECTED, third.a("selected").length())
        assertEquals("item-2", third.s("editing"))
        val liveObj = third.o("live")
        assertEquals(PRESENCE_MAX_LIVE, liveObj.length())
        val sampleFrame = liveObj.o("live-1")
        assertEquals(setOf("x", "y", "w", "h", "rotation", "scale"), sampleFrame.keys().asSequence().toSet())

        // Empty heartbeat preserves selected + editing + live
        now += 100
        controller.sendPresence(PresenceUpdate(), immediate = true)
        assertEquals(4, api.calls.size)
        val hb = api.calls[3].body
        assertEquals(PRESENCE_MAX_SELECTED, hb.a("selected").length())
        assertEquals("item-2", hb.s("editing"))
        assertEquals(PRESENCE_MAX_LIVE, hb.o("live").length())

        scope.cancel()
    }

    @Test
    fun upstreamThrottlesAt80msCoalescesAndBypassesWhenImmediate() {
        val api = RecordingPresenceApi()
        val events = TripEvents()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var now = 1_000L
        var scheduledDelay = -1L
        var pendingTask: (() -> Unit)? = null
        val controller =
            BoardPresenceController(
                api = api,
                events = events,
                deviceIdProvider = { "dev-1" },
                isForeground = { true },
                isLoading = { false },
                scope = scope,
                nowProvider = { now },
                scheduleTimer = { delayMs, block ->
                    scheduledDelay = delayMs
                    pendingTask = block
                    { if (pendingTask === block) pendingTask = null }
                },
            )
        controller.attach("trip-1", "board-1")

        // First update sends immediately (lastSendMs == 0)
        controller.sendPresence(PresenceUpdate(selected = PresenceField.Set(listOf("n1"))))
        assertEquals(1, api.calls.size)

        // Two rapid live updates at +20ms and +45ms coalesce into one delayed timer (~35ms left to 80ms)
        now = 1_020L
        controller.sendPresence(
            PresenceUpdate(live = PresenceField.Set(mapOf("n1" to BoardFrame(10.0, 20.0, 100.0, 80.0)))),
        )
        assertEquals(1, api.calls.size)
        assertEquals(60L, scheduledDelay)

        now = 1_045L
        controller.sendPresence(
            PresenceUpdate(live = PresenceField.Set(mapOf("n1" to BoardFrame(30.0, 40.0, 100.0, 80.0)))),
        )
        assertEquals(1, api.calls.size)
        assertEquals(35L, scheduledDelay)

        // Fire coalesced timer -> only latest (x=30, y=40) is sent
        now = 1_080L
        pendingTask!!.invoke()
        assertEquals(2, api.calls.size)
        assertEquals(30.0, api.calls[1].body.o("live").o("n1").d("x"), 1e-6)

        // Immediate update inside 80ms window bypasses throttle (e.g. pointer up live:null)
        now = 1_090L
        controller.sendPresence(
            PresenceUpdate(live = PresenceField.Set(null)),
            immediate = true,
        )
        assertEquals(3, api.calls.size)
        assertTrue(api.calls[2].body.isNull("live"))

        scope.cancel()
    }

    @Test
    fun rateLimitIsIgnoredWhileThreeConsecutiveFailuresMarkOfflineAndRecover() {
        val api = RecordingPresenceApi()
        val events = TripEvents()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var now = 1_000L
        val controller =
            BoardPresenceController(
                api = api,
                events = events,
                deviceIdProvider = { "dev-1" },
                isForeground = { true },
                isLoading = { false },
                scope = scope,
                nowProvider = { now },
                scheduleTimer = { _, block -> { block() }.let { {} } },
            )
        controller.attach("trip-1", "board-1")

        api.failWith = { ApiFailure("PRESENCE_RATE", "操作过于频繁", 429) }
        repeat(5) {
            now += 100
            controller.sendPresence(PresenceUpdate(selected = PresenceField.Set(listOf("n1"))), immediate = true)
        }
        assertTrue("PRESENCE_RATE must not mark presence offline", controller.presenceOnline)

        // Two non-rate failures stay online, third trips offline
        api.failWith = { ApiFailure("NETWORK", "offline", 0) }
        repeat(2) {
            now += 100
            controller.sendPresence(PresenceUpdate(), immediate = true)
            assertTrue(controller.presenceOnline)
        }
        now += 100
        controller.sendPresence(PresenceUpdate(), immediate = true)
        assertFalse(controller.presenceOnline)

        // Next success restores online
        api.failWith = null
        now += 100
        controller.sendPresence(PresenceUpdate(), immediate = true)
        assertTrue(controller.presenceOnline)

        scope.cancel()
    }

    @Test
    fun heartbeatAndExpirySweepAndDetachFollowWebContract() = runBlocking {
        val api = RecordingPresenceApi()
        val events = TripEvents()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fg = true
        var ld = false
        var now = 10_000L
        val controller =
            BoardPresenceController(
                api = api,
                events = events,
                deviceIdProvider = { "dev-self" },
                isForeground = { fg },
                isLoading = { ld },
                scope = scope,
                nowProvider = { now },
                heartbeatMs = 40L,
                sweepMs = 30L,
                scheduleTimer = { _, _ -> {} },
            )

        assertEquals(PRESENCE_HEARTBEAT_MS, 5_000L)
        assertEquals(PRESENCE_SWEEP_MS, 5_000L)
        assertEquals(PRESENCE_TTL_MS, 15_000L)

        controller.attach("t1", "b1")
        events.presence(
            "t1",
            obj(
                "boardId" to "b1",
                "userId" to "peer-1",
                "deviceId" to "dev-peer",
                "displayName" to "林小满",
                "colorIndex" to 1,
                "selected" to JSONArray(listOf("n1")),
                "editing" to "n1",
                "live" to obj("n2" to obj("x" to 99, "y" to 88, "w" to 200, "h" to 120, "rotation" to 0, "scale" to 1)),
            ),
        )
        assertEquals(1, controller.peerPresences.size)
        assertEquals("林小满", controller.peerSelections["n1"]?.name)
        assertEquals(true, controller.peerSelections["n1"]?.editing)
        assertEquals(1, controller.boardPeers["peer-1"])
        assertEquals(99.0, controller.remoteLive["n2"]?.x ?: -1.0, 1e-6)

        // Committed frame clears remote live without losing peer selection
        controller.clearRemoteLiveForCommittedFrames(listOf("n2"))
        assertNull(controller.remoteLive["n2"])
        assertEquals("n1", controller.peerSelections.keys.single())

        // Heartbeat fires while foreground & loaded
        delay(120L)
        assertTrue("Expected at least 1 heartbeat", api.calls.isNotEmpty())
        val callsAfterActive = api.calls.size

        // Paused when loading or backgrounded
        fg = false
        delay(90L)
        assertEquals(callsAfterActive, api.calls.size)
        fg = true
        ld = true
        delay(90L)
        assertEquals(callsAfterActive, api.calls.size)

        // Advancing virtual clock > 15s triggers expiry sweep
        now += 15_001L
        delay(90L)
        assertTrue("Expired peer should be pruned after 15s", controller.peerPresences.isEmpty())
        assertTrue(controller.boardPeers.isEmpty())

        // Leave event removes immediately without waiting for sweep
        events.presence(
            "t1",
            obj(
                "boardId" to "b1",
                "userId" to "peer-2",
                "deviceId" to "dev-2",
                "displayName" to "阿哲",
                "colorIndex" to 3,
                "selected" to JSONArray(listOf("n3")),
            ),
        )
        assertEquals(1, controller.peerPresences.size)
        events.presence(
            "t1",
            obj(
                "boardId" to "b1",
                "userId" to "peer-2",
                "deviceId" to "dev-2",
                "leave" to true,
            ),
        )
        assertTrue(controller.peerPresences.isEmpty())

        // Detach dispatches leave:true
        controller.detach(sendLeave = true)
        delay(50L)
        assertTrue(api.calls.any { it.body.optBoolean("leave", false) })
        scope.cancel()
    }

    @Test
    fun peerColorWrapsFourPeerTokensCleanly() {
        val dc = DesignTokens.palette("forest", dark = false)
        assertEquals(dc.peer1, peerColor(dc, 0))
        assertEquals(dc.peer2, peerColor(dc, 1))
        assertEquals(dc.peer3, peerColor(dc, 2))
        assertEquals(dc.peer4, peerColor(dc, 3))
        assertEquals(dc.peer1, peerColor(dc, 4))
    }
}
