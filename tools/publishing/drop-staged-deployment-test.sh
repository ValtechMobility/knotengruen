#!/usr/bin/env bash
# Self-test of drop-staged-deployment.sh against a local stub of the OSSRH staging API and the Portal publisher API
# (no network, no credentials): the happy path drops exactly our deployment and staging repository (not another
# project's in the same namespace), sends the Bearer token, waits for VALIDATED; FAILED keeps the deployment; an
# ambiguous description fails. Run by publication-check.sh.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
server_pid=""
cleanup() {
  [[ -n "$server_pid" ]] && kill "$server_pid" 2> /dev/null || true
  rm -rf "$work"
}
trap cleanup EXIT

cat > "$work/stub.py" << 'EOF'
import base64, http.server, json, sys, urllib.parse

scenario_file, log_file, port_file = sys.argv[1:]
token = "Bearer " + base64.b64encode(b"user:secret").decode()
polls = {"n": 0}

class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body=None):
        data = json.dumps(body).encode() if body is not None else b""
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_any(self):
        scenario = open(scenario_file).read().strip()
        url = urllib.parse.urlparse(self.path)
        with open(log_file, "a") as log:
            log.write(f"{self.command} {url.path}\n")
        if self.headers.get("Authorization") != token:
            return self.reply(401, {"error": "unauthorized"})
        if self.command == "GET" and url.path == "/manual/search/repositories":
            ours = {"key": "ours-1", "state": "closed", "description": "group:project:1.0.0",
                    "portal_deployment_id": "dep-ours"}
            other = {"key": "other-1", "state": "closed", "description": "group:other:1.0.0",
                     "portal_deployment_id": "dep-other"}
            repos = [ours, other] + ([dict(ours, key="ours-2")] if scenario == "ambiguous" else [])
            return self.reply(200, {"repositories": repos})
        if self.command == "POST" and url.path == "/api/v1/publisher/status":
            polls["n"] += 1
            if scenario == "failed":
                return self.reply(200, {"deploymentState": "FAILED", "errors": {"pkg": ["missing signature"]}})
            return self.reply(200, {"deploymentState": "VALIDATING" if polls["n"] < 2 else "VALIDATED"})
        if self.command == "DELETE" and url.path in ("/api/v1/publisher/deployment/dep-ours",
                                                     "/manual/drop/repository/ours-1"):
            return self.reply(204)
        return self.reply(404, {"error": "not found"})

    do_GET = do_POST = do_DELETE = handle_any

server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
open(port_file, "w").write(str(server.server_port))
server.serve_forever()
EOF

echo ok > "$work/scenario"
python3 -I "$work/stub.py" "$work/scenario" "$work/log" "$work/port" &
server_pid=$!
for _ in $(seq 50); do [[ -s "$work/port" ]] && break; sleep 0.1; done
base="http://127.0.0.1:$(cat "$work/port")"

run() {
  : > "$work/log"
  echo "$1" > "$work/scenario"
  MAVEN_USERNAME=user MAVEN_PASSWORD=secret KNOTENGRUEN_STAGING_API_URL="$base" KNOTENGRUEN_PORTAL_API_URL="$base" \
    KNOTENGRUEN_DROP_POLL=0 KNOTENGRUEN_DROP_TIMEOUT=30 "$here/drop-staged-deployment.sh" group:project:1.0.0 \
    > "$work/out" 2>&1
}
fail() {
  echo "drop-staged-deployment-test: $1" >&2
  cat "$work/out" "$work/log" >&2
  exit 1
}

run ok || fail "happy path failed"
expected=$'GET /manual/search/repositories\nPOST /api/v1/publisher/status\nPOST /api/v1/publisher/status
DELETE /api/v1/publisher/deployment/dep-ours\nDELETE /manual/drop/repository/ours-1'
[[ "$(cat "$work/log")" == "$expected" ]] || fail "happy path: unexpected requests"

if run failed; then fail "FAILED validation must fail"; fi
grep -q "missing signature" "$work/out" || fail "FAILED validation: errors not printed"
grep -q DELETE "$work/log" && fail "FAILED validation: must not drop"

if run ambiguous; then fail "ambiguous description must fail"; fi
grep -q DELETE "$work/log" && fail "ambiguous description: must not drop"

echo "drop-staged-deployment-test: OK"
