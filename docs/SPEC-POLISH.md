# Spec: DSH Android — composer & diagnostics polish (backlog B1, B2, B6, B14, B15, B22)

Status: ready-for-agent
Predecessor: MVP+1 spec (desktop parity, shipped). Source of gaps:
`docs/IMPLEMENTATION-BACKLOG.md` (parity verification pass, 2026-12-13).

## Problem Statement

The phone app is functionally at parity for the core loop, but daily
friction remains in two surfaces. In the composer: Enter always inserts a
newline and there is no way to send immediately (the web client offers
enter-to-send and a long-press "jump the queue" steer send); a prompt sent
while the agent is busy always queues, even when the user wants to steer
the running turn right now. Tool-call rows cannot be hidden, so long
sessions become walls of calls the user has to scroll through to find the
actual answer text. In diagnostics: the sheet is read-only rows — there is
no way to verify that notifications actually arrive (send a test), no view
of gateway crash logs when something died server-side, and no visibility
into whether/when the session's context will be compacted, except guessing
from the context meter. Slash commands sent through `/remote/api/command`
are fire-and-forget: the user never learns whether the command finished,
failed, or was rejected.

## Solution

A small polish iteration across composer and diagnostics, reusing existing
seams only:

1. **Composer send modes.** A settings toggle "Enter sends" (IME action
   button sends when on, newline when off — default off, matching current
   behavior). Long-pressing the Send button sends the next prompt in
   *steer* mode instead of *queue* mode, with a brief visual affordance
   (button label/icon change while pressed or a hint caption) so the
   gesture is discoverable; a single tap always queues as today.
2. **Hide tool calls toggle.** A chat-menu/settings switch that filters
   tool-call/result rows out of the message list (text, reasoning, cards,
   questions and approvals stay visible). Persisted locally.
3. **Diagnostics completion.** Diagnostics sheet gains: (a) a "Send test
   notification" action that posts a real notification through the same
   foreground-service path as approval/question alerts; (b) a crash-logs
   section listing entries from `GET /crash-logs` with expandable detail;
   (c) a compaction status line for the open session (from
   `session.getCompactionStatus`) shown in the context area — e.g.
   "compaction: scheduled in N steps / done at … / none".
4. **Slash command completion.** After submitting a `/remote/api/command`,
   poll its command-status until a terminal state (bounded attempts with
   backoff) and surface the outcome as a system entry in the chat
   (accepted/completed/failed + server message), instead of silent
   fire-and-forget. Polling stops on terminal state, timeout, or session
   switch; it never re-submits the command.

All items are independent; any subset ships value alone.

## User Stories

1. As a phone user, I want Enter to send when I enable it in settings, so that short prompts go out without tapping Send.
2. As a phone user, I want Enter to keep inserting a newline by default, so that multi-line prompts are not accidentally truncated.
3. As a phone user, I want a long-press on Send to steer the running turn immediately, so that I can redirect the agent without waiting for the queue.
4. As a phone user, I want the steer gesture to be discoverable (hint/label), so that I remember it exists without reading docs.
5. As a phone user, I want queued sends to remain the default tap behavior, so that nothing changes for users who never long-press.
6. As a phone user, I want to hide tool-call rows with one toggle, so that I can read answers and reasoning without wading through calls.
7. As a phone user, I want hidden tool calls to reappear instantly when I toggle back, so that hiding is a view filter, not a deletion.
8. As a phone user, I want approvals/questions/cards to stay visible even with tool calls hidden, so that hiding never hides things needing my reply.
9. As a phone user, I want a "Send test notification" button in Diagnostics, so that I can verify notification delivery end-to-end (permission, channel, FGS) in seconds.
10. As a phone user, I want the test notification to be clearly labeled as a test, so that I never confuse it with a real approval alert.
11. As a phone user, I want to see recent gateway crash logs in Diagnostics, so that I can tell a server crash from a network problem and copy details into a report.
12. As a phone user, I want each crash entry expandable for its message/stack, so that the one-line summary is enough for triage.
13. As a phone user, I want to see compaction status for the current session, so that I know whether the agent is about to compress context and lose detail.
14. As a phone user, I want slash commands to report completion or failure in the chat, so that I am not guessing whether `/compact` or `/goal` actually ran.
15. As a phone user, I want command-status polling to stop by itself, so that a stuck command does not drain battery or spam the gateway.
16. As a phone user, I want a failed command-status check to never re-send the command, so that side-effecting commands cannot run twice.
17. As a phone user on a relay/E2EE profile, I want all of the above to work through the pinned transport unchanged, so that polish does not fork behavior per profile.
18. As a user who just switched profiles, I want composer/diagnostics prefs to be local device settings (not per-session), so that they follow me across hosts.

## Implementation Decisions

- **Single existing seam: `GatewayApi`.** New surface is added only there
  (command-status read, crash-logs read); compaction status rides the
  existing generic RPC passthrough. No new transport, no new client
  objects — everything flows through the same client construction
  (plain, relay/E2EE) as the rest of the app.
- **Preferences are local, in the established prefs-store pattern**
  (the same JSON-file store family as notification prefs): enter-to-send
  and hide-tools are device-local booleans with today's behavior as
  defaults (enter=newline, tools visible).
- **Send modes:** tap = `queue` (unchanged); long-press = `steer` for that
  one send only. The mode parameter already exists on the prompt path;
  the VM passes it per-send rather than as a sticky setting.
- **Filtering is view-layer only:** hidden tool rows are filtered at list
  composition from the same event stream; cache, history paging and
  realtime handling are untouched, so toggling is instant and lossless.
- **Diagnostics additions reuse the existing Diagnostics sheet** and its
  row model; crash-logs entries parse defensively (missing fields render
  as placeholders, never crash the sheet).
- **Command-status polling is bounded** (fixed attempt budget with
  backoff, stops on terminal state or when leaving the session) and is
  read-only — it can never re-submit a command.
- **Test notification** goes through the same notification builder/channel
  as approval alerts but with test copy and no actions; it does not depend
  on notification approval/question prefs being enabled, and says so in
  its caption ("checks permission + channel + service delivery").

## Testing Decisions

- Good tests here assert **external behavior**: parsed payloads from
  recorded gateway shapes, persisted preference round-trips, and polling
  state transitions — not Compose layout internals.
- New unit tests alongside the existing JVM suites:
  - crash-logs payload parsing (entries, missing fields, malformed rows)
    following the existing parser-test pattern (`ModelsTest` style);
  - prefs round-trip for the new toggles (store-test pattern);
  - command-status terminal-state mapping (pure function over status
    payloads: pending/running/completed/failed/unknown → stop or retry).
- Seam discipline: tests hit the same seams the app uses (`GatewayApi`
  parsers, prefs stores, status mapping) — no new test-only production
  hooks. There is no UI-test harness in this repo; acceptance for the
  gesture/filter/notification items is manual verification on device
  (long-press steer visible effect, hidden rows toggle, test notification
  arrives, command outcome entry appears), recorded in the PR description
  with screenshots.
- Regression gate: full unit suite + debug build green before merge
  (CI runs this on every push).

## Out of Scope

- Attention inbox home (backlog B5), session export (B3), permission
  presets selector (B4), doctor AI flow (B10), task/teams boards (B12),
  workbench bind/reorder (B17), turn-diff decision actions (B19) — each
  gets its own spec/issue.
- Changing prompt queue semantics on the host, or adding new host RPCs.
- Per-profile composer prefs (device-local is the decision above).
- "Always allow" notification choice (B25) — blocked upstream, no such
  host outcome exists.

## Further Notes

- This bundle is the P1 slice of `docs/IMPLEMENTATION-BACKLOG.md`
  (B1, B2, B6, B14, B15, B22); the backlog remains the source of truth
  for the remaining items and their evidence.
- The web client's long-press semantics ("插队" = jump the queue/steer)
  are the reference behavior; if the host treats `steer` differently for
  idle sessions, the gesture degrades to a normal send — acceptable.
- Diagnostics crash-logs and compaction status are read-only; no new
  admin-write surface is introduced by this spec (admin writes remain
  desktop-side per the standing boundary).

Published to the issue tracker: https://github.com/Samuel-Ku/dsh-android/issues/5 (label: `ready-for-agent`).
