// GENERATED from the official mustache spec — do not edit by hand.
// Source: https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/specs/comments.json
// Licence: MIT, Copyright (c) 2010-2022 Mustache Contributors (see
// https://github.com/mustache/spec/blob/e8ec001db7f594521e773c34866aca2b5d6b0037/LICENSE). Expected values are
// mustache.js 4.2.0 outputs (the version bundled with Node-RED 5.0.8); where they differ from the spec, `specExpected`
// records the spec's value.
package io.github.valtechmobility.knotengruen.mustache

internal object SpecComments {
    val cases = listOf(
        MustacheSpecCase(
            name = "Inline",
            data = "{}",
            template = "12345{{! Comment Block! }}67890",
            expected = "1234567890"
        ),
        MustacheSpecCase(
            name = "Multiline",
            data = "{}",
            template = "12345{{!\n  This is a\n  multi-line comment...\n}}67890\n",
            expected = "1234567890\n"
        ),
        MustacheSpecCase(
            name = "Standalone",
            data = "{}",
            template = "Begin.\n{{! Comment Block! }}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Indented Standalone",
            data = "{}",
            template = "Begin.\n  {{! Indented Comment Block! }}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Standalone Line Endings",
            data = "{}",
            template = "|\r\n{{! Standalone Comment }}\r\n|",
            expected = "|\r\n|"
        ),
        MustacheSpecCase(
            name = "Standalone Without Previous Line",
            data = "{}",
            template = "  {{! I'm Still Standalone }}\n!",
            expected = "!"
        ),
        MustacheSpecCase(
            name = "Standalone Without Newline",
            data = "{}",
            template = "!\n  {{! I'm Still Standalone }}",
            expected = "!\n"
        ),
        MustacheSpecCase(
            name = "Multiline Standalone",
            data = "{}",
            template = "Begin.\n{{!\nSomething's going on here...\n}}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Indented Multiline Standalone",
            data = "{}",
            template = "Begin.\n  {{!\n    Something's going on here...\n  }}\nEnd.\n",
            expected = "Begin.\nEnd.\n"
        ),
        MustacheSpecCase(
            name = "Indented Inline",
            data = "{}",
            template = "  12 {{! 34 }}\n",
            expected = "  12 \n"
        ),
        MustacheSpecCase(
            name = "Surrounding Whitespace",
            data = "{}",
            template = "12345 {{! Comment Block! }} 67890",
            expected = "12345  67890"
        ),
        MustacheSpecCase(
            name = "Variable Name Collision",
            data = "{\"! comment\":1,\"! comment \":2,\"!comment\":3,\"comment\":4}",
            template = "comments never show: >{{! comment }}<",
            expected = "comments never show: ><"
        )
    )
}
