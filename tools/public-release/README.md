# Public readiness check

The repository is public. `./gradlew publicReadinessCheck` is a permanent gate step: it checks that no internal
reference (personal paths, e-mail addresses, internal hosts, private IP addresses, device names, names on an optional
private deny list) gets committed. It never pushes and never adds remotes.

| File | Purpose |
|---|---|
| `check.sh` | readiness check of the tracked files of a checkout (`./gradlew publicReadinessCheck` runs it on this repository) |
| `generic-patterns.txt` | generic deny rules (shapes only, no names) |
| `check-test.sh` | self-test (`./gradlew publicReadinessCheckSelfTest`, a dependency of the check) |

## Readiness check

`./gradlew publicReadinessCheck` (or `tools/public-release/check.sh`) scans every tracked text file line by line and
every tracked path (binary files by path only). It fails (exit 1) on:

- the generic rules in `generic-patterns.txt`: personal home directories, e-mail addresses (except reserved example
  domains, Kotlin labels and the upstream licence texts), internal-looking hosts (internal top-level names,
  self-hosted build/repository/issue tools), private IPv4 addresses, Android virtual device names other than the
  project AVD `knotengruen-aaos-33`;
- every pattern of the **private deny list**.

### Private deny list

The list is optional. Names must not be committed, not even as patterns, so the list of names lives **outside the
repository**. Hashing the names in the repository was rejected: hashes only match exact tokens, while names occur in many spellings, inside
paths and package names, and a short name's hash can be brute-forced.

- Location (first match): `--private-list <file>` / `./gradlew publicReadinessCheck -Pknotengruen.privateDenyList=<file>`,
  the environment variable `KNOTENGRUEN_PRIVATE_DENY_LIST`, else `${XDG_CONFIG_HOME:-~/.config}/knotengruen/private-deny-list.txt`.
- Format: UTF-8 text, one Perl regular expression per line, matched **case-insensitively** against each line of every
  tracked text file and against every path; blank lines and lines starting with `#` are ignored. Use `\b` for word
  boundaries (`\bexample\b`), `\s*` / `[-_ ]?` for spelling variants, `(?-i)` for a case-sensitive pattern. Findings
  are reported as `private-<n>` (n = the n-th pattern); an invalid pattern is reported by line number only.
- Without the list (or with a list that has no patterns) the check runs the generic rules and prints that the private
  list is missing (exit 0 when clean);
  `--require-private-list` turns that into exit 3.
- Keep the file private (not in any repository, not in CI); a CI job runs the generic rules only.

What belongs in it: client and customer names, product and vehicle names of the consuming projects, internal project
and repository names and keys, internal ticket prefixes, internal hostnames and domains, internal Maven/npm repository
names, names and user names of people, confidential device/AVD names.
