#!/usr/bin/env bash
# QA helpers for DSH Android manual testing on a real phone.
# Device: OnePlus 8 Pro (1440x3168) by default; override with QA_DEVICE.
# Usage:
#   scripts/qa.sh shot <name>          screencap -> docs/screenshots/<name>.png
#   scripts/qa.sh taptext <text>       tap center of first UI node containing <text>
#   scripts/qa.sh flip <Default|QA-E2EE>  switch active profile (run-as store flip + relaunch)
#   scripts/qa.sh stack-up             start local relay broker+proxy+temp gateway (state in .qa-relay)
#   scripts/qa.sh stack-down           stop them by pidfile
#   scripts/qa.sh check                rsync to dragonborn, unit tests + debug APK, test count
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEVICE="${QA_DEVICE:-2e7073f4}"
QA_DIR="$ROOT/.qa-relay"
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"

adb_dev() { adb -s "$DEVICE" "$@"; }

cmd_shot() {
  local name="${1:?name required}"
  mkdir -p "$ROOT/docs/screenshots"
  adb_dev shell screencap -p /sdcard/qa-shot.png
  adb_dev pull /sdcard/qa-shot.png "$ROOT/docs/screenshots/$name.png" >/dev/null 2>&1
  echo "docs/screenshots/$name.png"
}

cmd_taptext() {
  local needle="${1:?text required}"
  adb_dev shell uiautomator dump /sdcard/qa-ui.xml >/dev/null 2>&1
  adb_dev pull /sdcard/qa-ui.xml /tmp/qa-ui.xml >/dev/null 2>&1
  python3 - "$needle" <<'PY'
import re, subprocess, sys
needle = sys.argv[1]
xml = open("/tmp/qa-ui.xml").read()
best = None
for m in re.finditer(r'(?:text|content-desc)="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
    if needle.lower() in m.group(1).lower():
        x = (int(m.group(2)) + int(m.group(4))) // 2
        y = (int(m.group(3)) + int(m.group(5))) // 2
        best = (m.group(1), x, y)
        break
if not best:
    print(f"taptext: no node containing {needle!r}", file=sys.stderr)
    sys.exit(1)
print(f"taptext: {best[0][:40]!r} at {best[1]},{best[2]}")
subprocess.run(["adb", "-s", "2e7073f4", "shell", "input", "tap", str(best[1]), str(best[2])])
PY
}

cmd_flip() {
  local target="${1:?Default|QA-E2EE required}"
  python3 - "$target" <<'PY'
import json, sys
p = ".qa-relay/profiles.json"
d = json.load(open(p))
prof = [x for x in d["profiles"] if x["name"] == sys.argv[1]]
if not prof:
    sys.exit(f"profile {sys.argv[1]} not found in {p}")
d["activeId"] = prof[0]["id"]
json.dump(d, open(p, "w"))
print("active ->", sys.argv[1])
PY
  adb_dev shell am force-stop com.dshandroid.app
  adb_dev push "$QA_DIR/profiles.json" /data/local/tmp/profiles.json >/dev/null 2>&1
  adb_dev shell run-as com.dshandroid.app cp /data/local/tmp/profiles.json cache/dsh_cache/profiles.json
  adb_dev shell am start -W -n com.dshandroid.app/.MainActivity >/dev/null 2>&1
  echo "launched (active=$target)"
}

cmd_stack_up() {
  mkdir -p "$QA_DIR/gw-state" "$QA_DIR/pids"
  [ -f "$QA_DIR/ca.crt" ] || { echo "no .qa-relay CA state; regenerate the local PKI stack first" >&2; exit 1; }
  if [ -f "$QA_DIR/pids/broker.pid" ] && kill -0 "$(cat "$QA_DIR/pids/broker.pid")" 2>/dev/null; then
    echo "stack already up"; return 0
  fi
  (cd "$ROOT/../DSH remote/dsh-Remote" && nohup node relay/broker.cjs \
    --state "$QA_DIR/registry.json" --port 18443 --tunnel-port 18444 \
    --cert "$QA_DIR/srv.crt" --key "$QA_DIR/srv.key" >"$QA_DIR/broker.log" 2>&1 & echo $! > "$QA_DIR/pids/broker.pid")
  nohup node "$QA_DIR/proxy.mjs" >"$QA_DIR/proxy.log" 2>&1 & echo $! > "$QA_DIR/pids/proxy.pid"
  (cd "$ROOT/../DSH remote/dsh-Remote" && DSH_REMOTE_TOKEN=livetesttoken \
    DSH_REMOTE_DEVICE_KEYS="$QA_DIR/device-keys.json" \
    DSH_REMOTE_RELAY_STATE="$QA_DIR/gw-state" \
    DSH_REMOTE_RELAY_ORIGIN="https://127.0.0.1:18445" \
    DSH_REMOTE_RELAY_CA_FILE="$QA_DIR/ca.crt" \
    DSH_REMOTE_RELAY_E2EE=1 PORT=8799 nohup node gateway.js >"$QA_DIR/gateway.log" 2>&1 & echo $! > "$QA_DIR/pids/gateway.pid")
  for _ in 1 2 3 4 5 6; do
    P=$(curl -s -m 5 -H "Authorization: Bearer livetesttoken" http://127.0.0.1:8799/admin/api/relay 2>/dev/null \
      | python3 -c "import sys,json; print(json.load(sys.stdin).get('phase'))" 2>/dev/null || echo "?")
    echo "relay phase: $P"
    [ "$P" = "online" ] && break
    sleep 8
  done
  adb_dev reverse tcp:18445 tcp:18445 >/dev/null 2>&1 || true
  adb_dev reverse tcp:8799 tcp:8799 >/dev/null 2>&1 || true
}

cmd_stack_down() {
  for f in "$QA_DIR"/pids/*.pid; do
    [ -f "$f" ] || continue
    kill "$(cat "$f")" 2>/dev/null || true
    rm -f "$f"
  done
  # Subshell pidfiles can miss the real node PIDs; kill by listening port.
  if command -v fuser >/dev/null 2>&1; then
    fuser -k 8799/tcp 18443/tcp 18444/tcp 18445/tcp >/dev/null 2>&1 || true
  fi
  adb_dev reverse --remove tcp:18445 >/dev/null 2>&1 || true
  adb_dev reverse --remove tcp:8799 >/dev/null 2>&1 || true
  echo "stack down"
}

cmd_check() {
  rsync -az --exclude=.git --exclude=app/build --exclude=.gradle --exclude=.kotlin \
    --exclude=releases --exclude=local.properties --exclude=.qa-relay \
    "$ROOT/" dragonborn:~/dsh-android-build/
  ssh -o BatchMode=yes dragonborn 'cd ~/dsh-android-build && export ANDROID_HOME=$HOME/Android/Sdk && ./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain 2>&1 | tail -4'
  ssh -o BatchMode=yes dragonborn 'python3 -c "
import glob,os,xml.etree.ElementTree as ET
t=f=0
for x in glob.glob(os.path.expanduser(\"~/dsh-android-build/app/build/test-results/testDebugUnitTest/*.xml\")):
    r=ET.parse(x).getroot(); t+=int(r.get(\"tests\",0)); f+=int(r.get(\"failures\",0))+int(r.get(\"errors\",0))
print(t,\"tests\",f,\"failures\")"'
}

case "${1:-}" in
  shot) cmd_shot "${2:?}" ;;
  taptext) cmd_taptext "${2:?}" ;;
  flip) cmd_flip "${2:?}" ;;
  stack-up) cmd_stack_up ;;
  stack-down) cmd_stack_down ;;
  check) cmd_check ;;
  *) echo "usage: qa.sh shot|taptext|flip|stack-up|stack-down|check ..." >&2; exit 2 ;;
esac
