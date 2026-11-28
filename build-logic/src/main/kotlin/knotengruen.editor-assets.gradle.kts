// Bundles editor files (icons, scripts, styles, images of node sets) into generated Kotlin, so every target
// (JVM, Android, Node.js) gets them without platform resources. Apply after knotengruen.kmp-library:
//   src/commonMain/editor/**  ->  object EditorFiles      (commonMain; `internal`, or `public` with publicApi)
//   src/commonTest/editor/**  ->  object TestEditorFiles  (commonTest, internal; build fixtures)
// in package `editorAssets.packageName` (default io.github.valtechmobility.knotengruen.<module>). See
// GenerateEditorAssets (EditorAssets.kt).
// `editorAssets { fromNpm(libs.npm.x, integrity, into) { include(…) } }` adds files of an npm tarball.
// The generated sources live under build/ and are therefore not linted (knotengruen.lint) nor covered
// (KoverExclusions.kt).

import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

val editorAssets = extensions.create<EditorAssetsExtension>("editorAssets", project).apply {
    packageName.convention("io.github.valtechmobility.knotengruen." + project.name.replace("-", "."))
    publicApi.convention(false)
}

fun registerGenerator(
    sourceSet: String,
    taskName: String,
    objectName: String,
    public: Provider<Boolean>,
    npm: FileCollection,
) = tasks.register<GenerateEditorAssets>(taskName) {
    group = "build"
    description = "Generates $objectName from src/$sourceSet/editor and the npm files."
    val dir = layout.projectDirectory.dir("src/$sourceSet/editor")
    roots.from(dir, npm)
    sources.from(fileTree(dir), npm.asFileTree)
    sourceLabel.set(rootDir.toPath().relativize(dir.asFile.toPath()).toString().replace('\\', '/'))
    packageName.set(editorAssets.packageName)
    this.objectName.set(objectName)
    publicApi.set(public)
    outputDir.set(layout.buildDirectory.dir("generated/editorAssets/$sourceSet/kotlin"))
}

val generateEditorAssets =
    registerGenerator("commonMain", "generateEditorAssets", "EditorFiles", editorAssets.publicApi, editorAssets.npmFiles)
val generateTestEditorAssets =
    registerGenerator("commonTest", "generateTestEditorAssets", "TestEditorFiles", provider { false }, files())

extensions.configure<KotlinMultiplatformExtension> {
    sourceSets.named("commonMain") { kotlin.srcDir(generateEditorAssets.flatMap { it.outputDir }) }
    sourceSets.named("commonTest") { kotlin.srcDir(generateTestEditorAssets.flatMap { it.outputDir }) }
}

// R-BUILD-32: the licence texts among the bundled files (third-party LICENSE / THIRD-PARTY-LICENSES files
// from src/commonMain/editor and fromNpm) also go into every published archive of the module as plain files,
// META-INF/io.github.valtechmobility.knotengruen/<module>/third-party/<path below the editor root>, where
// legalFilesCheck verifies them.
pluginManager.withPlugin("knotengruen.kmp-library") {
    tasks.named<Copy>("copyLegalFiles") {
        from(files(layout.projectDirectory.dir("src/commonMain/editor"), editorAssets.npmFiles)) {
            include("**/LICENSE", "**/LICENSE.*", "**/LICENCE*", "**/THIRD-PARTY-LICENSES*")
            into("third-party")
        }
    }
}
