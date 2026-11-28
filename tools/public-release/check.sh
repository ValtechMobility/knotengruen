#!/usr/bin/env bash
# Public readiness check (gate step): fails on internal references in the tracked files of a git checkout.
#
# Usage: tools/public-release/check.sh [--repo DIR] [--private-list FILE] [--require-private-list] [--no-placeholders]
#   --repo DIR               checkout to scan (default: the current directory's repository)
#   --private-list FILE      private deny list (default: $KNOTENGRUEN_PRIVATE_DENY_LIST, else
#                            ${XDG_CONFIG_HOME:-~/.config}/knotengruen/private-deny-list.txt)
#   --require-private-list   exit 3 if the private deny list is missing (default: run the generic rules, print a notice)
#   --no-placeholders        also report unfilled @@<NAME>@@ placeholders (contacts)
#
# Scans every tracked text file (each line) and every tracked path with the generic rules of
# tools/public-release/generic-patterns.txt and the private list's patterns (one Perl regex per line, case-insensitive,
# '#' comments). Untracked and ignored files are not scanned; binary files only by path.
# Exit: 0 clean, 1 findings, 2 usage or pattern error, 3 private list required but missing.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="."
private=""
require=0
placeholders=0
while (($#)); do
  case "$1" in
    --repo) repo="${2:?--repo needs a directory}"; shift 2 ;;
    --private-list) private="${2:?--private-list needs a file}"; shift 2 ;;
    --require-private-list) require=1; shift ;;
    --no-placeholders) placeholders=1; shift ;;
    -h | --help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; sed -n '2,16p' "$0" >&2; exit 2 ;;
  esac
done
if [[ -z "$private" ]]; then
  private="${KNOTENGRUEN_PRIVATE_DENY_LIST:-${XDG_CONFIG_HOME:-$HOME/.config}/knotengruen/private-deny-list.txt}"
fi
if [[ -f "$private" ]]; then
  private="$(cd "$(dirname "$private")" && pwd)/$(basename "$private")"
  if ! grep -q -v -E '^[[:space:]]*(#|$)' "$private"; then
    echo "publicReadinessCheck: private deny list $private has no patterns"
    ((require == 0)) || exit 3
    private="(empty)"
  fi
fi
if [[ ! -f "$private" ]]; then
  if ((require)); then
    echo "publicReadinessCheck: private deny list not found ($private) and it is required" >&2
    exit 3
  fi
  echo "publicReadinessCheck: private deny list not found ($private); only the generic rules ran." \
    "Set KNOTENGRUEN_PRIVATE_DENY_LIST or -Pknotengruen.privateDenyList (tools/public-release/README.md)."
  private=""
fi

top="$(cd "$repo" 2> /dev/null && git rev-parse --show-toplevel 2> /dev/null)" ||
  { echo "publicReadinessCheck: not a git checkout: $repo" >&2; exit 2; }
cd "$top"
rc=0

git ls-files -z | PATTERNS="$here/generic-patterns.txt" PRIVATE="$private" PLACEHOLDERS="$placeholders" perl -e '
use strict; use warnings;
my (@rules, %allow);
sub glob_re { my ($g) = @_; my $r = "";
    while ($g =~ /\G(\*\*\/?|\*|\?|[^*?]+)/gc) {
        my $t = $1;
        $r .= $t =~ /^\*\*/ ? "(?:.*/)?" . ($t eq "**" ? ".*" : "") : $t eq "*" ? "[^/]*" : $t eq "?" ? "[^/]" : quotemeta $t;
    }
    return qr/^$r(?:\/|\z)/ }
open my $pf, "<", $ENV{PATTERNS} or die "$ENV{PATTERNS}: $!\n";
while (my $l = <$pf>) {
    chomp $l; $l =~ s/\r\z//; next if $l =~ /^\s*(#|$)/;
    if ($l =~ /^rule (\S+) (.+)$/) { my ($id, $re) = ($1, $2); push @rules, [$id, eval { qr/$re/ } // die "generic rule $id: $@"] }
    elsif ($l =~ /^allow (\S+) (\S+)$/) { push @{ $allow{$1} }, glob_re($2) }
    else { die "generic-patterns.txt: malformed line: $l\n" }
}
close $pf;
my $generic = @rules;
if ($ENV{PRIVATE} ne "") {
    open my $vf, "<", $ENV{PRIVATE} or die "private deny list: $!\n";
    my ($n, $line) = (0, 0);
    while (my $l = <$vf>) {
        $line++; chomp $l; $l =~ s/\r\z//; next if $l =~ /^\s*(#|$)/; $n++;
        my $re = eval { qr/$l/i };
        unless ($re) { print STDERR "private deny list line $line: invalid regular expression\n"; exit 2 }
        push @rules, ["private-$n", $re];
    }
    close $vf;
}
push @rules, ["placeholder", qr/@@[A-Z0-9_]+@@/] if $ENV{PLACEHOLDERS};
my $private = @rules - $generic - ($ENV{PLACEHOLDERS} ? 1 : 0);

my ($count, %files) = (0);
sub report { my ($path, $where, $id, $text) = @_;
    $text =~ s/[^\x20-\x7e]/?/g; $text = substr($text, 0, 77) . "..." if length $text > 80;
    print "$where [$id] $text\n"; $count++; $files{$path} = 1 }
sub scan { my ($path, $where, $prefix, $s) = @_;
    for my $r (@rules) {
        my ($id, $re) = @$r;
        next if grep { $path =~ $_ } @{ $allow{$id} // [] };
        while ($s =~ /$re/g) {
            report($path, $where, $id, $prefix . $&);
            pos($s) = pos($s) + 1 if $+[0] == $-[0];
        }
    }
}
for my $path (split /\0/, do { local $/; <STDIN> // "" }) {
    scan($path, "$path:", "(path) ", $path);
    next if -l $path || !-f $path || -B $path;
    open my $fh, "<", $path or die "$path: $!\n";
    while (my $l = <$fh>) { chomp $l; scan($path, "$path:$.:", "", $l) }
    close $fh;
}
my $nfiles = keys %files;
if ($count) {
    print "publicReadinessCheck: $count finding(s) in $nfiles file(s) ($generic generic rule(s), $private private rule(s))\n";
    exit 1;
}
print "publicReadinessCheck: OK ($generic generic rule(s), $private private rule(s))\n";
' || rc=$?
# 0 clean, 1 findings, 2 pattern error; anything else (unreadable file, perl die) is reported as 2
if ((rc > 2)); then echo "publicReadinessCheck: scan failed (exit $rc)" >&2; exit 2; fi
exit "$rc"
