# FULL-PARITY.md — original DSH Remote vs DSH Android (native)

Owner goal Phase 1: rewrite **everything** the original has into DSH Android.
Principle (owner): *"Функціонал з DSH Remote беремо, тільки пишемо по-своєму і якісніше"*
— take features/behavior and wire-protocol compatibility from the original, but write
all code originally in idiomatic Kotlin/Compose (coroutines/Flow, proper lifecycle),
never transliterate JS/Java line-by-line. Every missing feature below therefore carries
an **"Our way (better)"** line: the improved native approach. Wire shapes stay
compatible; internal design is ours.

Companion docs: `DESKTOP-PARITY.md` (desktop shell vs mobile web, Top-10 for MVP+1),
`SPEC.md`/`SPEC-MVP1.md` (product spec), `OTHER-HARNESSES.md` (Phase 2 research).

Status legend: **done** (shipped in Android MVP), **partial** (data layer ready and/or
lead UI landing in parallel — see Batch 2), **missing**. Batch numbers refer to the
batch plan at the end. Line counts are reference-repo lines.

> **Status snapshot (after Batch 7c + GenUI subset, commits `7b1630e`/`901d80a`):**
> Batches 1, 2, 2b, 3a, 3b, 3c, 4, 5a, 5b, 6, 7a, 7b and 7c are shipped — per-row statuses
> below predate them and are kept as the historical inventory. Live-verified on a real
> gateway/phone: connect+onboarding, sessions (search/pin/archived), chat (streaming,
> cost, tasks/context cards, tool rows, menu with all sheets), settings (notify prefs,
> theme seeds), skills sheet (401 in test harness only — gateway/plugin token mismatch
> of the throwaway instance, not an app bug). Known remaining gaps: admin write actions
> (read-only diagnostics instead), full i18n coverage (EN + UK connect-screen base),
> GenUI niceties
> (echart raw option objects) render as safe fallbacks, always-allow
> from notification (host has no such outcome). Schedule history, session presets, plugins diagnostics (Batch 7f) and admin-lite
> read status (Batch 7h) shipped. 170 unit tests green.
>
> **Update (v1.2.0, manual-QA rounds):** 175 unit tests green. Verified live on a real
> phone/gateway since the snapshot above: GenUI `dsh-ui` rendering, offline outbox
> queue+flush, voice input (recognizer result inserted into composer), image
> viewer + markup round-trip, background approval notifications with Allow once
> **and** Reject from the shade, LAN pairing protocol against real gateway code
> (UDP broadcast itself is filtered by the test AP's client isolation; unicast and
> the full crypto handshake verified), and E2EE relay connect from the phone
> against a locally deployed broker (enrollment, tunnel, per-device pairing,
> inner pinned TLS — debug build bundles the local test CA; release builds use
> system trust only and need a publicly-certified broker front). Release 1.2.0 is
> signed with the machine debug key for sideload distribution. Known remaining
>
> **Update (spec #20, tickets #13–#19):** host-backed `@` mentions (#13),
> workspace rename/remove/reorder (#14), model settings read + edit
> (revision-checked mutate, key set/clear, discovery without the unsaved
> key draft) (#15/#16), read-only plugin market + host/gateway diagnostics
> (#17), cross-device handoff continue-card + context-detail sheet (#18),
> and on-device read-aloud (#19) shipped; 365 unit tests green. Our way (better): pure
> data-layer parsers/diffs unit-tested against recorded gateway shapes;
> web-parity semantics (empty-array ≠ failure, clientId-first handoff
> identity, phased-save partial reporting) kept, internals ours.
>
> Full verified gap list with priorities: `docs/IMPLEMENTATION-BACKLOG.md`.
> gaps are unchanged: admin write actions stay desktop-side,
> GenUI echart raw-option fallback. i18n long-tail reduced (see 1.4.0 update).

> **Update (1.4.0):** VM split complete — `AppViewModel` is a facade over
> `SupportController`/`ChatController`/`ConnectionController`/
> `SessionsController` section flows (issue #3 closed in S4b); first
> controller unit tests (`ChatControllerTest`, fake `GatewayApi`).
> Tokens at rest encrypted via Android Keystore (`enc:v1:`, shipped in
> 1.3.0); the one-release plain backup files are deleted on the first
> verified encrypted read in 1.4.0. i18n: every `ui/chat` sheet string
> extracted to EN+UK resources (571 per locale); remaining EN surfaces
> are `AppRoot` home/drawer strings and controller-produced status
> messages (need a typed message-resolver seam; both closed post-1.4.0
> via `MessageLocalizer`, shipped in 1.4.1). Lint gate enabled in
> CI (0 errors). 382 unit tests green. B25 remains blocked upstream
> (spec: `docs/B25-UPSTREAM-SPEC.md`, issue #22); context-detail sheet
> degrades gracefully while the gateway route is 404 (issue #23,
> gateway-side fix).

## 1. Every `public/*.js` module (62 files)

| Module (lines) | Feature | Android | Gateway API | Batch | Our way (better) |
|---|---|---|---|---|---|
| `app.js` (9998) | Core mobile client: connect/profiles, sessions, chat, composer, approvals/questions UI, servers/groups, settings | partial — core loop done (connect+probe, list, chat/stream/reasoning, ask/approve, attach, models menu); profiles/groups, settings depth, goal actions missing | all core RPCs (client done) | 2–5 | Single-activity Compose state machine over one `GatewayApi` seam; VM depends on interface (Batch 1 landed, VM adoption is lead UI task); no DOM re-render per token — keyed `LazyColumn` recomposes only streaming row |
| `network.js` (684) | WS mux/host + poll fallback, connection monitor, health probes, latency-adaptive profiles | done (behavioral parity, own Kotlin design): `WsClient`/`PollClient`/merged `realtimeEvents()` | `/api/ws-ticket`, `/api/events.{mux,host}`, `/api/events.poll`, `/health` | 1 | One persistent OkHttp connection pool + WS ping keep-alive instead of dual 25s polls + per-request double-TLS in E2EE mode; backoff/jitter in one place, battery-friendly FGS gating later (Batch 4) |
| `desktop/desktop.js` (5097) | Desktop shell: 7 views, workbench, presets UI, doctor/feedback, plugins page, schedule page | partial — see DESKTOP-PARITY.md + §2 below | shared | 2–7 | Native navigation (bottom bar + sheets), adaptive layouts; no view-switch DOM churn |
| `desktop/i18n.js` (85) | Desktop string table | missing (app strings EN-only) | none | 5 | Android string resources + `Locale` handling; ship EN first, UK/ES via resources (better: plural/RTL-safe) |
| `admin.js` (1176) | Gateway/plugin admin page (`/admin/api/*` or `/remote/admin/api`) | missing | `/admin/api/*` REST | 5 | Native diagnostics/admin-lite screen calling same REST with bearer auth; dangerous actions behind confirm sheets; no WebView admin page |
| `md.js` (558) | Lightweight safe Markdown→HTML | done (subset): headings/emphasis/inline+fenced code, streaming-safe, never interprets HTML | none | 1 | Compose-native streaming-safe renderer; zero HTML-injection surface vs escape-then-markup |
| `history.js` (498) | Bounded conversation rendering + async local cache (180-row window) | partial — cursor paging by `beforeSeq` done; on-device history cache missing | `session.history` | 3 | `LazyColumn` keyed by seq + Room/DataStore cache; window by paging, not DOM recycling |
| `activity.js` (430) | Compact activity grouping (tool calls/results, attempts, reasoning rows) | partial — `ParsedBlock` model done; grouping UI basic | durable events | 2 | Pure-Kotlin event→row reducer (testable) feeding keyed lazy rows; grouping computed off main thread |
| `chat-files.js` (402) | Chat attachments: picker staging, 4MiB chunk upload, receipt flow | done — `uploadChatFile()` + picker UI | `POST /fs/upload` | 1 | Native streaming upload with SHA-256 computed *while* streaming (MessageDigest), no pure-JS SHA-256 pass, no whole-file buffering |
| `session-search.js` (977) | Host-backed full-text session search, workspace filter, hit locating | missing | `session.search` RPC (`:718`) | 3 | Paged hits list with jump-to-seq deep link into cached history; debounced queries, cancel-on-type |
| `session-management.js` (742) | Pin/unpin, unarchive, workspace rename, registration removal (receipt-writes) | done — workspace rename/remove/reorder shipped (#14, spec #20); pin/unarchive on sessions home | host RPCs via operations receipts | 3 | Same writes through operations journal (Batch 1 data seam + `callRpc`), optimistic UI with rollback on reject. Ours: impact-confirmed registration-only removal + read-back verification after every write |
| `session-deck.js` (180) | Priority context cards above chat (approval > question > goal…) | partial — cards landing (lead `GoalPlanCards.kt`); priority stack policy missing | projections + realtime frames | 2 | One prioritized card stack state machine in VM; cards are typed Compose, animations via `AnimatedVisibility` |
| `session-cache.js` (85) | Session-list cache keys/migration | missing (in-memory only) | none (local) | 3 | Versioned DataStore keys; stale-while-revalidate list paint on cold start |
| `session-presets.js` (47) | Host-provided agent conversation types for create | missing | preset catalog RPC (host-provided list) | 2 | Typed passthrough in create-session sheet; invalid/stale selection blocks create with reason |
| `composer-tools.js` (888) | `/` commands, `@` file refs, quote-selection refs in composer | done for `@` — host-backed file/session mentions with `/fs/list` fallback shipped (#13, spec #20); slash diversion done; quote refs still missing | `/remote/api/command`, `/fs/list` | 2 | Compose suggestion chips fed by `skills.list` + `/fs/list`; inserts never send implicitly. Ours: per-source fallback only on failure/unusable shape — a genuine empty host answer never falls back |
| `slash-suggestions.js` (196) | Slash menu with skill entries | partial (lead `SlashSuggestions.kt` landing; data: `callRpc("skills.list")`) | `skills.list`, `/remote/api/command` | 2 | Debounced filter over locally cached catalog; works offline from cache |
| `skills.js` (202) | Read-only skills center (skill text shown as text) | missing | `skills.list` + skill detail RPCs | 5 | Read-only catalog UI; skill text rendered as plain text blocks — execution stays host-side by construction |
| `host-queue.js` (232) | Per-session prompt queue display/accept | partial — `session/queue` frames pass through as `RealtimeFrame.Other` | `session/queue` frames | 2 | Typed queue model in VM from passthrough payload; queue row with cancel affordance where host allows |
| `host-schedule.js` (301) | Host schedule page (automations) | missing | host-schedule endpoints; `schedule/changed` host frames | 7 | Read-only schedule list first (host frames already classified as `HostChanged`); edits later |
| `file-inbox.js` (348) | Foreground file inbox: confirm-then-download (≤50MB) | missing | `/api/file-inbox`, `/fs/*` download | 3 | SAF/`DownloadManager` with notification progress; confirm sheet shows name/size/hash before any byte moves |
| `image-cache.js` (141) | Persistent chat-image cache (IndexedDB, 200MB cap) | partial — in-memory base64 memo only | `session.attachment` | 3 | Disk LRU cache (Coil or custom) with byte caps; credentials never persisted with images |
| `image-preview.js` (290) | Image lightbox | partial — inline images render; fullscreen viewer missing | attachment base64 | 3 | Fullscreen zoomable viewer (pinch/pan via Compose gestures), share/save actions |
| `chat-copy.js` (59) | Per-block copy (code/text source block) | missing | none (local) | 2 | Copy buttons on code/text blocks using clipboard manager; copies source block only, never whole reply |
| `e2ee-transport.js` (385) | E2EE relay transport selection (native TLS proxy origins) | missing (direct/LAN only in v1 per SPEC) | relay broker + paired origins | 6 | OkHttp `Call.Factory` pinned-TLS tunnel with connection reuse — one persistent encrypted channel instead of per-request double-TLS |
| `e2ee-config.js` (5) | E2EE feature flags | missing | none | 6 | Build-config / remote-capability flags in one Kotlin object |
| `relay-settings.js` (541) | Host-owned relay settings UI (enroll/devices/activation) | missing | `/relay` status + admin actions (`:412/:439`) | 6 | Native settings screens over same endpoints; secrets stay in EncryptedFile/Keystore-backed prefs, never logs |
| `relay-autopair.js` (271) | LAN-host-confirmed device pairing bootstrap | missing | pairing endpoints via authenticated LAN host | 6 | QR + NSD-discovered LAN pairing flow (see §3 LanDiscovery) with user-confirm sheet |
| `relay-devices.js` (84) | Host-local device administration | missing | device admin endpoints | 6 | Device list screen backed by same APIs; revoke actions confirmed |
| `sponsor-entry.js` (29) | Sponsorship entry visibility | missing | sponsorship application page (external) | 6 | Quota/usage meter from relay status; sponsor link opens Custom Tab |
| `lan-discovery.js` (94) | LAN gateway discovery via Android bridge | missing | NSD/mDNS + `/health` verify | 5 | `NsdManager` one-shot discovery (user-initiated, no sweeping) + manual/QR fallback |
| `setup.js` (213) | First-use setup: install app + connect first phone (QR/manual) | partial — manual connect with probe done; QR missing | `/health` + auth probe | 5 | Connect screen with QR scan (CameraX/ML Kit) prefill + probe-before-save (already the pattern) |
| `onboarding.js` (253) | Guided practice walkthrough | missing | none | 5 | First-run pager/coach-marks over the real screens; skippable, no network |
| `diagnostics.js` (229) | Bounded support-evidence export (no bodies/secrets) | missing | none (local ring buffer) | 5 | Structured in-memory event ring (transport states, errors) → JSON export via share sheet |
| `doctor.js` (769) | Doctor: quota notice, read-only probe session, issue-ready report | partial — `health()`/`authProbe()` exist; `host.describe` + gateway `/diagnostics` rows shipped in Diagnostics (#17, spec #20); full doctor flow still missing | host describe/probe RPCs | 5 | Native diagnostics screen: health/auth/WS/poll state + copyable report; probe session created read-only, auto-closed. Ours: host/gateway facts appended to the existing sheet — no new screen |
| `doctor-entry.js` (94) | Doctor entry points (host panel/admin) | missing | same as doctor | 5 | Single diagnostics entry in settings + long-press server row |
| `insights.js` (290) | Read-only context/cost insights UI | partial — context meter + context-detail sheet shipped (#18, spec #20; revision-checked with stale-on-unknown); cost insights UI still missing | projections; `/stats/summary?days=7` | 2–3 | Live meter from projections (no polling) + cached daily summary chart (Compose canvas). Ours: mismatch refetches once, unverifiable detail is flagged stale — never silently trusted |
| `teams.js` (98) | AgentTeams read-only view | missing | `agentTeam` projection; `subagent.list` | 2–7 | Team status derived from projections+subagent list in one selector; read-only first |
| `subagents.js` (348) | Subagent browser (lazy level-by-level disclosure) | missing | `subagent.list`, `subagent.interrupt` | 2 | Lazy-disclosure list with typed `callRpc` wrappers; interrupt with confirm + undo toast window |
| `workflow.js` (536) | 0.8 task navigation: overview attention routing (pending-first) | partial — connection snapshot concept in data layer; attention home missing | realtime snapshot (host/mux states) | 7 | Attention row on sessions home computed by pure Kotlin reducer from classified frames — no polling timers |
| `remote-ui.js` (243) | Remote presentation + six-theme controls | missing (single Material theme) | none | 5 | Material 3 dynamic color + seed themes persisted in DataStore; instant recomposition, no CSS vars |
| `remote-state.js` (27) | Presentation model: missing evidence = unknown, never healthy | partial — health/auth states exist ad hoc | `/health`, realtime link states | 5 | Pure `ConnectionSnapshot` reducer (unit-tested) shared by UI + FGS service |
| `operations.js` (155) | Durable-write receipts: POST once, recover via GET only | missing | operations endpoints (capability-gated) | 3 | Idempotency journal in Room: write intent persisted before POST, GET-only recovery on restart — same wire, crash-safe local store |
| `plan-review.js` (672) | Plan mode status, plan-review requests, read-only plan history | partial — `planJson()` accessor landed; review flow missing | projections; `question/requested` plan questions | 2 | Plan sheet + plan-question rendering from typed frames; history from projections retained in Room |
| `turn-diff.js` (778) | Per-turn deliverables, changed files, per-file diffs (off by default) | missing | host turn-diff endpoints (opt-in) | 3 | Diff rows with syntax-tinted lines; fetched lazily per turn, cached; respects host opt-in flag |
| `turn-results.js` (121) | Completed-turn actions from durable events (copy/fork/… row) | partial — events parsed; action row missing | durable events | 2 | Turn footer actions derived in reducer (copy, fork via `callRpc`) |
| `approval-records.js` (301) | Durable approval audit (asked/decided + auto-review denials) | missing (live cards done; audit view missing) | durable events `approval/asked|decided` | 3 | Audit timeline screen filtered from cached events; records are read-only projections |
| `approval-summary.js` (78) | Cached/click-triggered approval explanations | missing | summary RPC (on demand only) | 2 | "Explain" button fetches+ caches per approval id; never auto-called during render (same rule, native cache) |
| `permission-presets.js` (159) | Host permission presets (sandbox mode + approval policy) | missing | host preset list RPC | 2 | Preset chips in session menu; list is host-provided only (no guessed defaults — same safety rule) |
| `plugin-center.js` (666) | Plugin center (install/manage plugin views) | read-only shipped — market catalog/details/README as plain text (#17, spec #20); installs stay desktop-side by design | plugin-center endpoints | 5–7 | Read-only catalog + enable state first; plugin-contributed views only if declarative — arbitrary code in WebView is a security downgrade we won't ship. Ours: README rendered as plain text only, never markup |
| `plugin.js` (228) | Plugin quick-status panel (`/remote/admin/api`) | missing | `/remote/admin/api` | 5 | Status card row in diagnostics screen |
| `extensions.js` (215) | Optional plugin views + session actions | missing | plugin endpoints | 7 | Sandboxed declarative extension slots only; session actions via typed intents |
| `theme.js` (169) | Skin system (`html[data-theme]`, localStorage priority) | missing | none | 5 | DataStore-persisted Material seeds + dynamic color; system dark/light followed properly |
| `i18n.js` (57) | String table + `t()` | partial — all `ui/chat` sheet strings localized EN+UK (571 resources, 1.4.0); `AppRoot` home/drawer strings and controller-produced status messages remain EN (follow-up) | none | 5 | `strings.xml` per locale (EN/UK/ES targets); code identifiers stay English |
| `link-check.js` (109) | Active overview link checks reusing WS policy | partial — `health()`/`authProbe()` cover it | `/health`, `events.poll` check | 5 | Reachability state from the single realtime engine — no extra heartbeat frames |
| `motion.js` (557) | GSAP motion layer, reduced-motion support | missing (default Compose animations) | none | 5 | Compose animation APIs + `Settings.Global.ANIMATOR_DURATION_SCALE` respect; list relayout animations only where they aid tracking |
| `morphicons-init.js` (41) | Morphing icon init | missing | none | 7 | Vector drawable crossfade/morph states natively; skip if it adds no clarity |
| `cache-upgrade.js` (51) | Trusted build identity + upgrade handling (never clears credentials) | missing | static build identity | 7 | `versionCode`/signing-cert check at startup; cache keys versioned so upgrades never strand stale data |
| `sha256.js` (119) | Pure-JS SHA-256 for upload integrity | done (better) — native `MessageDigest` streaming (Batch 3 polish: attach digest to upload) | `/fs/upload` (server verifies) | 1–3 | Hash computed during the upload pass itself — zero extra reads, zero JS-speed cost |
| `transcribe-core.js` (74) | Voice prompt transcription core (experimental, SSE parsing) | missing | transcribe SSE endpoint (dev-experimental upstream) | 7 | On-device `SpeechRecognizer` first (works offline/LAN-only); gateway transcribe only if host exposes it |
| `jsqr.min.js` (10103) | QR decode (vendored) | missing | none | 5 | ML Kit Barcode / CameraX scanning — maintained, no vendored decoder |
| `qrcode.min.js` (2297) | QR encode (vendored) | missing | none | 5–6 | ZXing/ML Kit generation for pairing codes; tiny surface |
| `announcement-forms.js` (89) | Bounded announcement schema forms | missing | announcements payloads | 7 | Announcement card rendering from typed schema; forms submitted without executing host code |
| `task-board.js` (109) | Read-only workspace task board | missing | workspace task projections/endpoints | 7 | Board screen from retained projections; read-only v1 |
| `genui.js` (272) | Read-only dsh-ui subset (model-generated UI, never executes code) | missing | model-emitted UI blocks in events | 7 | Safe Compose block registry (text/image/button-link cards); unregistered block types render as text — security by construction |

### Desktop-shell leftovers beyond DESKTOP-PARITY.md

Covered in `DESKTOP-PARITY.md`; additional desktop-only items found since:
announcement board routing (`workflow.js:399`), group-drawer focus management
(`desktop.js:1092` — native equivalent: proper focus/Back handling, no trap needed),
overview "attention" routing (`workflow.js:29` — Batch 7 per table above),
update-notes modal (`desktop.js:597`, skip — store updates), donate (`desktop.js:521`, skip).

## 2. Original `android/` Java (Capacitor shell, `com.dshremote.app`) → native equivalents

| Java module (lines) | What it does | Phone relevance | Native equivalent needed | Difficulty | Batch | Our way (better) |
|---|---|---|---|---|---|---|
| `MainActivity.java` (760) | Capacitor BridgeActivity + plugin registrations (file download, background events, E2EE bridge, LAN bridge) | high (host app) | single-activity Compose (done) + intent/`SEND` handling | done | 1 | No WebView bridge surface at all; intents are typed and permission-gated |
| `RemotePollService.java` (417) | FGS dual long-poll (mux+host) keeping events alive screen-off; Doze caveats documented | **high** | FGS holding the *single* realtime engine; typed notification channels | M | 4 | One WS (not dual polls) + `PARTIAL_WAKE_LOCK`-free ping; WorkManager catch-up after Doze instead of fighting it |
| `PollBatch.java` (128) | Pure poll-cursor/policy logic (Android-free, JVM-testable) | medium | already embodied in `PollClient` cursor logic | done | 1 | Same purity: cursor/reset logic unit-tested without Android |
| `PendingNotifications.java` (142) | One reminder per host+credential+request, shared WebView/service | **high** | Notification manager with stable derived IDs + dedupe store | M | 4 | Dedupe by (server,session,request) in Room; action buttons (Allow/Reject) deep-link to voice of decision via `/api/respond` from the notification action receiver |
| `TaskNotifications.java` (179) | Audible task-outcome channel + quiet FGS channel | high | Two notification channels (status vs attention) | S | 4 | Separate channels with per-channel sound policy; task-end only pings when user is away (presence check) |
| `TaskReminderPolicy.java` (40) / `PeakReminderPolicy.java` (23) | Pure turn-state / timestamp policies | medium | Pure Kotlin reducers + tests | S | 4 | Same pure-policy style, fully unit-tested; policies consume classified frames only |
| `PeakReminderService.java` (202) | Cost-meter peak-time reminders (host-supplied transition times) | nice | FGS/WorkManager scheduled reminder from host-provided times | M | 4–7 | Schedule exact `AlarmManager`/`WorkManager` one-shots from host times; no persistent service while idle |
| `E2eeProxy.java` (330) | Loopback proxy adapter for WebUI + services over paired TLS | high (relay users) | OkHttp `Call.Factory` tunnel | L | 6 | No loopback HTTP hop: our own client speaks through one persistent pinned-TLS channel — faster and simpler than a local proxy |
| `E2eeTls.java` (239) | System TLS over outer HTTPS stream (double-TLS) | high (relay users) | pinned-TLS SPKI + persistent tunnel | L | 6 | Connection reuse end-to-end (the original's known cost was per-request double handshake; ours handshakes once per tunnel) |
| `E2eeBridge.java` (340) | Pairing import from WebView into private prefs | medium | Native pairing screens (QR/LAN) writing Keystore-backed store | M | 6 | Pairing secrets in Android Keystore (`EncryptedFile`), never JS-accessible storage |
| `E2eeHttpDiagnostics.java` (169) | Bounded in-memory HTTP facts for diagnostics export | medium | Transport event ring in diagnostics (Batch 5) | S | 5 | Same bounded-ring idea over our OkHttp interceptor events; zero bodies/secrets |
| `RelayHttpRequest.java` (85) | HTTP via paired loopback proxy | high (relay) | `Call.Factory` routing per profile | M | 6 | Per-profile transport selection at client construction — no global proxy invention |
| `CloudRelayActivity.java` (249) / `CloudRelayRegistration.java` (207) | Native cloud-relay connect/register screens | high (relay users) | Relay connect flow screens + registration API calls | L | 6 | Compose screens over `/relay` endpoints; registration state in profiles store |
| `LanDiscovery.java` (178) | 6-second user-initiated Wi-Fi search, no sweeping/persistent service | medium | `NsdManager` one-shot discovery | M | 5 | NSD with the same user-initiated, no-sweep discipline; results verified by `/health`+auth probe before offering save |
| `LanPairCrypto.java` (65) | ECDH + 80-bit code transcript auth (JDK crypto) | medium (pairing) | Kotlin/JDK `ECDH` + HKDF-style derivation | M | 6 | Same crypto shape via `javax.crypto` (no BouncyCastle dependency); codes via ML Kit scan |
| `EncryptedDownloads.java` (97) | Stream downloads through paired transport, never persist URL/credential | medium | Download via profile transport to SAF destination | M | 6 | URLs re-minted per download from profile config; nothing credential-bearing hits disk |
| `OfficialAndroidRelease.java` (77) | Official-release channel checks | low | Store/sideload update prompt (later; SPEC: sideload first) | S | 7 | `versionCode` compare against release metadata only when a release channel exists; never auto-install |

## 3. `packages/plugin/*` client-visible features

| Module | Client-visible behavior | Android | Batch | Our way (better) |
|---|---|---|---|---|
| `client.js` (DSH plugin slot) | "more menu" phone-connect entry, first-use path hint, plugin theme sync (6 themes) | partial — connect screen exists; plugin slot n/a natively | 5 | Native connect entry is the app itself; theme sync via Material seeds (no per-plugin CSS) |
| `plugin-center.mjs` + `plugin-transaction.mjs` | Plugin catalog/install/manage (host-side engine) | missing (view-only later) | 5–7 | Read-only catalog UI; installs stay host-driven, phone only confirms |
| `insights.mjs` | Host insights data feed | partial — projections accessors done | 3 | Consumed as projections; no plugin UI bundles |
| `peak-reminders.mjs` | Host cost-peak schedules | missing | 4–7 | See PeakReminderService row |
| `approval-summary.mjs` | On-demand approval explanations | missing | 2 | Cached explain-on-tap (see approval-summary.js row) |
| `doctor-skill.mjs` / `doctor-target.mjs` | Doctor probe target + skill | missing | 5 | Native diagnostics screen (see doctor.js row) |
| `file-delivery.mjs` | Host file delivery into inbox | missing | 3 | File-inbox native equivalent (confirm sheet + SAF) |
| `market.mjs` | Plugin market listing | done (read-only) — indexes/list/details/README shipped (#17, spec #20) | 7 | Read-only market list only if host exposes it; no install path from phone v1. Ours: localized titles resolved in the parser; unusable indexes shown disabled with their code, never silently dropped |
| `gateway-stats.cjs` | Gateway statistics feed | missing | 5 | Stats cards in diagnostics from same feed |

## 4. Relay client-visible surface

| Surface | Evidence | Android | Batch | Our way (better) |
|---|---|---|---|---|
| Autopair (LAN-confirmed bootstrap) | `relay-autopair.js` (271) | missing | 6 | QR/NSD pairing with confirm sheet; host confirms, phone never trusts open LAN results without probe |
| E2EE toggle + relay settings | `relay-settings.js:32` mount (enroll, activation sync, device mgmt) | missing | 6 | Settings screens over same endpoints; toggle state per profile |
| Device management | `relay-devices.js` (84) | missing | 6 | Device list + revoke with confirm |
| Sponsor quotas / traffic UI | `sponsor-entry.js`; relay quota modules server-side | missing | 6 | Usage meter from relay status endpoint; sponsor via Custom Tab |
| Cloud relay connect | `CloudRelayActivity.java` | missing | 6 | Profile type "relay" alongside LAN profiles; one-tap switch |

## 5. Batch plan (dependency-ordered)

- **Batch 1 — data seam + projections (DONE).** `GatewayApi` interface extracted;
  `GatewayClient : GatewayApi`; `SessionSummary.projections` + `HistoryPage.projections`
  retained; typed accessors (`goalText/goalPhase/todos/planJson/contextPressure/tokenUsageText`);
  `ChatEvent.toolResult()` unwraps message envelopes. 20 unit tests green.
  *Lead follow-up (UI side): switch `AppViewModel` from concrete `GatewayClient` to `GatewayApi`.*
- **Batch 2 — MVP+1 controls/awareness UI completion** (lead UI in progress:
  `ModelPicker`, `GoalPlanCards`, `FileBrowserLite`, `PromptPresets`, `SlashSuggestions`).
  Data additions needed from dragonborn: typed wrappers — `skills.list`, `subagent.list/interrupt`,
  `workspace.create`, `session.fork/continue`, `workspace.archiveSession`, `goal.pause/resume/complete/edit`,
  `approval` explain, `/fs/list`+`/fs/mkdir` client, typed `session/queue` + `session/projection` frames.
  Depends on Batch 1. 
- **Batch 3 — history depth:** Room/DataStore history+session cache, session search,
  session management (pin/archive/workspace rename), turn-diff/results polish,
  approval-records audit screen, file-inbox, image fullscreen+disk cache, operations receipts journal.
  Depends on Batch 2 data wrappers.
- **Batch 4 — background life:** FGS realtime service (single WS engine), notification
  channels + PendingNotifications dedupe + Allow/Reject actions, task-outcome pings,
  peak-reminder scheduling, WorkManager catch-up sync. Depends on Batch 3 caches (notify-from-cache).
- **Batch 5 — settings/admin parity:** diagnostics/doctor screen + export, multi-profile
  servers + NSD LAN discovery + QR connect, permission/session presets UI, themes + i18n resources,
  admin-lite + plugin/skills read-only centers, onboarding pager.
- **Batch 6 — E2EE relay:** pinned-TLS `Call.Factory` transport, QR/LAN pairing
  (ECDH+code), relay settings/devices/sponsor UI, encrypted downloads, cloud-relay profiles.
  Depends on Batch 5 profiles.
- **Batch 7 — polish/experiments:** GenUI safe blocks, voice transcribe, workflow
  attention home, task board, teams board, host-schedule read-only, announcement forms,
  official-release update prompt, Phase-2 steals from `OTHER-HARNESSES.md`.
