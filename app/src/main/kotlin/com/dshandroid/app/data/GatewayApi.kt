package com.dshandroid.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.InputStream

/**
 * The gateway-client seam: everything the UI layer needs from one
 * dsh-remote gateway instance. [GatewayClient] is the only production
 * implementation; tests substitute fakes implementing this interface.
 *
 * Contract highlights (wire-compatible with the reference web client):
 * - RPC failures throw [GatewayException] (carries RPC code / HTTP status).
 * - [prompt] is single-attempt: never auto-retried by the client, and
 *   callers must not retry it either (a timeout may mean delivered).
 * - [realtimeEvents] never completes normally; collect until cancelled.
 */
interface GatewayApi {
  /** GET {base}/health?probe=fresh; validates the gateway identity. */
  suspend fun health(): HealthInfo

  /** Auth probe via events.poll check; false (never throws) on any failure. */
  suspend fun authProbe(): Boolean

  suspend fun listSessions(): List<SessionSummary>

  suspend fun listWorkspaces(): List<Workspace>

  /**
   * GET /fs/list for [path] (null = first root). Throws [GatewayException]
   * carrying the server error + HTTP status on failure — never partial data.
   */
  suspend fun fsList(path: String? = null): FsListResult

  suspend fun history(sessionId: String, maxMessages: Int = 60, beforeSeq: Long? = null): HistoryPage

  /** Sends a prompt. Single attempt only — never auto-retried. */
  suspend fun prompt(sessionId: String, content: List<ContentBlock>, mode: String = "queue")

  /** Slash-command diversion to /remote/api/command; throws when rejected/not executed. */
  suspend fun sendCommand(sessionId: String, text: String)

  /** Creates a session by workspaceId (preferred) or raw cwd. Returns the new sessionId. */
  suspend fun createSession(workspaceId: String? = null, cwd: String? = null): String

  suspend fun cancelSession(sessionId: String)

  suspend fun renameSession(sessionId: String, title: String)

  /** Raw passthrough of the session.models value; the UI parses providers/models/efforts. */
  suspend fun listModels(sessionId: String): JsonObject

  /** Selection is passed through verbatim (provider/model/reasoningEffort/...); sessionId wins. */
  suspend fun selectModel(sessionId: String, selection: JsonObject)

  /** Generic RPC passthrough returning the raw `value` element. */
  suspend fun callRpc(method: String, payload: JsonObject): JsonElement

  /** Answers an approval frame by its frame rpcId. Returns the server's accepted flag. */
  suspend fun respondApproval(rpcId: String, sessionId: String, approvalId: String, allowed: Boolean): Boolean

  /** Answers a question frame by its frame rpcId. Returns the server's accepted flag. */
  suspend fun respondQuestion(rpcId: String, sessionId: String, answers: List<QuestionAnswer>): Boolean

  /** Chunked chat-file upload; returns the receiptId for use as ContentBlock.File. */
  suspend fun uploadChatFile(sessionId: String, fileName: String, sizeBytes: Long, open: () -> InputStream): String

  /** Inline base64 for a stored attachment, or null on any failure. */
  suspend fun attachmentBase64(sessionId: String, ref: AttachmentRef): String?

  /** Merged mux+host realtime stream with reconnect and poll fallback. */
  fun realtimeEvents(): Flow<RealtimeFrame>
}
