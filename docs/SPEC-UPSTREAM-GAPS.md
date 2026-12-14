# Spec: DSH Android — upstream gap features (#13–#19)

Status: ready-for-agent
Origin: `docs/UPSTREAM-GAP-ANALYSIS.md` (2026-12-14, live-verified shapes against
gateway 8788). Execution steps: blueprint `plans/next-work-after-1.3.0.md` S9–S15.
Tickets: #13–#19 (one per slice below).

## Problem Statement

The phone app covers the core DSH loop well — chat, approvals, schedules,
skills, diagnostics, cost meters, boards — but a set of host capabilities that
the gateway already exposes is not reachable from the phone at all. When the
user works from the phone, they cannot:

- mention host files or other sessions in a prompt from the `@` composer
  (only the session's current directory listing is offered);
- rename, remove, or re-order workspaces (workspace registration is create-only);
- see which LLM providers exist on their host, whether they are configured,
  or edit a provider's models/endpoint/key without returning to the desktop;
- browse the plugin market or read a plugin's README/details;
- see host/gateway health detail beyond the app's local probe rows;
- continue on the phone where they left off on another device;
- inspect the context timeline (what was compacted/pruned/injected and when);
- listen to a long assistant reply instead of reading it.

Each missing piece forces a trip to the desktop for tasks that are
minutes-long from the couch, and two of them (`@` mentions, handoff) affect
the core prompt loop every day.

## Solution

Close the verified upstream gaps in seven independent slices, each shippable
alone, all behind the existing gateway seam:

1. **Host-backed `@` resolution** in the composer (files + session mentions),
   with the current directory listing as silent fallback.
2. **Workspace management**: rename, remove registration (impact-confirmed),
   and host-canonical reorder that syncs with the client-local order.
3. **Model settings, read-only slice**: providers with configured/active/
   credential-present state joined from providers + settings + credentials.
4. **Model settings, edit slice** (gated on an explicit boundary decision):
   provider endpoint/models/reasoning edits with revision-checked mutations,
   key set/clear, and model discovery.
5. **Read-only catalogs**: plugin market browser (indexes → list → details →
   README as plain text) plus host/gateway diagnostics rows.
6. **Session-context extras**: cross-device handoff continue-card, and a
   context-detail sheet (compaction/prune/inject/model/mode events).
7. **Read-aloud**: on-device text-to-speech for assistant replies, explicit
   tap only, no host call.

## User Stories

1. As a phone user, I want `@` in the composer to offer files from the host's own file-reference index, so that I can mention a file outside the current directory listing.
2. As a phone user, I want `@` to offer my other sessions as mentions, so that I can reference a previous conversation's findings in a new prompt.
3. As a phone user, I want tapping a session suggestion to insert the host's exact mention format, so that the host resolves the reference the same way the web client does.
4. As a phone user, I want `@` suggestions to keep working from the local directory listing when the host index is unavailable, so that a slow or old host never breaks prompt composition.
5. As a phone user, I want to rename a workspace from the phone, so that its display name matches how I actually refer to the project.
6. As a phone user, I want to remove a workspace registration from the phone with an impact summary first, so that I can clean up stale projects without deleting any files or history.
7. As a phone user, I want workspace order changed on the phone to be the same order the desktop shows, so that both devices agree on grouping.
8. As a phone user, I want to see which LLM providers my host has, so that I know what models are available without opening the desktop.
9. As a phone user, I want each provider row to show whether it is configured and whether its key is set, so that I can spot a broken provider before starting a session.
10. As a phone user, I want to edit a provider's endpoint and model list from the phone, so that adding a model does not require the desktop.
11. As a phone user, I want to set or clear a provider API key from the phone with the key masked and never shown again, so that rotating a key is a one-minute phone task.
12. As a phone user, I want to discover models a provider offers and add the ones I need, so that the model picker stays complete.
13. As a phone user, I want a settings save conflict (the host settings changed under me) to be reported instead of silently overwritten, so that two devices editing settings cannot clobber each other.
14. As a phone user, I want to browse the plugin market from the phone, so that I can see what is available before deciding on the desktop.
15. As a phone user, I want a plugin's details and README on the phone, so that I can judge a plugin without opening a browser.
16. As a phone user, I want plugin README text rendered as plain text only, so that browsing a market listing can never execute remote content.
17. As a phone user, I want the Diagnostics sheet to show host and gateway facts (versions, flavour, reconnect counts, recent events), so that "is it the phone, the gateway, or the host?" is answerable in seconds.
18. As a phone user, I want the sessions home to offer continuing the session I last viewed on another device, so that moving between desktop and phone does not lose my place.
19. As a phone user, I want opening that continue-card to land in the exact session, so that the handoff is one tap.
20. As a phone user, I want the context sheet to show compaction/prune/inject/model events with token deltas, so that I can see why context suddenly shrank.
21. As a phone user, I want stale context detail (the session moved on while I read) to be detected and refreshed or flagged, so that I never trust an outdated timeline.
22. As a phone user, I want to tap an assistant reply and hear it read aloud, so that long reports can be consumed hands-free.
23. As a phone user, I want read-aloud to stop when I switch sessions or background the app, so that audio never leaks into the wrong context.
24. As a phone user, I want read-aloud of a very long reply to be chunked and resumable in order, so that playback does not stall on paragraph boundaries.
25. As a phone user on a relay/E2EE profile, I want all of the above to work unchanged through the pinned transport, so that behaviour does not fork per profile.
26. As a maintainer, I want every new surface to degrade to its current behaviour when the host lacks the capability, so that older hosts keep working.
27. As a phone user, I want to move a conversation to the top of its workspace's order from the phone, so that the order I work in most is the order both devices show (shipped: `workspace.insertSessionBefore` anchored at the current head, web parity).
28. As a phone user, I want a provider-save to also carry the settings `displayName` and the `apiKeyEnv` pin (for llm-pi-ai, set from the provider's key ref when a key is pending and the user layer has none), so that the mutate diff matches the web editor's field set exactly (web parity).
29. As a phone user, I want to nudge a workspace or conversation one position up or down, so that fine ordering does not require repeated move-to-top.

## Implementation Decisions

- **Single seam: the existing GatewayApi.** Every slice adds methods only
  there; there is no new transport, client, or per-feature networking. New
  parsers live in the data layer next to the existing ones and are defensive
  (unknown keys ignored, malformed rows skipped, caps applied) — the shape
  discipline already proven in the BacklogModels pass.
- **Composer `@` resolution.** Host queries are debounced with the existing
  at-token flow and cancelled on query change. File references insert the
  host's path form (directories with a trailing separator); session
  references insert the host-provided mention string verbatim — the client
  never constructs session mentions itself. Either host source failing
  independently falls back to today's directory listing for that source only
  — including an RPC success whose body shape is unusable (not a JSON
  array); a genuine empty JSON array is a successful "nothing here" answer
  and does not fall back (web parity).
- **Workspace management.** Rename validates the title locally (trimmed,
  non-blank, no clash with another workspace's title) before any RPC.
  Removal is registration-only and requires an impact confirmation
  (associated/archived counts) shown before the write. Every write is
  confirm-then-refresh with read-back verification on refresh; failures
  surface and are never blindly retried. Reorder writes go through the
  host's insert-before operations and then re-sync the client-local order
  from the host list (host order is canonical). Shipped scope covers
  workspace move-to-top, conversation move-to-top within its workspace
  (`insertSessionBefore` anchored at the current head), and one-step
  up/down nudges whose anchors are computed from the current host order
  (append = omitted anchor for the second-to-last entry moving down).
- **Model settings — read slice.** Three reads are joined client-side:
  providers, settings namespaces, and credential presence for the referenced
  keys only. Credential values are never requested, displayed, or logged;
  presence booleans only. "Configured" follows the web semantics
  (namespace present and the provider's settings path resolves).
- **Model settings — edit slice (decision gate).** This slice crosses the
  standing admin-writes-desktop-side boundary, so it starts only after the
  boundary decision is recorded in its ticket. If approved: mutations are
  diffs of changed fields only, sent with the namespace revision from the
  read slice; a revision conflict is a hard error shown to the user, never
  an overwrite. The diff covers the web editor's field set in order —
  `baseURL`, `api`, `apiKeyEnv`, `displayName`, `models` (web parity;
  story 28) — including the llm-pi-ai rule that a pending key pins
  `apiKeyEnv` to the provider's key ref when the user layer has none.
  Saves run in phases: `settings.mutate` first, then the credential
  set/unset; if the mutate committed but the credential write fails, the
  snapshot reloads and a partial success is reported distinctly
  ("Settings saved; key could not be saved: …") instead of a total failure.
  Key entry is masked, sent once, and never persisted by the app. Model
  discovery feeds an add-models picker; nothing is added without an
  explicit selection, and discovery never forwards the unsaved key draft
  (it runs with the host's stored credentials; host errors surface as-is).
- **Read-only catalogs.** Plugin market/details/README are GET-only through
  the existing remote-call plumbing; README renders as plain text exactly
  like the skills center (no markup execution). Host/gateway diagnostics
  rows are appended to the existing Diagnostics sheet — no new screen.
- **Handoff.** The pointer is written when *leaving* a session (matching the
  reference semantics: last-viewed session, device label, no content), and
  read when entering the sessions home. Leaving includes switching directly
  from one open session to another, not only closing back to the list.
  Identity prefers the stable per-install clientId when present on both
  sides (two same-model devices must not suppress each other's card) and
  falls back to the device label only when a clientId is absent on either
  side. The continue card shows only for pointers from other installs;
  tapping it opens that session. All failures are silent — the pointer is
  best-effort by design.
- **Context detail.** The sheet checks revision compatibility between the
  fetched detail and the session projection head: mismatch triggers exactly
  one refetch; a still-mismatched detail is shown with a stale warning
  rather than silently trusted. An unknown projection revision cannot
  verify the detail, so it is likewise shown with the stale warning
  (no refetch — a refetch cannot manufacture a missing revision).
- **Read-aloud.** Fully client-side (no host call): explicit tap on a
  finalized assistant reply, paragraph chunking in a pure function, system
  TTS voices/locale, stop conditions on session switch and backgrounding.
- **Strings.** New user-visible strings go through string resources
  (EN default, UK for main surfaces), consistent with the i18n step in the plan.

## Testing Decisions

- Good tests assert external behaviour: parsed payloads from recorded
  gateway shapes, built RPC payloads/diffs, inserted mention text, and
  state transitions — never Compose layout internals. There is no UI-test
  harness in this repo (prior art: SPEC-POLISH testing decisions).
- Prior art to mirror: the data-layer parser tests built from recorded
  gateway bodies (BacklogModelsTest), store round-trip tests, and pure
  reducer tests (attention inbox, session grouping). New parsers, payload
  builders (settings ops diffs, credential presence join), title validation,
  handoff freshness/device comparison, and TTS chunking get tests in that style.
- The single seam under test is the GatewayApi surface: fake implementations
  in tests return recorded shapes; production code paths are unchanged.
- Live verification per slice on a real gateway with screenshots recorded in
  the PR; mutation slices (workspace writes, settings edits) verify on a
  scratch workspace/provider field and restore the original state, following
  the capture-before/restore protocol from the verification step of the plan.
- Regression gate: full unit suite + debug build green (CI) before any merge.

## Out of Scope

- "Always allow this session" from notifications (#S0 upstream spec): the
  host outcome vocabulary has no such value; tracked separately.
- Plugin install/update/remove operations and recovery — execution stays
  desktop-side; this spec covers browsing and preflight diagnostics only.
- A general settings-document editor: only the model-provider slice of host
  settings is in scope; other namespaces remain desktop-edited.
- Gateway admin writes (tokens, device keys, upstream switch, relay admin)
  beyond the explicitly gated credential slice above.
- Host subsystems with no gateway surface (terminal, computer-use,
  browser-use, jobs, forge, im, liveshare, webhook, ssh, mcp, lsp,
  office-kit): unreachable from the phone today; enabling them is upstream
  gateway work, not app work.
- `commands.list`, `schedule.catalog`, `schedule.deliveryLimits`: return
  not-found/empty on the current host — no client work until the host
  implements them.
- Host-side text-to-speech routing: read-aloud is deliberately on-device.

## Further Notes

- All wire shapes in this spec were verified live against gateway 8788 on
  2026-12-14 (providers, settings.describe, fileReferences,
  sessionReferenceResolver, host.describe, /handoff, /diagnostics); the
  recorded shapes live in `docs/UPSTREAM-GAP-ANALYSIS.md`.
- Tickets #13–#19 implement this spec one slice per ticket, in blueprint
  order S9–S15 (post-1.4.0). The edit slice (#16) must not start before its
  boundary decision is recorded.
- Deliberate boundaries from earlier specs still hold: admin writes stay
  desktop-side except the gated credential slice, GenUI echart raw options
  fall back to safe text, and new surfaces degrade gracefully on hosts
  lacking the capability.
