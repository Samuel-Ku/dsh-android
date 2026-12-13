# Desktop parity inventory (desktop.js vs mobile app.js → Android)

Scope: feature comparison between the desktop web shell (`public/desktop/desktop.js`)
and the mobile web client (`public/app.js`) in the reference dsh-Remote repo, mapped to
the new native Android app. Line numbers refer to those reference files.

Important context: `desktop.js` is a fork of the mobile client shell — most behavior
modules (history, network/realtime, chat files, operations, plan review, host queue…)
are shared. The gaps below are therefore mostly **presentation/workflow gaps**, not
missing gateway APIs: the desktop shell surfaces shared capabilities as first-class
views, while the mobile web client buries the same capabilities in modals/sheets or
omits the surface entirely. The Android gateway client (`data/GatewayClient.kt`)
already covers the core RPC/WS/poll/upload surface; rows marked "client ready" need
UI only, rows marked "callRpc" need one generic-RPC call in the UI layer.

Verdicts: **must-have** (core phone workflow), **nice** (valuable, post-MVP),
**skip-on-phone** (wrong form factor or very low value on a phone).

## Parity table

| # | Feature | Desktop evidence | Phone verdict | Gateway API needed |
|---|---------|------------------|---------------|--------------------|
| 1 | Multi-view shell (overview/sessions/chat/files/plugins/settings/schedule) | `desktop.js:4618` `showView`, view list `:4633`, nav wiring `:4753` | nice-lite: bottom-nav with Sessions/Chat/Files/Settings; skip overview dashboard viz (`:4481` link-check pulse, `:4758` overview actions) | `GET /health?probe=`, `events.poll` check, `session.list` |
| 2 | Model + reasoning-effort picker | `desktop.js:334` menu, `:342` load, `:365`/`:388` menus, `:420`/`:436` select | **must-have** (bottom sheet) | `session.models`, `session.selectModel` — client ready |
| 3 | Prompt presets (composer quick prompts, CRUD) | `desktop.js:197` read, `:203` composer menu, `:232` CRUD list, `:249` editor, `:289` toggle | **must-have-lite** (local chips above composer) | none (local storage) + `session.prompt` |
| 4 | Session agent presets (create-time payload presets) | `desktop.js:3850`, `:4252` selection applied to `session.create` (`:3882`, `:4258`) | nice | `session.create` pass-through fields (preset catalog source: `DshSessionPresets` module) |
| 5 | Permission presets | `desktop.js:306` current, `:311` refresh | nice | session permission settings/projections (pass-through; confirm exact RPC in gateway) |
| 6 | Slash-command suggestions incl. skills | `desktop.js:4805` mount, `:4814` `skills.list` reader | **must-have-lite** (autocomplete chips) | `POST /remote/api/command` — client ready; `skills.list` via `callRpc` |
| 7 | File browser view (`/fs/list`, mkdir, open-in-session) | `desktop.js:4644` lazy load, `:3894` `loadFs`, `:3915` `/fs/list`, `:3860` `/fs/mkdir`, `:5049` open session cwd | nice (browse-lite: list cwd, tap file to attach/preview) | `GET /fs/list`, `/fs/file`, `/fs/preview`; `POST /fs/mkdir` |
| 8 | Workbench (bind folder → projects→sessions tree, reorder) | `desktop.js:4092` `GET /workbench`, `:4321` bind, `:4352` unbind, `:4202`/`:4207` long-press reorder, `:4281` visual dir picker | nice-lite: group sessions by `workspaceId` (already in list data); skip drag reorder + bind tree MVP | `GET /workbench`, `POST /workbench/bind|unbind`, `/fs/list` |
| 9 | Create workspace by path + new session | `desktop.js:3857` `createWorkspace` (`:3860` mkdir → `workspace.create` → `session.create`) | must-have-lite (workspace picker with create) | `workspace.list` — client ready; `workspace.create`, `session.create` (`cwd`) via `callRpc`/client |
| 10 | Goal / todos / plan cards + plan review | `desktop.js:2613` session cards, `:2660` goal panel, `:2674` todos, `:3245` plan-review controller, `:1587` plan projection | must-have-lite (compact collapsible cards + plan sheet) | projections in `session.list`/`session.history`; `session/projection` frames (today: `RealtimeFrame.Other` payload) |
| 11 | Subagents / teams board | `desktop.js:2693` configure, `:2637` `subagent.list`, `:2747` `subagent.interrupt`, `:1589` `agentTeam` projection | nice (read-mostly list + interrupt; no drag board) | `subagent.list`, `subagent.interrupt` via `callRpc`; session rows carry `parentSessionId`/`origin` |
| 12 | Insights (cost / context pressure) | `desktop.js:1844` `openInsights`, `:4864` button, `:4389` `GET /stats/summary?days=7`; projections `sessionStats`/`tokenUsage`/`contextPressure` | nice (context-pressure meter is genuinely useful on mobile) | `GET /stats/summary`; projections passthrough |
| 13 | Doctor diagnostics + feedback + crash preview | `desktop.js:465` environment, `:484` `openDoctor`, `:508` feedback modal, `:639` crash preview, `:657` submit → `:670` `POST /feedback` | nice-lite (connection diagnostics screen first: health/auth/WS state + copy report) | `POST /feedback`; `GET /crash-logs` (`:645`) |
| 14 | Plugins center page | `desktop.js:4597` open, `:4615` mount with url/headers, `view-plugins` `:4633` | skip-on-phone (full plugin UI); view-only skills list later | plugin-center endpoints (same-origin fetch pattern `:4615`) |
| 15 | Host schedule page | `desktop.js:3002` create, `:4634` refresh on open, `schedule/changed` host frames | skip MVP (power-user; read-only list later) | host-schedule module endpoints |
| 16 | Notification stack (inline approval/question cards) | `desktop.js:3042` cards, `:3109` stack render, `:3145` keyboard handling | **must-have** in-app cards (client ready); Android heads-up notifications = phase 2 (needs foreground service) | realtime `approval/requested`, `question/requested` — client ready |
| 17 | Operations receipts (durable-write confirmation) | `desktop.js:758` `DshOperations.execute`, capability gate `:2533` | nice, MVP+2 (valuable on flaky mobile networks; complex) | operations endpoints, gateway-capability gated |
| 18 | Keyboard shortcuts (Esc closes drawer, Enter=sends, rename Enter) | `desktop.js:4747`, `:4816`, `:4799` (mobile: `app.js:346`, `:9436`) | skip-on-phone (touch-first; Enter inserts newline in composer) | none |
| 19 | Drag & drop / long-press reorder | `desktop.js:2063` drag handles, `:4202` reorder bindings; **no** HTML5 drag-drop/paste upload handlers exist in desktop.js (verified by search) | skip drag; long-press reorder nice later. Attachments come from Android picker/share intents instead | `/fs/upload` — client ready |
| 20 | Multi-pane / split view | none in desktop.js — single chat column, views swap (`:4633`) | skip on phones; adaptive two-pane on tablets/foldables later | none |
| 21 | Multi-server profiles, groups, fastest-server auto-select | `desktop.js:990` select, `:965` ping, `:1051` groups, `:1072` drawer (shared with mobile) | must-have-lite: profile list + auto-select via health/auth probe; group drawer → flat list | `GET /health?probe=fresh`, `events.poll?check=1` — client ready |
| 22 | Session sort (time/workspace), archive | `desktop.js:4740` sort toggle; archive action + `workspace.archiveSession` RPC | nice | `workspace.archiveSession` via `callRpc` |
| 23 | Fork / continue session | `session.fork`, `session.continue` RPCs used by both clients | nice | via `callRpc` |
| 24 | Chat file attach (picker → chunked upload → receipt) | shared `chat-files.js:304` upload (used by both shells); desktop parity = equal | **must-have** via Android photo picker / share intent | `POST /fs/upload…` — client ready (`uploadChatFile`) |
| 25 | Hold-to-steer composer (queue vs steer) | `app.js:4248` hold gesture (shared composer behavior) | nice (long-press send toggles steer) | `session.prompt` `mode` param — client ready |
| 26 | Session log export / download | `app.js:3901` URL + headers, `:3937` command flow export path | nice (share-sheet `.md`) | `session.export` (long-running; gateway timeout list) |
| 27 | Update-notes modal | `desktop.js:597`, `:631` fetch `update.json` | skip (store updates) | static `update.json` |
| 28 | Donate modal | `desktop.js:521` | skip | none |

## Top 10 for Android MVP+1 (priority order)

1. **Model + effort picker sheet** — desktop parity #2; client API already shipped (`listModels`/`selectModel`). Highest everyday value after basic chat.
2. **Approval/question cards in-app** — #16; frames already classified (`ApprovalRequested`/`QuestionRequested`); Android system notifications as follow-up.
3. **Slash suggestions + prompt presets** — #6 + #3; `/remote/api/command` client ready, `skills.list` via `callRpc`, presets are local-only.
4. **Goal/todos/plan compact cards + plan-review sheet** — #10; data already in projections/`session/projection` frames (currently `RealtimeFrame.Other`).
5. **Context-pressure + token insights-lite** — #12; projections first, `/stats/summary` second.
6. **File browser-lite + attach flow** — #7 + #24; `/fs/list` of session cwd, tap-to-attach; upload client ready.
7. **Workspace picker with create-by-path** — #9 (+ grouping from #8); `workspace.list` ready, `workspace.create` via `callRpc`.
8. **Subagent/team read view + interrupt** — #11; `subagent.list`/`interrupt` via `callRpc`.
9. **Multi-profile servers with health/auth auto-select** — #21; `health()`/`authProbe()` ready.
10. **Session extras: fork / continue / archive** — #22/#23; rename already in client.

Explicitly deferred / skipped: plugins center (#14), host schedule (#15), operations
receipts (#17, revisit for flaky-network safety), keyboard shortcuts (#18), drag &
drop (#19), multi-pane on phones (#20), workbench bind-tree UI (#8 full version),
update-notes/donate (#27/#28), doctor full flow (#13 beyond a diagnostics screen).
