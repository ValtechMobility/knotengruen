package io.github.valtechmobility.knotengruen.nodes.network

actual object Platform {
    actual val testCaTrustedProcessWide: Boolean = false
    actual val strictResponseParser: Boolean = false
    actual val defaultUserAgentPrefix: String? = "okhttp/"
}

/** The OkHttp version on the runtime classpath, read reflectively (`OkHttp.VERSION` is inlined at compile time). */
internal val okHttpRuntimeVersion: String
    get() = Class.forName("okhttp3.OkHttp").getField("VERSION").get(null) as String

/** 4.12.0 (the preferred version); `jvmTestOkHttpMinimum` sets the lowest accepted one, 4.9.3. */
internal val expectedOkHttpVersion: String
    get() = System.getProperty("knotengruen.expectedOkHttpVersion") ?: "4.12.0"
