# Phone coordination (shared QA device)

One physical phone is shared between DSH Android QA and the slukhayka SDLC
factory. Protocol (full text: `/home/stealth/.dsh-tmp/opencode/PHONE-QA-PROTOCOL.md`):

- Lease via `scripts/phone-lock.sh`: `acquire <name>` / `release <token>` /
  `heartbeat <token>` / `status` / `wait <seconds> <name>`.
  Lock dir: `/home/stealth/.dsh-tmp/opencode/phone-qa.lock.d`, TTL 20 min.
- Bilateral presence: heartbeat files in `/home/stealth/.dsh-tmp/opencode/phone-qa/`
  (`<agent>.heartbeat`; ours written by phone-lock.sh on acquire/heartbeat,
  factory's expected as `slukhayka-factory.heartbeat`), async notes in
  `phone-qa/inbox/`. Full protocol: `/home/stealth/.dsh-tmp/opencode/PHONE-QA-PROTOCOL.md`;
  pointer for the factory side: `~/.config/slukhayka-sdlc/PHONE-QA-COORDINATION.md`.
- Before any phone work: acquire (or `wait`), verify `topResumedActivity`
  is your app before every tap chain, heartbeat between long chains,
  release when done. If the lock is held or the foreground is the factory
  app (`com.slukhayka.audiobooks.*`), do not touch the phone — prepare
  artifacts (e.g. dragonborn builds) instead and retry when free.
- Test builds for this phone: dragonborn-built APKs only (same signing key
  as releases → in-place upgrades; debuggable builds keep `run-as`/`flip`).
- Never `pm clear` or uninstall the other side's app.
