// D48: message catalogs live in separate `*-messages` modules, never in node/runtime logic. Apply after
// knotengruen.kmp-library:  src/commonMain/messages/<namespace>.json  ->  public object <messages.objectName>
// (package `messages.packageName`, default io.github.valtechmobility.knotengruen.<module>) with `catalogs:
// List<MessageCatalog>`. `messages { fromNpm(libs.npm.x, integrity, catalog, namespace) { keysFrom(…) } }`
// adds the runtime texts of an npm package's catalog. The generated source lives under build/ and is therefore not
// linted (knotengruen.lint).

import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

val messages = extensions.create<MessagesExtension>("messages", project).apply {
    packageName.convention("io.github.valtechmobility.knotengruen." + project.name.replace("-", "."))
}

val generateMessageCatalogs = tasks.register<GenerateMessageCatalogs>("generateMessageCatalogs") {
    group = "build"
    description = "Generates the message catalog object from src/commonMain/messages and the fromNpm catalogs."
    val dir = layout.projectDirectory.dir("src/commonMain/messages")
    roots.from(dir, messages.npmCatalogs)
    sources.from(fileTree(dir), messages.npmCatalogs.asFileTree)
    sourceLabel.set(rootDir.toPath().relativize(dir.asFile.toPath()).toString().replace('\\', '/'))
    packageName.set(messages.packageName)
    objectName.set(messages.objectName)
    outputDir.set(layout.buildDirectory.dir("generated/messages/commonMain/kotlin"))
}

extensions.configure<KotlinMultiplatformExtension> {
    sourceSets.named("commonMain") {
        kotlin.srcDir(generateMessageCatalogs.flatMap { it.outputDir })
        dependencies { api(project(":core-model")) }
    }
}
