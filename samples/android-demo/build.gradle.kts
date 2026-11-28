// Sample: Node-RED runtime + stock editor served from APK assets, shown in a WebView (DECISIONS D15). Not published.
plugins {
    id("knotengruen.android-app")
}

android {
    namespace = "io.github.valtechmobility.knotengruen.samples.demo"
    defaultConfig {
        applicationId = "io.github.valtechmobility.knotengruen.samples.demo"
    }
}

dependencies {
    implementation(project(":admin-embed"))
    implementation(project(":runtime-embed"))
    implementation(project(":nodes-host"))
    implementation(project(":nodes-common"))
    implementation(project(":nodes-contrib"))
    implementation(project(":nodes-extra"))
    implementation(project(":nodes-function"))
    implementation(project(":nodes-sequence"))
    implementation(project(":nodes-network"))
    implementation(libs.coroutines.core)
}

/**
 * Copies the parts of `@node-red/editor-client` and `@node-red/nodes` 5.0.8 that admin-api reads into generated
 * assets (`editor/editor-client`, `editor/nodes`); the app serves them with `AssetManagerAssetSource`. Source:
 * `tools/reference/node_modules` (`npm ci` in tools/reference). Not committed.
 */
abstract class StockEditorAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val reference: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun copy() {
        val ref = reference.get()
        fs.sync {
            into(outputDir.dir("editor"))
            from(ref.dir("editor-client")) {
                include("public/**", "templates/**", "locales/**")
                into("editor-client")
            }
            // node HTML (palette + help), debug sidebar view (core/common/lib/debug), help locales, icons
            from(ref.dir("nodes")) {
                include("core/*/*.html", "core/common/lib/debug/**", "locales/**", "icons/**")
                into("nodes")
            }
        }
    }
}

val stockEditorAssets = tasks.register<StockEditorAssets>("stockEditorAssets") {
    reference.set(rootProject.layout.projectDirectory.dir("tools/reference/node_modules/@node-red"))
    outputDir.set(layout.buildDirectory.dir("generated/stockEditorAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(stockEditorAssets, StockEditorAssets::outputDir)
    }
}
