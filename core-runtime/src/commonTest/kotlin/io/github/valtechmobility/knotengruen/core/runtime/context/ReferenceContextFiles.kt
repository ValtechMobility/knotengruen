// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.context

/**
 * Context files written by Node-RED 5.0.8's `localfilesystem` store (relative to `<dir>/context`), generated with
 * `node tools/reference/localfilesystem-fixtures.js <abs path of tools/reference> <tmp dir>`.
 */
internal object ReferenceContextFiles {
    /** The operations of `writeFixtureOperations`; identical with and without cache. */
    val written: Map<String, String> = mapOf(
        "flow1/flow.json" to
            "{\n    \"obj\": {\n        \"a\": 1,\n        \"b\": [\n            1,\n            2.5,\n            -3,\n            1e+21,\n            0.000001,\n            1e-7\n        ],\n        \"c\": {\n            \"d\": null,\n            \"e\": true,\n            \"f\": false\n        },\n        \"empty\": {},\n        \"emptyArr\": []\n    },\n    \"str\": \"quote\\\" backslash\\\\ nl\\n tab\\t uni\u00e9\u20ac \ud83d\ude00 ctrl\\u0001\",\n    \"nested\": {\n        \"deep\": {\n            \"value\": \"x\"\n        }\n    }\n}",
        "flow1/n1.json" to
            "{\n    \"date\": \"2024-01-02T03:04:05.006Z\",\n    \"buf\": {\n        \"type\": \"Buffer\",\n        \"data\": [\n            1,\n            2,\n            255\n        ]\n    },\n    \"arr\": [\n        [\n            1,\n            2\n        ],\n        [\n            {\n                \"x\": \"y\"\n            }\n        ],\n        null,\n        \"s\"\n    ]\n}",
        "flow2/n2.json" to
            "{\n    \"circ\": {\n        \"name\": \"c\",\n        \"list\": [\n            1,\n            null\n        ]\n    }\n}",
        "global/global.json" to
            "{\n    \"foo\": \"bar\",\n    \"num\": 42\n}"
    )

    /** Pending writes of n1:flow1, n2:flow1 and flowX, then `clean(["flow1","n1"])` and `close()` with cache. */
    val cleanQuirk: Map<String, String> = mapOf(
        "flow1/n1.json" to
            "{\n    \"a\": 1\n}",
        "flow1/n2.json" to
            "{}",
        "flowX/flow.json" to
            "{}"
    )
}
