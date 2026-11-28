#!/usr/bin/env bash
# Dry-run cleanup of the publish workflow (D64): after `publishToSonatype closeSonatypeStagingRepository` the
# closed staging repository has been uploaded to the Central Publisher Portal as a USER_MANAGED deployment (validated
# there, never published without an explicit publish call). This script waits for the Portal's validation and then
# drops the deployment and the staging repository, so nothing is ever released.
#
# Usage: tools/publishing/drop-staged-deployment.sh <staging repository description>
#   The description is the nexus publish plugin's default, "<root group>:<root project name>:<version>", e.g.
#   io.github.valtechmobility:knotengruen:0.0.0-dryrun.1; exactly one staging repository of the namespace must match
#   (other projects share the namespace and are never touched).
# Environment: MAVEN_USERNAME / MAVEN_PASSWORD (Central Portal user token); optional KNOTENGRUEN_STAGING_API_URL,
#   KNOTENGRUEN_PORTAL_API_URL (default: the Sonatype services; overridden by the self-test), KNOTENGRUEN_DROP_TIMEOUT
#   (seconds to wait for validation, default 1800), KNOTENGRUEN_DROP_POLL (seconds between polls, default 15).
# Exit: 0 validated and dropped; 1 validation failed (the deployment is kept for diagnosis: drop it in the Portal UI),
#   timeout, or an API error; 2 usage.
set -euo pipefail

description="${1:?usage: drop-staged-deployment.sh <staging repository description>}"
staging="${KNOTENGRUEN_STAGING_API_URL:-https://ossrh-staging-api.central.sonatype.com}"
portal="${KNOTENGRUEN_PORTAL_API_URL:-https://central.sonatype.com}"
timeout_s="${KNOTENGRUEN_DROP_TIMEOUT:-1800}"
poll_s="${KNOTENGRUEN_DROP_POLL:-15}"
namespace="io.github.valtechmobility"
: "${MAVEN_USERNAME:?MAVEN_USERNAME is not set}" "${MAVEN_PASSWORD:?MAVEN_PASSWORD is not set}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
umask 077
# The token goes to curl in a header file, not on its command line.
printf 'Authorization: Bearer %s\n' "$(printf '%s:%s' "$MAVEN_USERNAME" "$MAVEN_PASSWORD" | base64 | tr -d '\n')" \
  > "$work/auth"

# api <method> <url> [curl args...]: prints the body; fails on HTTP >= 400 (status and body on stderr)
api() {
  local method="$1" url="$2" status
  shift 2
  status="$(curl -sS -o "$work/body" -w '%{http_code}' -X "$method" -H @"$work/auth" "$@" "$url")"
  if [[ "$status" -ge 400 ]]; then
    echo "drop-staged-deployment: $method $url -> HTTP $status: $(head -c 2000 "$work/body")" >&2
    return 1
  fi
  cat "$work/body"
}

json() { python3 -I -c "$1" "${@:2}"; }

# 1. The staging repository with our description, and its Portal deployment id (set once the upload has started).
deadline=$((SECONDS + timeout_s))
while :; do
  found="$(api GET "$staging/manual/search/repositories?ip=any&profile_id=$namespace" |
    json '
import json, sys
repos = [r for r in json.load(sys.stdin).get("repositories", []) if r.get("description") == sys.argv[1]]
if len(repos) != 1:
    print(f"error {len(repos)} staging repositories with description {sys.argv[1]!r}")
else:
    print(repos[0].get("key", ""), repos[0].get("portal_deployment_id") or "")
' "$description")"
  if [[ "$found" == error* ]]; then
    echo "drop-staged-deployment: ${found#error }" >&2
    exit 1
  fi
  read -r key deployment <<< "$found"
  [[ -n "$deployment" ]] && break
  if ((SECONDS >= deadline)); then
    echo "drop-staged-deployment: staging repository $key has no Portal deployment after ${timeout_s}s" >&2
    exit 1
  fi
  sleep "$poll_s"
done
echo "drop-staged-deployment: staging repository $key, Portal deployment $deployment"

# 2. Wait for the Portal's validation (signatures, POMs, sources/javadoc jars).
while :; do
  state="$(api POST "$portal/api/v1/publisher/status?id=$deployment" | json '
import json, sys
status = json.load(sys.stdin)
print(status.get("deploymentState", ""))
for name, errors in (status.get("errors") or {}).items():
    print(f"  {name}: {errors}", file=sys.stderr)
')"
  echo "drop-staged-deployment: deployment state $state"
  case "$state" in
    VALIDATED) break ;;
    FAILED)
      echo "drop-staged-deployment: validation FAILED (errors above); deployment $deployment kept for diagnosis," \
        "drop it at $portal/publishing/deployments" >&2
      exit 1
      ;;
    PUBLISHING | PUBLISHED)
      echo "drop-staged-deployment: deployment $deployment is $state although it was never published by this run" >&2
      exit 1
      ;;
  esac
  if ((SECONDS >= deadline)); then
    echo "drop-staged-deployment: deployment $deployment still $state after ${timeout_s}s" >&2
    exit 1
  fi
  sleep "$poll_s"
done

# 3. Drop both: dropping on one service does not drop on the other.
api DELETE "$portal/api/v1/publisher/deployment/$deployment" > /dev/null
status="$(curl -sS -o "$work/body" -w '%{http_code}' -X DELETE -H @"$work/auth" "$staging/manual/drop/repository/$key")"
case "$status" in
  2??) ;;
  404) echo "drop-staged-deployment: staging repository $key already gone" ;;
  *)
    echo "drop-staged-deployment: dropping staging repository $key -> HTTP $status: $(head -c 2000 "$work/body")" >&2
    exit 1
    ;;
esac
echo "drop-staged-deployment: OK, validated deployment $deployment and staging repository $key dropped"
