package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.assertTrue

/** Parses a JSON literal into a [KgValue] (test shorthand for JS object literals). */
internal fun kg(json: String): KgValue = KgJson.parse(json)

internal fun kgObj(json: String): KgObject = KgJson.parse(json) as KgObject

/** Asserts structural equality like should.js `eql`. */
internal fun assertEql(expected: KgValue, actual: KgValue) {
    assertTrue(expected.deepEquals(actual), "expected <$expected> but was <$actual>")
}
