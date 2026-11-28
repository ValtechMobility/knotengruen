rootProject.name = "knotengruen"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // D48: third-party editor files (contrib node packages, Leaflet) and Node-RED's core
        // message catalogs come from the npm registry's tarballs (versions in gradle/libs.versions.toml `npm-*`,
        // integrity pinned in the modules' fromNpm calls), not from copies in the repository. Group = package name
        // (with scope), module = name without scope.
        exclusiveContent {
            forRepository {
                ivy("https://registry.npmjs.org") {
                    name = "npmRegistry"
                    patternLayout { artifact("[organisation]/-/[module]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter {
                includeGroup("leaflet")
                includeGroup("@geoman-io/leaflet-geoman-free")
                includeGroup("node-red-contrib-throttle")
                includeGroup("node-red-contrib-counter")
                includeGroup("@node-red/nodes")
                includeGroup("@node-red/runtime")
            }
        }
    }
}

// Keep alphabetical: parallel tasks append modules, sorting spreads their edits apart.
include(":acceptance-tests")
include(":admin-api")
include(":admin-embed")
include(":conformance-tests")
include(":core-model")
include(":core-runtime")
include(":core-runtime-messages")
include(":host-node-runtime")
include(":mustache")
include(":nodes-common")
include(":nodes-contrib")
include(":nodes-contrib-editor")
include(":nodes-contrib-messages")
include(":nodes-extra")
include(":nodes-extra-editor")
include(":nodes-extra-messages")
include(":nodes-function")
include(":nodes-host")
include(":nodes-host-editor")
include(":nodes-host-messages")
include(":nodes-network")
include(":nodes-sequence")
include(":runtime-embed")
include(":runtime-embed-testing")
include(":samples:android-demo")
include(":samples:android-service")
include(":testkit")
