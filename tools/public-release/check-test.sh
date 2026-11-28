#!/usr/bin/env bash
# Self-test of tools/public-release/check.sh: plants findings for every generic rule and the private list in
# a temporary git repository and checks that each is reported, and that the allowed look-alikes are not.
# The fixture strings are assembled at run time so this file itself contains no finding.
# Usage: tools/public-release/check-test.sh
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
check="$here/check.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
repo="$tmp/repo"
mkdir -p "$repo" && cd "$repo"
git init -q . && git config user.email t@example.invalid && git config user.name test

H="/ho""me"
U="/Us""ers"
AT="@"
mkdir -p bad ok notes
# --- must be reported: one line per expected rule id -----------------------------------------------------------------
printf 'see %s/alice/work/x\n' "$H" > bad/home1.md
printf 'see %s/bob/x\n' "$U" > bad/home2.md
printf 'see /var%s/erin/x and /mnt/c%s/frank/y and /ro%s/.ssh\n' "$H" "$U" "ot" > bad/home4.md
printf 'C:\\%s\\carol\\x\n' "${U#/}" > bad/home3.md
printf 'mail jane.doe%scorp-mail.de now\n' "$AT" > bad/email1.md
printf 'x = "build%sci.acme.internal"\n' "$AT" > bad/email2.kt
printf 'remote https://ci.acme.%s/job/x\n' "internal" > bad/host1.md
printf 'repo https://%s.acme-tools.net/repository/maven\n' "nexus" > bad/host2.md
printf 'ssh://git%scode.company.corp/x.git\n' "$AT" > bad/host3.md
printf 'device 192.168.%s.17\n' "1" > bad/ip1.md
printf 'host 10.20.30.%s\n' "40" > bad/ip2.md
printf 'emulator -%s My_Car_%s_33\n' "avd" "API" > bad/avd1.sh
printf 'old avd foo-%s-34\n' "aaos" > bad/avd2.md
printf 'see Pixel_6_%s_33 setup\n' "API" > bad/avd3.md
printf 'ACME  Motors builds it\n' > bad/private1.md
printf 'x\n' > "notes/jane${AT}corp-mail.de.txt"
printf 'contact @@CONTACT_%s@@\n' "EMAIL" > bad/placeholder.md
# --- allowed look-alikes: must not be reported ---------------------------------------------------------------------
{
  printf 'value %s/nodered and %s/… stay\n' "$H" "$H"
  printf 'val c = this%sWorld.clock; return%sforEach; super%sFoo.bar\n' "$AT" "$AT" "$AT"
  printf 'user foo%sexample.com, p%snever.invalid, a%sb.example.org., X%sEXAMPLE.com\n' "$AT" "$AT" "$AT" "$AT"
  printf 'origin git%sgithub.com:ValtechMobility/knotengruen.git\n' "$AT"
  printf 'npm %snode-red/nodes%s5.0.8 and leaflet%s1.9.4\n' "$AT" "$AT" "$AT"
  printf 'import org.gradle.api.tasks.Internal; com.sun.org.apache.xerces.internal.jaxp\n'
  printf 'Host: car.local and types.local; https://example.com/x\n'
  printf 'emulator host 10.0.2.2 and version 1.10.2.3\n'
  printf 'emulator -avd knotengruen-aaos-33 and knotengruen-aaos-33\n'
  printf 'https://github.com/valtechmobility/knotengruen and https://gitlab.com/x/y\n'
} > ok/allowed.md
printf 'Copyright (c) 2015 Some Author <author%ssomewhere-mail.com>\n' "$AT" > THIRD-PARTY-LICENSES
git add -A && git commit -qm init
# untracked files are not scanned
printf 'see %s/dave/x\n' "$H" > untracked.md

private="$tmp/private-deny-list.txt"
printf '# comment\n\nacme\\s*motors\n' > "$private"

fail=0
run() { # expected-exit args...
  local want="$1"; shift
  set +e; out="$("$check" "$@" 2>&1)"; got=$?; set -e
  if [[ "$got" != "$want" ]]; then echo "FAIL: exit $got, expected $want for: $*" >&2; echo "$out" >&2; fail=1; fi
}
expect_line() { # pattern description
  if ! grep -q -E -- "$1" <<<"$out"; then echo "FAIL: not reported: $2" >&2; fail=1; fi
}
reject_line() {
  if grep -q -E -- "$1" <<<"$out"; then echo "FAIL: wrongly reported: $2" >&2; grep -E -- "$1" <<<"$out" >&2; fail=1; fi
}

# 1. all rules, private list given, placeholders forbidden
run 1 --repo "$repo" --private-list "$private" --no-placeholders
for f in home1.md home2.md home3.md home4.md; do expect_line "^bad/$f:1: \[home-path\]" "$f"; done
[[ "$(grep -c '^bad/home4.md:1: \[home-path\]' <<<"$out")" == 3 ]] || { echo "FAIL: home4 needs 3 findings" >&2; fail=1; }
expect_line '^bad/email1.md:1: \[email\]' email1
expect_line '^bad/email2.kt:1: \[(email|internal-host)\]' email2
expect_line '^bad/host1.md:1: \[internal-host\]' host1
expect_line '^bad/host2.md:1: \[internal-host\]' host2
expect_line '^bad/host3.md:1: \[internal-host\]' host3
expect_line '^bad/ip1.md:1: \[private-ip\]' ip1
expect_line '^bad/ip2.md:1: \[private-ip\]' ip2
for f in avd1.sh avd2.md avd3.md; do expect_line "^bad/$f:1: \[avd-name\]" "$f"; done
expect_line '^bad/private1.md:1: \[private-1\]' private1
expect_line '^notes/.*\.txt: \[email\] \(path\)' "path"
expect_line '^bad/placeholder.md:1: \[placeholder\]' placeholder
reject_line '^ok/' "allowed look-alikes"
reject_line '^THIRD-PARTY-LICENSES' "licence file author address"
reject_line '^untracked' "untracked file"
expect_line '^publicReadinessCheck: [0-9]+ finding' "summary"

# 2. without the private list: generic rules only, a notice, exit 1 (findings) - private rule not reported
run 1 --repo "$repo" --private-list "$tmp/missing.txt"
expect_line 'private deny list not found' "missing-list notice"
reject_line '\[private-1\]' "private rule without the list"
reject_line '\[placeholder\]' "placeholder rule without --no-placeholders"

# 3. missing list and --require-private-list: exit 3
run 3 --repo "$repo" --private-list "$tmp/missing.txt" --require-private-list

# 3b. a list without patterns does not count as present when required; a relative list path works
printf '# only comments\n\n' > "$tmp/empty.txt"
run 3 --repo "$repo" --private-list "$tmp/empty.txt" --require-private-list
expect_line 'no patterns' "empty private list reported"
set +e; out="$(cd "$tmp" && "$check" --repo "$repo" --private-list private-deny-list.txt 2>&1)"; set -e
expect_line '^bad/private1.md:1: \[private-1\]' "relative private list path"
# 3c. not a git repository: exit 2
run 2 --repo "$tmp" --private-list "$private"

# 4. private list via the environment variable
set +e; out="$(KNOTENGRUEN_PRIVATE_DENY_LIST="$private" "$check" --repo "$repo" 2>&1)"; set -e
expect_line '^bad/private1.md:1: \[private-1\]' "private list from KNOTENGRUEN_PRIVATE_DENY_LIST"

# 5. clean repository passes
git rm -rq bad notes && git commit -qm clean
run 0 --repo "$repo" --private-list "$private" --no-placeholders
expect_line '^publicReadinessCheck: OK' "OK summary"

# 6. an invalid private pattern is a usage error and does not echo the pattern
printf 'ok\n(unclosed\n' > "$private"
run 2 --repo "$repo" --private-list "$private"
expect_line 'private deny list line 2' "invalid pattern line number"
reject_line 'unclosed' "pattern text echoed"

if ((fail)); then echo "check-test: FAILED" >&2; exit 1; fi
echo "check-test: OK"
