// GENERATED from the official mustache spec — do not edit by hand.
// Source: https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/specs/delimiters.json
// Licence: MIT, Copyright (c) 2010-2022 Mustache Contributors (see
// https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/LICENSE). Expected values are
// mustache.js 4.2.0 outputs (the version bundled with Node-RED 5.0.8); where they differ from the spec, `specExpected`
// records the spec's value.
package io.github.valtechmobility.knotengruen.mustache

internal object SpecDelimiters {
    val cases = listOf(
        MustacheSpecCase(
            name = "Pair Behavior",
            data = "{\"text\":\"Hey!\"}",
            template = "{{=<% %>=}}(<%text%>)",
            expected = "(Hey!)"
        ),
        MustacheSpecCase(
            name = "Special Characters",
            data = "{\"text\":\"It worked!\"}",
            template = "({{=[ ]=}}[text])",
            expected = "(It worked!)"
        ),
        MustacheSpecCase(
            name = "Sections",
            data = "{\"section\":true,\"data\":\"I got interpolated.\"}",
            template = "[\n{{#section}}\n  {{data}}\n  |data|\n{{/section}}\n\n{{= | | =}}\n|#section|\n  {{data}}\n " +
                " |data|\n|/section|\n]\n",
            expected = "[\n  I got interpolated.\n  |data|\n\n  {{data}}\n  I got interpolated.\n]\n"
        ),
        MustacheSpecCase(
            name = "Inverted Sections",
            data = "{\"section\":false,\"data\":\"I got interpolated.\"}",
            template = "[\n{{^section}}\n  {{data}}\n  |data|\n{{/section}}\n\n{{= | | =}}\n|^section|\n  {{data}}\n " +
                " |data|\n|/section|\n]\n",
            expected = "[\n  I got interpolated.\n  |data|\n\n  {{data}}\n  I got interpolated.\n]\n"
        ),
        MustacheSpecCase(
            name = "Partial Inheritence",
            data = "{\"value\":\"yes\"}",
            template = "[ {{>include}} ]\n{{= | | =}}\n[ |>include| ]\n",
            partials = mapOf("include" to ".{{value}}."),
            expected = "[ .yes. ]\n[ .yes. ]\n"
        ),
        MustacheSpecCase(
            name = "Post-Partial Behavior",
            data = "{\"value\":\"yes\"}",
            template = "[ {{>include}} ]\n[ .{{value}}.  .|value|. ]\n",
            partials = mapOf("include" to ".{{value}}. {{= | | =}} .|value|."),
            expected = "[ .yes.  .yes. ]\n[ .yes.  .|value|. ]\n"
        ),
        MustacheSpecCase(
            name = "Surrounding Whitespace",
            data = "{}",
            template = "| {{=@ @=}} |",
            expected = "|  |"
        ),
        MustacheSpecCase(
            name = "Outlying Whitespace (Inline)",
            data = "{}",
            template = " | {{=@ @=}}\n",
            expected = " | \n"
        ),
        MustacheSpecCase(
            name = "Standalone Tag",
            data = "{}",
            template = "Begin.\n{{=@ @=}}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Indented Standalone Tag",
            data = "{}",
            template = "Begin.\n  {{=@ @=}}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Standalone Line Endings",
            data = "{}",
            template = "|\r\n{{= @ @ =}}\r\n|",
            expected = "|\r\n|"
        ),
        MustacheSpecCase(
            name = "Standalone Without Previous Line",
            data = "{}",
            template = "  {{=@ @=}}\n=",
            expected = "="
        ),
        MustacheSpecCase(
            name = "Standalone Without Newline",
            data = "{}",
            template = "=\n  {{=@ @=}}",
            expected = "=\n"
        ),
        MustacheSpecCase(
            name = "Pair with Padding",
            data = "{}",
            template = "|{{= @   @ =}}|",
            expected = "||"
        )
    )
}
