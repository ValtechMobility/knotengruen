package io.github.valtechmobility.knotengruen.core.runtime

/** Source of process environment variables (Node.js `process.env`); hosts supply the platform variant. */
public fun interface EnvSource {
    public operator fun get(name: String): String?

    public companion object {
        public val Empty: EnvSource = EnvSource { null }
        public fun of(values: Map<String, String>): EnvSource = EnvSource { values[it] }
    }
}
