package com.dshandroid.app.ui

import com.dshandroid.app.R
import com.dshandroid.app.data.ChatEvent
import com.dshandroid.app.data.CommandOperation
import com.dshandroid.app.data.CommandSubmitResult
import com.dshandroid.app.data.ContentBlock
import com.dshandroid.app.data.GatewayApi
import com.dshandroid.app.data.HistoryPage
import com.dshandroid.app.data.PendingQuestion
import com.dshandroid.app.data.RealtimeFrame
import com.dshandroid.app.data.ReasoningBlock
import com.dshandroid.app.data.cache.OutboxStore
import com.dshandroid.app.data.cache.SessionCache
import com.dshandroid.app.data.cache.SessionNotesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.coroutines.Continuation

/**
 * Minimal [GatewayApi] fake: a dynamic proxy dispatching by method name
 * (and arity when registered) to per-test handlers. Suspend calls are
 * completed synchronously through the continuation; unregistered calls
 * fail the test loudly instead of silently returning defaults.
 */
class FakeGatewayApi {
    val handlers = mutableMapOf<String, (List<Any?>) -> Any?>()

    private companion object {
        // kotlin.coroutines.intrinsics.CoroutineSingletons is internal to the
        // stdlib; the enum constant is fetched reflectively (what generated
        // suspend stubs compare against).
        val COROUTINE_SUSPENDED: Any = Class
            .forName("kotlin.coroutines.intrinsics.CoroutineSingletons")
            .getField("COROUTINE_SUSPENDED")
            .get(null)
    }

    val api: GatewayApi = Proxy.newProxyInstance(
        FakeGatewayApi::class.java.classLoader,
        arrayOf(GatewayApi::class.java),
        InvocationHandler { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeGatewayApi"
                else -> {
                    val all = args?.toList().orEmpty()
                    @Suppress("UNCHECKED_CAST")
                    val cont = all.lastOrNull() as? Continuation<Any?>
                    val clean = if (cont != null) all.dropLast(1) else all
                    val handler = handlers["${method.name}/${clean.size}"] ?: handlers[method.name]
                        ?: throw AssertionError("Unexpected GatewayApi call: ${method.name}/${clean.size}")
                    val value = handler(clean)
                    if (cont != null) {
                        cont.resumeWith(Result.success(value))
                        COROUTINE_SUSPENDED
                    } else {
                        value
                    }
                }
            }
        },
    ) as GatewayApi
}

class ChatControllerTest {
    private lateinit var job: Job
    private lateinit var scope: CoroutineScope
    private lateinit var fake: FakeGatewayApi
    private lateinit var controller: ChatController

    // EN templates for the asserted controller messages (test-local resolver).
    private val enTemplates = mapOf(
        R.string.i18n_msg_queue_accepted to "Host accepted the queue change.",
        R.string.i18n_msg_permission_requested to "Requested %1\$s — watching for the host outcome.",
        R.string.i18n_msg_ai_summary_only_denials to "AI summary is only available for auto-review denials.",
    )
    private val fakeLocalize = MessageLocalizer { id, args ->
        val template = enTemplates[id] ?: "res:$id"
        if (args.isEmpty()) template else String.format(template, *args)
    }

    @Before
    fun setUp() {
        val dir: File = Files.createTempDirectory("chat-controller-test").toFile()
        job = SupervisorJob()
        scope = CoroutineScope(job + Dispatchers.IO)
        fake = FakeGatewayApi()
        controller = ChatController(
            clientProvider = { fake.api },
            scope = scope,
            contextProvider = { throw AssertionError("no Android context in unit tests") },
            localize = fakeLocalize,
            cache = SessionCache(dir),
            presetsLoader = { emptyList() },
            presetsSaver = { listOf(it) },
            presetsDeleter = { emptyList() },
            outboxStore = OutboxStore(dir),
            sessionNotesStore = SessionNotesStore(dir),
            opsExecutorProvider = { null },
            sessionSeedProvider = { ChatSessionSeed(title = "Seeded $it") },
            onLeaveSession = { _, _ -> },
            onRefreshSessions = {},
            onRefreshPendingOps = {},
            journal = com.dshandroid.app.data.cache.ApprovalJournal(dir),
            opsJournal = com.dshandroid.app.data.cache.OperationsJournal(dir),
            inboxKeyProvider = { "test-inbox-key" },
            onSessionsError = {},
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun awaitCondition(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail("condition not met within ${timeoutMs}ms")
    }

    private fun event(seq: Long) = ChatEvent(seq = seq, type = "assistant/message", time = seq, data = JsonObject(emptyMap()))

    @Test
    fun openSessionMergesHistorySortedAndLoadOlderPrepends() {
        fake.handlers["history/3"] = { args ->
            val beforeSeq = args[2] as Long?
            if (beforeSeq == null) {
                HistoryPage(
                    events = listOf(event(3), event(1)),
                    hasMore = true,
                    partialReasoning = listOf(ReasoningBlock(turn = 1, step = 0, index = 0, text = "thinking")),
                )
            } else {
                HistoryPage(events = listOf(event(2), event(0)), hasMore = false, partialReasoning = emptyList())
            }
        }
        fake.handlers["commandStatus/1"] = { null }
        fake.handlers["listSkills/1"] = { emptyList<Any>() }

        controller.openSession("s1")
        // Await the merged page itself (loadingHistory alone can flip via the cache path).
        awaitCondition {
            val s = controller.state.value
            s.events.map { it.seq } == listOf(1L, 3L) && s.hasMoreHistory && !s.loadingHistory
        }
        val opened = controller.state.value
        assertEquals("s1", opened.currentSessionId)
        assertEquals("Seeded s1", opened.currentTitle)
        assertEquals(listOf(1L, 3L), opened.events.map { it.seq })
        assertTrue(opened.hasMoreHistory)
        assertEquals(listOf("thinking"), opened.liveReasoning.map { it.text })

        controller.loadOlder()
        awaitCondition { controller.state.value.events.map { it.seq } == listOf(0L, 1L, 2L, 3L) }
        assertFalse(controller.state.value.hasMoreHistory)
    }

    @Test
    fun approvalAndQuestionFramesTransitionPendingState() {
        val approval = RealtimeFrame.ApprovalRequested(
            rpcId = "rpc-a1", sessionId = "s1", approvalId = "ap1", toolName = "bash", reason = "run?",
        )
        val question = RealtimeFrame.QuestionRequested(
            rpcId = "rpc-q1", sessionId = "s1",
            questions = listOf(PendingQuestion(id = "q1", question = "which?", header = null, options = emptyList(), multiSelect = false)),
        )
        assertTrue(controller.onFrame(approval))
        assertTrue(controller.onFrame(question))
        var s = controller.state.value
        assertEquals(setOf("rpc-a1"), s.pendingApprovals.keys)
        assertEquals(setOf("rpc-q1"), s.pendingQuestions.keys)
        assertEquals("bash", s.pendingApprovals["rpc-a1"]?.toolName)

        assertTrue(controller.onFrame(RealtimeFrame.ApprovalResolved(sessionId = "s1", approvalId = "ap1")))
        assertTrue(controller.onFrame(RealtimeFrame.QuestionResolved(sessionId = "s1", questionRpcId = "rpc-q1")))
        s = controller.state.value
        assertTrue(s.pendingApprovals.isEmpty())
        assertTrue(s.pendingQuestions.isEmpty())

        // HostChanged is not consumed by the chat section (facade routing).
        assertFalse(controller.onFrame(RealtimeFrame.HostChanged(type = "host/pinned-sessions-changed", payload = JsonObject(emptyMap()))))
    }

    @Test
    fun slashCommandSendPollsToTerminalOutcome() {
        val submitted = CommandOperation(
            id = "op1", startedAt = 42L, active = true, phase = "running",
            executed = true, message = null, command = "/compact",
        )
        fake.handlers["history/3"] = { HistoryPage(events = emptyList(), hasMore = false, partialReasoning = emptyList()) }
        fake.handlers["commandStatus/1"] = {
            CommandOperation(
                id = "op1", startedAt = 42L, active = false, phase = "completed",
                executed = true, message = "done", command = "/compact",
            )
        }
        fake.handlers["listSkills/1"] = { emptyList<Any>() }
        fake.handlers["sendCommand/2"] = { CommandSubmitResult(ok = true, executed = true, accepted = true, operation = submitted) }

        controller.openSession("s1")
        awaitCondition { !controller.state.value.loadingHistory }

        controller.send("s1", "/compact", emptyList<ContentBlock>())
        awaitCondition(10_000) { controller.state.value.commandOutcomes.isNotEmpty() }
        assertEquals(listOf("Command completed: /compact — done"), controller.state.value.commandOutcomes)
        assertFalse(controller.state.value.sending)
    }

    @Test
    fun decideApprovalRemovesPendingAndResponds() {
        val seen = mutableListOf<List<Any?>>()
        fake.handlers["respondApproval/4"] = { args -> seen += args; true }
        controller.onFrame(
            RealtimeFrame.ApprovalRequested(rpcId = "rpc-a1", sessionId = "s1", approvalId = "ap1", toolName = "bash", reason = "run?"),
        )
        controller.decideApproval("rpc-a1", "s1", "ap1", allowed = true)
        // Pending entry is dropped synchronously, before the RPC completes.
        assertTrue(controller.state.value.pendingApprovals.isEmpty())
        awaitCondition { seen.isNotEmpty() }
        assertEquals(listOf("rpc-a1", "s1", "ap1", true), seen[0])
    }

    @Test
    fun explainApprovalGatesNonDenialsAndSummarizesDenials() {
        // Non-denial reason: gated locally, RPC must not be called (no handler registered).
        controller.explainApproval("s1", "ap1", reason = "user asked")
        assertEquals(
            "AI summary is only available for auto-review denials.",
            controller.state.value.approvalSummaryError,
        )

        fake.handlers["approvalSummary/3"] = { "denied because policy" }
        controller.explainApproval("s1", "ap2", reason = "Auto review denied tool \"bash\": dangerous")
        awaitCondition { controller.state.value.approvalSummaries["s1:ap2"] == "denied because policy" }
        assertEquals(null, controller.state.value.approvalSummaryLoadingKey)
    }

    @Test
    fun queueSteerReadsSnapshotThenUpdatesAccepted() {
        val updates = mutableListOf<List<Any?>>()
        fake.handlers["queueState/1"] = {
            com.dshandroid.app.data.QueueSnapshot(
                items = listOf(
                    com.dshandroid.app.data.QueueItem(id = "i1", placement = "queued", text = "hello", content = null),
                    com.dshandroid.app.data.QueueItem(id = "i2", placement = "queued", text = "world", content = null),
                ),
                seq = 7L,
                running = true,
            )
        }
        fake.handlers["updateQueue/4"] = { args -> updates += args; true }

        controller.updateQueueItem("s1", "i1", "steer")
        awaitCondition { controller.state.value.queueFeedback == "Host accepted the queue change." }
        assertEquals(1, updates.size)
        assertEquals("s1", updates[0][0])
        assertEquals("i1", updates[0][1])
        assertEquals("steer", (updates[0][2] as kotlinx.serialization.json.JsonObject)["kind"]?.toString()?.trim('"'))
        assertFalse(controller.state.value.queueLoading)
    }

    @Test
    fun permissionPresetSwitchSendsSlashCommandAndPolls() {
        val commands = mutableListOf<List<Any?>>()
        fake.handlers["history/3"] = { HistoryPage(events = emptyList(), hasMore = false, partialReasoning = emptyList()) }
        fake.handlers["listSkills/1"] = { emptyList<Any>() }
        fake.handlers["commandStatus/1"] = {
            CommandOperation(
                id = "op9", startedAt = 99L, active = false, phase = "completed",
                executed = true, message = "switched", command = "/permission plan",
            )
        }
        fake.handlers["sendCommand/2"] = { args ->
            commands += args
            CommandSubmitResult(
                ok = true, executed = true, accepted = true,
                operation = CommandOperation(
                    id = "op9", startedAt = 99L, active = true, phase = "running",
                    executed = true, message = null, command = "/permission plan",
                ),
            )
        }

        controller.openSession("s1")
        awaitCondition {
            val s = controller.state.value
            s.currentSessionId == "s1" && !s.loadingHistory
        }

        controller.setPermissionPreset("s1", "plan")
        awaitCondition { controller.state.value.permissionFeedback?.startsWith("Requested plan") == true }
        assertEquals(listOf("s1", "/permission plan"), commands[0])
        awaitCondition(10_000) { controller.state.value.commandOutcomes.any { it.contains("/permission plan") } }
    }
}
