package com.dshandroid.app.data

import com.dshandroid.app.data.cache.OpRecord
import com.dshandroid.app.data.cache.OperationsJournal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
import java.util.UUID

/** Status of one durable-write operation. [result] is the host's result passthrough. */
data class OpStatus(val phase: String, val result: JsonElement?)

/** Parses an operations response {phase, result}; null when no phase string is present. */
fun parseOpStatus(body: JsonElement?): OpStatus? {
  val o = body as? JsonObject ?: return null
  val phase = o.str("phase")?.takeIf { it.isNotBlank() } ?: return null
  return OpStatus(phase = phase, result = o["result"])
}

private fun sha256Hex(text: String): String {
  val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
  return digest.joinToString("") { "%02x".format(it) }
}

/**
 * Stable intent fingerprint: SHA-256 hex of the canonical JSON array
 * [method, payload] (kotlinx serialization of the built array). Same method
 * + same payload construction → same intent → dedupe hits the journal
 * instead of re-POSTing a mutation that may already have landed.
 */
fun opIntentHash(method: String, payload: JsonObject): String {
  val canonical = Json.encodeToString(
    JsonArray.serializer(),
    JsonArray(listOf(JsonPrimitive(method), payload)),
  )
  return sha256Hex(canonical)
}

/**
 * Journal scope for one gateway: SHA-256 hex of the base URL only.
 *
 * Deliberately differs from the web client (which scopes by URL+auth header):
 * rotating a token must not orphan receipts that are still recoverable by
 * GET with the new credential.
 */
fun opScopeHash(baseUrl: String): String = sha256Hex(baseUrl)

/** Wire transport for operation receipts. Implementations throw on transport/HTTP failure. */
interface OperationsTransport {
  /** POST /api/operations?id=<id> {method,payload}; returns the first status. */
  suspend fun post(id: String, method: String, payload: JsonObject): OpStatus

  /** GET /api/operations?id=<id>; null means the receipt is missing (404). */
  suspend fun get(id: String): OpStatus?
}

/**
 * The operation may or may not have been applied; its journal row stays
 * phase=unknown for later [OperationsExecutor.check] recovery.
 * [receiptMissing] means the host has no record of the operation id.
 */
class OperationsPendingException(
  val operationId: String,
  val receiptMissing: Boolean = false,
) : Exception("unconfirmed:$operationId")

/**
 * Executes durable writes through operation receipts: POST once, then poll
 * GET-only until complete/rejected — never re-POSTs a mutation whose first
 * acknowledgement was lost.
 *
 * Outcome mapping (wire phases over POST /api/operations?id=…):
 * - complete → journal row forgotten, result returned (JsonNull when absent)
 * - rejected → row forgotten, [GatewayException] code="rpc-rejected", message = result text
 * - running → poll loop (delay min(3000, 400+attempt*250)ms, deadline 90s)
 * - unknown phase / timeout / non-auth transport failure → row marked
 *   unknown, [OperationsPendingException] thrown (recover via [check])
 * - GET 404 for a journaled operation → row marked unknown+receiptMissing,
 *   pending(receiptMissing=true)
 * - HTTP 401 ([GatewayException] httpStatus 401) → row forgotten, rethrown
 *   (auth is fatal: the receipt can never be recovered with this credential)
 */
class OperationsExecutor(
  private val transport: OperationsTransport,
  private val journal: OperationsJournal,
  private val scope: String,
  private val now: () -> Long = { System.currentTimeMillis() },
  private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
  private val inFlightLock = Any()
  private val inFlight = mutableSetOf<String>()

  /**
   * Runs [method] durably and returns its result element.
   * Dedupes by intent: an active journal row with the same scope+intent
   * resumes via GET-first polling instead of a second POST.
   */
  suspend fun execute(method: String, payload: JsonObject, sessionId: String? = null): JsonElement {
    val intent = opIntentHash(method, payload)
    val existing = journal.loadActive(now()).firstOrNull { it.scope == scope && it.intent == intent }
    if (existing != null) return pollUntilSettled(existing.id)

    val id = UUID.randomUUID().toString()
    val record = OpRecord(
      id = id,
      scope = scope,
      intent = intent,
      method = method,
      sessionId = sessionId ?: payload.str("sessionId") ?: "",
      createdAt = now(),
      phase = "running",
    )
    journal.put(record)
    val flightKey = "$scope|$intent"
    val claimed = synchronized(inFlightLock) { inFlight.add(flightKey) }
    try {
      val status = try {
        transport.post(id, method, payload)
      } catch (e: CancellationException) {
        throw e
      } catch (e: GatewayException) {
        if (e.httpStatus == 401) {
          journal.forget(id)
          throw e
        }
        journal.markUnknown(id, receiptMissing = false)
        throw OperationsPendingException(id)
      } catch (e: Exception) {
        journal.markUnknown(id, receiptMissing = false)
        throw OperationsPendingException(id)
      }
      return settle(status, id) ?: pollUntilSettled(id)
    } finally {
      if (claimed) synchronized(inFlightLock) { inFlight.remove(flightKey) }
    }
  }

  /**
   * Observational recovery check for one journaled operation (GET only):
   * complete/rejected forget the row and return the status; missing (404)
   * marks receiptMissing and returns null; still-running/unknown marks
   * unknown and returns the status. Auth failures forget + rethrow.
   */
  suspend fun check(id: String): OpStatus? {
    val status = try {
      transport.get(id)
    } catch (e: CancellationException) {
      throw e
    } catch (e: GatewayException) {
      if (e.httpStatus == 401) {
        journal.forget(id)
        throw e
      }
      journal.markUnknown(id, receiptMissing = false)
      throw OperationsPendingException(id)
    } catch (e: Exception) {
      journal.markUnknown(id, receiptMissing = false)
      throw OperationsPendingException(id)
    }
    if (status == null) {
      journal.markUnknown(id, receiptMissing = true)
      return null
    }
    return when (status.phase) {
      "complete", "rejected" -> {
        journal.forget(id)
        status
      }
      else -> {
        journal.markUnknown(id, receiptMissing = false)
        status
      }
    }
  }

  /** Active (≤24h) journal rows for recovery UI. */
  fun pending(): List<OpRecord> = journal.loadActive(now())

  /** Forgets a row only when it is phase=unknown (unconfirmed writes). */
  fun dismiss(id: String): Boolean {
    val rec = journal.loadActive(now()).firstOrNull { it.id == id } ?: return false
    if (rec.phase != "unknown") return false
    journal.forget(id)
    return true
  }

  // -- internals ---------------------------------------------------------------

  /**
   * Maps a status to a result: complete → result (JsonNull if none);
   * rejected → forget + throw rpc-rejected; unknown/other terminal-ish
   * phases → mark unknown + throw pending; running → null (keep polling).
   */
  private fun settle(status: OpStatus, id: String): JsonElement? = when (status.phase) {
    "complete" -> {
      journal.forget(id)
      status.result ?: JsonNull
    }
    "rejected" -> {
      journal.forget(id)
      throw GatewayException(
        code = "rpc-rejected",
        message = status.result.stringify().ifBlank { "Operation rejected" },
      )
    }
    "running" -> null
    else -> {
      journal.markUnknown(id, receiptMissing = false)
      throw OperationsPendingException(id)
    }
  }

  private suspend fun pollUntilSettled(id: String): JsonElement {
    val start = now()
    var attempt = 0
    while (true) {
      val waitMs = minOf(3_000L, 400L + attempt * 250L)
      attempt++
      delayFn(waitMs)
      // Transport contract: get() returns null ONLY for a genuine 404
      // (receipt missing); failures throw. Track which happened explicitly.
      var transportFailed = false
      val status: OpStatus? = try {
        transport.get(id)
      } catch (e: CancellationException) {
        throw e
      } catch (e: GatewayException) {
        if (e.httpStatus == 401) {
          journal.forget(id)
          throw e
        }
        // Ambiguous transport failure mid-poll: keep polling until the
        // deadline, then surface as unconfirmed (never re-POST).
        transportFailed = true
        null
      } catch (e: Exception) {
        transportFailed = true
        null
      }
      if (status == null && !transportFailed) {
        journal.markUnknown(id, receiptMissing = true)
        throw OperationsPendingException(id, receiptMissing = true)
      }
      if (status != null) settle(status, id)?.let { return it }
      if (now() - start >= POLL_DEADLINE_MS) {
        journal.markUnknown(id, receiptMissing = false)
        throw OperationsPendingException(id)
      }
    }
  }

  private companion object {
    const val POLL_DEADLINE_MS: Long = 90_000L
  }
}
