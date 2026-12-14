#!/usr/bin/env bash
# Shared phone-QA coordination lock (DSH Android QA <-> slukhayka SDLC factory).
#
# Protocol (see docs/PHONE-COORDINATION.md):
#   phone-lock.sh acquire <agent-name>   -> prints token, exit 0 (held) / 75 (busy)
#   phone-lock.sh release <token>        -> releases if token matches
#   phone-lock.sh heartbeat <token>      -> refresh timestamp (call between long chains)
#   phone-lock.sh status                 -> owner/ts/age + FREE/BUSY heuristics
#   phone-lock.sh wait <seconds> <name>  -> poll until FREE+acquired or timeout (exit 75)
#
# Lock is a mkdir-based lease in a shared tmp dir both agents can reach.
# Stale after PHONE_LOCK_TTL_SEC (default 1200s = 20 min without heartbeat).
set -u

LOCK_DIR="${PHONE_QA_LOCK_DIR:-/home/stealth/.dsh-tmp/opencode/phone-qa.lock.d}"
OWNER_FILE="$LOCK_DIR/owner.txt"
HEARTBEAT_DIR="${PHONE_QA_DIR:-/home/stealth/.dsh-tmp/opencode/phone-qa}"
# This side's identity for heartbeat files (factory side: slukhayka-factory).
AGENT="${PHONE_AGENT:-dsh-android-qa}"
TTL="${PHONE_LOCK_TTL_SEC:-1200}"
DEVICE_SERIAL="${QA_DEVICE:-2e7073f4}"
ADB="${ADB:-adb -s $DEVICE_SERIAL}"

now_s() { date +%s; }

read_owner() {
  [ -f "$OWNER_FILE" ] || return 1
  local token ts name
  token=$(sed -n '1p' "$OWNER_FILE")
  ts=$(sed -n '2p' "$OWNER_FILE")
  name=$(sed -n '3p' "$OWNER_FILE")
  echo "$token $ts $name"
}

is_stale() {
  local ts="$1" now
  now=$(datetime_now)
  [ $(( now - ts )) -gt "$TTL" ]
}

datetime_now() { date +%s; }

write_heartbeat() {
  # Bilateral presence signal in the shared tmp dir (factory drops
  # slukhayka-factory.heartbeat the same way). Token + epoch + note.
  mkdir -p "$HEARTBEAT_DIR" 2>/dev/null || true
  printf '%s\n%s\n%s\n' "${1:-}" "$(now_s)" "${2:-}" > "$HEARTBEAT_DIR/$AGENT.heartbeat" 2>/dev/null || true
}

clear_heartbeat() {
  rm -f "$HEARTBEAT_DIR/$AGENT.heartbeat" 2>/dev/null || true
}

try_acquire() {
  local name="${1:-unknown}" token ts existing_ts
  token="${name}-$$-$(date +%s)-${RANDOM}"
  if mkdir "$LOCK_DIR" 2>/dev/null; then
    ts=$(now_s)
    printf '%s\n%s\n%s\n' "$token" "$ts" "$name" > "$OWNER_FILE"
    write_heartbeat "$token" "acquired by $name"
    echo "$token"
    return 0
  fi
  # Lock exists: steal only when stale.
  local owner
  owner=$(read_owner) || return 75
  existing_ts=$(echo "$owner" | awk '{print $2}')
  if [ -n "$existing_ts" ] && is_stale "$existing_ts"; then
    rm -rf "$LOCK_DIR"
    if mkdir "$LOCK_DIR" 2>/dev/null; then
      ts=$(now_s)
      printf '%s\n%s\n%s\n' "$token" "$ts" "$name" > "$OWNER_FILE"
      write_heartbeat "$token" "acquired by $name (stole stale lock)"
      echo "$token"
      return 0
    fi
  fi
  return 75
}

cmd_status() {
  local owner token ts name age
  owner=$(read_owner) || true
  if [ -z "${owner:-}" ]; then
    echo "FREE (no lock)"
  else
    token=$(echo "$owner" | awk '{print $1}')
    ts=$(echo "$owner" | awk '{print $2}')
    name=$(echo "$owner" | awk '{print $3}')
    age=$(( $(now_s) - ts ))
    if [ "$age" -gt "$TTL" ]; then
      echo "STALE lock owner=$name age=${age}s (stealable)"
    else
      echo "BUSY lock owner=$name age=${age}s"
    fi
  fi
  # Heuristic signals (advisory, not authoritative):
  local fg
  fg=$($ADB shell dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity || true)
  case "$fg" in
    *com.slukhayka.audiobooks*) echo "SIGNAL factory-foreground: $fg" ;;
    *com.dshandroid.app*) echo "SIGNAL dsh-android-foreground" ;;
    *) echo "SIGNAL other-foreground: $fg" ;;
  esac
  if pgrep -f "sdlc.py exec-action" >/dev/null 2>&1; then
    echo "SIGNAL factory exec-action running"
  fi
  # Bilateral heartbeat files written by either side.
  if [ -d "$HEARTBEAT_DIR" ]; then
    local hb hb_ts hb_age
    for hb in "$HEARTBEAT_DIR"/*.heartbeat; do
      [ -f "$hb" ] || continue
      hb_ts=$(sed -n '2p' "$hb" 2>/dev/null)
      if [ -n "$hb_ts" ]; then
        hb_age=$(( $(now_s) - hb_ts ))
        echo "HEARTBEAT $(basename "$hb" .heartbeat) age=${hb_age}s note=$(sed -n '3p' "$hb" 2>/dev/null)"
      fi
    done
  fi
}

case "${1:-status}" in
  acquire)
    try_acquire "${2:-unknown}"
    ;;
  release)
    want="${2:-}"
    owner=$(read_owner) || exit 1
    token=$(echo "$owner" | awk '{print $1}')
    if [ "$token" = "$want" ]; then
      rm -rf "$LOCK_DIR"
      clear_heartbeat
      echo "released"
    else
      echo "release refused: token mismatch" >&2
      exit 1
    fi
    ;;
  heartbeat)
    want="${2:-}"
    owner=$(read_owner) || exit 1
    token=$(echo "$owner" | awk '{print $1}')
    name=$(echo "$owner" | awk '{print $3}')
    if [ "$token" = "$want" ]; then
      printf '%s\n%s\n%s\n' "$token" "$(now_s)" "$name" > "$OWNER_FILE"
      write_heartbeat "$token" "holding ($name)"
      echo "heartbeat ok"
    else
      echo "heartbeat refused: token mismatch" >&2
      exit 1
    fi
    ;;
  status)
    cmd_status
    ;;
  wait)
    budget="${2:-480}"; name="${3:-unknown}"; waited=0
    while true; do
      if token=$(try_acquire "$name"); then
        echo "$token"
        exit 0
      fi
      if [ "$waited" -ge "$budget" ]; then
        echo "wait timeout after ${waited}s" >&2
        exit 75
      fi
      sleep 15
      waited=$((waited + 15))
    done
    ;;
  *)
    echo "usage: phone-lock.sh acquire|release|heartbeat <token> | status | wait <seconds> <name>" >&2
    exit 2
    ;;
esac
