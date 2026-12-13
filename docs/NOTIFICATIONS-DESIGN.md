# Background notifications — design

Status: new Kotlin package `com.dshandroid.app.notify`, written against the
current codebase APIs (`GatewayClient(baseUrl, token, clientId)`,
`GatewayApi.realtimeEvents()`, `ConfigStore`). Nothing existing was modified;
the manifest/permissions integration is the lead's step (snippet below).

Files:

- `app/src/main/kotlin/com/dshandroid/app/notify/RemoteNotifyService.kt` —
  the single foreground service plus the `NotifyActionReceiver` for the
  notification Allow/Reject actions (same file, by design).
- `app/src/main/kotlin/com/dshandroid/app/notify/NotifyPolicy.kt` — pure,
  Android-free decision logic (no Android imports, JVM-unit-testable).

Features carried over from the original Java receiver: background alerts for
approvals and questions that need an answer, and session-activity alerts
(turn finished / goal completed / error). The peak/off-peak reminder service
is **not** ported: the new client has no cost-meter frames yet, and bolting a
second periodic fetcher back in would defeat the point. If peak reminders
return later, they should ride this service (a frame kind or a slow fetch
inside the same FGS), never a second service.

## What the original did, and what we kept

The original (`RemotePollService`, `PeakReminderService`,
`PendingNotifications`, `TaskNotifications`, `PollBatch`) had two foreground
services. `RemotePollService` long-polled **both** event kinds (`mux` and
`host`, `wait=25000`, `pending=1`) with per-kind `since`/`epoch` cursors
persisted in SharedPreferences, de-duplicated reminders with SHA-256 host
identities and `seen:` tombstones in prefs, resolved a whole batch before
posting anything, and gated task alerts on having observed the session run.
`PeakReminderService` woke every 30 s just to re-check cached rules and
fetched fresh rules every 5 min.

Behaviour we deliberately kept, re-implemented idiomatically:

- **Resolved-before-requested batching.** Each flush first cancels
  tombstones resolved approvals/questions, then posts still-pending ones, so
  a replayed request can never resurrect after its resolution.
- **Observed-run gate for task alerts** (the original's `TaskReminderPolicy`
  idea, simplified): a completion alerts only if this service lifetime saw
  the session start (`turn/start`, `agent/status running=true`,
  `host/session-status running=true`). Run consumption on completion gives
  one alert per run even when several completion signals arrive.
- **Pending replay is a feature, not a bug.** Approvals/questions replayed
  after a reconnect (or a process restart) alert once — that is exactly the
  still-needs-an-answer case. Task completions, by contrast, are suppressed
  on replay and without an observed run.
- **Android 15 dataSync budget.** `onTimeout(startId, type)` stops the
  service cleanly (it is never dispatched before API 35) instead of letting
  the system kill it mid-write.

## What is better, and by how much

| | Original | This package |
|---|---|---|
| Foreground services | 2 (poll + peak), 2 FGS notifications | 1 |
| Background transports | 2 long-polls (mux + host), plus a 30 s handler tick and a 5 min fetch loop in the peak service | 1 merged stream via `GatewayApi.realtimeEvents()` |
| Crypto/hash work per event | SHA-256 of `base+token` and per-request/per-event hashes into prefs on the hot path | `String.hashCode()` (spec-stable, O(len)) for notification ids; identity compared in memory only |
| Notification churn | one `notify()` per event as polled | 750 ms batch window; per-session collapse (worst severity wins); multi-session bursts collapse to one summary; FGS text updated only when it changes |
| Backoff | fixed interval timer (0.5 min default) when long-poll unsupported | 1.5 s·2^n ±20% jitter, cap 60 s; ×3 stretch to a 300 s cap under battery saver; resets on any received frame |

Order-of-magnitude wakeup math (idle, screen off, estimates):

- Original poll fallback: 2 kinds × (25 s server wait + 0.25 s immediate
  re-poll) ≈ 2 requests / 25 s ≈ **6,900 polls/day**, plus the peak
  service's 2,880 local wakeups/day (30 s tick) and 288 rule fetches/day.
- This package on the long-poll fallback: the current
  `GatewayClient.realtimeEvents()` still maintains one channel per kind
  internally (mux + host), so today the saving is the removed peak tick and
  the removed second service, not yet halved polls. **The intended end
  state is mux-only with host folded in at the gateway/client layer**
  (one long-poll ≈ 3,450 polls/day, one socket), at which point this
  service needs no change at all — it consumes the merged `Flow` either way.
  On WebSocket (the normal path) both designs idle on a pinned socket with
  OkHttp ping frames; there is no per-kind HTTP churn at all, which is the
  main battery win vs. the original's poll-everything service.

## Architecture

```
MainActivity (lead wires setAppForeground)
        │
RemoteNotifyService (dataSync FGS, START_STICKY)
  ├─ startCollector: GatewayClient(cfg).realtimeEvents().collect
  │     └─ on stream end: NotifyPolicy.backoffDelayMs (+ power saver)
  ├─ frames Channel ──► processLoop (750 ms coalescing) ──► flush()
  │     pass 1 resolutions (cancel + tombstone)
  │     pass 2 observed-running markers
  │     pass 3 approval/question posts (Allow/Reject actions on approvals)
  │     pass 4 task completions (per-session collapse → summary if >1)
  └─ NotifyActionReceiver (manifest, exported=false)
        └─ GatewayClient.respondApproval(...) → cancel alert on acceptance
```

Public API:

- `RemoteNotifyService.start(context)` / `stop(context)` — idempotent;
  `start` logs instead of throwing when the platform refuses a background
  start (call it from foreground contexts).
- `RemoteNotifyService.isRunning`, `setAppForeground(Boolean)` /
  `isAppForeground()` — the foreground seam for the lead.
- `NotifyPolicy.decide(frame, appInForeground, seen, priorRunObserved)` →
  `Decision`; `shouldNotify(effectiveType, …)` is the string-level core;
  `dedupeKeyOf(frame)`, `notificationId(key)` (stable, hashCode-based,
  reserved ids 1001/1002 for FGS/summary), `backoffDelayMs(attempt,
  random01, powerSaver)`, `kindOf` / `taskSeverity` / `isTaskCompletion`.

Channels: `dsh_notify_foreground` (LOW, the FGS notification),
`dsh_notify_attention` (HIGH, approvals/questions),
`dsh_notify_tasks` (HIGH + vibration, session outcomes). Alerts are
`VISIBILITY_PRIVATE`, `setOnlyAlertOnce`, auto-cancel on tap; taps open
`MainActivity` with `EXTRA_SESSION_ID`/`EXTRA_RPC_ID` for the lead's
deep-link follow-up.

### Stream interplay (important)

The service deliberately does **not** run its own REST long-poll: doing so
next to `realtimeEvents()` would double-socket. The cursor/epoch/reset
machinery stays where it already lives (`PollClient` inside GatewayClient,
used when WS tickets are unsupported). Two consequences to know:

1. Poll cursors are in-memory per `GatewayClient` instance today (the
   original persisted `since`/`epoch`/`seeded` per kind). After process
   death a fresh poll replays from `since=0`; the observed-run gate plus
   replay suppression keep that from re-alerting finished turns, while
   still-pending approvals correctly re-alert once. If poll churn after
   restarts ever shows up in practice, persist cursor+epoch in
   `PollClient` — do not grow a second cursor system in the service.
2. While the app is foregrounded, the UI also collects `realtimeEvents()`
   (its own client), so two socket pairs briefly coexist. Correctness is
   unaffected (foreground suppression + dedupe), but the phase plan below
   hoists one app-scoped shared stream to remove the duplication.

## Manifest snippet for the lead

Paste into `AndroidManifest.xml` (permissions next to the existing ones,
service + receiver inside `<application>`):

```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
```

```xml
<service
    android:name=".notify.RemoteNotifyService"
    android:exported="false"
    android:foregroundServiceType="dataSync" />

<receiver
    android:name=".notify.NotifyActionReceiver"
    android:exported="false">
    <intent-filter>
        <action android:name="com.dshandroid.app.notify.action.APPROVE" />
        <action android:name="com.dshandroid.app.notify.action.REJECT" />
    </intent-filter>
</receiver>
```

(The explicit-component PendingIntents work even without the intent-filter;
the filter documents intent and keeps the actions discoverable.)

## Permission request flow (lead-owned, Activity side)

The service never requests permissions; it checks
`POST_NOTIFICATIONS` (API 33+) and channel importance before posting and
silently skips alerts when denied (the request stays pending server-side).

1. Ask at the moment the user enables background alerts (settings toggle or
   post-connect onboarding), with a one-line rationale first — not at
   cold start and never from the service.
2. Use `ActivityResultContracts.RequestPermission()` (or the Compose
   equivalent); on denial, show the rationale again with a button that
   either re-asks (if still askable) or opens app notification settings.
3. Only call `RemoteNotifyService.start()` after grant (or accept that the
   FGS runs but alerts are suppressed until granted). Re-check on every
   enable tap.

## Battery notes

- dataSync FGS has a cumulative budget on Android 15+ (~6 h/day); when it
  is exhausted the system calls `onTimeout`, we stop cleanly, and nothing
  background can restart a dataSync FGS — alerts resume when the user next
  opens the app (integration should call `start()` on resume if the user
  enabled the receiver). Long-running always-on alerting past that budget
  would need a different FGS type or push; out of scope here.
- Backoff stretches under battery saver; while the screen is on and the app
  foregrounded, consider pausing collection entirely (phase 2 below).
- `START_STICKY` is best-effort: OEM killers and force-stop will still end
  the receiver until the app is opened again. No boot-completed restart:
  dataSync cannot be started from `BOOT_COMPLETED` on modern Android.

## Phase plan

1. **Now (this package):** service + policy + receiver as above; lead adds
   manifest, permission flow, `setAppForeground` wiring, and `start()` on
   enable/resume. Add JVM unit tests for `NotifyPolicy` (decide matrix,
   dedupe keys, id stability, backoff curve incl. power saver).
2. **Shared stream:** hoist `realtimeEvents()` into one app-scoped
   multicast (single `GatewayClient` owned by the application) so UI and
   service never double-socket; service can then pause/right-size
   collection while foregrounded.
3. **Mux fold-in:** when the gateway/client collapses host into the mux
   stream, the background path halves its idle sockets/polls with zero
   service changes. Revisit poll-cursor persistence only if restart churn
   is observed.
4. **Polish (optional):** custom small icon resource, deep-link handling
   for `EXTRA_SESSION_ID` in MainActivity, per-session string labels from
   `session.list` instead of truncated ids, notifications-group summary
   for many simultaneous approvals.

## Risks / open points

- **One-tap Allow:** approvals can be allowed-once straight from the
  notification (the original only opened the app). Receiver is
  `exported=false` with immutable PendingIntents, but confirm product is
  happy with answering without opening the app; dropping the actions is a
  two-line change in `postApproval` if not.
- **GatewayApi extraction in flight:** the service/receiver depend on the
  `GatewayApi` interface type and construct `GatewayClient` in exactly two
  places (`startCollector`, receiver). If the constructor changes, those
  are the only edits needed.
- **dataSync budget:** after the daily budget the receiver is down until
  the app is opened. If always-on alerting becomes a requirement, plan a
  push channel (FCM) or a different FGS type with its own justification.
- **Notification id collisions:** 22-bit hash space; a collision replaces
  the older alert under the same id rather than duplicating — acceptable
  for face-up alerts, noted deliberately vs. the original's per-event
  SHA-256 tags.
- **Task-alert parity:** `host/session-status running=false` alone does not
  alert (only session-event completions do); gateways that emit lifecycle
  only on the host stream would miss a "finished" alert until `turn/end`.
  The observed-running state is still fed from host frames, so widening
  this later is a `completionOf` change, not a redesign.
- **Foreground approvals still alert** (by policy choice): if the lead
  prefers total foreground silence, flip the approval/question branch in
  `NotifyPolicy.shouldNotify` — tests should pin whichever behaviour ships.
