# B25 upstream spec — "always allow this session" approval outcome

Status: proposal, blocked upstream (no host support yet)
Tracking (this repo): the B25 issue linked from `docs/UPSTREAM-GAP-ANALYSIS.md`;
client-side guard already shipped (`approvalOutcomeWire` refuses unknown
outcomes). This document is the canonical proposal to hand to the host owners.

## Problem

Approvals arrive constantly during long sessions. The phone notification and
in-app card offer only **Allow once** / **Reject**. For a trusted session the
user must babysit every tool call, or go to the desktop to widen permissions.
Other remote clients (Happy, Codex mobile) offer a session-scoped
"always approve" choice; the DSH host has no equivalent outcome, so the
mobile client cannot offer it safely.

## Current vocabulary (verified 2026-12-14, reference gateway + web)

Reference anchors: gateway `serveHandoff`/approval passthrough and
`OPERATION_METHODS` in `gateway.js` (dsh-Remote clone, lines ~7626/~7886);
web outcome mapping `allowed-once`/`rejected` in `public/app.js` (~line 5485);
client guard `approvalOutcomeWire` + `HOST_APPROVAL_OUTCOMES` in the app's
`BacklogModels.kt`.

Approval outcomes on the wire today: `allowed-once`, `rejected`,
`cancelled`, `unavailable`. There is no always-allow value in the host, the
gateway, or the web client.

## Proposal

### New outcome

`allowed-session` — allow this approval **and remember the decision for the
rest of the session**, scoped to the same tool (and, where the approval
carries one, the same call signature the host already uses for repeat
matching). Exact semantics are the host's to define; the client needs:

1. The outcome string is added to the host's accepted vocabulary for
   `/api/respond` approval answers (gateway passthrough unchanged).
2. Scope is **per session + per tool**, never global and never cross-session.
3. The decision is revocable: a later Reject (or session end) clears it.
4. Every use is audit-logged like other decisions (approval audit records
   show `allowed-session` distinctly from `allowed-once`).
5. High-risk tools (the host's existing gated categories, e.g. sandbox-escape
   approvals) must NOT be auto-allowed by a remembered decision; they keep
   requiring per-call approval. The host defines this exclusion list.

### Wire shape

No new endpoints. The client sends the same respond payload with
`outcome: "allowed-session"` when — and only when — the user explicitly
taps the always-allow affordance. Unknown-outcome tolerance: older hosts
reject unknown outcomes; the client keeps its guard
(`approvalOutcomeWire`) and only offers the affordance after capability
discovery (below) confirms support.

### Capability discovery

One of (host's choice, in order of preference):
- `host.describe` gains `approvalOutcomes: [...]` listing supported values; or
- health capabilities advertise `approvals.alwaysAllow: true`.

The client offers the affordance only when discovery lists the outcome.

### Client behaviour once supported (this repo, follow-up PR)

- Notification: third action "Always allow" next to Allow once/Reject.
- In-app approval card: third button with the same semantics.
- The action is visually distinct (not the default button) and its first
  use per session is confirmed by the card/notification copy ("for this
  session + tool"), matching the permission-preset gated-confirm pattern.
- Audit journal records `allowed-session` distinctly (already the case for
  the two current outcomes).

## Non-goals

- No global/always-approve-all-tools mode.
- No persistence across sessions or restarts (in-memory host state per session).
- No change to Reject/cancelled/unavailable semantics.

## Acceptance for the future implementation

- Host: outcome accepted, scoped memory works, gated tools still prompt,
  audit shows `allowed-session`, revocation on Reject/session end works.
- Client: affordance appears only after discovery confirms support;
  notification and card both work; audit records distinguish the outcome;
  old hosts degrade to Allow once/Reject with no UI change.
