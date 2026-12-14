package com.dshandroid.app.data

import com.dshandroid.app.data.cache.OperationsJournal
import com.dshandroid.app.net.PollClient
import com.dshandroid.app.net.RawFrame
import com.dshandroid.app.net.TicketResult
import com.dshandroid.app.net.WsClient
import com.dshandroid.app.net.authHeaders
import com.dshandroid.app.net.backoffDelayMs
import com.dshandroid.app.net.newUuid
import com.dshandroid.app.net.normalizedBase
import com.dshandroid.app.net.randomHex32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

/** Gateway failure: [code] is the RPC error code when the server sent one. */
class GatewayException(
  val code: String?,
  val httpStatus: Int? = null,
  message: String,
) : Exception(message)

/**
 * Client for one dsh-remote gateway instance.
 *
 * Wire contract (phone always uses the dotted legacy surface):
 * - Every call sends Authorization: Bearer <token>, x-dsh-remote-client: app
 *   and x-dsh-remote-client-id: <clientId> (stable UUID chosen by the caller).
 *   RPC and /api/respond also send Content-Type: application/json.
 * - RPC: POST {base}/api/<method> {"type":"client-request","rpcId","method","payload"}
 *   -> {"rpcId","result":{"ok":true,"value":...}}; result.ok=false carries
 *   {"error":{"code","message"}} and surfaces as [GatewayException].
 * - The underlying OkHttp client has retryOnConnectionFailure disabled, so a
 *   timed-out session.prompt is NEVER silently re-sent (it may already have
 *   been delivered). Callers must not auto-retry prompt either.
 *
 * [baseUrl] is stored verbatim except trailing slashes are trimmed.
 */
class GatewayClient(
  baseUrl: String,
  private val token: String,
  private val clientId: String,
  httpClientOverride: OkHttpClient? = null,
) : GatewayApi {
  private val base: String = normalizedBase(baseUrl)

  private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
  }

  private val httpClient: OkHttpClient = httpClientOverride ?: OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .pingInterval(20, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

  private val wsClient = WsClient(base, token, clientId, httpClient, json)
  private val pollClient = PollClient(base, token, clientId, httpClient, json)

  // -- health / auth --------------------------------------------------------

  /**
   * GET {base}/health?probe=fresh. Throws [GatewayException] when the
   * endpoint answers with a `service` other than "dsh-remote" (legacy
   * gateways without a service field are accepted, matching the web client);
   * non-2xx also throws.
   */
  override suspend fun health(): HealthInfo {
    val (status, body) = httpGet("$base/health?probe=fresh", timeoutMs = 10_000)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-health-response", httpStatus = status, message = "Invalid health response")
    val service = obj.str("service")
    if (service != null && service != "dsh-remote") {
      throw GatewayException(code = "not-dsh-remote", httpStatus = status, message = "Not a dsh-remote gateway (service=$service)")
    }
    if (status !in 200..299) {
      throw GatewayException(code = "http-$status", httpStatus = status, message = "Health check failed: HTTP $status")
    }
    return parseHealthInfo(obj, status)
  }

  /**
   * Auth probe: GET /api/events.poll?kind=host&wait=0&check=1 with headers.
   * True only when the gateway confirms {ok:true} (or returns an events
   * page). Never throws; transport/auth failures return false.
   */
  override suspend fun authProbe(): Boolean = try {
    val (status, body) = httpGet("$base/api/events.poll?kind=host&wait=0&check=1", timeoutMs = 8_000)
    if (status !in 200..299) false
    else {
      val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return false
      (obj.bool("ok") == true && (obj.bool("check") == true || obj.str("kind") == "host")) ||
        obj["events"] is JsonArray
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    false
  }

  // -- sessions ---------------------------------------------------------------

  override suspend fun listSessions(): List<SessionSummary> {
    val value = rpc("session.list", JsonObject(emptyMap()))
    val items = (value as? JsonObject)?.get("items") as? JsonArray ?: return emptyList()
    return items.mapNotNull { (it as? JsonObject)?.let(::parseSessionSummary) }
  }

  override suspend fun listWorkspaces(): List<Workspace> {
    val value = rpc("workspace.list", JsonObject(emptyMap()))
    val obj = value as? JsonObject ?: return emptyList()
    val items = (obj["items"] ?: obj["workspaces"]) as? JsonArray ?: return emptyList()
    return items.mapNotNull { el ->
      val o = el as? JsonObject ?: return@mapNotNull null
      val id = o.str("workspaceId") ?: return@mapNotNull null
      Workspace(workspaceId = id, path = o.str("path") ?: "")
    }
  }

  /**
   * GET /fs/list (path omitted for the first root). The gateway answers
   * errors as JSON {error} with 400/403/404 — surfaced as [GatewayException]
   * with the server error string as code/message and the HTTP status attached.
   */
  override suspend fun fsList(path: String?): FsListResult {
    val url = if (path.isNullOrBlank()) "$base/fs/list" else "$base/fs/list?path=${enc(path)}"
    val (status, body) = httpGet(url, timeoutMs = 30_000)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    if (status !in 200..299) {
      val serverError = obj?.str("error")
      throw GatewayException(
        code = serverError,
        httpStatus = status,
        message = serverError ?: "fs/list failed: HTTP $status",
      )
    }
    if (obj == null) {
      throw GatewayException(code = "bad-fs-response", httpStatus = status, message = "Invalid /fs/list response")
    }
    return parseFsListResult(obj)
  }

  override suspend fun history(sessionId: String, maxMessages: Int, beforeSeq: Long?): HistoryPage {
    val payload = buildJsonObject {
      put("sessionId", sessionId)
      put("maxMessages", maxMessages)
      if (beforeSeq != null) put("beforeSeq", beforeSeq)
    }
    val value = rpc("session.history", payload) as? JsonObject ?: return HistoryPage(emptyList(), false, emptyList())
    val events = (value["events"] as? JsonArray)?.mapNotNull { parseChatEvent(it) } ?: emptyList()
    return HistoryPage(
      events = events,
      hasMore = value.bool("hasMore") ?: false,
      partialReasoning = parseReasoningBlocks(value["partialReasoning"]),
      projections = projectionsValuesOf(value["projections"]),
    )
  }

  /**
   * Sends a prompt. Single attempt only — never auto-retried (see class doc).
   * Image blocks carry inline base64; file blocks reference a [uploadChatFile]
   * receipt.
   */
  override suspend fun prompt(sessionId: String, content: List<ContentBlock>, mode: String) {
    val payload = buildJsonObject {
      put("sessionId", sessionId)
      put("mode", mode)
      put("content", buildJsonArray {
        for (block in content) {
          when (block) {
            is ContentBlock.Text -> add(buildJsonObject {
              put("type", "text"); put("text", block.text)
            })
            is ContentBlock.Image -> add(buildJsonObject {
              put("type", "image"); put("mediaType", block.mediaType); put("data", block.base64)
              if (block.name != null) put("name", block.name)
            })
            is ContentBlock.File -> add(buildJsonObject {
              put("type", "file"); put("receiptId", block.receiptId)
            })
          }
        }
      })
    }
    rpc("session.prompt", payload)
  }

  /**
   * Slash-command diversion. Exact shape verified at public/app.js:3937 in
   * the reference web client: POST {base}/remote/api/command with body
   * {"sessionId": <id>, "line": <trimmed text>, "async": true} and the
   * standard auth headers. Response {ok, executed, accepted, operation?}:
   * `accepted:true` means an async operation started (watch realtime /
   * command-status for completion); executed:false is reported as a
   * [GatewayException] so the caller can fall back to local handling.
   */
  override suspend fun sendCommand(sessionId: String, text: String): CommandSubmitResult {
    val body = buildJsonObject {
      put("sessionId", sessionId)
      put("line", text.trim())
      put("async", true)
    }
    val (status, respBody) = httpPostJson("$base/remote/api/command", body, timeoutMs = 60_000)
    if (status == 401) throw GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
    if (status !in 200..299) {
      throw GatewayException(code = "http-$status", httpStatus = status, message = "Command failed: HTTP $status")
    }
    val obj = runCatching { json.parseToJsonElement(respBody).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-command-response", httpStatus = status, message = "Invalid command response")
    val result = parseCommandSubmit(obj)
    if (!result.ok) {
      throw GatewayException(code = "command-rejected", httpStatus = status, message = "Command rejected")
    }
    if (result.executed == false) {
      throw GatewayException(code = "command-not-executed", httpStatus = status, message = "Command not executed")
    }
    return result
  }

  override suspend fun commandStatus(sessionId: String): CommandOperation? =
    parseCommandStatus(remoteGet("/remote/api/command-status?sessionId=${enc(sessionId)}"))

  /** Creates a session by workspaceId (preferred) or raw cwd. Returns sessionId. */
  override suspend fun createSession(workspaceId: String?, cwd: String?, agentPreset: String?): String {
    val payload = buildJsonObject {
      if (workspaceId != null) put("workspaceId", workspaceId)
      else if (cwd != null) put("cwd", cwd)
      if (!agentPreset.isNullOrBlank()) put("agentPreset", agentPreset.trim())
    }
    val value = rpc("session.create", payload) as? JsonObject
      ?: throw GatewayException(code = "bad-create-response", message = "Invalid session.create response")
    return value.str("sessionId")
      ?: throw GatewayException(code = "bad-create-response", message = "session.create response has no sessionId")
  }

  override suspend fun cancelSession(sessionId: String) {
    rpc("session.cancel", buildJsonObject { put("sessionId", sessionId) })
  }

  override suspend fun renameSession(sessionId: String, title: String) {
    rpc("session.rename", buildJsonObject {
      put("sessionId", sessionId); put("title", title)
    })
  }

  /** Raw passthrough of the session.models value; the UI parses providers/models/efforts. */
  override suspend fun listModels(sessionId: String): JsonObject {
    val value = rpc("session.models", buildJsonObject { put("sessionId", sessionId) })
    return value as? JsonObject ?: JsonObject(emptyMap())
  }

  /** [selection] is passed through verbatim (provider/model/reasoningEffort/...); sessionId wins. */
  override suspend fun selectModel(sessionId: String, selection: JsonObject) {
    val payload = buildJsonObject {
      for ((k, v) in selection) put(k, v)
      put("sessionId", sessionId)
    }
    rpc("session.selectModel", payload)
  }

  /** Generic RPC passthrough returning the raw `value` element (for additive/data-driven calls). */
  override suspend fun callRpc(method: String, payload: JsonObject): JsonElement = rpc(method, payload)

  // -- Batch 2 catalog/session wrappers ---------------------------------------

  override suspend fun listSkills(sessionId: String): List<SkillInfo> =
    parseSkills(rpc("skills.list", buildJsonObject { put("sessionId", sessionId) }))

  override suspend fun listSubagents(parentSessionId: String): List<SubagentInfo> =
    parseSubagents(rpc("subagent.list", buildJsonObject { put("parentSessionId", parentSessionId) }))

  override suspend fun interruptSubagent(parentSessionId: String, childSessionId: String) {
    rpc("subagent.interrupt", buildJsonObject {
      put("parentSessionId", parentSessionId)
      put("childSessionId", childSessionId)
      put("mode", "continuable")
    })
  }

  override suspend fun createWorkspace(path: String): Workspace {
    val value = rpc("workspace.create", buildJsonObject { put("path", path) })
    return parseWorkspaceValue(value, path)
      ?: throw GatewayException(code = "bad-workspace-response", message = "workspace.create response has no workspace id")
  }

  override suspend fun forkSession(sessionId: String, atSeq: Long?): String {
    val payload = buildJsonObject {
      put("sessionId", sessionId)
      if (atSeq != null) put("atSeq", atSeq)
    }
    val value = rpc("session.fork", payload)
    return extractForkedSessionId(value)
      ?: throw GatewayException(code = "bad-fork-response", message = "session.fork response has no new session id")
  }

  override suspend fun continueSession(sessionId: String, ending: JsonObject) {
    rpc("session.continue", buildJsonObject {
      put("sessionId", sessionId)
      put("ending", ending)
    })
  }

  override suspend fun archiveSession(sessionId: String) {
    rpc("workspace.archiveSession", buildJsonObject { put("sessionId", sessionId) })
  }

  override suspend fun goalAction(
    sessionId: String,
    action: String,
    refId: String?,
    refRevision: Long?,
    objective: String?,
  ) {
    require(action in GOAL_ACTIONS) { "Unknown goal action: $action" }
    val payload = buildJsonObject {
      put("sessionId", sessionId)
      put("ref", buildJsonObject {
        if (refId != null) put("id", refId)
        if (refRevision != null) put("revision", refRevision)
      })
      if (action == "edit" && objective != null) put("objective", objective)
    }
    rpc("goal.$action", payload)
  }

  // -- Batch 3b: workspace meta, turn changes, file inbox ----------------------

  override suspend fun workspaceMeta(): WorkspaceMeta =
    parseWorkspaceMeta(rpc("workspace.list", JsonObject(emptyMap())))

  override suspend fun pinSession(sessionId: String): Set<String> {
    val value = rpc("workspace.pinSession", buildJsonObject { put("sessionId", sessionId) })
    return parsePinnedSessionIds(value, fallbackId = sessionId)
  }

  override suspend fun unpinSession(sessionId: String): Set<String> {
    val value = rpc("workspace.unpinSession", buildJsonObject { put("sessionId", sessionId) })
    return parsePinnedSessionIds(value, fallbackId = null)
  }

  override suspend fun unarchiveSession(sessionId: String) {
    rpc("workspace.unarchiveSession", buildJsonObject { put("sessionId", sessionId) })
  }

  override suspend fun changesSummary(sessionId: String, seq: Long): TurnChanges {
    val url = "$base/api/changes.summary?sessionId=${enc(sessionId)}&seq=$seq"
    val (status, body) = httpGet(url, timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("changes.summary", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-changes-response", httpStatus = status, message = "Invalid changes.summary response")
    return parseTurnChanges(obj)
  }

  override suspend fun changesDiff(sessionId: String, seq: Long, index: Int): String {
    val url = "$base/api/changes.diff?sessionId=${enc(sessionId)}&seq=$seq&index=$index"
    val (status, body) = httpGet(url, timeoutMs = 60_000)
    if (status !in 200..299) throw httpError("changes.diff", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    return obj?.let { extractChangesDiffText(it) } ?: body
  }

  override suspend fun inboxRegister(key: String, name: String): JsonObject {
    val headers = inboxHeaders(key)
    var (status, body) = httpPostJson(
      "$base/api/file-inbox",
      buildJsonObject { put("action", "register-device"); put("name", name) },
      timeoutMs = 30_000,
      extraHeaders = headers,
    )
    if (status == 400) {
      // Legacy hosts without register-device: retry once with the old action.
      val retry = httpPostJson(
        "$base/api/file-inbox",
        buildJsonObject { put("action", "register"); put("name", name) },
        timeoutMs = 30_000,
        extraHeaders = headers,
      )
      status = retry.first; body = retry.second
    }
    if (status !in 200..299) throw httpError("inbox register", status, body)
    return runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-inbox-response", httpStatus = status, message = "Invalid file-inbox response")
  }

  override suspend fun inboxList(key: String): List<InboxTransfer> {
    val (status, body) = httpGet("$base/api/file-inbox", timeoutMs = 30_000, extraHeaders = inboxHeaders(key))
    if (status !in 200..299) throw httpError("inbox list", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-inbox-response", httpStatus = status, message = "Invalid file-inbox response")
    return parseInboxTransfers(obj)
  }

  override suspend fun inboxAccept(key: String, id: String): InboxAccept {
    val (status, body) = inboxAction(key, buildJsonObject {
      put("action", "accept"); put("id", id)
    })
    if (status !in 200..299) throw httpError("inbox accept", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    return parseInboxAccept(obj)
      ?: throw GatewayException(code = "bad-inbox-accept", httpStatus = status, message = "inbox accept response has no ticket")
  }

  override suspend fun inboxReject(key: String, id: String) {
    val (status, body) = inboxAction(key, buildJsonObject {
      put("action", "reject"); put("id", id)
    })
    if (status !in 200..299) throw httpError("inbox reject", status, body)
  }

  override suspend fun inboxAck(key: String, id: String, phase: String) {
    val (status, body) = inboxAction(key, buildJsonObject {
      put("action", "receipt"); put("id", id); put("phase", phase)
    })
    if (status !in 200..299) throw httpError("inbox receipt", status, body)
  }

  override suspend fun inboxDownload(id: String, ticket: String): ByteArray {
    val url = "$base/fs/inbox-file?id=${enc(id)}&ticket=${enc(ticket)}"
    val request = Request.Builder()
      .url(url)
      .headers(authHeaders(token, clientId))
      .get()
      .build()
    val (status, bytes) = executeBytes(request, timeoutMs = 120_000, maxBytes = INBOX_MAX_BYTES)
    if (status !in 200..299) {
      throw GatewayException(code = "http-$status", httpStatus = status, message = "Inbox download failed: HTTP $status")
    }
    return bytes
  }

  private suspend fun inboxAction(key: String, body: JsonObject): Pair<Int, String> =
    httpPostJson("$base/api/file-inbox", body, timeoutMs = 30_000, extraHeaders = inboxHeaders(key))

  private fun inboxHeaders(key: String): okhttp3.Headers =
    authHeaders(token, clientId).newBuilder().add("x-dsh-remote-inbox-key", key).build()

  /** Builds a GatewayException from an HTTP error body ({error} when present). */
  private fun httpError(what: String, status: Int, body: String): GatewayException {
    // Reference endpoints answer errors as {error} (fs/*) or {message}
    // (/remote/api/plugins/*); surface whichever the server sent.
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    val serverError = obj?.str("error") ?: obj?.str("message") ?: obj?.str("code")
    return GatewayException(
      code = serverError,
      httpStatus = status,
      message = serverError ?: "$what failed: HTTP $status",
    )
  }

  // -- Batch 3c: operations receipts -------------------------------------------

  override suspend fun operationsSupported(): Boolean = health().operationsSupported

  /** Executor scoped to this client's base URL (see [opScopeHash]). */
  override fun operationsExecutor(journal: OperationsJournal): OperationsExecutor =
    operationsExecutor(journal, base)

  /** Executor with an explicit scope base URL (defaults differ per gateway instance). */
  fun operationsExecutor(journal: OperationsJournal, scopeBaseUrl: String): OperationsExecutor =
    OperationsExecutor(HttpOperationsTransport(), journal, scope = opScopeHash(scopeBaseUrl))

  /**
   * OperationsTransport over this client's HTTP plumbing.
   * POST/GET {base}/api/operations?id=<uuid>: 401 throws (fatal in executor),
   * other non-2xx throw (ambiguous in executor), GET 404 returns null
   * (receipt missing), malformed 200 bodies throw bad-op-response.
   */
  private inner class HttpOperationsTransport : OperationsTransport {
    override suspend fun post(id: String, method: String, payload: JsonObject): OpStatus {
      val (status, body) = httpPostJson(
        "$base/api/operations?id=${enc(id)}",
        buildJsonObject { put("method", method); put("payload", payload) },
        timeoutMs = 45_000,
      )
      if (status == 401) throw GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
      if (status !in 200..299) {
        throw GatewayException(code = "http-$status", httpStatus = status, message = "operations POST failed: HTTP $status")
      }
      val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      return parseOpStatus(obj)
        ?: throw GatewayException(code = "bad-op-response", httpStatus = status, message = "Invalid operations response")
    }

    override suspend fun get(id: String): OpStatus? {
      val (status, body) = httpGet("$base/api/operations?id=${enc(id)}", timeoutMs = 30_000)
      if (status == 404) return null
      if (status == 401) throw GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
      if (status !in 200..299) {
        throw GatewayException(code = "http-$status", httpStatus = status, message = "operations GET failed: HTTP $status")
      }
      val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      return parseOpStatus(obj)
        ?: throw GatewayException(code = "bad-op-response", httpStatus = status, message = "Invalid operations response")
    }
  }

  // -- Batch 4: peak-cost schedule ----------------------------------------------

  override suspend fun peakSchedule(): PeakSchedule? {
    val now = System.currentTimeMillis()
    return try {
      val (status, body) = httpGet("$base/remote/api/insights/peak-reminders", timeoutMs = 30_000)
      if (status !in 200..299) null
      else parsePeakSchedule(runCatching { json.parseToJsonElement(body) }.getOrNull(), now)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      null
    }
  }

  override suspend fun probe(): ProbeResult {
    val startNs = System.nanoTime()
    var failure: Exception? = null
    val reachable = try {
      health()
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      failure = e
      false
    }
    if (!reachable) {
      return ProbeResult(reachable = false, authOk = false, latencyMs = -1L, error = failure?.message)
    }
    val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
    val authOk = authProbe()
    return ProbeResult(reachable = true, authOk = authOk, latencyMs = latencyMs, error = null)
  }

  // -- Batch 7b: session search + skills center ---------------------------------

  override suspend fun searchSessions(query: String): List<SessionHit> {
    if (query.isBlank()) return emptyList()
    val value = rpc("session.search", buildJsonObject { put("query", query) })
    return parseSessionHits(value)
  }

  override suspend fun skillsCenterList(): List<SkillCenterItem> =
    parseSkillsCenterList(remoteGet("/remote/api/skills/list"))

  override suspend fun skillsCenterRead(id: String): SkillDetail =
    parseSkillDetail(remoteGet("/remote/api/skills/read?id=${enc(id)}"))

  /**
   * GET {base}<path> with standard auth headers; parses the JSON object body.
   * Non-2xx throws via [httpError] (server error field when present);
   * HTTP 200 with ok==false throws GatewayException carrying the error/code.
   */
  private suspend fun remoteGet(pathWithQuery: String): JsonObject {
    val (status, body) = httpGet("$base$pathWithQuery", timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("remote GET", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-remote-response", httpStatus = status, message = "Invalid remote response")
    if (obj.bool("ok") == false) {
      val err = (obj["error"] as? JsonPrimitive)?.contentOrNull
        ?: (obj["error"] as? JsonObject)?.str("message")
        ?: obj.str("code")
      throw GatewayException(
        code = err,
        httpStatus = status,
        message = err ?: "remote request rejected",
      )
    }
    return obj
  }

  // -- Batch 7c: host schedule + stats -------------------------------------------

  override suspend fun scheduleList(limit: Int, offset: Int): SchedulePage {
    val value = rpc("schedule.list", buildJsonObject {
      put("limit", limit)
      put("offset", offset)
    })
    return parseSchedulePage(value)
  }

  override suspend fun hostStatsSummary(days: Int): List<HostDayStat> {
    val (status, body) = httpGet("$base/stats/summary?days=$days", timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("stats summary", status, body)
    val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
    return parseHostDayStats(parsed)
  }

  // -- Batch 7d: schedule writes --------------------------------------------------

  override suspend fun scheduleView(id: String): ScheduleTask {
    val value = rpc("schedule.view", buildJsonObject { put("id", id) }) as? JsonObject
    return parseScheduleTask(value)
      ?: throw GatewayException(code = "bad-schedule-response", message = "schedule.view response has no task")
  }

  override suspend fun scheduleCreate(patch: JsonObject): ScheduleTask = scheduleResult("schedule.create", patch)

  override suspend fun scheduleEdit(id: String, expectedUpdatedAt: Long?, patch: JsonObject): ScheduleTask {
    val payload = buildJsonObject {
      put("id", id)
      put("action", "update")
      if (expectedUpdatedAt != null) put("expectedUpdatedAt", expectedUpdatedAt)
      put("patch", patch)
    }
    return scheduleResult("schedule.edit", payload)
  }

  override suspend fun scheduleDelete(id: String, expectedUpdatedAt: Long?) {
    val payload = buildJsonObject {
      put("id", id)
      put("action", "delete")
      if (expectedUpdatedAt != null) put("expectedUpdatedAt", expectedUpdatedAt)
    }
    val value = rpc("schedule.edit", payload) as? JsonObject
    if (value?.bool("deleted") != true) {
      throw GatewayException(code = "bad-schedule-response", message = "schedule delete not confirmed")
    }
  }

  override suspend fun scheduleRun(id: String) {
    val value = rpc("schedule.run", buildJsonObject { put("id", id) }) as? JsonObject
    if (value?.str("id").isNullOrBlank()) {
      throw GatewayException(code = "bad-schedule-response", message = "schedule.run response has no id")
    }
  }

  private suspend fun scheduleResult(method: String, payload: JsonObject): ScheduleTask {
    val value = rpc(method, payload) as? JsonObject
    return parseScheduleTask(value)
      ?: throw GatewayException(code = "bad-schedule-response", message = "$method response has no task id")
  }

  // -- Batch 7e: announcements ------------------------------------------------------

  override suspend fun fetchAnnouncements(localVersion: String): List<Announcement> {
    val parsed = fetchAnnouncementsParsed() ?: return emptyList()
    return parseAnnouncements(parsed, base, System.currentTimeMillis(), localVersion)
  }

  /** Raw announcements body parse (null on oversize/malformed); HTTP errors throw. */
  private suspend fun fetchAnnouncementsParsed(): JsonElement? {
    val (status, body) = httpGet("$base/announcements.json", timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("announcements", status, body)
    if (body.length > 512 * 1024) return null
    return runCatching { json.parseToJsonElement(body) }.getOrNull()
  }

  override suspend fun submitAnnouncementVote(
    announcementId: String,
    pollId: String,
    pollLegacy: Boolean,
    answers: List<AnnAnswer>,
    appVersion: String,
  ): Boolean {
    // Strict validation when the poll is fetchable (the common case: the UI
    // just rendered it); light encode from the raw answers otherwise so a
    // vote never fails merely because the listing could not be re-fetched.
    val poll = try {
      // Ungated lookup: vote validation needs the poll schema, not the
      // display version gate (the UI already gated what it showed).
      fetchAnnouncementsParsed()
        ?.let { parseAnnouncementsUngated(it, base, System.currentTimeMillis()) }
        ?.firstOrNull { it.id == announcementId }
        ?.poll?.takeIf { it.id == pollId }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      null
    }
    val answer: JsonObject = if (poll != null) {
      validateAnnouncementAnswer(poll, answers)
    } else {
      lightAnnouncementAnswer(pollLegacy, answers)
    }
    val message = announcementPollMessage(announcementId, pollId, answer)
      ?: throw IllegalArgumentException("Answers too long")
    val body = buildJsonObject {
      put("type", "poll")
      put("message", message)
      put("announcementId", announcementId)
      put("pollId", pollId)
      for ((k, v) in answer) put(k, v)
      put("appVersion", appVersion)
    }
    val (status, respBody) = httpPostJson("$base/feedback", body, timeoutMs = 15_000)
    if (status !in 200..299) throw httpError("announcement vote", status, respBody)
    return true
  }

  /** Encode-only answer shaping when no poll schema is available client-side. */
  private fun lightAnnouncementAnswer(pollLegacy: Boolean, answers: List<AnnAnswer>): JsonObject {
    if (pollLegacy) {
      val opt = answers.firstOrNull()?.optionIds?.firstOrNull()
        ?: throw IllegalArgumentException("answer required")
      return buildJsonObject { put("optionId", opt) }
    }
    if (answers.isEmpty()) throw IllegalArgumentException("answer required")
    return buildJsonObject {
      put("answers", buildJsonArray {
        for (a in answers) {
          add(buildJsonObject {
            put("questionId", a.questionId)
            if (a.optionIds.isNotEmpty()) {
              put("optionIds", buildJsonArray { for (id in a.optionIds) add(JsonPrimitive(id)) })
            }
            val t = a.text.trim()
            if (t.isNotEmpty()) put("text", t)
          })
        }
      })
    }
  }

  // -- Batch 7f: schedule history / delivery / presets / plugins ------------------

  override suspend fun scheduleHistory(id: String, limit: Int, before: String?): ScheduleHistoryPage {
    val payload = buildJsonObject {
      put("id", id)
      put("limit", limit)
      if (before != null) put("before", before)
    }
    return parseScheduleHistory(rpc("schedule.history", payload))
  }

  override suspend fun deliveryStatus(sessionId: String, messageId: String): String? {
    val value = rpc("session.deliveryStatus", buildJsonObject {
      put("sessionId", sessionId)
      put("messageId", messageId)
    })
    return parseDeliveryStatus(value)
  }

  override suspend fun agentPresetsList(): List<AgentPreset> =
    parseAgentPresets(rpc("agentPresets.list", JsonObject(emptyMap())))

  override suspend fun pluginsState(): List<PluginInfo> =
    parsePluginsState(remoteGet("/remote/api/plugins/state"))

  // -- Batch 7h: admin-lite READ endpoints (no write actions, deliberate boundary) --

  override suspend fun relayAdminStatus(): JsonObject? =
    adminGetOrNull("/admin/api/relay", "/remote/admin/api/relay")

  override suspend fun dshAdminInfo(): JsonObject? =
    adminGetOrNull("/admin/api/dsh", "/remote/admin/api/dsh")

  // -- Ticket #9: gateway crash logs (diagnostics) ------------------------------

  /**
   * GET {base}/crash-logs with the standard auth headers (the gateway's
   * `authorized()` accepts Bearer or ?token=). Body is
   * {schema, recovery, records, upload:{schema, records}}; non-2xx throws
   * via [httpError] (server {error} field when present), a malformed 200
   * body throws bad-crash-logs-response.
   */
  override suspend fun crashLogs(): CrashLogs {
    val (status, body) = httpGet("$base/crash-logs", timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("crash-logs", status, body)
    val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
      ?: throw GatewayException(code = "bad-crash-logs-response", httpStatus = status, message = "Invalid crash-logs response")
    return parseCrashLogs(parsed)
  }

  /**
   * Tries [paths] in order: 404 falls through to the next path; any other
   * failure (non-2xx, ok==false, malformed body, transport error) yields
   * null immediately. Never throws except CancellationException.
   */
  private suspend fun adminGetOrNull(vararg paths: String): JsonObject? {
    for (path in paths) {
      val (status, body) = try {
        httpGet("$base$path", timeoutMs = 30_000)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return null
      }
      if (status == 404) continue
      if (status !in 200..299) return null
      val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
      if (obj.bool("ok") == false) return null
      return obj
    }
    return null
  }

  // -- Backlog B3-B25 slice ----------------------------------------------------

  override suspend fun exportSession(sessionId: String): ByteArray {
    val url = "$base/api/session.export?sessionId=${enc(sessionId)}&includeDescendants=true"
    val (status, bytes) = httpGetBytes(url, timeoutMs = 140_000, maxBytes = INBOX_MAX_BYTES)
    if (status !in 200..299) throw httpError("session export", status, bytes.decodeToString())
    return bytes
  }

  override suspend fun permissionPresetsCatalog(): PermissionCatalog =
    parsePermissionCatalog(rpc("permissionPresets.catalog", JsonObject(emptyMap())))

  override suspend fun queueState(sessionId: String): QueueSnapshot =
    parseQueueSnapshot(rpc("session.queueState", buildJsonObject { put("sessionId", sessionId) }))

  override suspend fun updateQueue(
    sessionId: String,
    itemId: String,
    action: JsonObject,
    expectedContent: JsonElement?,
  ): Boolean {
    val payload = buildJsonObject {
      put("sessionId", sessionId)
      put("itemId", itemId)
      put("action", action)
      if (expectedContent != null) put("expectedContent", expectedContent)
    }
    return parseQueueUpdateAccepted(rpc("session.updateQueue", payload))
  }

  override suspend fun submitFeedback(body: JsonObject): Boolean {
    val (status, respBody) = httpPostJson("$base/feedback", body, timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("feedback", status, respBody)
    val obj = runCatching { json.parseToJsonElement(respBody).jsonObject }.getOrNull()
    if (obj?.bool("ok") != true) {
      throw GatewayException(code = "feedback-rejected", httpStatus = status, message = "Feedback was not accepted")
    }
    return true
  }

  override suspend fun doctorTarget(): DoctorTarget? =
    parseDoctorTarget(remoteGet("/remote/api/doctor/target"))

  override suspend fun taskBoard(workspaceId: String): TaskBoard =
    parseTaskBoard(remoteGet("/remote/api/task-board?workspaceId=${enc(workspaceId)}"))

  override suspend fun teamsBoard(workspaceId: String, archived: Boolean): TeamsBoard =
    parseTeams(remoteGet("/remote/api/teams?workspaceId=${enc(workspaceId)}&archived=${if (archived) 1 else 0}"))

  override suspend fun approvalSummary(sessionId: String, approvalId: String, callId: String?): String? {
    val body = buildJsonObject {
      put("sessionId", sessionId)
      put("approvalId", approvalId)
      if (!callId.isNullOrBlank()) put("callId", callId)
      put("consent", true)
    }
    val (status, respBody) = httpPostJson("$base/remote/api/approval-summary", body, timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("approval-summary", status, respBody)
    val parsed = runCatching { json.parseToJsonElement(respBody) }.getOrNull()
    return parseApprovalSummary(parsed)
      ?: throw GatewayException(code = "approval-summary-unavailable", httpStatus = status, message = "Approval summary unavailable")
  }

  override suspend fun fsMkdir(parentPath: String, name: String): String {
    val url = "$base/fs/mkdir?path=${enc(parentPath)}&name=${enc(name)}"
    val request = Request.Builder()
      .url(url)
      .headers(authHeaders(token, clientId))
      .post("".toRequestBody("application/json".toMediaType()))
      .build()
    val (status, body) = executeCall(request, timeoutMs = 30_000)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    if (status !in 200..299) {
      throw GatewayException(
        code = obj?.str("error"),
        httpStatus = status,
        message = obj?.str("error") ?: "mkdir failed: HTTP $status",
      )
    }
    return obj?.str("path") ?: parentPath
  }

  override suspend fun fsPreview(path: String): FsPreview {
    val obj = remoteGet("/fs/preview?path=${enc(path)}")
    return parseFsPreview(obj)
      ?: throw GatewayException(code = "bad-preview-response", message = "Invalid /fs/preview response")
  }

  override suspend fun fsFile(path: String): ByteArray {
    val (status, bytes) = httpGetBytes("$base/fs/file?path=${enc(path)}", timeoutMs = 60_000, maxBytes = INBOX_MAX_BYTES)
    if (status !in 200..299) throw httpError("fs/file", status, bytes.decodeToString())
    return bytes
  }

  override suspend fun workbench(): WorkbenchBinding =
    parseWorkbench(remoteGet("/workbench"))

  override suspend fun workbenchBind(path: String): WorkbenchBinding {
    val (status, body) = httpPostJson(
      "$base/workbench/bind",
      buildJsonObject { put("path", path) },
      timeoutMs = 30_000,
    )
    if (status !in 200..299) throw httpError("workbench bind", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-workbench-response", httpStatus = status, message = "Invalid workbench response")
    return parseWorkbench(obj)
  }

  override suspend fun workbenchUnbind(): WorkbenchBinding {
    val (status, body) = httpPostJson("$base/workbench/unbind", JsonObject(emptyMap()), timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("workbench unbind", status, body)
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    return parseWorkbench(obj)
  }

  override suspend fun sessionCostInsights(sessionId: String): SessionCostInsights {
    val obj = remoteGet("/remote/api/insights/cost?sessionId=${enc(sessionId)}")
    return parseSessionCost(obj)
  }

  override suspend fun sessionFile(sessionId: String, attachmentId: String): ByteArray {
    val cleanId = attachmentId.removePrefix("sha256:")
    val url = "$base/remote/api/session-file?sessionId=${enc(sessionId)}&attachmentId=${enc(cleanId)}"
    val (status, bytes) = httpGetBytes(url, timeoutMs = 60_000, maxBytes = INBOX_MAX_BYTES)
    if (status !in 200..299) throw httpError("session-file", status, bytes.decodeToString())
    return bytes
  }

  override suspend fun pluginsPreflight(
    action: String,
    name: String,
    version: String?,
    revision: String?,
  ): PluginPreflightPlan? {
    val body = buildJsonObject {
      put("id", newUuid())
      put("action", action)
      put("name", name)
      if (!version.isNullOrBlank()) put("version", version)
      if (!revision.isNullOrBlank()) put("revision", revision)
    }
    val (status, respBody) = httpPostJson("$base/remote/api/plugins/preflight", body, timeoutMs = 140_000)
    if (status !in 200..299) throw httpError("plugins preflight", status, respBody)
    val parsed = runCatching { json.parseToJsonElement(respBody) }.getOrNull()
    return parsePluginPreflight(parsed)
  }

  override suspend fun pluginsRevision(): String? =
    pluginsRevisionOf(remoteGet("/remote/api/plugins/state"))

  // -- spec #20 ticket 17: read-only plugin market + host/gateway diagnostics --

  override suspend fun pluginMarketIndexes(): MarketIndexes =
    parseMarketIndexes(remoteGet("/remote/api/plugins/market/indexes"))

  override suspend fun pluginMarket(
    indexUrl: String,
    query: String,
    category: String?,
    sort: String,
    offset: Int,
    fetchedAt: Long?,
    forceRefresh: Boolean,
  ): MarketPage {
    // Query params mirror the web client (plugin-center.js search()).
    val params = buildString {
      append("?q=").append(enc(query))
      append("&offset=").append(offset)
      append("&index=").append(enc(indexUrl))
      append("&sort=").append(enc(sort))
      if (!category.isNullOrBlank()) append("&category=").append(enc(category))
      if (fetchedAt != null) append("&fetchedAt=").append(fetchedAt)
      if (forceRefresh) append("&refresh=1")
    }
    return parseMarketPage(remoteGet("/remote/api/plugins/market$params"))
  }

  override suspend fun pluginDetails(name: String, version: String?): PluginDetails? {
    val versionParam = if (!version.isNullOrBlank()) "&version=${enc(version)}" else ""
    return parsePluginDetails(remoteGet("/remote/api/plugins/details?name=${enc(name)}$versionParam"))
  }

  override suspend fun pluginReadme(name: String): PluginReadme = try {
    parsePluginReadme(remoteGet("/remote/api/plugins/readme?name=${enc(name)}"))
  } catch (e: CancellationException) {
    throw e
  } catch (e: GatewayException) {
    // ok:false bodies (e.g. code "readme-unavailable") are an expected
    // unavailable state, not a transport failure — surface them as data.
    PluginReadme(
      available = false, content = null, version = null, truncated = false,
      code = e.code, source = null, versionBasis = null,
    )
  }

  override suspend fun hostDescribe(): HostDescribe? =
    parseHostDescribe(rpc("host.describe", JsonObject(emptyMap())))

  override suspend fun gatewayDiagnostics(): GatewayDiagnostics? =
    parseGatewayDiagnostics(remoteGet("/diagnostics"))

  /** GET with auth headers returning raw bytes (export/file downloads). */
  private suspend fun httpGetBytes(
    url: String,
    timeoutMs: Long,
    maxBytes: Long,
  ): Pair<Int, ByteArray> {
    val request = Request.Builder()
      .url(url)
      .headers(authHeaders(token, clientId))
      .get()
      .build()
    return executeBytes(request, timeoutMs = timeoutMs, maxBytes = maxBytes)
  }

  // -- spec #20 ticket 15: model settings (read-only) -------------------------

  override suspend fun llmProviders(): List<LlmProvider> =
    parseLlmProviders(rpc("llm.providers", JsonObject(emptyMap())))

  override suspend fun settingsDescribe(): SettingsDescribe =
    parseSettingsDescribe(rpc("settings.describe", JsonObject(emptyMap())))

  /**
   * credentials.describe presence probe. Only sanitized refs are sent and
   * the reply is reduced to presence booleans by [parseCredentialsDescribe];
   * no credential value is ever retained by this client.
   */
  override suspend fun credentialsDescribe(refs: List<String>): Map<String, Boolean> {
    val clean = sanitizeCredentialRefs(refs)
    if (clean.isEmpty()) return emptyMap()
    return parseCredentialsDescribe(rpc("credentials.describe", credentialsDescribePayload(clean)))
  }

  // -- spec #20 ticket 18: handoff + context detail --------------------------

  override suspend fun handoff(): HandoffPointer? {
    val (status, body) = httpGet("$base/handoff", timeoutMs = 15_000)
    if (status !in 200..299) throw httpError("handoff", status, body)
    val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
      ?: throw GatewayException(code = "bad-handoff-response", httpStatus = status, message = "Invalid handoff response")
    return parseHandoff(parsed)
  }

  override suspend fun putHandoff(sessionId: String, title: String, device: String, clientId: String) {
    if (sessionId.isBlank()) return
    val body = buildJsonObject {
      put("sessionId", sessionId.trim().take(128))
      put("title", title.trim().take(200))
      put("device", device.trim().take(80))
      put("clientId", clientId.trim().take(96))
    }
    val (status, respBody) = httpPutJson("$base/handoff", body, timeoutMs = 15_000)
    if (status !in 200..299) throw httpError("handoff put", status, respBody)
  }

  override suspend fun contextDetail(sessionId: String): ContextDetail? {
    val body = buildJsonObject { put("sessionId", sessionId) }
    val (status, respBody) = httpPostJson("$base/api/dsh-context/detail", body, timeoutMs = 30_000)
    if (status !in 200..299) throw httpError("context detail", status, respBody)
    val parsed = runCatching { json.parseToJsonElement(respBody) }.getOrNull() ?: return null
    val obj = parsed as? JsonObject ?: return null
    if (obj.bool("ok") == false) {
      throw GatewayException(
        code = obj.str("code") ?: obj.str("error"),
        httpStatus = status,
        message = obj.str("error") ?: obj.str("code") ?: "context detail rejected",
      )
    }
    return parseContextDetail(parsed)
  }

  /** PUT variant of [httpPostJson] (handoff writes use PUT, not POST). */
  private suspend fun httpPutJson(
    url: String,
    body: JsonObject,
    timeoutMs: Long,
  ): Pair<Int, String> {
    val headers = authHeaders(token, clientId, json = true)
    val request = Request.Builder()
      .url(url)
      .headers(headers)
      .put(body.toString().toRequestBody("application/json".toMediaType()))
      .build()
    return executeCall(request, timeoutMs)
  }

  // -- spec #20 ticket 13: composer @ resolution -------------------------------

  override suspend fun fileReferences(sessionId: String, query: String): List<AtFileReference> {
    val value = rpc(
      "fileReferences.list",
      buildJsonObject {
        put("sessionId", sessionId)
        put("query", query)
      },
      timeoutMs = 12_000,
    )
    // An RPC success with an unusable body shape is a failed source, not an
    // empty answer: throw so the caller falls back to /fs/list. A genuine
    // empty JSON array parses to an empty list and never falls back.
    return parseFileReferencesOrNull(value)
      ?: throw GatewayException(
        code = "bad-file-references-response",
        message = "fileReferences.list response has no usable result array",
      )
  }

  override suspend fun sessionCandidates(sessionId: String, query: String): List<AtSessionCandidate> {
    val value = rpc(
      "sessionReferenceResolver.candidates",
      buildJsonObject {
        put("sessionId", sessionId)
        put("query", query)
      },
      timeoutMs = 12_000,
    )
    return parseSessionCandidatesOrNull(value)
      ?: throw GatewayException(
        code = "bad-session-candidates-response",
        message = "sessionReferenceResolver.candidates response has no usable result array",
      )
  }

  // -- spec #20 ticket 16: model settings (edit) ------------------------------

  override suspend fun settingsMutate(
    ns: String,
    ops: List<SettingsMutateOp>,
    expectedRevision: Long?,
  ): JsonElement {
    require(ns.isNotBlank()) { "settings.mutate requires a namespace" }
    // Applying a namespace can take a while host-side (live probe: one
    // unset response exceeded 30s while still applying server-side).
    return rpc(
      "settings.mutate",
      settingsMutatePayload(ns, ops, expectedRevision),
      timeoutMs = 90_000,
    )
  }

  /**
   * credentials.set: the value goes straight into the single RPC payload
   * below. It is never logged (this client logs no RPC bodies), never
   * stored in client state, and the trimmed ref/value are the only copy
   * held — by the caller's frame — for the duration of the call.
   */
  override suspend fun credentialsSet(ref: String, value: String) {
    val cleanRef = ref.trim()
    val cleanValue = value.trim()
    require(cleanRef.isNotEmpty()) { "credentials.set requires a ref" }
    require(cleanValue.isNotEmpty()) { "credentials.set requires a value" }
    rpc("credentials.set", credentialsSetPayload(cleanRef, cleanValue))
  }

  override suspend fun credentialsUnset(ref: String) {
    val cleanRef = ref.trim()
    require(cleanRef.isNotEmpty()) { "credentials.unset requires a ref" }
    rpc("credentials.unset", credentialsUnsetPayload(cleanRef))
  }

  override suspend fun discoverModels(
    settingsNs: String,
    provider: String?,
    baseURL: String?,
    api: String?,
  ): List<DiscoveredModel> {
    require(settingsNs.isNotBlank()) { "llm.discoverModels requires a settings namespace" }
    // No apiKey field: the unsaved key draft is never forwarded to discovery.
    return parseDiscoveredModels(
      rpc(
        "llm.discoverModels",
        discoverModelsPayload(settingsNs, provider, baseURL, api),
      ),
    )
  }


  // -- spec #20 ticket 14: workspace management ---------------------------------
  // Payloads/response shapes verified live against gateway 8788 (scratch
  // workspaces). Every write is single-attempt (no retry here or in callers);
  // rename/delete verify the host echo before returning success.

  override suspend fun workspaceMgmtList(): List<WorkspaceMgmtInfo> =
    parseWorkspaceMgmtList(rpc("workspace.list", JsonObject(emptyMap())))

  override suspend fun renameWorkspace(workspaceId: String, title: String): WorkspaceMgmtInfo {
    val value = rpc("workspace.rename", buildWorkspaceRenamePayload(workspaceId, title))
    return parseRenamedWorkspace(value, workspaceId, title)
      ?: throw GatewayException(
        code = "not-verified",
        message = "Host did not confirm the workspace rename (no matching workspace row returned).",
      )
  }

  override suspend fun deleteWorkspace(workspaceId: String) {
    val value = rpc("workspace.delete", buildWorkspaceDeletePayload(workspaceId))
    if (!parseWorkspaceDeleteValue(value)) {
      throw GatewayException(
        code = "not-verified",
        message = "Host did not confirm the workspace registration deletion.",
      )
    }
  }

  override suspend fun workspaceInsertBefore(workspaceId: String, beforeWorkspaceId: String?): List<String> {
    val value = rpc("workspace.insertBefore", buildWorkspaceInsertBeforePayload(workspaceId, beforeWorkspaceId))
    return parseWorkspaceOrderValue(value)
  }

  override suspend fun workspaceInsertSessionBefore(
    workspaceId: String,
    sessionId: String,
    beforeSessionId: String?,
  ): WorkspaceMgmtInfo {
    val value = rpc(
      "workspace.insertSessionBefore",
      buildWorkspaceInsertSessionBeforePayload(workspaceId, sessionId, beforeSessionId),
    )
    return parseInsertedSessionWorkspace(value, workspaceId)
      ?: throw GatewayException(
        code = "not-verified",
        message = "Host did not confirm the session reorder (no matching workspace row returned).",
      )
  }

  // -- responses (approval / question) ---------------------------------------

  /**
   * Answers an approval/requested frame. [rpcId] is the FRAME rpcId.
   * Outcome wire values: "allowed-once" / "rejected" (see
   * [approvalOutcomeWire]; B25 "always allow" is not in the host vocabulary
   * and is refused client-side). Returns the server's `accepted` flag;
   * transport/HTTP failures throw [GatewayException].
   */
  override suspend fun respondApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean): Boolean =
    respond(rpcId, buildJsonObject {
      put("sessionId", sessionId)
      put("approvalId", approvalId)
      put("outcome", approvalOutcomeWire(allowed))
    })

  /** Answers a question/requested frame. [rpcId] is the FRAME rpcId. */
  override suspend fun respondQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>): Boolean =
    respond(rpcId, buildJsonObject {
      put("sessionId", sessionId)
      put("answer", buildJsonObject {
        put("answers", buildJsonArray {
          for (a in answers) {
            add(buildJsonObject {
              put("id", a.id)
              put("selected", buildJsonArray { for (s in a.selected) add(JsonPrimitive(s)) })
              put("custom", a.custom)
            })
          }
        })
      })
    })

  private suspend fun respond(rpcId: String, value: JsonObject): Boolean {
    val body = buildJsonObject {
      put("type", "client-response")
      put("rpcId", rpcId)
      put("result", buildJsonObject {
        put("ok", true)
        put("value", value)
      })
    }
    val (status, respBody) = httpPostJson("$base/api/respond", body, timeoutMs = 15_000)
    if (status == 401) throw GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
    if (status !in 200..299) {
      throw GatewayException(code = "http-$status", httpStatus = status, message = "Respond failed: HTTP $status")
    }
    val obj = runCatching { json.parseToJsonElement(respBody).jsonObject }.getOrNull() ?: return false
    return obj.bool("accepted") == true
  }

  // -- files -------------------------------------------------------------------

  /**
   * Uploads a chat file in <=4MiB sequential chunks and returns its receiptId
   * (then usable as ContentBlock.File). Protocol (verified in chat-files.js):
   * POST {base}/fs/upload?chatSessionId&fileName&uploadId=<32hex>&size&offset
   * with raw bytes (application/octet-stream). Intermediate replies are
   * {ok:true, offset:<next>}; the final reply is
   * {ok:true, value:{receiptId, file:{bytes}}} and is validated before return.
   * [open] is invoked once; the stream is read sequentially and closed.
   */
  override suspend fun uploadChatFile(
    sessionId: String,
    fileName: String,
    sizeBytes: Long,
    open: () -> InputStream,
  ): String = withContext(Dispatchers.IO) {
    require(sizeBytes >= 0) { "sizeBytes must be >= 0" }
    val uploadId = randomHex32()
    open().use { input -> uploadChunks(input, sessionId, fileName, sizeBytes, uploadId) }
  }

  private suspend fun uploadChunks(
    input: InputStream,
    sessionId: String,
    fileName: String,
    sizeBytes: Long,
    uploadId: String,
  ): String {
    var offset = 0L
    while (true) {
        val end = minOf(offset + UPLOAD_CHUNK_BYTES, sizeBytes)
        val chunkLen = (end - offset).toInt()
        val chunk = ByteArray(chunkLen)
        var read = 0
        while (read < chunkLen) {
          val n = input.read(chunk, read, chunkLen - read)
          if (n < 0) throw IOException("Upload stream ended early at $read/$chunkLen bytes")
          read += n
        }
        val url = buildString {
          append(base).append("/fs/upload")
          append("?chatSessionId=").append(enc(sessionId))
          append("&fileName=").append(enc(fileName))
          append("&uploadId=").append(uploadId)
          append("&size=").append(sizeBytes)
          append("&offset=").append(offset)
        }
        val request = Request.Builder()
          .url(url)
          .headers(authHeaders(token, clientId))
          .header("Content-Type", "application/octet-stream")
          .post(chunk.toRequestBody("application/octet-stream".toMediaType()))
          .build()
        val (status, respBody) = executeCall(request, timeoutMs = 120_000)
        val obj = runCatching { json.parseToJsonElement(respBody).jsonObject }.getOrNull()
        when {
          status == 401 || status == 403 ->
            throw GatewayException(code = "AUTH", httpStatus = status, message = "Upload not permitted (HTTP $status)")
          status !in 200..299 ->
            throw GatewayException(code = "http-$status", httpStatus = status, message = "Upload failed: HTTP $status")
          obj == null || obj.bool("ok") != true ->
            throw GatewayException(code = "upload-rejected", httpStatus = status, message = "Host did not accept the file")
          end < sizeBytes -> {
            val next = obj.lng("offset")
            if (next != end) {
              throw GatewayException(code = "upload-offset-mismatch", httpStatus = status, message = "Upload offset mismatch: expected $end, got $next")
            }
            offset = end
          }
          else -> {
            val value = obj.obj("value")
            val receiptId = value?.str("receiptId")
            val fileBytes = value?.obj("file")?.lng("bytes")
            if (receiptId.isNullOrBlank() || !RECEIPT_ID_REGEX.matches(receiptId)) {
              throw GatewayException(code = "bad-receipt", httpStatus = status, message = "Invalid upload receipt")
            }
            if (fileBytes != null && fileBytes != sizeBytes) {
              throw GatewayException(code = "upload-size-mismatch", httpStatus = status, message = "Uploaded size mismatch")
            }
            return receiptId
          }
        }
    }
  }

  /**
   * Fetches inline base64 for a stored attachment via session.attachment.
   * The whole [ref] is echoed (the gateway validates it). Returns null on
   * any failure (including malformed attachment ids) — never throws.
   */
  override suspend fun attachmentBase64(sessionId: String, ref: AttachmentRef): String? {
    if (!ATTACHMENT_ID_REGEX.matches(ref.attachmentId)) return null
    val attachment = buildJsonObject {
      put("attachmentId", ref.attachmentId)
      ref.mediaType?.let { put("mediaType", it) }
      ref.bytes?.let { put("bytes", it) }
      ref.width?.let { put("width", it) }
      ref.height?.let { put("height", it) }
      if (!ref.name.isNullOrBlank()) put("name", ref.name)
    }
    val value = try {
      rpc("session.attachment", buildJsonObject {
        put("sessionId", sessionId)
        put("attachment", attachment)
      }, timeoutMs = 120_000)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      return null
    }
    return (value as? JsonObject)?.str("data")
  }

  // -- realtime ----------------------------------------------------------------

  /**
   * Merged mux+host realtime stream with reconnect and poll fallback.
   *
   * Per channel: fetch a fresh WS ticket and connect; on socket failure
   * reconnect with 1.5s*2^n backoff (cap 60s, +/-20% jitter). When tickets
   * are unsupported (404/405/501) or WS fails repeatedly (3+ failures over
   * >=10s, mirroring the web client's fallback rule), that channel
   * permanently falls back to long-poll ([PollClient]) for this flow.
   * Frames are classified via [classifyFrame]; poll `reset` pages re-deliver
   * baselines — reload authoritative history on reconnect/reset if needed.
   */
  override fun realtimeEvents(): Flow<RealtimeFrame> = callbackFlow {
    val emitFrame: (RawFrame) -> Unit = { raw -> trySend(classifyFrame(raw.rpcId, raw.payload)) }

    suspend fun runChannel(kind: String, emit: (RawFrame) -> Unit) {
      var attempt = 0
      var failures = 0
      var firstFailureAt = 0L
      var usePoll = false
      while (currentCoroutineContext().isActive) {
        if (usePoll) {
          try {
            pollClient.frames(kind).collect { raw -> emit(raw) }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            // Poll transport/downstream failure: back off and resume polling
            // from the retained cursor instead of killing this channel.
            delay(backoffDelayMs(attempt++, Random.nextDouble()))
            continue
          }
          return@runChannel
        }
        when (val ticket = wsClient.fetchTicket()) {
          is TicketResult.Unsupported -> usePoll = true
          is TicketResult.Failed -> {
            val now = System.currentTimeMillis()
            if (failures == 0) firstFailureAt = now
            failures++
            if (failures >= 3 && now - firstFailureAt >= 10_000L) usePoll = true
            else delay(backoffDelayMs(attempt++, Random.nextDouble()))
          }
          is TicketResult.Ok -> {
            try {
              wsClient.connect(kind, ticket.ticket).collect { raw ->
                failures = 0
                firstFailureAt = 0L
                attempt = 0
                emit(raw)
              }
              // Clean close: back off briefly, then reconnect.
              delay(backoffDelayMs(attempt++, Random.nextDouble()))
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              val now = System.currentTimeMillis()
              if (failures == 0) firstFailureAt = now
              failures++
              if (failures >= 3 && now - firstFailureAt >= 10_000L) usePoll = true
              else delay(backoffDelayMs(attempt++, Random.nextDouble()))
            }
          }
        }
      }
    }
    val job1 = launch(Dispatchers.IO) { runChannel("mux", emitFrame) }
    val job2 = launch(Dispatchers.IO) { runChannel("host", emitFrame) }
    awaitClose {
      job1.cancel()
      job2.cancel()
    }
  }.flowOn(Dispatchers.IO)

  // -- RPC / HTTP plumbing -----------------------------------------------------

  private suspend fun rpc(method: String, payload: JsonObject, timeoutMs: Long = 45_000): JsonElement {
    val rpcId = newUuid()
    val body = buildJsonObject {
      put("type", "client-request")
      put("rpcId", rpcId)
      put("method", method)
      put("payload", payload)
    }
    val (status, respBody) = httpPostJson("$base/api/$method", body, timeoutMs)
    if (status == 401) throw GatewayException(code = "AUTH", httpStatus = 401, message = "Unauthorized")
    if (status !in 200..299) {
      throw GatewayException(code = "http-$status", httpStatus = status, message = "RPC $method failed: HTTP $status")
    }
    val full = runCatching { json.parseToJsonElement(respBody).jsonObject }.getOrNull()
      ?: throw GatewayException(code = "bad-rpc-response", httpStatus = status, message = "Invalid RPC response for $method")
    val result = full["result"] as? JsonObject
      ?: throw GatewayException(code = "bad-rpc-response", httpStatus = status, message = "RPC response for $method has no result")
    if (result.bool("ok") != true) {
      val error = result.obj("error")
      throw GatewayException(
        code = error?.str("code"),
        httpStatus = status,
        message = error?.str("message") ?: "RPC $method rejected",
      )
    }
    return result["value"] ?: JsonNull
  }

  private suspend fun httpGet(url: String, timeoutMs: Long, extraHeaders: okhttp3.Headers? = null): Pair<Int, String> {
    val headers = authHeaders(token, clientId).newBuilder()
    extraHeaders?.let { headers.addAll(it) }
    val request = Request.Builder()
      .url(url)
      .headers(headers.build())
      .get()
      .build()
    return executeCall(request, timeoutMs)
  }

  private suspend fun httpPostJson(
    url: String,
    body: JsonObject,
    timeoutMs: Long,
    extraHeaders: okhttp3.Headers? = null,
  ): Pair<Int, String> {
    val headers = authHeaders(token, clientId, json = true).newBuilder()
    extraHeaders?.let { headers.addAll(it) }
    val request = Request.Builder()
      .url(url)
      .headers(headers.build())
      .post(body.toString().toRequestBody("application/json".toMediaType()))
      .build()
    return executeCall(request, timeoutMs)
  }

  /** Bytes variant of [executeCall] with a hard size cap (throws GatewayException when exceeded). Same GET-only retry-on-stale-pool policy as [executeCall]. */
  private suspend fun executeBytes(request: Request, timeoutMs: Long, maxBytes: Long): Pair<Int, ByteArray> {
    try {
      return executeBytesOnce(request, timeoutMs, maxBytes)
    } catch (e: IOException) {
      if (!request.method.equals("GET", ignoreCase = true) || !currentCoroutineContext().isActive) throw e
      httpClient.connectionPool.evictAll()
      return executeBytesOnce(request, timeoutMs, maxBytes)
    }
  }

  private suspend fun executeBytesOnce(request: Request, timeoutMs: Long, maxBytes: Long): Pair<Int, ByteArray> =
    suspendCancellableCoroutine { cont ->
      val call = httpClient.newCall(request)
      call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
      cont.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          try {
            val body = response.body
            val declared = body?.contentLength() ?: -1L
            if (declared > maxBytes) {
              response.close()
              if (cont.isActive) {
                cont.resumeWithException(
                  GatewayException(code = "too-large", httpStatus = response.code, message = "Response exceeds $maxBytes bytes")
                )
              }
              return
            }
            val bytes = body?.bytes() ?: ByteArray(0)
            if (bytes.size.toLong() > maxBytes) {
              if (cont.isActive) {
                cont.resumeWithException(
                  GatewayException(code = "too-large", httpStatus = response.code, message = "Response exceeds $maxBytes bytes")
                )
              }
              return
            }
            if (cont.isActive) cont.resume(response.code to bytes)
          } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(e)
          }
        }
      })
    }

  /**
   * Executes [request] asynchronously with a per-call timeout; cancellation cancels the call. Returns (status, body).
   *
   * GET requests get exactly one retry on an [IOException]: the gateway
   * (Node) closes pooled keep-alive connections after a few idle seconds,
   * and with retryOnConnectionFailure disabled a stale pooled connection
   * surfaces as a spurious EOF / connection reset. Reads are idempotent,
   * so re-issuing once is safe; non-GET requests (prompt/RPC/PUT) are never
   * retried — see the class docs on retryOnConnectionFailure.
   */
  private suspend fun executeCall(request: Request, timeoutMs: Long): Pair<Int, String> {
    try {
      return executeCallOnce(request, timeoutMs)
    } catch (e: IOException) {
      if (!request.method.equals("GET", ignoreCase = true) || !currentCoroutineContext().isActive) throw e
      // The pool may hold several idle connections the gateway already
      // closed; evict them all so the retry lands on a fresh socket
      // instead of another stale one.
      httpClient.connectionPool.evictAll()
      return executeCallOnce(request, timeoutMs)
    }
  }

  private suspend fun executeCallOnce(request: Request, timeoutMs: Long): Pair<Int, String> =
    suspendCancellableCoroutine { cont ->
      val call = httpClient.newCall(request)
      call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
      cont.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          try {
            val pair = response.use { it.code to (it.body?.string() ?: "") }
            if (cont.isActive) cont.resume(pair)
          } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(e)
          }
        }
      })
    }

  private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

  companion object {
    /** Per-chunk upload cap (4 MiB), matching the web client's chunk size. */
    const val UPLOAD_CHUNK_BYTES: Long = 4L * 1024L * 1024L

    /** Hard cap for inbox downloads (64 MiB), matching the web inbox limit. */
    const val INBOX_MAX_BYTES: Long = 64L * 1024L * 1024L

    private val GOAL_ACTIONS = setOf("pause", "resume", "complete", "clear", "edit")

    private val RECEIPT_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
    private val ATTACHMENT_ID_REGEX = Regex("^(?:sha256:)?[a-f0-9]{64}$")
  }
}
