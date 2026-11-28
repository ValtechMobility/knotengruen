package io.github.valtechmobility.knotengruen.testkit

internal actual fun environmentVariable(name: String): String? {
    val value: dynamic = js("process.env")[name]
    return value as? String
}
