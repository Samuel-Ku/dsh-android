package com.dshandroid.app.net

import com.dshandroid.app.data.str
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Result of POST /api/ws-ticket. */
sealed interface TicketResult {
  data class Ok(val ticket: String) : TicketResult

  /** Gateway has no ws-ticket route (404/405/501): connect with ?token= or poll. */
  data object Unsupported : TicketResult

  data class Failed(val httpStatus: Int?) : TicketResult
}

/**
 * WebSocket transport for the mux/host event streams.
 *
 * Ticket flow (verified in the web client): POST /api/ws-ticket with auth
 * headers and no body -> {ticket, expiresAt} (90s TTL, few uses; fetch fresh
 * per (re)connect). Socket URL: {base}/api/events.<mux|host>?ticket=..&client=app
 * &clientId=..&stream=<32hex>; without a ticket use ?token=<bearer> instead.
 */
class WsClient(
  private val baseUrl: String,
  private val token: String,
  private val clientId: String,
  private val httpClient: OkHttpClient,
  private val json: Json,
) {
  private val base = normalizedBase(baseUrl)

  suspend fun fetchTicket(): TicketResult = withContext(Dispatchers.IO) {
    val request = Request.Builder()
      .url("$base/api/ws-ticket")
      .post(ByteArray(0).toRequestBody())
      .headers(authHeaders(token, clientId))
      .build()
    try {
      httpClient.newCall(request).execute().use { resp ->
        if (resp.code == 404 || resp.code == 405 || resp.code == 501) return@withContext TicketResult.Unsupported
        if (!resp.isSuccessful) return@withContext TicketResult.Failed(resp.code)
        val body = resp.body?.string() ?: return@withContext TicketResult.Failed(resp.code)
        val ticket = json.parseToJsonElement(body).jsonObject.str("ticket")
        if (ticket.isNullOrBlank()) TicketResult.Failed(resp.code) else TicketResult.Ok(ticket)
      }
    } catch (e: Exception) {
      TicketResult.Failed(null)
    }
  }

  /**
   * One socket session for [kind] ("mux" or "host"). Emits raw frames until
   * the socket closes/fails, then completes exceptionally — reconnect policy
   * lives in the caller (see GatewayClient.realtimeEvents).
   */
  fun connect(kind: String, ticket: String?): Flow<RawFrame> {
    val streamId = randomHex32()
    fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
    val param = if (!ticket.isNullOrBlank()) "ticket=${enc(ticket)}" else "token=${enc(token)}"
    val url = buildString {
      append(httpBaseToWs(base))
      append("/api/events.").append(kind)
      append('?').append(param)
      append("&client=app")
      if (clientId.isNotBlank()) append("&clientId=").append(enc(clientId))
      append("&stream=").append(streamId)
    }
    val request = Request.Builder()
      .url(url)
      .headers(authHeaders(token, clientId))
      .build()
    return callbackFlow {
      val listener = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
          val frame = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
          val rpcId = frame["rpcId"]?.let {
            (it as? kotlinx.serialization.json.JsonPrimitive)?.content
          }
          val payload = frame["payload"] as? JsonObject ?: frame
          trySend(RawFrame(rpcId = rpcId, payload = payload))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          close(t)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
          webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
          close()
        }
      }
      val socket = httpClient.newWebSocket(request, listener)
      awaitClose { socket.cancel() }
    }.buffer(Channel.UNLIMITED)
  }
}
