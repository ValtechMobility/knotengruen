package io.github.valtechmobility.knotengruen.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Typed node configuration (`NodeConfig.decode`, `decodeCredentials`). */
class NodeConfigDecodeTest {
    @Serializable
    data class AssetConfig(
        val name: String = "",
        val url: String,
        val retries: Int = 0,
        val timeout: Double = 0.0,
        val enabled: Boolean = false,
        val topics: List<String> = emptyList(),
        val server: String? = null,
    )

    @Serializable
    data class AssetCredentials(val user: String = "", val token: String)

    @Serializable
    data class PortCredentials(val user: String = "", val token: String, val port: Int = 0)

    @Serializable
    data class MapConfig(
        val url: String,
        val topics: List<String> = emptyList(),
        val limits: Map<String, Int> = emptyMap(),
        val retries: Int = 0,
    )

    /** A custom serializer that fails with an IllegalStateException quoting the value. */
    object FailingSerializer : kotlinx.serialization.KSerializer<String> {
        override val descriptor = kotlinx.serialization.descriptors.buildClassSerialDescriptor("failing")
        override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): String {
            val element = (decoder as kotlinx.serialization.json.JsonDecoder).decodeJsonElement()
            error("bad value $element")
        }
        override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: String): Unit = error("unused")
    }

    @Serializable
    data class WithToken(val url: String, val token: String? = null)

    @Serializable
    data class Loose(val a: Double? = 1.0, val b: String = "default")

    private fun config(json: String, credentials: String = "{}") =
        NodeConfig(KgJson.parse(json) as KgObject, KgJson.parse(credentials) as KgObject)

    private val editorJson =
        """{"id":"n1","type":"asset","z":"f1","name":"cache","url":"https://a.example","retries":3,""" +
            """"timeout":2.5,"enabled":true,"topics":["a","b"],"server":null,"x":120,"y":80,"wires":[["n2"]]}"""

    @Test
    fun decodesTheConfigurationIgnoringEditorFields() {
        val decoded = config(editorJson).decode<AssetConfig>()
        assertEquals(AssetConfig("cache", "https://a.example", 3, 2.5, true, listOf("a", "b"), null), decoded)
    }

    @Test
    fun decodesWithAnExplicitDeserializer() {
        assertEquals("https://a.example", config(editorJson).decode(AssetConfig.serializer()).url)
    }

    @Test
    fun theDefaultJsonAcceptsEditorStyleValues() {
        // the editor stores numbers typed into text fields as strings; integral numbers are written without ".0"
        val decoded = config("""{"id":"n","type":"t","url":"u","retries":"4","timeout":5,"enabled":"true"}""")
            .decode<AssetConfig>()
        assertEquals(4, decoded.retries)
        assertEquals(5.0, decoded.timeout)
        assertTrue(decoded.enabled)
    }

    @Test
    fun theDefaultJsonIsLenientAndIgnoresUnknownKeys() {
        assertTrue(NodeConfig.defaultJson.configuration.ignoreUnknownKeys)
        assertTrue(NodeConfig.defaultJson.configuration.isLenient)
    }

    @Test
    fun aCustomJsonIsUsed() {
        val strict = Json { ignoreUnknownKeys = false }
        val e = assertFailsWith<NodeConfigException> { config(editorJson).decode<AssetConfig>(strict) }
        assertTrue("unknown property" in e.message!!, e.message)
    }

    @Test
    fun credentialsAreNotPartOfTheConfiguration() {
        val c = config(editorJson, """{"user":"u","token":"secret"}""")
        assertEquals(AssetCredentials("u", "secret"), c.decodeCredentials<AssetCredentials>())
        assertEquals("secret", c.decodeCredentials(AssetCredentials.serializer()).token)
        assertEquals(null, c.decode<WithToken>().token)
    }

    @Test
    fun undefinedNaNAndSpecialValuesMapLikeJsonStringify() {
        val raw = KgObject().also {
            it["id"] = KgString("n")
            it["type"] = KgString("t")
            it["a"] = KgNumber(Double.NaN)
            it["b"] = KgUndefined
        }
        assertEquals(Loose(null, "default"), NodeConfig(raw).decode<Loose>())
    }

    @Test
    fun failuresNameTheNodeAndThePropertyButNoValue() {
        val e = assertFailsWith<NodeConfigException> {
            config("""{"id":"n9","type":"asset","retries":3}""").decode<AssetConfig>()
        }
        assertEquals("n9", e.nodeId)
        assertEquals("asset", e.nodeType)
        assertEquals("Invalid configuration of node n9 (asset): missing 'url'", e.message)
        assertEquals(null, e.cause)
        val wrongType = assertFailsWith<NodeConfigException> {
            config("""{"id":"n9","type":"asset","url":"u","retries":"env-secret"}""").decode<AssetConfig>()
        }
        assertEquals("Invalid configuration of node n9 (asset): invalid value at $.retries", wrongType.message)
        assertEquals(null, wrongType.cause)
        val unknown = assertFailsWith<NodeConfigException> {
            config("""{"url":"u","extra":"env-secret"}""").decode<AssetConfig>(Json { ignoreUnknownKeys = false })
        }
        assertEquals("Invalid configuration of node ? (?): unknown property 'extra'", unknown.message)
    }

    @Test
    fun credentialFailuresDoNotRevealTheValues() {
        val secret = "s3cr3t-pw"
        listOf(
            """{"user":"u","token":{"secret":"$secret"}}""" to "invalid value at $.token",
            """{"user":"u","token":"t","port":"$secret"}""" to "invalid value at $.port",
            """{"user":"u"}""" to "missing 'token'"
        ).forEach { (credentials, reason) ->
            val e = assertFailsWith<NodeConfigException> {
                config("""{"id":"n9","type":"asset"}""", credentials).decodeCredentials<PortCredentials>()
            }
            assertEquals("n9", e.nodeId)
            assertEquals("Invalid credentials of node n9 (asset): $reason", e.message)
            assertEquals(null, e.cause)
            assertFalse(secret in e.stackTraceToString(), e.stackTraceToString())
        }
    }

    @Test
    fun configurationFailuresDoNotRevealTheValues() {
        val secret = "env-s3cr3t"
        listOf(
            """{"url":"u","retries":"$secret"}""" to "invalid value at $.retries",
            // jvm (kotlinx-serialization 1.7): "$.1", js (1.11): "$.topics[1]"
            """{"url":"u","topics":["a",{"x":"$secret"}]}""" to "invalid value at $.",
            // a value that looks like a path to a map key or an unknown property is not reflected
            """{"url":"u","limits":{"$secret":"at element: $.$secret"}}""" to "does not match"
        ).forEach { (json, reason) ->
            val e = assertFailsWith<NodeConfigException> {
                NodeConfig(KgJson.parse(json) as KgObject).decode<MapConfig>()
            }
            assertTrue(e.message!!.startsWith("Invalid configuration of node ? (?): "), e.message)
            assertTrue(reason in e.message!!, e.message)
            assertFalse(secret in e.stackTraceToString(), e.stackTraceToString())
        }
    }

    @Test
    fun customSerializerFailuresDoNotRevealTheValues() {
        val e = assertFailsWith<NodeConfigException> {
            config("""{"id":"n9","type":"asset","url":"s3cr3t"}""").decode(FailingSerializer)
        }
        assertEquals("Invalid configuration of node n9 (asset): does not match failing", e.message)
        assertFalse("s3cr3t" in e.stackTraceToString())
    }

    @Test
    fun aConfigWithoutIdOrTypeStillReportsTheFailure() {
        val e = assertFailsWith<NodeConfigException> { NodeConfig(KgObject()).decode<AssetConfig>() }
        assertEquals(null, e.nodeId)
        assertEquals(null, e.nodeType)
        assertTrue(e.message!!.startsWith("Invalid configuration of node ? (?): "), e.message)
    }
}
