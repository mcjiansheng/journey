package wang.jscloud.journey

import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** N2 live updates: event-stream parsing, the change check ported from sync.js, reconnection. */
class EventStreamTest {
    private fun parse(vararg chunks: String): List<ServerSentEvent> {
        val events = mutableListOf<ServerSentEvent>()
        val parser = EventStreamParser { events += it }
        chunks.forEach { parser.feed(it) }
        return events
    }

    // Frames as app/server/index.mjs writes them.
    private val frames =
        "event: change\ndata: {\"cursor\":12,\"epoch\":3}\n\n" +
            ": heartbeat\n\n" +
            "event: presence\ndata: {\"boardId\":\"b\",\"userId\":\"u\",\"displayName\":\"小林\"}\n\n" +
            "event: change\ndata: {\"cursor\":13,\"epoch\":3}\n\n" +
            "event: revoked\ndata: {}\n\n"

    @Test
    fun parsesServerFrames() {
        val events = parse(frames)
        assertEquals(listOf("change", "presence", "change", "revoked"), events.map { it.type })
        assertEquals("{\"cursor\":12,\"epoch\":3}", events[0].data)
        assertEquals("小林", JSONObject(events[1].data).s("displayName"))
        assertEquals("{}", events[3].data)
    }

    @Test
    fun chunksSplitAnywhereGiveTheSameEvents() {
        val whole = parse(frames)
        for (i in 0..frames.length) {
            assertEquals("split at $i", whole, parse(frames.substring(0, i), frames.substring(i)))
            for (j in i..minOf(frames.length, i + 9))
                assertEquals("split at $i/$j", whole,
                    parse(frames.substring(0, i), frames.substring(i, j), frames.substring(j)))
        }
        assertEquals(whole, parse(*frames.map { it.toString() }.toTypedArray()))
    }

    @Test
    fun crLfCrAndLfLineEndingsAreEquivalent() {
        val whole = parse(frames)
        val crlf = frames.replace("\n", "\r\n")
        assertEquals(whole, parse(crlf))
        assertEquals(whole, parse(frames.replace("\n", "\r")))
        // A CRLF pair split between chunks still ends one line.
        for (i in 0..crlf.length) assertEquals("crlf split at $i", whole, parse(crlf.substring(0, i), crlf.substring(i)))
    }

    @Test
    fun multiLineDataKeepsInnerLineBreaks() {
        assertEquals(
            listOf(ServerSentEvent("message", "first\nsecond\n\n two spaces")),
            parse("data: first\ndata:second\ndata\ndata:  two spaces\n\n"),
        )
        assertEquals(
            listOf(ServerSentEvent("change", "{\n\"cursor\": 4\n}")),
            parse("event: change\ndata: {\ndata: \"cursor\": 4\ndata: }\n\n"),
        )
    }

    @Test
    fun commentsAndUnknownFieldsAreIgnored() {
        assertEquals(
            listOf(ServerSentEvent("change", "x")),
            parse(": hello\nevent: change\n: between fields\nfoo: bar\ndata: x\n\n:\n\n: heartbeat\n\n"),
        )
    }

    @Test
    fun eventWithoutDataIsNotDispatchedAndTypeResets() {
        assertEquals(listOf(ServerSentEvent("message", "plain")), parse("event: change\n\ndata: plain\n\n"))
    }

    @Test
    fun byteOrderMarkIsSkippedOnlyAtTheStart() {
        assertEquals(listOf(ServerSentEvent("message", "a")), parse("\uFEFFdata: a\n\n"))
        assertEquals(emptyList<ServerSentEvent>(), parse("\n\uFEFFdata: a\n\n"))
    }

    @Test
    fun idAndRetryFields() {
        val events = mutableListOf<ServerSentEvent>()
        val parser = EventStreamParser { events += it }
        parser.feed("id: 7\nretry: 2500\ndata: a\n\nretry: soon\nid: bad\u0000id\ndata: b\n\n")
        assertEquals(listOf("7", "7"), events.map { it.lastEventId })
        assertEquals(2500L, parser.retryMs)
        parser.reset()
        parser.feed("data: c\n\n")
        assertEquals("7", events.last().lastEventId)
    }

    @Test
    fun partialEventIsDiscardedWhenTheConnectionEnds() {
        val events = mutableListOf<ServerSentEvent>()
        val parser = EventStreamParser { events += it }
        parser.feed("event: change\ndata: {\"cursor\":1}\n")
        parser.reset()
        parser.feed("data: next\n\n")
        assertEquals(listOf(ServerSentEvent("message", "next")), events)
    }

    @Test
    fun changeNoticeIsComparedLikeSyncJs() {
        val stored = JSONObject("{\"cursor\":12,\"epoch\":3,\"objects\":[]}")
        fun newer(data: String) = TripChange.parse(data)!!.isNewerThan(stored)
        assertFalse(newer("{\"cursor\":11,\"epoch\":3}"))
        assertFalse(newer("{\"cursor\":12,\"epoch\":3}"))
        assertTrue(newer("{\"cursor\":13,\"epoch\":3}"))
        assertFalse(newer("{\"cursor\":99,\"epoch\":2}"))
        assertTrue(newer("{\"cursor\":0,\"epoch\":4}"))
        assertTrue(newer("{\"epoch\":3}"))
        assertFalse(newer("{\"cursor\":40}"))
        assertTrue(TripChange.parse("{\"cursor\":0,\"epoch\":0}")!!.isNewerThan(null))
        assertTrue(TripChange.parse("{\"cursor\":0}")!!.isNewerThan(JSONObject("{\"trip\":{}}")))
        assertFalse(TripChange.parse("{\"cursor\":-1}")!!.isNewerThan(JSONObject("{\"trip\":{}}")))
        assertNull(TripChange.parse("not json"))
        assertNull(TripChange.parse("[1]"))
    }

    @Test
    fun aBurstOfChangesQueuesOneReread() {
        val queue = ChangeQueue()
        assertTrue(queue.offer("t", TripChange(5, 1)))
        assertFalse(queue.offer("t", TripChange(7, 1)))
        assertFalse(queue.offer("t", TripChange(6, 1)))
        assertEquals(7L, queue.take("t")!!.cursor)
        assertNull(queue.take("t"))
        assertTrue(queue.offer("t", TripChange(8, 1)))
        // A restarted server's notice (higher epoch) wins over a higher cursor.
        assertFalse(queue.offer("t", TripChange(2, 2)))
        assertEquals(2L, queue.take("t")!!.epoch)
        // Opening another trip while a re-read waits schedules one for the new trip.
        assertTrue(queue.offer("t", TripChange(9, 2)))
        assertTrue(queue.offer("u", TripChange(1, 2)))
        assertNull(queue.take("t"))
        assertEquals(1L, queue.take("u")!!.cursor)
        assertNull(queue.take("u"))
    }

    @Test
    fun theNewestNoticeOutlivesItsReread() {
        // The stream can outlive the network: the notice arrives, its re-read fails, and polling
        // must still see that the stored snapshot is behind.
        val queue = ChangeQueue()
        assertNull(queue.newest("t"))
        queue.offer("t", TripChange(16, 3))
        queue.offer("t", TripChange(17, 3))
        queue.take("t")
        queue.offer("t", TripChange(15, 3))
        val newest = queue.newest("t")!!
        assertEquals(17L, newest.cursor)
        assertTrue(newest.isNewerThan(JSONObject("{\"cursor\":16,\"epoch\":3}")))
        assertFalse(newest.isNewerThan(JSONObject("{\"cursor\":17,\"epoch\":3}")))
        queue.offer("u", TripChange(2, 3))
        assertNull(queue.newest("t"))
        assertEquals(2L, queue.newest("u")!!.cursor)
    }

    @Test
    fun backoffDoublesToTheCapWithinTheUpperHalf() {
        val backoff = Backoff(1_000, 30_000, Random(7))
        listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000).forEachIndexed { attempt, ceiling ->
            repeat(50) {
                val delay = backoff.delayMs(attempt)
                assertTrue("attempt $attempt: $delay", delay in ceiling / 2..ceiling)
            }
        }
        assertTrue(backoff.delayMs(10_000) in 15_000L..30_000L)
        assertTrue(backoff.delayMs(0, base = 500) in 250L..500L)
        assertEquals(0L, Backoff(0, 30_000).delayMs(3))
    }

    @Test
    fun subscribersReceiveNoticesAndCanUnsubscribe() {
        val hub = TripEvents()
        val seen = mutableListOf<String>()
        val off = hub.onChange { trip, change -> seen += "$trip:${change.cursor}" }
        hub.onChange { _, _ -> error("a failing subscriber does not stop the others") }
        hub.onPresence { trip, presence -> seen += "$trip:${presence.s("userId")}" }
        hub.change("t", TripChange(3, 1))
        hub.presence("t", JSONObject("{\"userId\":\"u\"}"))
        off()
        hub.change("t", TripChange(4, 1))
        assertEquals(listOf("t:3", "t:u"), seen)
    }

    // ---- TripEventStream against a scripted server ----

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MockWebServer()
    private val streams = mutableListOf<TripEventStream>()

    @After
    fun tearDown() {
        streams.forEach { it.disconnect() }
        scope.cancel()
        server.shutdown()
    }

    private class Recorder : TripEventStream.Listener {
        val seen = LinkedBlockingQueue<String>()

        override fun onEvent(tripId: String, event: ServerSentEvent) {
            seen += "$tripId ${event.type} ${event.data}"
        }

        override fun onRefused(tripId: String, status: Int) {
            seen += "$tripId refused $status"
        }

        fun next(seconds: Long = 5): String? = seen.poll(seconds, TimeUnit.SECONDS)
    }

    private fun sse(body: String) =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    /** An open stream: [first] at once, then a heartbeat every 50 ms for about ten seconds. */
    private fun held(first: String) =
        MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(first + ": heartbeat\n\n".repeat(200))
            .throttleBody(13, 50, TimeUnit.MILLISECONDS)

    private fun script(vararg responses: (RecordedRequest) -> MockResponse) {
        var index = 0
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    synchronized(this) { responses[minOf(index++, responses.size - 1)] }(request)
            }
        server.start()
    }

    private fun stream(
        listener: Recorder,
        backoff: Backoff = Backoff(20, 100),
        liveMs: Long = 20_000,
        readTimeoutMs: Long = 45_000,
        cookies: SessionCookies = SessionCookies({ "[]" }, {}),
    ) =
        TripEventStream(
                OkHttpClient.Builder().cookieJar(cookies).build(),
                server.url("/").toString(),
                scope,
                listener,
                backoff,
                liveMs = liveMs,
                readTimeoutMs = readTimeoutMs,
            )
            .also { streams += it }

    @Test
    fun deliversEventsInSmallChunksAndReconnectsAfterTheServerCloses() {
        script(
            { sse(frames.substringBefore("event: revoked")).throttleBody(7, 10, TimeUnit.MILLISECONDS) },
            { sse("event: change\ndata: {\"cursor\":14,\"epoch\":3}\n\n") },
            { held("event: change\ndata: {\"cursor\":14,\"epoch\":3}\n\n") },
        )
        val recorder = Recorder()
        var stored = "[]"
        val cookies = SessionCookies({ stored }, { stored = it })
        cookies.saveFromResponse(server.url("/"), listOf(okhttp3.Cookie.parse(server.url("/"), "sid=abc; Path=/")!!))
        stream(recorder, cookies = cookies).connect("t1")
        assertEquals("t1 change {\"cursor\":12,\"epoch\":3}", recorder.next())
        assertEquals("t1 presence {\"boardId\":\"b\",\"userId\":\"u\",\"displayName\":\"小林\"}", recorder.next())
        assertEquals("t1 change {\"cursor\":13,\"epoch\":3}", recorder.next())
        assertEquals("t1 change {\"cursor\":14,\"epoch\":3}", recorder.next())
        assertEquals("t1 change {\"cursor\":14,\"epoch\":3}", recorder.next())
        val first = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/api/trips/t1/events", first.path)
        assertEquals("text/event-stream", first.getHeader("Accept"))
        assertEquals(server.url("/").toString().trimEnd('/'), first.getHeader("Origin"))
        assertEquals("sid=abc", first.getHeader("Cookie"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun refusedStreamsAreNotRetried() {
        for (status in listOf(401, 403, 404, 410)) {
            val server = MockWebServer()
            server.enqueue(MockResponse().setResponseCode(status).setBody("{\"error\":{\"code\":\"FORBIDDEN\"}}"))
            server.start()
            try {
                val recorder = Recorder()
                TripEventStream(OkHttpClient(), server.url("/").toString(), scope, recorder, Backoff(10, 20))
                    .also { streams += it }
                    .connect("t")
                assertEquals("t refused $status", recorder.next())
                assertNull(recorder.next(1))
                assertEquals(1, server.requestCount)
            } finally {
                server.shutdown()
            }
        }
    }

    @Test
    fun revokedStopsTheStreamUntilConnectIsCalledAgain() {
        script(
            { sse("event: change\ndata: {\"cursor\":1,\"epoch\":1}\n\nevent: revoked\ndata: {}\n\n") },
            { held("event: change\ndata: {\"cursor\":2,\"epoch\":1}\n\n") },
        )
        val recorder = Recorder()
        val stream = stream(recorder, Backoff(200, 400))
        stream.connect("t")
        assertEquals("t change {\"cursor\":1,\"epoch\":1}", recorder.next())
        assertEquals("t refused 0", recorder.next())
        assertNull(recorder.next(1))
        assertEquals(1, server.requestCount)
        // The store re-read the trip and it is still open: resume after the next backoff delay.
        val resumed = System.nanoTime()
        stream.connect("t")
        assertEquals("t change {\"cursor\":2,\"epoch\":1}", recorder.next())
        assertTrue((System.nanoTime() - resumed) / 1_000_000 >= 100)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun rateLimitServerErrorsAndOtherContentAreRetried() {
        script(
            { MockResponse().setResponseCode(429).setBody("{\"error\":{\"code\":\"RATE_LIMITED\"}}") },
            { MockResponse().setResponseCode(503) },
            { MockResponse().setHeader("Content-Type", "application/json").setBody("{}") },
            { held("event: change\ndata: {\"cursor\":5,\"epoch\":1}\n\n") },
        )
        val recorder = Recorder()
        stream(recorder).connect("t")
        assertEquals("t change {\"cursor\":5,\"epoch\":1}", recorder.next())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun disconnectClosesTheStreamAndStopsRetrying() {
        script({ held("event: change\ndata: {\"cursor\":1,\"epoch\":1}\n\n") })
        val recorder = Recorder()
        val stream = stream(recorder)
        stream.connect("t")
        assertEquals("t change {\"cursor\":1,\"epoch\":1}", recorder.next())
        assertTrue(stream.isLive("t"))
        stream.disconnect()
        assertFalse(stream.isLive("t"))
        assertNull(recorder.next(1))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun openingAnotherTripReplacesTheStream() {
        script({ request ->
            val trip = request.path!!.removePrefix("/api/trips/").substringBefore('/')
            held("event: change\ndata: {\"cursor\":1,\"epoch\":1,\"trip\":\"$trip\"}\n\n")
        })
        val recorder = Recorder()
        val stream = stream(recorder)
        stream.connect("a")
        assertEquals("a change {\"cursor\":1,\"epoch\":1,\"trip\":\"a\"}", recorder.next())
        stream.connect("a")
        stream.connect("b")
        assertEquals("b change {\"cursor\":1,\"epoch\":1,\"trip\":\"b\"}", recorder.next())
        assertFalse(stream.isLive("a"))
        assertTrue(stream.isLive("b"))
        assertNull(recorder.next(1))
        assertEquals(
            listOf("/api/trips/a/events", "/api/trips/b/events"),
            List(server.requestCount) { server.takeRequest(1, TimeUnit.SECONDS)!!.path },
        )
    }

    @Test
    fun aSilentStreamStopsCountingAsLiveAndTimesOut() {
        val first = "event: change\ndata: {\"cursor\":1,\"epoch\":1}\n\n"
        script(
            { sse(first + ": heartbeat\n\n").throttleBody(first.length.toLong(), 3, TimeUnit.SECONDS) },
            { held("event: change\ndata: {\"cursor\":2,\"epoch\":1}\n\n") },
        )
        val recorder = Recorder()
        val stream = stream(recorder, liveMs = 150, readTimeoutMs = 600)
        stream.connect("t")
        assertEquals("t change {\"cursor\":1,\"epoch\":1}", recorder.next())
        assertTrue(stream.isLive("t"))
        Thread.sleep(300)
        assertFalse(stream.isLive("t"))
        // The read timeout ends the silent connection and a new one opens.
        assertEquals("t change {\"cursor\":2,\"epoch\":1}", recorder.next())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun lastEventIdIsSentWhenReconnecting() {
        script(
            { sse("id: 41\nevent: change\ndata: {\"cursor\":1,\"epoch\":1}\n\n") },
            { held("event: change\ndata: {\"cursor\":2,\"epoch\":1}\n\n") },
        )
        val recorder = Recorder()
        stream(recorder).connect("t")
        recorder.next()
        recorder.next()
        assertNull(server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Last-Event-ID"))
        assertEquals("41", server.takeRequest(1, TimeUnit.SECONDS)!!.getHeader("Last-Event-ID"))
    }

    // ---- Against a real Journey server (mobile/tools/dev-server.mjs), like ApiTest ----

    private fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun login(url: String, identifier: String, password: String): JourneyApi {
        var cookies = "[]"
        val api = JourneyApi(url, SessionCookies({ cookies }, { cookies = it }))
        api.csrf = api.request("/api/auth/login", "POST", obj("identifier" to identifier, "password" to password)).s("csrfToken")
        return api
    }

    private fun createExpense(api: JourneyApi, trip: String): JSONObject {
        val start = System.nanoTime()
        val clock = api.request("/api/clock", "POST", obj("deviceId" to "android-n2-${UUID.randomUUID()}"))
        return api.request(
            "/api/trips/$trip/operations",
            "POST",
            obj(
                "id" to UUID.randomUUID().toString(),
                "objectId" to UUID.randomUUID().toString(),
                "kind" to "create",
                "objectType" to "expense",
                "patch" to obj("title" to "Android 实时同步验收", "payment" to obj("status" to "paid", "amountMinor" to 0, "currency" to "JPY")),
                "clock" to obj("leaseId" to clock.s("leaseId"), "elapsedMs" to (System.nanoTime() - start) / 1_000_000, "uncertaintyMs" to 100),
            ),
        )
    }

    private fun Recorder.nextChange(): TripChange {
        while (true) {
            val line = next() ?: throw AssertionError("no change event")
            if (" change " in line) return TripChange.parse(line.substringAfter(" change "))!!
        }
    }

    @Test
    fun realBackendChangeLimitAndLogoutRevocation() {
        val url = env("JOURNEY_TEST_BASE_URL")
        val identifier = env("JOURNEY_TEST_IDENTIFIER")
        val password = env("JOURNEY_TEST_PASSWORD")
        val trip = env("JOURNEY_TEST_TRIP_ID")
        assumeTrue("Optional live fixture provided through environment", listOf(url, identifier, password, trip).all { it != null })
        val api = login(url!!, identifier!!, password!!)
        val before = api.request("/api/trips/$trip")
        val recorder = Recorder()
        val stream = TripEventStream(api.client, url, scope, recorder, Backoff(50, 500)).also { streams += it }
        stream.connect(trip!!)
        // The stream opens with the current cursor, so a client can tell it missed nothing.
        val opening = recorder.nextChange()
        assertEquals(before.optLong("cursor"), opening.cursor)
        assertEquals(before.optLong("epoch"), opening.epoch)
        assertFalse(opening.isNewerThan(before))
        // A change made elsewhere arrives as a newer notice.
        val written = createExpense(api, trip).o("snapshot")
        var change = recorder.nextChange()
        while (change.cursor!! < written.optLong("cursor")) change = recorder.nextChange()
        assertEquals(written.optLong("cursor"), change.cursor)
        assertTrue(change.isNewerThan(before))
        assertFalse(change.isNewerThan(written))
        assertTrue(stream.isLive(trip))
        // At most 4 streams per user and trip: extra ones are refused with 429 RATE_LIMITED.
        val extra = mutableListOf<Response>()
        try {
            var limited: Response? = null
            for (i in 0 until 4) {
                val response = api.client.newCall(
                    Request.Builder().url("$url/api/trips/$trip/events").header("Accept", "text/event-stream").build()
                ).execute()
                if (response.isSuccessful) extra += response
                else {
                    limited = response
                    break
                }
            }
            assertNotNull("a fifth stream must be refused", limited)
            assertEquals(429, limited!!.code)
            assertEquals("RATE_LIMITED", JSONObject(limited.body!!.string()).o("error").s("code"))
            assertTrue(1 + extra.size <= 4)
        } finally {
            extra.forEach { it.close() }
        }
        // Logging a session out revokes that session's streams.
        val other = login(url, identifier, password)
        val otherRecorder = Recorder()
        TripEventStream(other.client, url, scope, otherRecorder, Backoff(50, 500)).also { streams += it }.connect(trip)
        otherRecorder.nextChange()
        other.request("/api/auth/logout", "POST")
        var line = otherRecorder.next()
        while (line != null && " change " in line) line = otherRecorder.next()
        assertEquals("$trip refused 0", line)
        assertNull(otherRecorder.next(1))
    }

    @Test
    fun realBackendRemovedMemberIsRevoked() {
        val url = env("JOURNEY_TEST_BASE_URL")
        val identifier = env("JOURNEY_TEST_IDENTIFIER")
        val password = env("JOURNEY_TEST_PASSWORD")
        val trip = env("JOURNEY_TEST_TRIP_ID")
        val invite = env("JOURNEY_TEST_INVITE_CODE")
        assumeTrue(
            "Optional live fixture with an invite code provided through environment",
            listOf(url, identifier, password, trip, invite).all { it != null },
        )
        val owner = login(url!!, identifier!!, password!!)
        var cookies = "[]"
        val member = JourneyApi(url, SessionCookies({ cookies }, { cookies = it }))
        val registered =
            member.request(
                "/api/auth/register",
                "POST",
                obj("identifier" to "native-n2-${UUID.randomUUID().toString().take(8)}@example.com", "password" to "journey-n2-${UUID.randomUUID()}", "displayName" to "N2 成员"),
            )
        member.csrf = registered.s("csrfToken")
        member.request("/api/invites/accept", "POST", obj("code" to invite))
        val recorder = Recorder()
        TripEventStream(member.client, url, scope, recorder, Backoff(50, 500)).also { streams += it }.connect(trip!!)
        recorder.nextChange()
        owner.request("/api/trips/$trip/members/${registered.o("user").s("id")}", "DELETE")
        var line = recorder.next()
        while (line != null && " change " in line) line = recorder.next()
        assertEquals("$trip refused 0", line)
        try {
            member.request("/api/trips/$trip")
            fail("a removed member can no longer read the trip")
        } catch (e: ApiFailure) {
            assertEquals(403, e.status)
            assertEquals("你已不在此旅程团队", e.message)
        }
    }
}
