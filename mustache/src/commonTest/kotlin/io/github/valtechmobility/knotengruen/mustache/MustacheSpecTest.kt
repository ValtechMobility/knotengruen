package io.github.valtechmobility.knotengruen.mustache

import io.github.valtechmobility.knotengruen.core.model.KgJson
import kotlin.test.Test
import kotlin.test.fail

/** One case of the official mustache spec; see the generated `Spec*.kt` files and `spec-gen/gen.js`. */
internal data class MustacheSpecCase(
    val name: String,
    val data: String,
    val template: String,
    val partials: Map<String, String> = emptyMap(),
    val expected: String,
    val specExpected: String = expected,
)

/**
 * Runs the mustache spec (comments, delimiters, interpolation, inverted, partials, sections).
 * Skipped: `~lambdas` (no JS functions in our value model), `~inheritance` and `~dynamic-names`
 * (not supported by mustache.js 4.2.0 either).
 */
class MustacheSpecTest {
    private fun run(cases: List<MustacheSpecCase>) {
        val failures = cases.mapNotNull { case ->
            val actual = try {
                Mustache.render(case.template, KgJson.parse(case.data)) { case.partials[it] }
            } catch (e: MustacheException) {
                "ERROR: ${e.message}"
            }
            if (actual == case.expected) {
                null
            } else {
                "${case.name}: expected <${case.expected}> but was <$actual>"
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test fun comments() = run(SpecComments.cases)

    @Test fun delimiters() = run(SpecDelimiters.cases)

    @Test fun interpolation() = run(SpecInterpolation.cases)

    @Test fun inverted() = run(SpecInverted.cases)

    @Test fun partials() = run(SpecPartials.cases)

    @Test fun sections() = run(SpecSections.cases)
}
