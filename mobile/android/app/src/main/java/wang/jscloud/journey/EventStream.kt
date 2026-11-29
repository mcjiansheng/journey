package wang.jscloud.journey

import java.io.InputStreamReader
import java.net.URI
import java.nio.CharBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

// Live trip updates (N2): `GET /api/trips/:id/events`, ported from the EventSource part of
// app/src/sync.js. The server sends `change` {cursor,epoch} as soon as the stream opens and after
// every change, `presence` for whiteboards, `revoked` before it closes a stream whose session or
// membership ended, and a `: heartbeat` comment every 15 s.

/** One event dispatched from a text/event-stream (WHATWG HTML, server-sent events). */
data class ServerSentEvent(val type: String, val data: String, val lastEventId: String = "")

/**
 * Incremental text/event-stream parser. Text may arrive in any chunking: a field, a line or a CRLF
 * pair can be split anywhere. Lines end with CRLF, LF or CR; a blank line dispatches the event;
 * lines starting with ':' are comments; unknown fields are ignored; an event without data is not
 * dispatched. Call [reset] when a connection ends, which discards a partial event.
 */
class EventStreamParser(
    lastEventId: String = "",
    private val dispatch: (ServerSentEvent) -> Unit,
) {
    private val line = StringBuilder()
    private val data = StringBuilder()
    private var type = ""
    private var afterCr = false
    private var atStart = true

    /** Survives [reset], like EventSource's last event ID across reconnections. */
    var lastEventId = lastEventId
        private set

    /** Reconnection time from a `retry:` field, when the server sends one. */
    var retryMs: Long? = null
        private set

    fun feed(text: CharSequence) {
        for (c in text) {
            if (atStart) {
                atStart = false
                if (c.code == 0xFEFF) continue // byte order mark
            }
            if (afterCr) {
                afterCr = false
                if (c == '\n') continue
            }
            when (c) {
                '\r' -> {
                    afterCr = true
                    endLine()
                }
                '\n' -> endLine()
                else -> line.append(c)
            }
        }
    }

    fun reset() {
        line.setLength(0)
        data.setLength(0)
        type = ""
        afterCr = false
        atStart = true
    }

    private fun endLine() {
        if (line.isEmpty()) return dispatchEvent()
        val text = line.toString()
        line.setLength(0)
        if (text[0] == ':') return
        val colon = text.indexOf(':')
        val field = if (colon < 0) text else text.substring(0, colon)
        val value = if (colon < 0) "" else text.substring(colon + 1).removePrefix(" ")
        when (field) {
            "event" -> type = value
            "data" -> data.append(value).append('\n')
            "id" -> if ('\u0000' !in value) lastEventId = value
            "retry" ->
                if (value.isNotEmpty() && value.all { it in '0'..'9' })
                    value.toLongOrNull()?.let { retryMs = it }
        }
    }

    private fun dispatchEvent() {
        if (data.isEmpty()) {
            type = ""
            return
        }
        val event =
            ServerSentEvent(type.ifEmpty { "message" }, data.substring(0, data.length - 1), lastEventId)
        data.setLength(0)
        type = ""
        dispatch(event)
    }
}

/** A `change` notice: the trip's cursor and the server's epoch. */
class TripChange(val cursor: Long?, val epoch: Long) {
    /**
     * Port of the check in sync.js's `change` listener against the stored server snapshot: a notice
     * is old when its epoch is lower, or the epochs match and its cursor is not past the snapshot's.
     * Without a stored snapshot every notice is new; a notice without a cursor is never old.
     */
    fun isNewerThan(snapshot: JSONObject?): Boolean =
        isAfter(snapshot?.optLong("epoch", 0L) ?: 0L, snapshot?.optLong("cursor", -1L) ?: -1L)

    fun isAfter(otherEpoch: Long, otherCursor: Long?): Boolean =
        when {
            epoch != otherEpoch -> epoch > otherEpoch
            cursor == null -> true
            otherCursor == null -> false
            else -> cursor > otherCursor
        }

    override fun toString() = "change(cursor=$cursor, epoch=$epoch)"

    companion object {
        /** `data` of a `change` event; null when it is not a JSON object (the web ignores it too). */
        fun parse(data: String): TripChange? {
            val o =
                try {
                    JSONObject(data)
                } catch (_: Exception) {
                    return null
                }
            return TripChange((o.opt("cursor") as? Number)?.toLong(), (o.opt("epoch") as? Number)?.toLong() ?: 0L)
        }
    }
}

/**
 * Collapses a burst of `change` notices into one queued re-read. [offer] keeps the newest notice
 * and says whether a re-read must be scheduled (none is waiting yet); the re-read calls [take]
 * when it starts and compares that notice with the stored snapshot. A notice arriving after [take]
 * schedules the next re-read.
 */
class ChangeQueue {
    private var tripId: String? = null
    private var latest: TripChange? = null
    private var waitingFor: String? = null
    private var heardTrip: String? = null
    private var heard: TripChange? = null

    /**
     * The newest notice heard for [tripId], kept after [take]: if its re-read failed (the stream
     * outlived the network), polling compares it with the stored snapshot and reads again.
     */
    @Synchronized
    fun newest(tripId: String): TripChange? = heard.takeIf { heardTrip == tripId }

    @Synchronized
    fun offer(tripId: String, change: TripChange): Boolean {
        val current = latest
        if (this.tripId != tripId || current == null || change.isAfter(current.epoch, current.cursor)) {
            this.tripId = tripId
            latest = change
        }
        val known = heard
        if (heardTrip != tripId || known == null || change.isAfter(known.epoch, known.cursor)) {
            heardTrip = tripId
            heard = change
        }
        if (waitingFor == tripId) return false
        waitingFor = tripId
        return true
    }

    @Synchronized
    fun take(tripId: String): TripChange? {
        if (waitingFor == tripId) waitingFor = null
        if (this.tripId != tripId) return null
        val change = latest
        latest = null
        this.tripId = null
        return change
    }
}

/** Reconnection delays: doubling from the base up to [maxMs], each drawn from its upper half. */
class Backoff(
    val baseMs: Long = 1_000,
    val maxMs: Long = 30_000,
    private val random: Random = Random.Default,
) {
    fun delayMs(attempt: Int, base: Long = baseMs): Long {
        var ceiling = base.coerceIn(0L, maxMs)
        repeat(min(attempt, 32)) { ceiling = min(maxMs, ceiling * 2) }
        return ceiling / 2 + random.nextLong(ceiling - ceiling / 2 + 1)
    }
}

/**
 * Subscribers to the open trip's stream, like `onTripChange` / `onPresence` in sync.js: every
 * `change` notice (before the store decides whether to re-read) and every `presence` event. B1
 * pulls board items on change; B8 shows whiteboard presence. Listeners run on the stream thread.
 */
class TripEvents {
    private val changes = CopyOnWriteArrayList<(String, TripChange) -> Unit>()
    private val presences = CopyOnWriteArrayList<(String, JSONObject) -> Unit>()

    /** Returns the function that unsubscribes. */
    fun onChange(listener: (tripId: String, change: TripChange) -> Unit): () -> Unit {
        changes.add(listener)
        return { changes.remove(listener) }
    }

    /** Returns the function that unsubscribes. */
    fun onPresence(listener: (tripId: String, presence: JSONObject) -> Unit): () -> Unit {
        presences.add(listener)
        return { presences.remove(listener) }
    }

    fun change(tripId: String, change: TripChange) =
        changes.forEach { runCatching { it(tripId, change) } }

    fun presence(tripId: String, presence: JSONObject) =
        presences.forEach { runCatching { it(tripId, presence) } }
}

/**
 * Routes the open trip's stream events as sync.js does: subscribers hear every `change` and
 * `presence` first; a burst of `change` notices then becomes one [schedule]d [onChange] through
 * [ChangeQueue], with the newest notice of the burst.
 */
class TripEventRouter(
    private val events: TripEvents,
    private val changes: ChangeQueue,
    private val openTrip: () -> String?,
    private val schedule: (suspend () -> Unit) -> Unit,
    private val onChange: suspend (tripId: String, change: TripChange) -> Unit,
    private val log: (String) -> Unit = {},
) {
    fun dispatch(tripId: String, event: ServerSentEvent) {
        if (tripId != openTrip()) return
        when (event.type) {
            "change" -> {
                val change = TripChange.parse(event.data) ?: return
                log("notice $change")
                events.change(tripId, change)
                if (changes.offer(tripId, change))
                    schedule {
                        val latest = changes.take(tripId)
                        if (latest != null && openTrip() == tripId) onChange(tripId, latest)
                    }
            }
            "presence" ->
                runCatching { JSONObject(event.data) }.getOrNull()?.let { events.presence(tripId, it) }
        }
    }
}

/**
 * What one (coalesced) `change` notice does for the open trip. The trip is re-read only when the
 * notice is past the stored snapshot (sync.js); the open board's items, which the snapshot never
 * carries, are pulled on every notice, as `useBoard` does on `onTripChange` (board-sync.js) and
 * iOS does since 8add0a7. A null [change] (only "something changed") always re-reads. Whether a
 * board is open is asked after the re-read, which may have closed the trip.
 */
suspend fun applyTripChange(
    change: TripChange?,
    stored: JSONObject?,
    reread: suspend () -> Unit,
    boardOpen: () -> Boolean,
    pullBoard: suspend () -> Unit,
) {
    if (change == null || change.isNewerThan(stored)) reread()
    if (boardOpen()) pullBoard()
}

/**
 * The one live `GET /api/trips/:id/events` connection for the open trip. The server allows 4
 * streams per user and trip (browser tabs included), so [connect] closes any previous stream
 * first. A dropped stream reconnects after [Backoff] delays, which restart from the base once a
 * connection has stayed up for [stableMs]. A refusal (401/403/404/410) or a `revoked` event stops
 * it and calls [Listener.onRefused]; the caller re-reads the trip and calls [connect] again only
 * if the trip is still open, which resumes with the next backoff delay.
 */
class TripEventStream(
    client: OkHttpClient,
    baseUrl: String,
    private val scope: CoroutineScope,
    private val listener: Listener,
    private val backoff: Backoff = Backoff(),
    private val stableMs: Long = 30_000,
    private val liveMs: Long = 20_000,
    readTimeoutMs: Long = 45_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = {},
) {
    interface Listener {
        /** Any event except `revoked`; runs on the stream thread. */
        fun onEvent(tripId: String, event: ServerSentEvent)

        /** The server refused the stream with [status], or sent `revoked` (status 0). */
        fun onRefused(tripId: String, status: Int)
    }

    private sealed interface Outcome {
        class Refused(val status: Int) : Outcome

        class Dropped(val reason: String, val stable: Boolean) : Outcome
    }

    // Shares the API client's cookie jar and connection pool. No call timeout; a read timeout of
    // three missed heartbeats ends a connection that went silent.
    private val client =
        client
            .newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
    private val base = baseUrl.trimEnd('/')
    private val origin = URI(baseUrl).let { "${it.scheme}://${it.authority}" }
    private val lock = Any()
    private var target: String? = null
    private var generation = 0
    private var job: Job? = null
    private var call: Call? = null
    private var attempt = 0
    private var lastEventId = ""
    private var retryMs: Long? = null
    private var openedAt = -1L
    private var heardAt = -1L

    /** Keeps a stream open for [tripId]; does nothing while one is open or reconnecting. */
    fun connect(tripId: String) {
        synchronized(lock) {
            if (target == tripId && job?.isActive == true) return
            val resume = target == tripId
            stop()
            if (!resume) {
                target = tripId
                attempt = 0
                lastEventId = ""
                retryMs = null
            }
            val gen = generation
            val wait = if (resume) nextDelay() else 0L
            log("connect $tripId" + if (resume) " after ${wait}ms" else "")
            job = scope.launch(Dispatchers.IO) { run(tripId, gen, wait) }
        }
    }

    fun disconnect() {
        synchronized(lock) {
            if (target != null) log("disconnect $target")
            target = null
            stop()
        }
    }

    /** True while the stream for [tripId] is open and has heard from the server within [liveMs]. */
    fun isLive(tripId: String): Boolean =
        synchronized(lock) { target == tripId && openedAt >= 0 && now() - heardAt <= liveMs }

    private fun stop() {
        generation++
        job?.cancel()
        job = null
        call?.cancel()
        call = null
        openedAt = -1
        heardAt = -1
    }

    private fun nextDelay(): Long = backoff.delayMs(attempt++, retryMs ?: backoff.baseMs)

    private suspend fun run(tripId: String, gen: Int, firstWait: Long) {
        var wait = firstWait
        while (true) {
            if (wait > 0) delay(wait)
            when (val outcome = open(tripId, gen) ?: return) {
                is Outcome.Refused -> {
                    synchronized(lock) {
                        if (gen != generation) return
                        job = null
                        call = null
                        openedAt = -1
                    }
                    log("refused $tripId status=${outcome.status}")
                    runCatching { listener.onRefused(tripId, outcome.status) }
                    return
                }
                is Outcome.Dropped -> {
                    wait =
                        synchronized(lock) {
                            if (gen != generation) return
                            openedAt = -1
                            if (outcome.stable) attempt = 0
                            nextDelay()
                        }
                    log("dropped $tripId (${outcome.reason}), retry in ${wait}ms")
                }
            }
        }
    }

    /** One connection, read until it ends; null when it was closed or replaced on purpose. */
    private fun open(tripId: String, gen: Int): Outcome? {
        val request =
            Request.Builder()
                .url("$base/api/trips/$tripId/events")
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .header("Origin", origin)
        val call =
            synchronized(lock) {
                if (gen != generation) return null
                if (lastEventId.isNotEmpty()) request.header("Last-Event-ID", lastEventId)
                client.newCall(request.build()).also { call = it }
            }
        var opened = -1L
        var parser: EventStreamParser? = null
        try {
            call.execute().use { response ->
                if (response.code in REFUSED) return Outcome.Refused(response.code)
                if (!response.isSuccessful) return Outcome.Dropped("HTTP ${response.code}", false)
                val body = response.body
                val type = body?.contentType()
                if (body == null || type == null || type.type != "text" || type.subtype != "event-stream")
                    return Outcome.Dropped("not an event stream", false)
                opened = now()
                var revoked = false
                val events =
                    synchronized(lock) {
                        if (gen != generation) return null
                        openedAt = opened
                        heardAt = opened
                        EventStreamParser(lastEventId) { event ->
                            if (event.type == "revoked") revoked = true
                            else if (synchronized(lock) { gen == generation })
                                runCatching { listener.onEvent(tripId, event) }
                        }
                    }
                parser = events
                log("open $tripId")
                val reader = InputStreamReader(body.byteStream(), Charsets.UTF_8)
                val buffer = CharArray(4096)
                while (!revoked) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    synchronized(lock) {
                        if (gen != generation) return null
                        heardAt = now()
                    }
                    events.feed(CharBuffer.wrap(buffer, 0, count))
                }
                return if (revoked) Outcome.Refused(0)
                else Outcome.Dropped("closed by server", opened >= 0 && now() - opened >= stableMs)
            }
        } catch (e: Exception) {
            // IOException when the network drops, the read times out or the call is cancelled.
            synchronized(lock) { if (gen != generation) return null }
            return Outcome.Dropped(
                e.javaClass.simpleName,
                opened >= 0 && now() - opened >= stableMs,
            )
        } finally {
            parser?.let { p ->
                synchronized(lock) {
                    if (gen == generation) {
                        lastEventId = p.lastEventId
                        p.retryMs?.let { retryMs = it }
                    }
                }
            }
        }
    }

    companion object {
        /** Not retried: the session or the membership is gone (sync.js re-reads, then leaves). */
        val REFUSED = setOf(401, 403, 404, 410)
    }
}
