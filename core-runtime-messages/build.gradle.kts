// Node-RED 5.0.8 en-US message catalogs (DECISIONS D48): `node-red` (@node-red/nodes/locales/en-US/messages.json)
// and `runtime` (@node-red/runtime/locales/en-US/runtime.json), taken from the npm tarballs at build time and reduced
// to the texts a runtime can emit: those Node-RED's runtime code refers to (`RED._(…)` in the node
// implementations, `log._(…)`/`i18n._(…)` in @node-red/runtime). Editor-only texts (labels, help, tips) are left
// out; the editor gets its catalog from @node-red/nodes itself (admin-api Locales). CatalogKeySelectionTest checks
// that every core key our Kotlin code uses is shipped. Data only: core-runtime refers to the texts by key;
// runtime-embed's default entry point registers these catalogs.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.messages")
}

messages {
    objectName.set("CoreRuntimeMessages")
    // integrity values as in tools/reference's package-lock.json
    fromNpm(
        libs.npm.node.red.nodes,
        "sha512-XKk8yT0wjPeltgFVdCxmo69WOCKS/9dSCBpXUv8/0oFtUcabZoAxFEBxwIhulrP8JhF2ks+EE36jYNji2kOhxw==",
        catalog = "locales/en-US/messages.json",
        namespace = "node-red"
    ) {
        keysFrom("core/**/*.js")
        // the debug sidebar's scripts: loaded by the editor (served under debug/view/), not run by the runtime
        exclude("core/common/lib/debug/**")
    }
    fromNpm(
        libs.npm.node.red.runtime,
        "sha512-pKLISprktb8LFEN/gdA/7cmecBSyj2gXMKOjxh5eb8VwJP2I07nZil9EukXO5uapg0laa6MNcA1hegPPVezeOw==",
        catalog = "locales/en-US/runtime.json",
        namespace = "runtime"
    ) {
        keysFrom("lib/**/*.js")
    }
}

kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(libs.kotlinx.io.core)
        }
    }
}

// The tests compare the catalogs with the reference packages and scan their runtime code and our Kotlin code for keys.
testsReadRepoFiles(
    "tools/reference/node_modules/@node-red/nodes/locales/en-US",
    "tools/reference/node_modules/@node-red/nodes/core",
    "tools/reference/node_modules/@node-red/runtime/locales/en-US",
    "tools/reference/node_modules/@node-red/runtime/lib",
    "core-model/src",
    "core-runtime/src",
    "runtime-embed/src",
    "admin-api/src",
    "admin-embed/src",
    "nodes-common/src",
    "nodes-function/src",
    "nodes-sequence/src",
    "nodes-network/src",
    "nodes-host/src",
    "nodes-extra/src",
    "nodes-contrib/src"
)
