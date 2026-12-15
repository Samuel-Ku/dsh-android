# IMPLEMENTATION-BACKLOG.md — функції на реалізацію після перевірки паритету

Created by the parity-verification pass (2026-12-13): every gateway route/RPC/REST
surface in the reference `gateway.js` + mobile-web (`public/app.js`, `index.html`)
+ desktop-web (`public/desktop/desktop.js`, see `DESKTOP-PARITY.md`) was inventoried
and cross-checked against this app's `GatewayApi` surface and UI files; every
steal-list item in `OTHER-HARNESSES.md` was re-checked against shipped code.
Line anchors for the reference side: `docs/REFERENCE-MAP.md`.

## Verified parity (spot-list, not exhaustive)

Shipped and live-verified in earlier QA rounds: connect/onboarding (manual,
QR scan, LAN discovery+pairing protocol), sessions (list/search/pin/archive/
fork/continue/rename/export-adjacent), chat (streaming, markdown, GenUI subset,
reasoning, tool rows, turn diff), models + agent presets, prompts/attachments/
markup/voice, questions+approvals in-app and via background notifications
(Allow **and** Reject proven), slash suggestions + `/remote/api/command`,
skills center (REST list/read), subagents (list/interrupt), goals/plans,
schedules (full CRUD + history + delivery check), workspaces (create/pin),
file browser-lite + inbox audit, operations receipts, diagnostics (local
probe rows), announcements (+poll voting), host stats, peak reminders,
multi-profile gateways with relay/E2EE profiles (phone connect proven against
a local broker), offline outbox, theme seeds, EN+UK main surfaces (partial).

## Gaps from dsh-Remote — implementation backlog

Priority key: **P1** daily-value/small, **P2** real feature work,
**P3** nice-to-have or needs upstream/host decision. Effort: S/M/L.

| ID | Feature | Evidence (reference) | Our status | Transport | Effort |
|---|---|---|---|---|---|
| B1 | Enter-to-send toggle + long-press queue/steer send mode | web settings «回车发送/回车换行», «启用长按插队发送»; `session.prompt` `mode` | Missing: composer is newline-only; prompt mode hardcoded `queue` in VM | `session.prompt` mode param (ready) | S |
| B2 | Hide tool calls/results toggle | web «关闭后隐藏🔧/📦工具调用与结果» | Missing (tool rows always shown) | local UI filter over existing frames | S |
| B3 | Session export (share `.md`/zip) | `session.export` RPC; web `/export` command | Missing in UI/API surface | `session.export` via operations executor (long-running) | M |
| B4 | Permission presets selector (current preset + switch) | desktop #5; `permissionPresets.catalog` (gateway ~4190) | Missing: catalog not called from app (only agent presets list shipped) | catalog RPC ready; setter is a modern upstream endpoint (`permissionPresets/*`) — confirm name in desktop.js when implementing | M |
| B5 | Attention inbox home (pending approvals/questions/finished across profiles, counts, deep-link) | steal-list #7 (Codex/Happy/Ciao) | Missing as a screen; FGS posts per-event notifications only | pure reducer over classified frames + profiles; `/remote/api/approval-summary` as aggregate source | M–L |
| B6 | Test-notification button in Diagnostics | web «发送测试通知» | Missing (Diagnostics sheet is read-only rows + share) | local: post a test notification via existing FGS/channel | S |
| B7 | App update check + prompt | web `modal-app-version-warning`, gateway `/update.json`, `/dsh-remote.apk` | Missing (announcements exist, no version check) | GitHub Releases API for our own builds (gateway serves the original app's update.json — do not reuse verbatim) | S–M |
| B8 | Prompt queue viewer/editor (`session.getQueue`, `session.updateQueue`, `session.queueState`) | gateway RPC dispatch (modern endpoints) | Missing: we only enqueue with mode=queue; no queue view/edit | modern upstream endpoints via `callRpc`-style passthrough — verify shapes | M |
| B9 | General feedback form (session context, channel select) | web `modal-feedback`, `POST /feedback` (we use it only for poll votes) | Partial: `/feedback` client exists for announcement polls | same endpoint, typed feedback payload | S–M |
| B10 | Doctor / AI troubleshooter | web «AI排查问题»; `GET /remote/api/doctor/target` | Missing (local diagnostics rows only) | doctor target endpoint (read-only diagnosis session) | M–L |
| B11 | Session notes | web `modal-notes` (`notesVersion`/`notesPages` in app.js) | Missing | storage backend to confirm (session projection vs local) | S–M |
| B12 | Task board + Teams board | `GET /remote/api/task-board`, `GET /remote/api/teams` | Missing (subagent list exists; boards don't) | REST reads above | M |
| B13 | Approval summary aggregate | `GET /remote/api/approval-summary` | Missing (feeds B5) | REST read | S |
| B14 | Slash-command async status | `POST /remote/api/command` + command-status polling | Partial: fire-and-forget send only (comment in GatewayClient) | command-status endpoint | S |
| B15 | Crash-logs viewer in Diagnostics | `GET /crash-logs`; desktop crash preview | Missing (`/crash-logs` not consumed) | REST read | S |
| B16 | File browser: create folder + file preview | `POST /fs/mkdir`, `/fs/preview`; desktop #7 | Partial: list+attach exists; no mkdir, no preview rendering | `/fs/mkdir`, preview endpoint | S–M |
| B17 | Workbench bind/unbind + reorder | desktop #8; `GET /workbench`, bind/unbind | Partial: sessions grouped by workspace; no bind tree/reorder | workbench endpoints | M–L |
| B18 | Multi-host unified overview / pull-down server switcher | steal-list #10 (Ciao/Codex/OpenCode) | Partial: Gateways sheet list+switch exists; no unified overview/counts | profiles + B5 reducer | M |
| B19 | Turn-diff decision actions (revert-ask) | steal-list #4 remainder (Codex/Grass) | Partial: diff sheet read-only (+ fork in menu) | host revert/fork RPCs — verify availability | M |
| B20 | Per-session cost insights | `GET /remote/api/insights/cost`; desktop #12 | Partial: host `/stats/summary` shipped; per-session insights endpoint unused | REST read | S–M |
| B21 | Session-file download/preview | `GET /remote/api/session-file`, `/api/session-file` | Missing | REST read (ticketed download where applicable) | S–M |
| B22 | Compaction status display | `session.getCompactionStatus` RPC | Missing | RPC read | S |
| B23 | Plugins preflight diagnostics | `GET /remote/api/plugins/preflight` | Partial: plugins state list read-only; no preflight | REST read | S |
| B24 | Edge-swipe drawer | steal-list honorable (OpenHands Canvas) | Missing (top-bar nav + dialogs) | local gesture UI | S |
| B25 | "Always allow this session" from notification | steal-list #1 remainder (Happy/Codex) | **Blocked upstream**: host outcome vocabulary has no always-allow (`allowed-once`/`rejected`/`cancelled`/`unavailable` only) | needs host protocol addition first | — |

## Intentional boundaries (not backlog — recorded decisions)

- **Admin write actions stay desktop-side** (autostart/shutdown, token
  rotate, device-keys create/revoke/rotate/note, upstream switch, kick,
  relay bind/unbind/enroll): phone is read/probe + chat-ops only.
- Donate modal, HarmonyOS `.hap`, web service-worker specifics: skip.
- Real-PTY terminal, multiplayer co-steering, cloud-VM execution,
  walkthrough videos: not stealable (no host protocol), per OTHER-HARNESSES.
- GenUI `echart` raw option objects: safe text fallback by design.
- ~~Token at rest in plain private prefs~~ — done: Keystore-encrypted
  tokens shipped in 1.3.0 (S5); plain backup files are deleted on the
  first verified encrypted read in 1.4.0.

## Suggested order

B1 → B2 → B6 → B14 → B22 → B15 (small wins, one PR each), then
B3 → B4 → B7 → B9 (medium), then B5+B13+B18 as one attention-inbox slice,
then B12/B10/B17/B19/B8 as larger feature specs.

## Implementation status (2026-12-14, B3–B25 slice)

Implemented end-to-end (data seam `GatewayApi`/`GatewayClient` + parsers in
`data/BacklogModels.kt` + VM + sheets), unit-tested (240 tests green):

| ID | Outcome |
|---|---|
| B3 | Session export: `exportSession` (GET /api/session.export, 140s, 64MiB cap) → SAF save-as zip from the chat menu. |
| B4 | Permission presets: `permissionPresets.catalog` RPC + sandbox fallback; gated presets confirm first; switch via `/permission <value>` command (web parity — there is no preset setter RPC). |
| B5 | Attention inbox home: pending approvals/questions + running, counts, deep-link, other-hosts switch section. |
| B7 | App update check: GitHub Releases of `Samuel-Ku/dsh-android` (own builds only; gateway `/update.json` not reused), APK download via browser, never auto-install. |
| B8 | Prompt queue viewer/editor: `session.queueState` snapshot, `session.updateQueue` steer/remove/edit with expectedContent guard, steer-all. |
| B9 | General feedback form: POST /feedback (bug/suggestion/other, diagnostics/crash-log flags), draft preserved on failure. |
| B10 | Doctor: `/remote/api/doctor/target`, target picker (loaded plugin / workspace), read-only diagnostic prompt, starts + opens a doctor session, copy-prompt fallback. |
| B11 | Session notes — **scope correction**: the web `modal-notes` is the release-notes dialog (covered by B7 release notes); the gateway has no session-notes backend, so notes are a **device-local** per-session store (`SessionNotesStore`). |
| B12 | Task board + teams board (workspace-scoped, read-only, session deep-links). |
| B13 | Approval AI summary — **shape correction**: POST `/remote/api/approval-summary` per approval (consent-gated, auto-review denials only), not a GET aggregate. |
| B16 | File browser: POST /fs/mkdir (New folder) + GET /fs/preview sheet with Save via /fs/file. |
| B17 | Workbench: GET/bind/unbind + client-local profile-scoped reorder (projects/sessions, ↑↓). Follow-up: the sessions home also groups sessions by workspace with collapsible headers (pinned first in-group, per-group +New), and the surplus topbar buttons (attention/refresh/settings) moved into the drawer. |
| B18 | Hosts overview: per-profile probe (reachable/auth/latency/sessions) + switch; pull-to-refresh on sessions; edge-swipe drawer (B24). Follow-up: bottom navigation panel mirroring the reference mobile shell (Sessions / Files / Attention-with-badge / Plugins / Settings) on both the sessions home and chat screens. |
| B19 | Turn-diff decision actions: Fork from here (fork at seq) + Ask agent to revert (prompt; host has no revert RPC). |
| B20 | Per-session cost insights (`/remote/api/insights/cost?sessionId=`): session/today/balance/plans/7-day ledger. |
| B21 | Session-file download: GET /remote/api/session-file "Save original" on attachment images + /fs/file save from preview. |
| B23 | Plugins preflight diagnostics — **shape correction**: POST `/remote/api/plugins/preflight` returns a plan (`key/blockers/ruleChanges/targets`); read-only display, `/operations` execution stays desktop-side. |
| B24 | Edge-swipe drawer (left-edge drag → navigation drawer). |
| B25 | **Blocked upstream**: host outcome vocabulary is `allowed-once/rejected/cancelled/unavailable` only. Client-side guard added (`approvalOutcomeWire` refuses unknown outcomes, incl. any future "always-allow"); no UI offers it until the host protocol grows the outcome. |

Deliberate boundaries unchanged (admin writes desktop-side, GenUI echart
fallback, i18n long-tail). New strings are EN-only, consistent with the
existing long-tail.

## Implementation status (2026-12-15, 1.4.0)

| Area | Outcome |
|---|---|
| VM split (S2–S4b, issue #3) | **Done.** `AppViewModel` is a facade: `combine(rest, support, chat, connection, sessions)` + init + delegations + `attentionInbox()`. Controllers own section `StateFlow`s; `client` lives only in `ConnectionController`. |
| Keystore tokens (S5) | Shipped 1.3.0; 1.4.0 deletes `.plain-backup` files on first verified encrypted read per store (kept when any secret is plain/undecryptable). |
| Lint (S6) | 0 errors, CI gate on. |
| i18n (S7 + follow-ups) | All `ui/chat/*.kt` sheet strings extracted (S7), then `AppRoot.kt` strings and controller status messages via a `MessageLocalizer` seam (post-1.4.0, PR #31): 752 EN + 752 UK resources. Remaining EN by design: diagnostics report body, agent prompt texts, host exception passthrough, LAN error codes. |
| B25 (#22) | Still blocked upstream; spec in `docs/B25-UPSTREAM-SPEC.md`. |
| Context detail (#23) | Open, gateway-side: `/api/dsh-context/detail` excluded from gateway modern proxy (host route exists). Sheet degrades gracefully; not a client bug. |
