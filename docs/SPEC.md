# Spec: DSH Android — native Android app for DeepSeek Harness

Status: ready-for-agent
Note: no issue tracker is configured for this project yet. Run
`/setup-matt-pocock-skills` to connect one, then publish this spec there
with the `ready-for-agent` label. Until then this file is the canonical spec.

## Problem Statement

Controlling DeepSeek Harness (DSH) sessions from a phone today means the
Capacitor WebView shell of dsh-Remote: 56 parser-blocking scripts (~1.76 MB
unminified JS), a full conversation re-rendered and re-parsed on every
streaming token, full-list rebuilds with layout thrash, pure-JavaScript
SHA-256 on the main thread for uploads, and a foreground service whose
dual 25-second long-polls (often each paying a fresh double-TLS handshake in
E2EE mode) keep the radio awake thousands of times a day. The result on a
phone is slow cold starts, jank while the model streams, and battery drain —
even though the actual work (list sessions, read a chat, watch it stream,
answer a question, attach a file) is small.

There is also no standalone Android project: the Android app lives inside the
dsh-Remote repository as a WebView wrapper around the web client, so it
inherits the web client's costs and constraints and cannot evolve
independently.

## Solution

Build **DSH Android** as a standalone project (its own repository, not a fork
of dsh-Remote): a from-scratch native Android app in Kotlin + Jetpack Compose
(package `com.dshandroid.app`) that talks to the existing, unchanged
`gateway.js` over its established phone protocol. The core loop is fast by
construction: a lazy, keyed chat list where only the streaming row
recomposes, one merged realtime connection (WebSocket with backoff and a
long-poll fallback) instead of timer-driven polling, native HTTP/upload
paths instead of JavaScript crypto, and no Chromium renderer at all.

Positioning (per project owner): README carries the SEO framing "best Android
app for DeepSeek Harness — fastest DSH Android app". Performance claims stay
qualitative until measured with a device trace; no fabricated benchmarks.

## User Stories

1. As a DSH user on my phone, I want to enter my gateway URL and token once, so that the app remembers them and reconnects on launch.
2. As a user, I want the app to verify the gateway is really a DSH Remote gateway and that my token works before saving, so that typos fail loudly at setup instead of showing an empty app.
3. As a user, I want to see all my sessions in one list, so that I can pick up any conversation.
4. As a user, I want session titles, last-active times and running indicators in the list, so that I can find the session I need quickly.
5. As a user, I want a session that is currently running to be visibly marked, so that I know work is in progress without opening it.
6. As a user, I want to open a session and read its recent history, so that I have full context before I reply.
7. As a user, I want to load older messages on demand, so that long sessions stay scrollable without downloading everything upfront.
8. As a user, I want assistant replies to stream in token by token without the screen stuttering, so that I can follow long answers in real time.
9. As a user, I want to watch the model's live reasoning while it works, so that I can tell a thinking agent from a stuck one.
10. As a user, I want completed reasoning available in the transcript (collapsed), so that I can audit how an answer was produced when I need to.
11. As a user, I want tool calls and their results shown as compact readable rows, so that I can see what the agent actually did.
12. As a user, I want markdown in replies — headings, emphasis, inline code and fenced code blocks — rendered readably, so that code answers are usable on a phone.
13. As a user, I want partial code fences during streaming to render stably, so that the text does not jump between formats as it arrives.
14. As a user, I want to send a text reply from the composer, so that I can steer a session from the couch.
15. As a user, I want slash commands typed in the composer to behave like commands (not like chat text), so that `/`-prefixed actions work from my phone.
16. As a user, I want prompts I sent to never be silently sent twice after a network hiccup, so that a timeout cannot duplicate my message.
17. As a user, I want to attach a photo from my gallery to a message, so that I can show the agent an image.
18. As a user, I want to attach a non-image file and have it uploaded reliably in chunks, so that logs and documents reach the session intact.
19. As a user, I want attachments I picked to be visible as removable chips before sending, so that I cannot accidentally send the wrong file.
20. As a user, I want images already in a conversation to display inline, so that screenshots the agent produced are visible without exporting anything.
21. As a user, I want file attachments in a conversation labelled by name, so that I know what was shared.
22. As a user, I want questions the agent asks me to appear as cards with tappable options, so that answering does not require typing prose.
23. As a user, I want multi-select questions to allow several options and single-select ones to allow one, matching how the agent asked.
24. As a user, I want a free-text "custom answer" option on questions, so that I am never forced into the agent's choices.
25. As a user, I want approval requests (tool permissions) to appear as clear allow/reject cards, so that I can unblock the agent safely.
26. As a user, I want an approval or question I already answered elsewhere to disappear, so that stale cards never linger.
27. As a user, I want a turn that ended in error to be visibly marked, so that I do not wait forever for a reply that will not come.
28. As a user, I want to create a new session from my phone, choosing a workspace, so that I can start a fresh task anywhere.
29. As a user, I want subagent/internal sessions hidden from the main list, so that the list only shows my own work.
30. As a user, I want to rename a session from the chat menu, so that titles stay meaningful.
31. As a user, I want to cancel a running turn from the chat menu, so that I can stop a runaway agent.
32. As a user, I want to view which models are available and pick the model for a session from my phone (desktop parity), so that I am not locked to the web UI for model switching.
33. As a user, I want prompt presets as quick chips above the composer (desktop parity, eventually), so that repeated instructions take one tap.
34. As a user, I want slash-command suggestions while typing (desktop parity, eventually), so that I discover commands without memorizing them.
35. As a user, I want compact goal/todos/plan cards and a plan-review sheet (desktop parity, eventually), so that I can follow and steer long-running work.
36. As a user, I want a context-pressure/token indicator (desktop parity, eventually), so that I know when a session is about to compact.
37. As a user, I want to browse files in the session's folder and attach one (desktop parity, eventually), so that files already on the host are one tap away.
38. As a user, I want to create a workspace by path from the picker (desktop parity, eventually), so that new projects do not require the desktop.
39. As a user, I want a read-mostly view of subagents/teams with interrupt (desktop parity, eventually), so that I can supervise parallel work.
40. As a user, I want fork/continue/archive session actions (desktop parity, eventually), so that session management matches the desktop.
41. As a user, I want a diagnostics screen showing connection health (gateway, auth, realtime state) with a copyable report (desktop parity, eventually), so that "it doesn't connect" is debuggable from the phone.
42. As a user, I want multiple saved gateway profiles with fastest-server auto-select (desktop parity, eventually), so that LAN/Tailscale/relay endpoints are interchangeable.
43. As a user, I want the app to behave well on flaky networks — reconnect with backoff, degrade to long-poll, resync cleanly — so that a tunnel or elevator ride never loses my place.
44. As a user, I want the app to use as little battery as possible while idle, so that leaving it open all day is acceptable.
45. As a user, I want fast cold start and smooth scrolling on a mid-range phone, so that checking a session takes seconds, not tens of seconds.
46. As a user, I want to disconnect and forget the saved token, so that a lost/shared phone does not retain gateway access.

## Implementation Decisions

- **Standalone project.** DSH Android is an independent project and repository
  rooted outside the dsh-Remote clone. It is not a fork: no git remote points
  at dsh-Remote, and the reference clone is used read-only for protocol and
  parity research. Display name "DSH Android"; package/application id
  `com.dshandroid.app` (chosen by the owner; this is a new identity, distinct
  from the old WebView app's id, so it installs side-by-side and needs no
  migration path).
- **Native stack.** Kotlin + Jetpack Compose (Material 3), single-activity,
  own simple screen state (connect → sessions → chat) rather than a
  navigation library. OkHttp for HTTP/WebSocket, kotlinx-serialization for
  JSON. No WebView anywhere in the app.
- **Existing gateway, unchanged.** The client implements only the phone-facing
  dotted protocol the web client already uses (session list/history/prompt/
  create/cancel/rename/models/selectModel/attachment, `/api/respond`,
  `/fs/upload`, `/api/events.mux|host`, `/api/events.poll`, `/health`,
  `/api/ws-ticket`, `/remote/api/command`). The gateway's internal
  legacy↔modern translation stays server-side and untouched; rewriting the
  gateway in another language was explicitly rejected — it runs on the PC and
  would not speed up the phone.
- **Protocol invariants honored.** Session title lives in projections, not a
  top-level field. Reasoning frames are full-baseline replacements (legacy
  hosts also send chunk deltas; both are handled). Dedupe history by event
  sequence number. Slash-prefixed text with no attachments goes to the
  command endpoint, not the prompt endpoint. A prompt send is never
  auto-retried on timeout (it may already have been delivered). E2EE relay
  pairing is out of v1; direct/Tailscale gateway access is the v1 path
  (the old app's per-request double-TLS tunnel is a known cost, and its fix
  is connection reuse — a protocol decision, not a language swap).
- **Realtime seam.** One merged flow of classified frames (session events,
  reasoning baselines, approval/question requested+resolved, host changes,
  passthrough for everything else). WebSocket with exponential backoff and
  jitter; ticket-based auth with token-URL fallback; long-poll fallback with
  cursor/epoch/reset handling. The client sends no application frames on the
  realtime sockets.
- **Rendering performance decisions.** Chat is a lazy list keyed by sequence
  number with content types; the streaming reasoning panel is a separate
  small composable so token updates recompose only that panel. Markdown is a
  deliberately small, streaming-safe subset (code fences, headings, bold/
  italic, inline code) that never interprets HTML. Images are decoded once
  and memoized; base64 attachment payloads are fetched lazily by reference.
- **Answers, not just display.** Questions are answered with selected option
  labels plus optional custom text; approvals with allow-once/reject; both
  correlated by the requesting frame's id via the respond endpoint. A `false`
  acceptance means the host no longer holds the request — the card is dropped.
- **Attachments.** Images picked on-device are sent inline; other files go
  through the chunked upload → receipt flow and are referenced by receipt id.
  Upload hashing/streaming happens off the main thread (native), fixing the
  web client's pure-JS SHA-256 bottleneck.
- **Desktop parity is a roadmap, not a big-bang.** A parity inventory maps
  every desktop-shell feature to phone verdicts (must-have / nice-lite /
  skip-on-phone). MVP+1 order: model+effort picker, approval/question cards
  (in MVP), slash suggestions + prompt presets, goal/todos/plan cards,
  context-pressure indicator, file browser-lite, workspace-create,
  subagents view, multi-profile servers, fork/continue/archive. Skipped on
  phones by design: plugin center UI, host schedule page, keyboard shortcuts,
  drag-and-drop, multi-pane, update/donate modals.
- **Security posture (MVP, documented).** Token persists in private app
  storage; backup is disabled; cleartext HTTP is permitted because LAN
  gateways are typically `http://` on the home network. At-rest token
  encryption and the E2EE relay path are explicit follow-ups, not silent gaps.
- **No binary protocol.** CBOR/protobuf for the WebView was rejected (native
  JSON.parse there is already fast; the win would be negative-to-small).
  For the native client, plain JSON over keep-alive connections is kept for
  v1; protocol-level savings come from reasoning deltas and persistent
  connections, tracked as future protocol work on the gateway side.
- **Seams for testing (proposed, to confirm).** One primary seam: the gateway
  client boundary — the ViewModel depends on a gateway-client interface, so
  protocol parsing/classification is unit-testable with fake transports, and
  ViewModel state transitions are testable with a fake client. Secondary:
  pure model parsing tests (already present for event/session parsing) and a
  manual/instrumented smoke pass on emulator or real device. No seam inside
  individual composables; UI verification is screenshot/layout based.
  (Confirmed by the project owner.)

Contract sketch (from the working prototype, decision-rich part only — the
client surface the UI depends on):

    GatewayClient(baseUrl, token, clientId)
      health() / authProbe()
      listSessions() / listWorkspaces()
      history(sessionId, maxMessages, beforeSeq?)
      prompt(sessionId, contentBlocks) / sendCommand(sessionId, text)
      createSession() / cancelSession() / renameSession()
      listModels() / selectModel()
      respondApproval(frameRpcId, ...) / respondQuestion(frameRpcId, ...)
      uploadChatFile(...) -> receiptId
      attachmentBase64(sessionId, ref)
      realtimeEvents(): Flow<RealtimeFrame>

## Testing Decisions

- Good tests assert external behavior: given this gateway payload, the parsed
  model / UI state is X. They do not assert internal call counts, widget
  trees, or private helpers.
- Primary seam under test: the gateway client boundary (protocol parsing,
  frame classification, cursor/reset logic in the poll fallback) using fake
  transports; ViewModel behavior (connect validation, history merge/dedupe,
  pending question/approval lifecycle, reasoning replacement) against a fake
  client. This seam is above individual screens, so one fake covers most
  behavior.
- Prior art in this codebase: unit tests for lenient model parsing
  (session summaries, chat events, reasoning blocks, attachment refs) already
  exist and are the style to follow. The reference web project tests its
  gateway protocol with node tests; the Android analogues are the parser and
  poll-cursor tests here.
- Device verification: install the debug APK on emulator/real device,
  connect to a real gateway, and walk the golden path (connect → list →
  open → send → receive streamed reply with reasoning → answer a question →
  attach a file), capturing screenshots. Any "fastest" claim must be backed
  by a trace (e.g. Perfetto / Android GPU profiler) on a mid-range device
  before it is repeated as a benchmark number.
- Release builds should enable R8/minification; debug-only performance
  numbers are not representative (ART verification overhead).

## Out of Scope

- Rewriting `gateway.js`, the relay broker, or the DSH host protocol in any
  language (Go/Rust/async variants were evaluated and rejected for phone
  impact; broker-side scaling is a separate server project).
- E2EE relay pairing and the double-TLS tunnel in v1 (direct/LAN/Tailscale
  only); reuse/resumption of E2EE channels is a future protocol decision.
- Background push (FCM) and Android heads-up notifications for approvals —
  phase 2, needs a foreground-service design; in-app cards cover MVP.
- Full parity with the desktop web shell: plugins center, host schedule,
  insights dashboards, teams board drag/install flows, workbench bind-tree,
  skins/theming engine, operations receipts (revisit for flaky networks),
  keyboard shortcuts, drag-and-drop, multi-pane layouts on phones.
- iOS, HarmonyOS, and browser/PWA clients. The web client remains the
  reference implementation and fallback; DSH Android replaces it on Android.
- Binary wire protocols (CBOR/MessagePack/protobuf) and SSE in v1.
- Play Store submission, signing identity management, and update delivery
  (sideloaded APK first; decide later).

## Further Notes

- The performance case for native is structural, not microbenchmarked yet:
  removing Chromium + 56 scripts, O(history) re-renders per token, JS crypto
  on the main thread, and timer polling. The measured anchors from the audit
  (script/bundle sizes, poll cadences, resize of payloads) are in the
  analysis notes; percentage gains in earlier estimates are engineering
  estimates from removed work, not profiled results.
- Known protocol costs that remain gateway-side and are future work:
  full-baseline reasoning resends (O(n²) wire cost), uncompressed WebSocket
  JSON, 30 s double-channel heartbeats, and the relay's slow file pacing.
  Client-side mitigations (deltas handling, keep-alive, backoff) are in v1;
  server-side fixes are separate proposals.
- The project was renamed per owner direction: display name "DSH Android",
  package `com.dshandroid.app`, standalone directory and repository. The old
  WebView app (`com.dshremote.app`) is untouched and can coexist.
- Heavy implementation work was delegated to a dedicated worker agent
  ("dragonborn") for the gateway client layer and desktop-parity inventory,
  per owner instruction; the lead agent owned UI, integration, and build.
