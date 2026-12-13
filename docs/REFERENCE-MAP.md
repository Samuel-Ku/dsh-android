# REFERENCE-MAP.md — where things live in the reference gateway

Reference clone: `/home/stealth/Projects/DSH remote/dsh-Remote` (read-only).
Line numbers are from the December 2026 clone — verify by searching the
symbol name before quoting them in new code/spec text.

## gateway.js (single-file gateway, source of packages/plugin/gateway.cjs)

| Area | Anchor |
|---|---|
| Relay settings route (`/relay`) | dispatch ~6056, `serveRelaySettings` ~6376 |
| Relay activation (`activate-file`) | `changeRelayActivation` ~6336 |
| RelayHost config (env overrides) | ~1758 (`DSH_REMOTE_RELAY_STATE`, `DSH_REMOTE_RELAY_ORIGIN`, `DSH_REMOTE_RELAY_CA_FILE`, `DSH_REMOTE_RELAY_E2EE`) |
| RelayHost `status()` fields | ~1149 |
| Device pairing admin (`changeDevice`) | ~1246; HTTP handler `serveRelayDevices` ~6476 (`POST /admin/api/relay/e2ee`, actions `create-device`/`revoke-device`) |
| Enrollment `change()` / `enroll()` | ~1282 / client enroll near the top of the embedded relay client (~274) |
| DeviceStore authorize (header `<id32hex>.<secret43>`) | ~760 |
| E2eeEndpoint request check + header strip | ~830 / ~850 |
| LAN pairing (`LanPairing`, transcript/proofs) | ~2210; HTTP `serveLanPair` ~2364; UDP discovery reply shape near the pairing class |
| Admin LAN pairing window (`POST /admin/api/lan`) | `open()` in the pairing class; requires device-keys enabled + non-loopback host |
| Upstream session list calls | `callUpstreamRemote('session/list', ...)` ~3838/3998/4052 |

## relay/ (broker side, standalone)

| Area | Anchor |
|---|---|
| Tenant resolution by Host header | `broker.cjs` `tenant()` ~304 |
| E2EE/plain upgrade handler + `routeValid()` | `broker.cjs` ~506–548 |
| Registry init/issue/hostname rules | `registry.cjs`: `hostname()` ~9, `Registry.init` ~90, `issueInState` ~55, `enroll()` code regex `dsrp_…` |
| Operator CLI | `relay/admin.cjs`: `init`, `issue --out invite.json`, `list`, `revoke` |
| Broker main (front plain HTTP loopback, optional direct TLS tunnel) | `broker.cjs` main ~630 (`--port`, `--cert/--key`, `--tunnel-port`) |

## Notes learned the hard way (manual QA rounds)

- Two gateway instances against one DSH host cause attach/list conflicts
  ("already connected", hangs) — prefer the live gateway; use an isolated
  instance only for pairing/E2EE-stack tests.
- Enrollment requires an HTTPS origin trusted via `DSH_REMOTE_RELAY_CA_FILE`;
  broker front itself is plain HTTP loopback (nginx terminates TLS in prod),
  so a local TLS-terminating proxy in front of it is the standard test rig.
- The phone needs the broker front's CA trusted for the outer TLS leg:
  debug builds bundle the local test CA (`app/src/debug/res/raw/qa_ca.crt`);
  release builds rely on system trust (publicly-certified broker front).
