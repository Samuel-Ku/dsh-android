package com.dshandroid.app.net

import okhttp3.Headers
import java.util.UUID
import kotlin.math.min
import kotlin.math.pow

/** Shared transport helpers for the gateway client layer (data + net). */

/** Base URL stored verbatim except surrounding whitespace and trailing slashes. */
internal fun normalizedBase(baseUrl: String): String = baseUrl.trim().trimEnd('/')

/**
 * Standard gateway headers. Phone always sends `x-dsh-remote-client: app`
 * (the app uses the dotted legacy RPC surface, never the plain surface).
 */
internal fun authHeaders(token: String, clientId: String, json: Boolean = false): Headers {
  val b = Headers.Builder()
  if (token.isNotBlank()) b.add("Authorization", "Bearer $token")
  b.add("x-dsh-remote-client", "app")
  if (clientId.isNotBlank()) b.add("x-dsh-remote-client-id", clientId)
  if (json) b.add("Content-Type", "application/json")
  return b.build()
}

internal fun newUuid(): String = UUID.randomUUID().toString()

/** 32 lowercase hex chars (upload ids, WS stream ids). */
internal fun randomHex32(): String = UUID.randomUUID().toString().replace("-", "")

/** http(s) base -> ws(s) base for WebSocket URLs. */
internal fun httpBaseToWs(base: String): String = when {
  base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
  base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
  else -> base
}

/**
 * Reconnect backoff: 1.5s * 2^attempt capped at 60s, scaled by (0.8 + 0.2 * r)
 * for +/-20% jitter. [random01] is expected in [0,1); injectable for tests.
 */
internal fun backoffDelayMs(attempt: Int, random01: Double): Long {
  val base = min(1500.0 * 2.0.pow(min(attempt.coerceAtLeast(0), 6)), 60_000.0)
  val jittered = base * (0.8 + 0.2 * random01.coerceIn(0.0, 1.0))
  return jittered.toLong().coerceIn(1L, 120_000L)
}

/** One raw realtime frame as it arrives on WS / in a poll page. */
data class RawFrame(val rpcId: String?, val payload: kotlinx.serialization.json.JsonObject)
