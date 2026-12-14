# DSH Android — Best Android App for DeepSeek Harness | Fastest DSH Android App

**The best Android app for DeepSeek Harness (DSH) — the fastest DSH Android app:**
a native *Kotlin + Jetpack Compose* remote console for DeepSeek Harness sessions,
built for instant streaming chat, low battery use and zero WebView overhead.

> Keywords: DeepSeek Harness Android app · DSH Android · best Android app for
> DeepSeek Harness · fastest DSH Android app · DSH remote control · DeepSeek
> Harness mobile client · control AI coding sessions from Android · DSH Remote
> Android native alternative

It replaces the Capacitor/WebView shell of the original `dsh-Remote` project:
no Chromium renderer, no 56-script web bundle, no `innerHTML` re-renders.
The app talks to the **existing** `gateway.js` (port 8787 on your PC) over its
dotted RPC protocol (`/api/session.list`, `/api/session.history`,
`/api/session.prompt`, `/api/respond`, `/api/events.mux|host`, long-poll
fallback `/api/events.poll`), so no gateway changes are required.

## Status (v1.2.0)

Shipped and live-verified against a real gateway on a physical phone:
connect/onboarding, QR + Wi-Fi discovery with ECDH pairing, multi-profile
gateways with probe/auto-select, sessions (search, pin/archive, presets),
streaming chat with reasoning/tool rows/cost meter, model+effort picker,
goal/todos/plan/context cards, questions & approvals (in-app + background
notifications with Allow/Reject actions), file attach/inbox/browser,
turn-diff viewer, skills center, announcements with poll forms,
host schedules (full CRUD + delivery history), offline cache + outbox,
operations receipts, peak reminders, E2EE relay profiles (persistent
pinned-TLS transport), diagnostics with shareable report, voice input,
screenshot markup, EN + UK main-surface strings. 175 unit tests.
Post-1.2.0 (unreleased): composer/diagnostics polish plus the full
`IMPLEMENTATION-BACKLOG.md` B3–B25 slice — session export, permission
presets, attention inbox + hosts overview, update check, prompt-queue
editor, feedback form, AI doctor, session notes, task/teams boards,
approval AI summaries, fs mkdir/preview, workbench, turn-diff fork/revert-ask,
per-session cost insights, session-file downloads, plugins preflight
diagnostics and the edge-swipe drawer (240 unit tests). B25 ("always allow"
from a notification) stays blocked upstream: the host outcome vocabulary has
no such value, and the client now refuses to send unknown outcomes.

E2EE was verified end-to-end against a locally deployed broker with a
test CA: registry invite issuance, gateway enrollment over HTTPS, tunnel
online, per-device pairing record creation, outer Upgrade 101, inner
TLS 1.3 with pinned certificate fingerprint, X-DSH-Relay-Device
authorization, and an inner HTTP 200 from the gateway. Exercising it
from the phone needs a broker front with a publicly trusted certificate
(the production nginx deployment), which is operations setup. Deliberate boundaries: gateway
**admin write actions stay desktop-side**
(phone is read/probe + chat operations only, by security design);
announcement version gating matches the host rules; GenUI `echart` raw
option objects fall back to a safe text rendering; full i18n of every
sheet string is a long-tail follow-up (EN default, UK main surfaces).

## MVP features

- Connect screen: gateway URL + token, health + auth probe before saving
- Session list (title from `projections.values.title`, running indicator, timestamps)
- Chat: paged history (60 msgs, load older), streaming assistant messages,
  live **reasoning** panel (full-baseline frames + legacy `assistant/chunk` deltas),
  tool call/result rows, markdown with code fences
- Composer: text, images inline (base64), files via `/fs/upload` receipts,
  slash commands diverted to `/remote/api/command`, never auto-retried prompts
- Pending **questions** (single/multi-select + custom text) and **approvals**
  (allow-once / reject) cards answered via `/api/respond`
- Session actions: new session (workspace picker), rename, cancel turn, models view

## Implementation principles

- **Features come from everywhere, code is ours.** Functionality is taken
  from DSH Remote (web, desktop and the old Android app) and — in later
  phases — from the best other agent-harness clients, but everything is
  re-implemented from scratch in idiomatic Kotlin/Jetpack Compose, never
  transliterated from the original JavaScript/Java. Only the gateway wire
  protocol stays compatible.
- **Better than the original, measurably:** every ported feature must beat
  its reference on frame time, battery/radio wakeups, or UX clarity — or
  justify why it cannot. See `docs/FULL-PARITY.md` (per-feature "our way"
  notes) and `docs/SPEC-MVP1.md`.

## Performance notes (why native)

The WebView client spent its time re-rendering the whole history per streaming
delta, full-list `innerHTML` rebuilds, pure-JS SHA-256 on the main thread and
15–30 s idle polling. DSH Android instead:

- `LazyColumn` with stable `seq` keys — only the live row recomposes during streaming
- One merged realtime flow (WS mux+host, exp-backoff, long-poll fallback),
  no JS timers, no busy-poll bridge
- Native OkHttp keep-alive + single gateway process, no per-request TLS tunnels
- Bitmap decode memoized per image; no base64-in-DOM copies

See `docs/DESKTOP-PARITY.md` for the desktop-feature inventory and roadmap
(including which desktop-only features are ported and which are skipped on phone).

## Build

Requires JDK 17+ and Android SDK platform 36.

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Then install with `adb install -r app-debug.apk` (updates the installed
`com.dshandroid.app` in place) or open the project in Android Studio.

## Security notes

- The token is stored in private app preferences on-device (MVP). LAN gateways
  are usually `http://` — `usesCleartextTraffic` is enabled for that reason;
  prefer Tailscale/HTTPS or the E2EE relay path for untrusted networks.
- E2EE relay pairing (the Java `E2eeProxy` double-TLS tunnel in the old APK)
  is **not** in this MVP; direct/Tailscale gateway access is the v1 path.
