#!/usr/bin/env bash
# adb-driven on-device checks for the editor demo. Usage:
#   device-check.sh <serial> <apk> [host port, default 18833]
# Installs the APK for the current (foreground) user, launches it, forwards a host port to the editor server
# (127.0.0.1:1880 on the device) and checks: editor page, /settings, a node HTML, an icon, a deploy over /flows whose
# effect shows up in logcat (inject -> host out 'demo'), and that the flows survive an app restart (FileFlowStorage).
set -euo pipefail
SERIAL=$1
APK=$2
PORT=${3:-18833}
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb -s $SERIAL"
PKG=io.github.valtechmobility.knotengruen.samples.demo
ACT=$PKG/io.github.valtechmobility.knotengruen.samples.demo.MainActivity
BASE=http://127.0.0.1:$PORT
USER_ID=$($ADB shell am get-current-user | tr -d '\r')
fail() { echo "FAIL: $*"; $ADB logcat -d -s KnotengruenDemo:* Knotengruen:* AndroidRuntime:E | tail -40; exit 1; }
pass() { echo "PASS: $*"; }
expect_log() {
  local pattern=$1 timeout=${2:-30}
  for _ in $(seq 1 "$timeout"); do
    if $ADB logcat -d -s KnotengruenDemo:* Knotengruen:* | grep -E "$pattern" > /dev/null; then return 0; fi
    sleep 1
  done
  fail "no log line matching /$pattern/"
}
# status code of GET $1; extra curl args follow
status() { local path=$1; shift; curl -s -o /dev/null -w '%{http_code}' "$@" "$BASE$path"; }
expect_200() { local code; code=$(status "$@"); [ "$code" = 200 ] || fail "GET $1 -> $code"; }
# body of GET $1 contains the fixed string $2 (body captured first: grep -q + pipefail would fail on SIGPIPE)
expect_body() { local body; body=$(curl -s "${@:3}" "$BASE$1"); grep -qF -- "$2" <<< "$body" || fail "GET $1 lacks $2"; }
launch() { $ADB logcat -c; $ADB shell am start --user "$USER_ID" -n $ACT > /dev/null; expect_log "editor ready at http://127.0.0.1:1880/" 60; }

$ADB uninstall $PKG > /dev/null 2>&1 || true
$ADB install -r -g "$APK" > /dev/null
pass "installed $(basename "$APK") for user $USER_ID"
launch
$ADB forward tcp:"$PORT" tcp:1880 > /dev/null
pass "app started, editor server listening; forwarded $BASE"

expect_200 /
expect_body / '<title>Node-RED</title>'
expect_200 /settings
expect_body /settings '"httpNodeRoot"'
expect_200 /nodes -H 'Accept: text/html'
expect_body /nodes 'data-template-name="inject"' -H 'Accept: text/html'
expect_200 /nodes/node-red/inject -H 'Accept: text/html'
expect_200 /icons/node-red/inject.svg
expect_200 /red/red.min.js
expect_200 /vendor/monaco/dist/editor.js
expect_200 /locales/node-red?lng=en-US
expect_200 /debug/view/view.html
code=$(status /red/no-such-file.js); [ "$code" = 404 ] || fail "missing asset -> $code"
pass "HTTP 200: /, /settings, /nodes (HTML), /nodes/node-red/inject, icon, editor JS, monaco, locales, debug view; 404 for missing asset"

FLOWS='[{"id":"t1","type":"tab","label":"Demo"},
 {"id":"i1","type":"inject","z":"t1","name":"tick","props":[{"p":"payload"}],"payload":"hello from the editor demo","payloadType":"str","repeat":"","once":true,"onceDelay":"0.5","topic":"","wires":[["d1","h1"]]},
 {"id":"d1","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","wires":[]},
 {"id":"h1","type":"host out","z":"t1","channel":"demo","wires":[]}]'
$ADB logcat -c
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' -H 'Node-RED-Deployment-Type: full' \
  --data "$FLOWS" "$BASE/flows")
[ "$code" = 204 ] || fail "POST /flows -> $code"
expect_log "host out 'demo': hello from the editor demo"
pass "POST /flows deployed inject -> debug + host out; host channel received the message"

$ADB shell am force-stop --user "$USER_ID" $PKG
launch
expect_log "host out 'demo': hello from the editor demo"
expect_body /flows '"host out"'
pass "restart: stored flows loaded from files/flows/flows.json and running"
