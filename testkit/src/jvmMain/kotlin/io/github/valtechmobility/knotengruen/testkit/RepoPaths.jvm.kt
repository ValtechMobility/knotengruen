package io.github.valtechmobility.knotengruen.testkit

internal actual fun environmentVariable(name: String): String? = System.getenv(name)
