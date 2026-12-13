# OTHER-HARNESSES.md — steal list from other agent-harness clients (Phase 2 research)

Owner goal Phase 2: add the best mobile/remote features from other agent harnesses'
clients, adapted to DSH's gateway protocol (features/behavior borrowed, code written
natively — see FULL-PARITY.md principle). Researched 2026-12-13.

Fit key: **LAN-only** = works over direct/LAN/Tailscale gateway with no push server
(FGS-held connection or direct HTTPS from the phone). **FCM** = needs a push channel
(Firebase Cloud Messaging via a server component — for DSH that means the relay or a
small push worker) to reach a closed app. Costs: S ≲ 1 week, M ≈ 1–3 weeks, L > 3 weeks
(rough, single-dev, UI+data included).

## Per-app findings

### Claude Code — Remote Control + mobile app (Anthropic, first-party)
Sources: [Remote Control docs](https://code.claude.com/docs/en/remote-control),
[Claude Code on mobile](https://code.claude.com/docs/en/mobile)
- **Push notifications with two intent toggles**: "push when Claude decides" (task
  finished) and "push when actions required" (permission/question); also prompt-
  requestable ("notify me when the tests finish"). **Presence suppression**: pushes
  are skipped while the user is typing in the connected terminal (marker-file/lock
  listener mechanism). Steal both the toggles and the suppression rule.
- **QR connect** (spacebar toggles QR in terminal; `/mobile` shows store QR),
  session list shows computer icon + green online dot per host.
- **Diff pane on device** (git-aware: changes since branch split / uncommitted),
  **model + effort picked from the device** applies to the live session,
  **subagents/workflows visible and stoppable remotely**, **fork from browser**
  (fork at transcript point, original keeps running), attachments from phone become
  `@` file references on the host, auto-reconnect after sleep/network loss.
- Caveat from field reports: known bug breaking mobile permission approvals for
  MCP tools ([#69371](https://code.claude.com/docs/en/remote-control)) — a reminder
  that approval round-trip must be first-class tested, which our `/api/respond`
  path already is.

### Codex — ChatGPT mobile (OpenAI, first-party)
Sources: [Codex on mobile](https://learn.chatgpt.com/docs/mobile),
[Remote connections](https://learn.chatgpt.com/docs/remote-connections)
- Loop is explicitly **start → guide → approve → review** from the phone.
- **QR-code host pairing** (desktop shows code, phone scans, same-account approve);
  **multi-host task list** (Cloud/MacBook/Studio/Devbox filters, pinned section).
- **Approve with memory**: "Approve / Always approve / Deny" on requested commands.
- **Changed-files review**: per-file diffs with +/- stats before deciding next step.
- Tasks searchable in list ("Add search to the task list" is literally a pinned demo task).

### Happy (slopus/happy) — indie multi-harness relay, the consensus default
Sources: [happy.engineering](https://happy.engineering/),
[features](https://happy.engineering/docs/features/), [GitHub](https://github.com/slopus/happy),
[comparison roundup](https://codeongrass.com/blog/best-app-to-control-coding-agents-from-mobile/)
- **E2EE by QR pairing** (shared secret via QR scan; relay sees only ciphertext;
  self-hostable relay). Native Android app is Kotlin/Compose (`happy-android`).
- **Offline-first encrypted pub/sub**: phone queues encrypted commands on the relay
  while offline; delivery on reconnect — no lost/mangled composer text (explicitly
  contrasted with SSH/tmux drop pain).
- **Permission prompts with exact operation details** + per-session "remember"
  and granular categories (file/API/system).
- **Push with deep links** to session + exact completion point; immediate delivery,
  no filtering/bundling delays (work notifications ≠ social notifications).
- **File mentions (`@`) and slash commands with fuzzy autocomplete**, favorites/categories,
  command history synced across devices.
- **Voice agent** (ElevenLabs STT/TTS + conversational layer that turns rambling
  plans into structured prompts; metered — 20 free min/30d). **Multiplayer**:
  invite a person into the same session; both watch and steer.
- Push delivery via own Cloudflare Worker → APNs/FCM (`happy-push-server`).

### Cursor — mobile app (iOS beta)
Sources: [cursor.com/mobile](https://cursor.com/mobile), [agent on web/mobile](https://cursor.com/blog/agent-web),
[Cursor Mobile (roundup)](https://codeongrass.com/blog/best-app-to-control-coding-agents-from-mobile/)
- **Voice input** to describe tasks ("talk to Cursor"), **Live Activities** status
  (running/attention states on lock screen), push on finish/attention.
- **Image markup tool**: annotate a screenshot, pin comments, send as feedback.
- **Walkthrough artifacts**: cloud agents attach screen recordings/screenshots/logs
  proving the result; **mobile PR review** with focused diffs, checks, squash-merge.
- **Remote Control of local agents + "keep computer awake while connected"** toggle;
  local↔cloud handoff (start locally, continue from phone and vice versa).
- No terminal/file browser/permission forwarding for tool calls (directing, not controlling).

### OpenHands — Agent Canvas (multi-harness workspace)
Sources: [Phone & Tablet Access](https://docs.openhands.dev/openhands/usage/agent-canvas/mobile-access),
[Automations](https://docs.openhands.dev/openhands/usage/agent-canvas/managing-automations)
- Mobile access pattern is **Tailscale-first** (private network, phone browser/PWA) —
  validates DSH's LAN/Tailscale-first posture; ngrok only with mandatory API key.
- **Gesture-engineered drawer**: edge-swipe rules that ignore text-entry/scroll
  conflicts; conversation header + back stay pinned while transcript scrolls.
- **Automations**: event-triggered agents (GitHub PR review assistant, repo monitor,
  Slack monitors, schedules, git-synced automation definitions) — the "always-on
  bots" pattern; backend-agnostic (local/Docker/VM/Cloud backends in one UI).

### OpenCode — web UI + community mobile clients
Sources: [OpenCode web docs](https://opencode.ai/docs/cli/web/),
[opencode-mobile-client](https://github.com/bmpenuelas/opencode-mobile-client)
- Official: web UI served by the same server as the TUI, password-protected —
  the "server is the UI" pattern DSH gateway already follows.
- Community native client steals: **Enter=newline toggle** (Enter inserts newline,
  Shift+Enter sends — inverted from desktop habit for thumbs), **pull-down server
  menu** for multi-server switching, **automatic health checks with exponential
  reconnect**, narrow-screen CSS fixes for the stock web UI.

### Indie relay/terminal tools (from the October 2026 roundup)
Source: [The Best Apps to Control Coding Agents from Mobile (2026) — Grass](https://codeongrass.com/blog/best-app-to-control-coding-agents-from-mobile/)
- **Grass** (cloud VM): sessions survive laptop sleep; permission forwarding with
  **syntax-highlighted previews of what will execute**; **per-file diff viewer with
  status badges**; per-session **running cost with kill switch** (built after a
  $200 stuck-loop burn — a named user pain we can solve with Batch-1 projections).
- **swe-mux**: real PTY (zero feature lag vs CLI), phone play-testing of frontends,
  Tailscale PWA. **Ciao**: iroh P2P, unified multi-machine agent overview.
  **PhoneCMD**: WebRTC P2P, 7 harnesses, Android-only — but a launch reviewer warns:
  "tap yes from bed gets uncomfortable quickly if there's no clear record of what
  ran or an easy way to stop it" → **audit trail + stop must ship with approvals**.
- **Moshi** (notification-first): approve/deny directly from push banner/watch,
  snippets capped (≤256 chars approval, ≤200/80 prompt/reply) so transcripts/diffs
  never leave the host ([getmoshi.app](https://getmoshi.app/articles/claude-code-notifications-phone)).

### Aider / Cline / Roo / Continue / Windsurf (checked, mostly non-transferable)
- **Aider**: experimental browser UI + copy/paste web-chat workflow
  ([aider browser docs](https://aider.chat/docs/usage/browser.html)) — no native
  mobile app; the transferable bit is just "readable session transcript in a browser," already covered by DSH web.
- **Cline / Roo Code**: IDE extensions only; Roo Code extension shut down
  2026-05-15 (fork: ZooCode) ([github.com/RooCodeInc/Roo-Code](https://github.com/RooCodeInc/Roo-Code)). No first-party mobile surface to steal from.
- **Continue**: acquired by Cursor; CLI/IDE only ([continue.dev](https://continue.dev/)). Nothing mobile-specific.
- **Windsurf**: no mobile app (now Devin Desktop); phone access via cloud-Linux
  workarounds ([cosyra guide](https://cosyra.com/guides/windsurf-on-phone.html)) — the "always-on host" lesson, already our Batch 4/6 direction.

## Ranked steal-list for DSH Android Phase 2

| # | Feature | Source app(s) | Fit vs DSH gateway protocol | Cost | Transport |
|---|---|---|---|---|---|
| 1 | **Notification-action approvals/questions** — Allow/Reject (and quick-reply) right from the notification, incl. "always allow this session" choice | Happy (push w/ details), Moshi (banner approve), Codex (Always approve) | Direct: receiver calls `/api/respond` with stored profile token; approval body already typed in Batch 1. Audit trail from Batch 3 approval-records makes "tap yes from bed" safe | M | LAN-only (FGS or receiver-initiated HTTPS); FCM only if app closed + relay push added later |
| 2 | **Presence-aware push rules** — two toggles (finished / needs-action) + suppress while user is active in the app/terminal | Claude Code RC | Trivial on top of Batch 4 FGS notifications; foreground-state check in VM | S | LAN-only |
| 3 | **Voice prompt input** — dictate into composer; hands-free steer while walking | Cursor (voice), Happy (voice agent) | Composer → existing `prompt()`; on-device `SpeechRecognizer` (free, offline-capable) instead of Happy's metered ElevenLabs agent | S–M | LAN-only |
| 4 | **Turn diff review sheet** — changed files, per-file diffs with badges, then decide (continue / fork / revert-ask) | Codex mobile, Grass | Maps to original `turn-diff.js` endpoints (Batch 3 parity) — Phase 2 adds the decision actions on top | M–L | LAN-only |
| 5 | **QR pairing connect** — scan host QR → prefilled profile → probe-before-save | Codex, Happy, Claude RC | `/health` + `authProbe()` already verify before save; pairing crypto lands Batch 6 for relay profiles | M | LAN-only |
| 6 | **Running-cost meter + kill switch** per session | Grass (post-$200-incident) | Batch 1 accessors (`tokenUsageText`, `contextPressure`) + existing `cancelSession()` | S | LAN-only |
| 7 | **Attention inbox home** — pinned pending approvals/questions/finished across all profiles/hosts, one-glance counts | Codex (pinned/hosts), Happy (focus), Ciao (overview) | Pure reducer over classified frames + profiles (Batches 4–5); deep-link opens exact session/message | M | LAN-only (FGS); FCM optional via relay |
| 8 | **Offline outbox** — queue prompts/answers while offline, flush exactly once on reconnect | Happy (offline-first pub/sub) | Operations journal (Batch 3) extended to prompt intents: persist intent, send once, never auto-retry blindly (preserves our no-duplicate-prompt invariant) | M | LAN-only |
| 9 | **Screenshot markup → attach** — annotate image, pin comments, send | Cursor | Existing attachment pipeline (`attachmentBase64`/`uploadChatFile`); annotation canvas is self-contained UI | M | LAN-only |
| 10 | **Multi-host unified overview + instant switch** (pull-down server switcher) | Ciao, Codex hosts, OpenCode mobile client | Multi-profile store (Batch 5) + attention inbox (#7); profiles already probe-verified | M | LAN-only |

Honorable mentions (cheap): Enter=newline composer toggle (OpenCode mobile client, S);
edge-swipe drawer with text-entry-safe gesture rules (OpenHands Canvas, S);
"keep host awake while connected" toggle (Cursor — needs a host wake-lock RPC, verify
availability first); per-file diff status badges (Grass, folds into #4).
Explicitly **not** stealing: real-PTY terminal pane (swe-mux — gateway has no PTY
stream; would be a new host protocol), multiplayer co-steering (Happy — no
multi-client cursor in DSH protocol), watch companion (Moshi — Android-first),
agent walkthrough videos (Cursor — host-side capture doesn't exist in DSH),
cloud-VM execution (Grass — DSH sessions are host-local by design).
