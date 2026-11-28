// GENERATED from the official mustache spec — do not edit by hand.
// Source: https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/specs/partials.json
// Licence: MIT, Copyright (c) 2010-2022 Mustache Contributors (see
// https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/LICENSE). Expected values are
// mustache.js 4.2.0 outputs (the version bundled with Node-RED 5.0.8); where they differ from the spec, `specExpected`
// records the spec's value.
package io.github.valtechmobility.knotengruen.mustache

internal object SpecPartials {
    val cases = listOf(
        MustacheSpecCase(
            name = "Basic Behavior",
            data = "{}",
            template = "\"{{>text}}\"",
            partials = mapOf("text" to "from partial"),
            expected = "\"from partial\""
        ),
        MustacheSpecCase(
            name = "Failed Lookup",
            data = "{}",
            template = "\"{{>text}}\"",
            partials = mapOf(),
            expected = "\"\""
        ),
        MustacheSpecCase(
            name = "Context",
            data = "{\"text\":\"content\"}",
            template = "\"{{>partial}}\"",
            partials = mapOf("partial" to "*{{text}}*"),
            expected = "\"*content*\""
        ),
        MustacheSpecCase(
            name = "Recursion",
            data = "{\"content\":\"X\",\"nodes\":[{\"content\":\"Y\",\"nodes\":[]}]}",
            template = "{{>node}}",
            partials = mapOf("node" to "{{content}}<{{#nodes}}{{>node}}{{/nodes}}>"),
            expected = "X<Y<>>"
        ),
        MustacheSpecCase(
            name = "Nested",
            data = "{\"a\":\"hello\",\"b\":\"world\"}",
            template = "{{>outer}}",
            partials = mapOf("outer" to "*{{a}} {{>inner}}*", "inner" to "{{b}}!"),
            expected = "*hello world!*"
        ),
        MustacheSpecCase(
            name = "Surrounding Whitespace",
            data = "{}",
            template = "| {{>partial}} |",
            partials = mapOf("partial" to "\t|\t"),
            expected = "| \t|\t |"
        ),
        MustacheSpecCase(
            name = "Inline Indentation",
            data = "{\"data\":\"|\"}",
            template = "  {{data}}  {{> partial}}\n",
            partials = mapOf("partial" to ">\n>"),
            expected = "  |  >\n>\n"
        ),
        MustacheSpecCase(
            name = "Standalone Line Endings",
            data = "{}",
            template = "|\r\n{{>partial}}\r\n|",
            partials = mapOf("partial" to ">"),
            expected = "|\r\n>|"
        ),
        MustacheSpecCase(
            name = "Standalone Without Previous Line",
            data = "{}",
            template = "  {{>partial}}\n>",
            partials = mapOf("partial" to ">\n>"),
            expected = "  >\n  >>"
        ),
        MustacheSpecCase(
            name = "Standalone Without Newline",
            data = "{}",
            template = ">\n  {{>partial}}",
            partials = mapOf("partial" to ">\n>"),
            expected = ">\n  >\n  >"
        ),
        MustacheSpecCase(
            name = "Standalone Indentation",
            data = "{\"content\":\"<\\n->\"}",
            template = "\\\n {{>partial}}\n/\n",
            partials = mapOf("partial" to "|\n{{{content}}}\n|\n"),
            expected = "\\\n |\n <\n->\n |\n/\n"
        ),
        MustacheSpecCase(
            name = "Padding Whitespace",
            data = "{\"boolean\":true}",
            template = "|{{> partial }}|",
            partials = mapOf("partial" to "[]"),
            expected = "|[]|"
        )
    )
}
