plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.serialization.gradle.plugin)
    implementation(libs.agp.gradle.plugin)
    implementation(libs.kover.gradle.plugin)
    implementation(libs.intellij.coverage.reporter)
    implementation(libs.ktlint.gradle.plugin)
    implementation(libs.detekt.gradle.plugin)
}
