import kotlinx.kover.api.IntellijEngine
import kotlinx.kover.api.KoverProjectConfig
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

/** Generated classes excluded from coverage (module reports and the merged root report). */
val KOVER_EXCLUDED_CLASSES = arrayOf(
    "*\$\$serializer",
    "*.TestPaths",
    // knotengruen.editor-assets: bundled editor files
    "*.EditorFiles",
    "*.EditorFiles\$*",
)

/** Kover 0.6.1 with the baseline IntelliJ coverage engine version (catalog `intellij-coverage`). */
fun Project.configureKoverEngine(kover: KoverProjectConfig) {
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    kover.engine.set(IntellijEngine(libs.findVersion("intellij-coverage").get().requiredVersion))
}
