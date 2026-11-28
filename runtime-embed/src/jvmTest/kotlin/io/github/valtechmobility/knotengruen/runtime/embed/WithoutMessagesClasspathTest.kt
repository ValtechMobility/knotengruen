package io.github.valtechmobility.knotengruen.runtime.embed

import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * D48: run by `jvmTestWithoutMessages` with the `*-messages` artifacts excluded from the classpath (system property
 * `knotengruen.withoutMessages`), next to `KnotengruenMessagesTest.without catalogs texts are keys`, which then proves
 * that a plain JVM host may leave the catalogs out; in `jvmTest` the catalogs are on the classpath.
 */
class WithoutMessagesClasspathTest {
    @Test
    fun `the catalog classes are on the classpath unless excluded`() {
        val excluded = System.getProperty("knotengruen.withoutMessages") == "true"
        listOf(
            "io.github.valtechmobility.knotengruen.core.runtime.messages.CoreRuntimeMessages",
            "io.github.valtechmobility.knotengruen.nodes.host.messages.HostMessages"
        ).forEach { name ->
            runCatching { Class.forName(name) }.isSuccess shouldBe !excluded
        }
    }
}
