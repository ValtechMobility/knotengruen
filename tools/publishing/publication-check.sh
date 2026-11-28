#!/usr/bin/env bash
# Publication check (gate step, D64): the Maven publications are ready for Maven Central.
#
# Usage: tools/publishing/publication-check.sh [extra Gradle arguments]
#
# 1. Publishes every library module to build/repo without a signing key and checks that nothing is signed (local
#    builds and compatConsumerCheck need no key).
# 2. Generates a throwaway GPG key in a temporary GNUPGHOME (deleted on exit, never stored), publishes again with it
#    through Gradle's default signatory (signing.keyId / signing.password / signing.secretKeyRingFile, as the release
#    workflow does) and checks per artifact (root, -jvm, -android, -js of every published module): the main artifact,
#    POM, Gradle module file, sources and javadoc jars exist, every one has a valid .asc signature, and the POM has
#    name, description, url, licence, developers and scm.
# 3. Runs drop-staged-deployment-test.sh (the dry-run cleanup of the publish workflow against a local stub).
# Needs gpg, python3 and curl. Runs Gradle as JAVA_HOME="$(tools/gradle-jdk.sh)" ./gradlew (one build at a time).
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$root"
version="$(sed -n 's/^knotengruen\.version=//p' gradle.properties)"
repo="$root/build/repo/io/github/valtechmobility"
java_home="$(tools/gradle-jdk.sh)"

work="$(mktemp -d)"
export GNUPGHOME="$work/gnupg"
cleanup() {
  gpgconf --kill all > /dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
mkdir -m 700 "$GNUPGHOME"

publish() {
  rm -rf "$repo"
  JAVA_HOME="$java_home" ./gradlew "$@" publishAllPublicationsToLocalRepoRepository
}

# The publish workflow's dry-run cleanup against a local API stub.
tools/publishing/drop-staged-deployment-test.sh

echo "publication-check: unsigned publication (no signing key)"
publish "$@"
unsigned="$(find "$repo" -name '*.asc' | wc -l)"
if [[ "$unsigned" -ne 0 ]]; then
  echo "publication-check: $unsigned signature files without a signing key (signing must be optional)" >&2
  exit 1
fi

echo "publication-check: signed publication (throwaway key)"
passphrase="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
gpg --batch --quiet --pinentry-mode loopback --passphrase "$passphrase" \
  --quick-gen-key "Knotengruen publication check (throwaway key)" rsa3072 sign 1d
key_id="$(gpg --batch --list-secret-keys --with-colons | awk -F: '$1 == "sec" { print substr($5, 9); exit }')"
gpg --batch --quiet --pinentry-mode loopback --passphrase "$passphrase" --export-secret-keys "$key_id" \
  > "$work/secring.gpg"
# The same Gradle properties as the release workflow (-P; ORG_GRADLE_PROJECT_signing.* environment variables do not
# work: their names are not valid shell names and the wrapper's /bin/sh drops them).
publish "$@" "-Psigning.keyId=$key_id" "-Psigning.password=$passphrase" "-Psigning.secretKeyRingFile=$work/secring.gpg"

# Published modules: every knotengruen.kmp-library module except the unpublished ones; no js publication for the
# jvm/android-only modules (both sets from build-logic LicenceInventory.kt).
set_of() { sed -n "s/^val $1: Set<String> = setOf(\(.*\))$/\1/p" build-logic/src/main/kotlin/LicenceInventory.kt | tr -d '" '; }
unpublished="$(set_of UNPUBLISHED_MODULES)"
jvm_android_only="$(set_of JVM_ANDROID_ONLY_MODULES)"
modules="$(grep -l 'id("knotengruen.kmp-library")' -- */build.gradle.kts | xargs -n1 dirname | sort)"

python3 -I - "$repo" "$version" "$unpublished" "$jvm_android_only" "$modules" << 'EOF'
import os, subprocess, sys
import xml.etree.ElementTree as ET

repo, version, unpublished, jvm_android_only, modules = sys.argv[1:]
unpublished = set(filter(None, unpublished.split(",")))
jvm_android_only = set(filter(None, jvm_android_only.split(",")))
errors = []
expected = {}
for module in modules.split():
    if module in unpublished:
        continue
    base = "knotengruen-" + module
    expected[base] = "jar"
    expected[base + "-jvm"] = "jar"
    expected[base + "-android"] = "aar"
    if module not in jvm_android_only:
        expected[base + "-js"] = "klib"

found = set(os.listdir(repo)) if os.path.isdir(repo) else set()
for missing in sorted(set(expected) - found):
    errors.append(f"{missing}: not published")
for unexpected in sorted(found - set(expected)):
    errors.append(f"{unexpected}: unexpected publication")

checksums = (".md5", ".sha1", ".sha256", ".sha512")
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
signed = 0
for artifact, extension in sorted(expected.items()):
    directory = os.path.join(repo, artifact, version)
    if not os.path.isdir(directory):
        continue
    files = set(os.listdir(directory))
    # a -SNAPSHOT version is published with a timestamp (<artifact>-0.1.0-20260101.120000-1.pom)
    poms = sorted(name for name in files if name.endswith(".pom"))
    if len(poms) != 1:
        errors.append(f"{artifact}: expected one POM, found {poms}")
        continue
    stem = poms[0][: -len(".pom")]
    for required in (f"{stem}.pom", f"{stem}.module", f"{stem}.{extension}", f"{stem}-sources.jar", f"{stem}-javadoc.jar"):
        if required not in files:
            errors.append(f"{artifact}: {required} missing")
    for name in sorted(files):
        if name.endswith(".asc") or name.endswith(checksums) or name.startswith("maven-metadata"):
            continue
        signature = os.path.join(directory, name + ".asc")
        if name + ".asc" not in files:
            errors.append(f"{artifact}: {name} has no .asc signature")
            continue
        result = subprocess.run(["gpg", "--batch", "--verify", signature, os.path.join(directory, name)],
                                capture_output=True)
        if result.returncode != 0:
            errors.append(f"{artifact}: invalid signature {name}.asc")
        else:
            signed += 1
    pom_file = os.path.join(directory, f"{stem}.pom")
    if os.path.isfile(pom_file):
        pom = ET.parse(pom_file).getroot()
        def text(path):
            return (pom.findtext(path, default="", namespaces=ns) or "").strip()
        for path in ("m:name", "m:description", "m:url", "m:licenses/m:license/m:name", "m:licenses/m:license/m:url",
                     "m:developers/m:developer/m:id", "m:developers/m:developer/m:name", "m:scm/m:url",
                     "m:scm/m:connection", "m:scm/m:developerConnection"):
            if not text(path):
                errors.append(f"{artifact}: POM lacks {path.replace('m:', '')}")
        if text("m:licenses/m:license/m:name") not in ("", "Apache-2.0"):
            errors.append(f"{artifact}: POM licence is {text('m:licenses/m:license/m:name')}")

if errors:
    print("publication-check: FAILED", file=sys.stderr)
    for error in errors:
        print("  " + error, file=sys.stderr)
    sys.exit(1)
print(f"publication-check: OK, {len(expected)} publications, {signed} verified signatures")
EOF
