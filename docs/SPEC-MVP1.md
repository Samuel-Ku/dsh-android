# Spec: DSH Android — iteration MVP+1 (desktop parity and polish)

Status: ready-for-agent
Note: no issue tracker is configured for this project yet. Run
`/setup-matt-pocock-skills` to connect one, then publish this spec there
with the `ready-for-agent` label. Until then this file is the canonical spec.
Predecessor: the MVP spec (native client core, already shipped and verified
live against a real gateway on a physical phone).

## Problem Statement

The MVP proves the core loop — connect, list sessions, stream chat with live
reasoning, answer questions, attach files — but a phone user who lives in DSH
still has to open the desktop/web UI for everyday controls: choosing the
model and reasoning effort for a session, seeing goal/todos/plan progress,
knowing how close a session is to context compaction, discovering slash
commands and skills, attaching files that already exist on the host, and
supervising subagents. Two further defects from the MVP itself hurt trust:
tool-result rows can render with a label but no body (the result payload
shape used by the host is not read where the UI looks for it), and the model
list is shown as raw JSON instead of a picker. The desktop web shell already
surfaces all of these capabilities; the phone app should reach parity on the
ones that fit a phone, in priority order, without slowing the core loop down.

## Solution

Iteration MVP+1 brings the phone app to practical desktop parity for daily
work, in four layers: (1) correctness fixes — tool-result bodies always
render, projections beyond the title (goal, todos, plan, context pressure,
token usage) are retained by the data layer instead of dropped at parse
time; (2) control parity — a real model + reasoning-effort picker sheet,
slash-command suggestions backed by the skills catalog, and local prompt
presets as composer chips; (3) awareness parity — compact collapsible
goal/todos/plan cards with a plan-review sheet, and a context-pressure
indicator; (4) host-work parity — a file browser-lite over the session's
working directory for tap-to-attach, workspace creation by path in the
session picker, a read-mostly subagents view with interrupt, and
fork/continue/archive session actions. Everything continues to talk to the
unchanged gateway over the existing phone protocol, reusing the generic RPC
passthrough for catalog-style calls rather than adding one-off endpoints all
over the client.

## User Stories

1. As a DSH phone user, I want every tool result in a chat to show its actual result text (or a clearly truncated preview), so that I can verify what the agent did without opening the desktop.
2. As a user, I want tool results that arrive wrapped in a message envelope to be unwrapped and shown, so that no result ever renders as an empty row.
3. As a user, I want error tool results visually distinct from successful ones, so that failures stand out in a long transcript.
4. As a user, I want to open a model picker from the chat screen and see the session's available models by name, so that I can switch models from my phone.
5. As a user, I want the currently selected model highlighted in the picker, so that I know what will run if I send now.
6. As a user, I want to change the reasoning effort (where the session supports it) from the same sheet, so that quick questions and deep work use different settings without a desktop visit.
7. As a user, I want applying a model/effort choice to confirm or fail visibly, so that I never wonder whether the change took effect.
8. As a user, I want the picker to degrade gracefully (show a short "unavailable" message, not crash) if a gateway/host does not support model listing, so that older setups still work.
9. As a user, I want my session's goal shown as a compact card in the chat, so that I can see the objective and phase (active/paused/blocked/complete) at a glance.
10. As a user, I want the session's todo list shown as a compact collapsible card with completion state, so that progress on long tasks is visible from the phone.
11. As a user, I want the session's plan available in a readable sheet, so that I can review and follow the plan the agent is executing.
12. As a user, I want goal/todo/plan cards to update live when the host sends projection changes, so that the phone never shows a stale plan.
13. As a user, I want a context-pressure indicator for the open session, so that I can anticipate compaction before it interrupts my work.
14. As a user, I want token/session usage figures when the host provides them, so that cost and context are not a surprise.
15. As a user, I want these awareness cards collapsed by default or minimally sized, so that they never crowd out the chat itself.
16. As a user, I want assistance data that a host does not provide to simply not appear, so that older gateways produce a clean chat instead of empty placeholders.
17. As a user, I want slash-command suggestions to appear while I type a leading slash, so that I can discover commands without memorizing them.
18. As a user, I want suggestions to include installed skills, so that skill invocations are one tap away.
19. As a user, I want tapping a suggestion to complete the command into the composer (not send it immediately), so that I can still add arguments.
20. As a user, I want prompt presets I define myself to appear as chips above the composer, so that repeated instructions take one tap.
21. As a user, I want to create, edit and delete prompt presets from the app, stored locally on the phone, so that presets follow me without any host-side setup.
22. As a user, I want to browse the open session's host working directory from the phone, so that files already on the host are attachable without uploading them first.
23. As a user, I want tapping a file in that browser to attach it to my next message, so that "look at this log" is a two-tap flow.
24. As a user, I want the browser to show folders I can navigate into and a way back up, so that I can reach files in subdirectories.
25. As a user, I want large or binary files handled sanely by the existing attachment flow (chunked upload/receipt or clear size errors), so that picking a file never hangs the composer.
26. As a user, I want to create a new workspace by typing a path in the session picker, so that starting a project on a new folder needs no desktop.
27. As a user, I want sessions in the list grouped or at least clearly associated with their workspace, so that multi-project work stays navigable.
28. As a user, I want to temporarily unhide subagent sessions in a dedicated view instead of the main list, so that I can audit parallel work without polluting my own list.
29. As a user, I want each subagent's status and parent session visible, so that I can tell what is running for me in the background.
30. As a user, I want to interrupt a subagent from the phone, so that a runaway helper can be stopped immediately.
31. As a user, I want to fork a session from the phone, so that I can branch an experiment without losing the original.
32. As a user, I want to continue/resume a session from the phone where the protocol supports it, so that paused work restarts in one tap.
33. As a user, I want to archive a session from its actions, so that old work leaves the list without deleting history.
34. As a user, I want all of the above to keep working over a flaky connection with the existing reconnect/backoff behavior, so that toggling between networks never wedges a sheet or loses a draft answer.
35. As a user, I want drafts in the composer and in any open picker/sheet to survive the sheet being dismissed by mistake only where that is safe, and never to send anything implicitly, so that no accidental prompts are delivered.
36. As a user, I want every new action to fail with a readable message instead of a crash when the host lacks the capability, so that feature gaps on older gateways are obvious, not fatal.

## Implementation Decisions

- **One seam, confirmed.** The ViewModel currently depends on the concrete
  gateway client. This iteration extracts a gateway-client interface at that
  boundary (the single highest seam); the concrete client remains the only
  production implementation, and tests use a fake implementing the interface.
  No new seams inside composables.
- **Projections are retained, not re-fetched.** Session and history payloads
  already carry a projections object; today only the title is kept and the
  rest is dropped at parse time. The data layer now retains the projections
  values as an opaque structured value alongside the typed fields, with
  typed accessors for goal, todos, plan, context pressure and token usage
  that return "absent" instead of throwing when a host omits them. Live
  `session/projection` frames update the same retained values for the open
  session, so cards stay current without polling.
- **Tool-result rendering uses the data layer's parser.** The chat UI stops
  hand-reading result payloads and consumes the parsed tool-result model
  (which already unwraps message-envelope shapes); the row shows a bounded
  preview and an error style when the result is marked as an error. This is
  a bugfix-level change with a regression test fed the exact envelope shape
  observed live.
- **Model picker is data-driven and defensive.** The models call returns an
  opaque payload today. The picker parses it leniently: a list of models
  (id plus display name when present), the currently selected model when
  reported, and effort options when reported. Unknown shapes fall back to a
  compact raw view instead of an empty sheet. Applying a choice sends the
  corresponding select-model call with a pass-through selection object; the
  sheet closes only on acknowledged success, and errors surface inline.
- **Catalog calls go through one generic passthrough.** Skills listing,
  subagent listing/interrupt, workspace creation, and session
  fork/continue/archive are all expressed as generic RPC calls with
  pass-through payloads, rather than bespoke client methods per feature.
  Their responses are parsed leniently into small UI models; unparseable
  entries are skipped, never fatal.
- **Suggestions and presets are local-first.** Slash suggestions combine the
  host's skills catalog (fetched via the generic passthrough, cached while
  the chat is open) with well-known command names; tapping inserts text into
  the composer. Prompt presets are stored only on-device and rendered as
  chips; they carry no host dependency.
- **File browser-lite is read, list, attach.** The browser lists the session
  working directory (and subfolders) through the existing filesystem
  endpoints; tapping a file enters the existing attachment preparation flow
  (images inline, other files uploaded to a receipt). No upload-by-path,
  rename, delete or mkdir in this iteration.
- **Awareness cards are compact and collapsible.** Goal/todos/plan/context
  render as small cards above the composer area or pinned under the chat
  title, collapsed by default, expanding in place; the full plan opens in a
  sheet. Absent data renders nothing.
- **Everything remains phone-protocol only.** No gateway changes, no new
  server endpoints required beyond what the desktop/web clients already use;
  no binary protocol; no background service or push notifications in this
  iteration.
- **Performance guardrails carry over.** New sheets/cards must not regress
  the streaming path: picker and browser work happens on demand (not at chat
  open), catalog fetches are cached per chat session, and list rendering
  keeps stable keys. Cold-start and per-token recomposition behavior are
  re-checked with a screenshot pass on the physical device.

Interface sketch (from the working MVP prototype; the seam extraction is the
new decision this iteration):

    GatewayApi                      // new interface, extracted from the concrete client
      health() / authProbe()
      listSessions() / listWorkspaces()
      history(...) / prompt(...) / sendCommand(...)
      createSession() / cancelSession() / renameSession()
      listModels() / selectModel(...)
      respondApproval(...) / respondQuestion(...)
      uploadChatFile(...) / attachmentBase64(...)
      realtimeEvents(): Flow<RealtimeFrame>
      callRpc(method, payload)      // catalog passthrough: skills, subagents, workspace.create, fork/continue/archive

    SessionSummary retains projections values (goal/todos/plan/contextPressure/
    tokenUsage) as typed accessors over an opaque retained object.

## Testing Decisions

- Good tests assert external behavior only: given these gateway payloads /
  frames, the resulting UI state is X. No assertions on private helpers,
  widget trees, or call counts beyond "the fake received the expected
  request payload" at the seam.
- Primary seam: the extracted gateway-client interface. A fake implementation
  returns fixture payloads (models shapes incl. an unknown-shape variant,
  projections with and without goal/todos/plan/context, message-wrapped
  tool results, skills catalog, subagent list, filesystem listing) and
  records outbound calls. ViewModel tests cover: picker load/apply/error,
  projection-frame updates to card state, tool-result regression fixture,
  suggestion filtering, preset CRUD against local storage, subagent
  interrupt and session-action passthroughs.
- Prior art: the MVP's parser unit tests (lenient session/event/reasoning/
  attachment parsing) are extended for projections retention and the
  tool-result envelope; the fake-client pattern is new this iteration and
  becomes the standard way ViewModel behavior is tested.
- Device verification: rebuild, install on the physical phone used for the
  MVP live test, and walk the golden path against a real gateway — open the
  live session, check tool-result bodies now render, open the model picker,
  toggle a goal/plan card, attach a host file from the browser-lite, run one
  subagent interrupt if available — with screenshots for each screen. No
  "fastest/best" claims are upgraded from qualitative to benchmarked without
  a device trace.
- Release-build discipline from the MVP spec still applies (R8 before any
  performance judgment).

## Out of Scope

- Multi-profile gateway servers with fastest-server auto-select (deferred to
  a later iteration; single saved connection remains).
- Connection diagnostics/doctor screen beyond what the connect flow already
  reports, feedback submission, and crash-log upload.
- Operations-receipt durable writes (revisit if flaky-network prompt safety
  becomes a problem in practice).
- Android heads-up notifications / foreground-service background approvals;
  in-app cards remain the mechanism.
- Full filesystem management (upload by path, mkdir, rename, delete),
  workbench bind/unbind and drag reorder, plugins center, host schedule,
  insights dashboards beyond the in-chat indicators, teams board editing.
- E2EE relay pairing, binary wire protocol, gateway/server rewrites.
- iOS/HarmonyOS/browser clients; the web client stays the reference fallback.

## Further Notes

- Priority order within this iteration if time-boxed: tool-result fix and
  projections retention first (both are correctness/trust), then the model
  picker, then goal/todos/plan + context cards, then suggestions/presets,
  then browser-lite/workspace-create, then subagents and session extras.
- The desktop parity inventory that feeds this spec already contains
  per-feature evidence (which desktop surface does what, and which gateway
  calls it needs); this spec deliberately does not repeat those citations —
  it records only the resulting phone-side decisions.
- Known risk: host payload shapes for models/skills/subagents vary by host
  version. All new parsing is therefore lenient with a raw fallback, and the
  fake-client fixtures should include at least one shape per known variant
  captured from the web client's own usage.
