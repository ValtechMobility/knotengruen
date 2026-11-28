// Editor side of the contrib node ports (DECISIONS D47, D48): the packages' unchanged editor HTML, icons and extra
// files, served through ContribNodeSet. Pulled in only by the admin artifacts (admin-embed, knotengruen-admin); a
// headless runtime depends on nodes-contrib alone.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.editor-assets")
}

// ContribNodeSet exposes the bundled files to admin hosts (admin-embed), D15: no admin dependency here. The files are
// the packages' own, unchanged, taken from their npm tarballs (integrity as in tools/reference's lock file);
// their LICENSE files also go into the archives as third-party licences.
editorAssets {
    publicApi.set(true)
    fromNpm(
        libs.npm.node.red.contrib.throttle,
        "sha512-rMo4hV5M0OuLm0Qsm0Cr1RYq5q/DPewtV6PG2+5cLw8Hb/h+2uNXf6NHqdsANzd7gYLqiNdRsOeiWn7BuZ6+6w==",
        into = "node-red-contrib-throttle"
    ) {
        include("throttle.html", "icons/throttle.png", "LICENSE")
    }
    fromNpm(
        libs.npm.node.red.contrib.counter,
        "sha512-rgNuF7NtmCi3U/W+WU3CxcaCOEVxkZZBM+sMuZmvH7n1/cyUeVuera4si8A/J2NKl5/1kzoFoVKHvWCydwYKRg==",
        into = "node-red-contrib-counter"
    ) {
        include("counter.html", "icons/counter.png", "LICENSE")
    }
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":nodes-contrib"))
        }
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(libs.kotlinx.io.core) // compares the bundled editor files with the npm packages
        }
    }
}

// The packages' original editor files are read at test time (testkit RepoPaths).
testsReadRepoFiles(
    "tools/reference/node_modules/node-red-contrib-throttle",
    "tools/reference/node_modules/node-red-contrib-counter"
)
