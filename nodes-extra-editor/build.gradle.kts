// Editor side of Knotengruen's own node types (DECISIONS D46, D48): node definitions, help, editor catalogs and the
// Leaflet / leaflet-geoman editor files of the `knotengruen-extra` sets. Pulled in only by the admin artifacts
// (admin-embed, knotengruen-admin); a headless runtime depends on nodes-extra alone.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.editor-assets")
}

// Leaflet and leaflet-geoman-free for the location_switch editor, taken from the npm tarballs (integrity as
// published, docs/reference/upstream.md). src/commonMain/editor only holds THIRD-PARTY-LICENSES.txt of geoman's bundled
// dependencies.
editorAssets {
    fromNpm(
        libs.npm.leaflet,
        "sha512-nxS1ynzJOmOlHp+iL3FyWqK89GtNL8U8rvlMOsQdTTssxZwCXh8N2NB3GDQOL+YR3XnWyZAxwQixURb+FA74PA==",
        into = "resources/knotengruen-extra/leaflet"
    ) {
        include("dist/leaflet.js", "dist/leaflet.css", "dist/images/*.png", "LICENSE")
        stripPrefix("dist/")
        rename("LICENSE", "LICENSE.txt")
    }
    fromNpm(
        libs.npm.geoman.io.leaflet.geoman.free,
        "sha512-KQpSe0VKyuVCudq/08rMjJW1vvIwFldTwBny2wZ7ABcyyUAP7/eoFo967hCu9yRqAAHb4QOxC6gY5dGqttY68g==",
        into = "resources/knotengruen-extra/leaflet-geoman"
    ) {
        include("dist/leaflet-geoman.min.js", "dist/leaflet-geoman.css", "LICENSE")
        stripPrefix("dist/")
        rename("LICENSE", "LICENSE.txt")
    }
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":nodes-extra"))
        }
    }
}
