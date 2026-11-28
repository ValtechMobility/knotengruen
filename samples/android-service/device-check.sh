#!/usr/bin/env bash
# adb-driven on-device checks for the service sample. Usage:
#   device-check.sh <serial> <apk>
# Installs the APK for the current (foreground) user and checks: the service starts and runs the backend flows,
# messages flow host in -> flow -> host out, flows and localfilesystem context survive a service restart and a
# process kill (START_STICKY), backend updates are deployed and flows with unknown types are rejected (D21).
set -euo pipefail
SERIAL=$1
APK=$2
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb -s $SERIAL"
PKG=io.github.valtechmobility.knotengruen.samples.service
SVC=$PKG/io.github.valtechmobility.knotengruen.samples.service.KnotengruenService
USER_ID=$($ADB shell am get-current-user | tr -d '\r')
FLOWS_ASSET="$(dirname "$0")/src/main/assets/backend/flows.json"
fail() { echo "FAIL: $*"; $ADB logcat -d -s KnotengruenService:* Knotengruen:* AndroidRuntime:E | tail -40; exit 1; }
pass() { echo "PASS: $*"; }

# waits up to $2 seconds for a logcat line matching regex $1 (logged after the last mark)
expect_log() {
  local pattern=$1 timeout=${2:-20}
  for _ in $(seq 1 "$timeout"); do
    if $ADB logcat -d -s KnotengruenService:* Knotengruen:* | grep -E -q "$pattern"; then return 0; fi
    sleep 1
  done
  fail "no log line matching /$pattern/"
}
mark() { $ADB logcat -c; }
cmd() { $ADB shell am start-foreground-service --user "$USER_ID" -n $SVC "$@" > /dev/null; }
run_as() { $ADB shell run-as $PKG --user "$USER_ID" "$@"; }
# am stopservice exits with 255 even on success; the log line is checked instead
stop_service() { $ADB shell am stopservice --user "$USER_ID" -n $SVC > /dev/null 2>&1 || true; }
pid() { $ADB shell pidof $PKG | tr -d '\r' || true; }

$ADB uninstall $PKG > /dev/null 2>&1 || true
$ADB install -r -g "$APK" > /dev/null
pass "installed $(basename "$APK") for user $USER_ID"

mark
cmd --es action simulate --ez enabled false
expect_log "deployed backend flows from asset:backend/flows.json"
expect_log "heartbeat .*GMT|heartbeat [0-9]+"
pass "service started, bundled backend flows deployed, inject heartbeat runs"

mark
cmd --es action signal --ef speed 150
expect_log "ALERT overspeed: 150 km/h"
expect_log "telemetry speed=150 previous=$"
cmd --es action signal --ef speed 77.5
expect_log "telemetry speed=77.5 previous=150"
pass "host in -> change/switch/template -> host out; flow context updated"

mark
stop_service
expect_log "service destroyed"
sleep 2
run_as ls files/flows files/flows/context | tr -d '\r' | tr '\n' ' ' | grep -q "flows.json" || fail "flows.json not stored"
run_as cat files/flows/context/f0a1b2c3d4e5f601/flow.json | grep -q '"lastSpeed": 77.5' || fail "context not flushed"
pass "stop: flows.json and context/<flow>/flow.json (lastSpeed 77.5) stored"

mark
cmd --es action simulate --ez enabled false
expect_log "runtime started with stored flows"
expect_log "backend flows unchanged"
cmd --es action signal --ef speed 10
expect_log "telemetry speed=10 previous=77.5"
pass "restart: stored flows and persisted context restored"

mark
sed 's/"v": "120"/"v": "100"/' "$FLOWS_ASSET" | run_as sh -c "'mkdir -p files/backend && cat > files/backend/flows.json'"
cmd --es action sync
expect_log "deployed backend flows from /data/user/$USER_ID/$PKG/files/backend/flows.json"
cmd --es action signal --ef speed 110
expect_log "ALERT overspeed: 110 km/h"
pass "backend update deployed (threshold 100)"

mark
sed 's/"type": "template"/"type": "no-such-node"/' "$FLOWS_ASSET" | run_as sh -c "'cat > files/backend/flows.json'"
cmd --es action sync
expect_log "backend flows rejected: missing node types \[no-such-node\]"
cmd --es action signal --ef speed 105
expect_log "ALERT overspeed: 105 km/h"
pass "flows with unknown types rejected, running flows untouched (D21)"

mark
OLD=$(pid)
# kill the process like a crash would (shell/run-as may not signal app processes); START_STICKY restarts it
$ADB shell am crash --user "$USER_ID" $PKG > /dev/null
for _ in $(seq 1 60); do NEW=$(pid); [ -n "$NEW" ] && [ "$NEW" != "$OLD" ] && break; sleep 1; done
[ -n "$NEW" ] && [ "$NEW" != "$OLD" ] || fail "service not restarted after kill"
expect_log "runtime started with stored flows" 30
cmd --es action simulate --ez enabled false
cmd --es action signal --ef speed 101
expect_log "ALERT overspeed: 101 km/h"
pass "process crashed: START_STICKY restart runs the stored (threshold 100) flows"

stop_service
echo "ALL CHECKS PASSED"
