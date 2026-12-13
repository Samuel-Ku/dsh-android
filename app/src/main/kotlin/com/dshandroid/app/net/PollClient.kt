package com.dshandroid.app.net

import com.dshandroid.app.data.arr
import com.dshandroid.app.data.bool
import com.dshandroid.app.data.lng
import com.dshandroid.app.data.obj
import com.dshandroid.app.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** One parsed GET /api/events.poll page. */
data class PollPage(
  val ok: Boolean,
  val kind: String?,
  val epoch: String?,
  val since: Long,
  val latestSeq: Long?,
  val truncated: Boolean,
  val reset: Boolean,
  val waitSupported: Boolean,
  val baseline: List<RawFrame>,
  val events: List<PollEvent>,
)

data class PollEvent(val seq: Long, val frame: RawFrame)

/** Gateway error carrying HTTP status and/or RPC error code when known. */
class GatewayPollException(message: String, val httpStatus: Int? = null) : IOException(message)

/**
 * Long-poll fallback transport for one event kind ("mux"/"host").
 *
 * GET /api/events.poll?kind=<k>&since=<seq>&wait=25000&epoch=<epoch>
 * -> {ok,kind,epoch,since,latestSeq,truncated,reset,waitSupported,
 *     baseline:[frames], events:[{seq,event:frame}]}
 *
 * Cursor/epoch/reset semantics mirror the web client's replayPollPage:
 * a page resets the cursor when `reset` is set, the epoch changed, the page
 * is truncated, or latestSeq fell behind the cursor (gateway restart or a
 * ring-buffer wrap). On reset the cursor rewinds to 0, [onReset] fires (the
 * caller should resync authoritative state, e.g. reload session history),
 * then baseline frames are delivered, then events with seq > cursor in
 * order, advancing the cursor past each delivered event.
 */
class PollClient(
  private val baseUrl: String,
  private val token: String,
  private val clientId: String,
  private val httpClient: OkHttpClient,
  private val json: Json,
) {
  private val base = normalizedBase(baseUrl)
  private val cursors = mutableMapOf<String, Long>()
  private val epochs = mutableMapOf<String, String>()

  fun cursor(kind: String): Long = cursors[kind] ?: 0L

  fun resetCursor(kind: String) {
    cursors[kind] = 0L
    epochs.remove(kind)
  }

  /** Single poll round-trip. Throws [GatewayPollException] on transport/HTTP errors. */
  suspend fun pollOnce(kind: String, waitMs: Long = 25_000L): PollPage = withContext(Dispatchers.IO) {
    val since = cursor(kind)
    val epoch = epochs[kind] ?: ""
    val url = buildString {
      append(base).append("/api/events.poll?kind=").append(kind)
      append("&since=").append(since)
      append("&wait=").append(waitMs)
      append("&epoch=").append(java.net.URLEncoder.encode(epoch, "UTF-8"))
    }
    val request = Request.Builder()
      .url(url)
      .headers(authHeaders(token, clientId))
      .get()
      .build()
    httpClient.newCall(request).execute().use { resp ->
      val body = resp.body?.string()
      if (!resp.isSuccessful) throw GatewayPollException("events.poll HTTP ${resp.code}", resp.code)
      if (body.isNullOrBlank()) throw GatewayPollException("events.poll empty body", resp.code)
      parsePage(kind, body)
    }
  }

  private fun parsePage(kind: String, body: String): PollPage {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayPollException("events.poll invalid JSON")
    val eventsArr = root.arr("events")
      ?: throw GatewayPollException("events.poll missing events array")
    val events = eventsArr.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val seq = o.lng("seq") ?: return@mapNotNull null
      val frameObj = o.obj("event") ?: return@mapNotNull null
      PollEvent(seq, frameObj.toRawFrame())
    }
    val baseline = root.arr("baseline")?.mapNotNull { (it as? JsonObject)?.toRawFrame() } ?: emptyList()
    return PollPage(
      ok = root.bool("ok") ?: false,
      kind = root.str("kind") ?: kind,
      epoch = root.str("epoch"),
      since = root.lng("since") ?: 0L,
      latestSeq = root.lng("latestSeq"),
      truncated = root.bool("truncated") ?: false,
      reset = root.bool("reset") ?: false,
      waitSupported = root.bool("waitSupported") ?: false,
      baseline = baseline,
      events = events,
    )
  }

  private fun JsonObject.toRawFrame(): RawFrame {
    val rpcId = (this["rpcId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
    val payload = this["payload"] as? JsonObject ?: this
    return RawFrame(rpcId = rpcId, payload = payload)
  }

  /**
   * Endless poll loop for [kind]: applies baseline then sequenced events,
   * holding cursor/epoch across pages. [onReset] fires before a reset page's
   * baseline is emitted. Errors retry with 4s*2^n backoff capped at 30s;
   * healthy pages pause 100ms (long-poll waits server-side) or 4s when the
   * gateway does not support waiting. Cancellation stops the loop.
   */
  fun frames(kind: String, onReset: () -> Unit = {}): Flow<RawFrame> = flow {
    var failures = 0
    while (currentCoroutineContext().isActive) {
      val page = try {
        pollOnce(kind)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        failures++
        delay(minOf(4_000L * (1L shl minOf(failures - 1, 3)), 30_000L))
        continue
      }
      failures = 0
      val storedEpoch = epochs[kind]
      val sinceBefore = cursor(kind)
      val isReset = page.reset ||
        (page.epoch != null && storedEpoch != null && storedEpoch != page.epoch) ||
        page.truncated ||
        (page.latestSeq != null && page.latestSeq < sinceBefore)
      if (isReset) {
        cursors[kind] = 0L
        onReset()
      }
      page.epoch?.let { epochs[kind] = it }
      for (frame in page.baseline) emit(frame)
      for (item in page.events.sortedBy { it.seq }) {
        if (item.seq <= cursor(kind)) continue
        cursors[kind] = item.seq
        emit(item.frame)
      }
      delay(if (page.waitSupported) 100L else 4_000L)
    }
  }.flowOn(Dispatchers.IO)
}
