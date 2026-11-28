// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra.editor

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.LocationSwitchNode
import io.github.valtechmobility.knotengruen.nodes.extra.StartNode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.test.Test

/** R-EXTRA-1, R-EXTRA-2. */
class ExtraNodeSetTest {
    @Test
    fun `ExtraNodes registers its types in their node sets`() {
        ExtraNodes().types.map { it.type to it.nodeSet } shouldContainExactly listOf(
            "start" to "knotengruen-extra/start",
            "datetime_switch" to "knotengruen-extra/datetime_switch",
            "location_switch" to "knotengruen-extra/location_switch"
        )
        ExtraNodeSet.ALL.map { it.id } shouldContainExactly listOf(
            "knotengruen-extra/start",
            "knotengruen-extra/datetime_switch",
            "knotengruen-extra/location_switch"
        )
        ExtraNodeSet.START.module shouldBe "knotengruen-extra"
        ExtraNodeSet.START.name shouldBe "start"
        ExtraNodeSet.START.types shouldContainExactly listOf("start")
        ExtraNodeSet.forTypes(ExtraNodes().types) shouldContainExactly ExtraNodeSet.ALL
        ExtraNodeSet.forTypes(listOf(StartNode.type)) shouldContainExactly listOf(ExtraNodeSet.START)
        ExtraNodeSet.forTypes(emptyList()) shouldContainExactly emptyList()
    }

    @Test
    fun `start editor definition follows R-EXTRA-2`() {
        val html = ExtraNodeSet.START.html
        html shouldContain """data-template-name="start""""
        html shouldContain "RED.nodes.registerType('start',"
        html shouldContain "category: 'common'"
        html shouldContain "color: '#a6bbcf'"
        html shouldContain "icon: \"inject.svg\""
        html shouldContain "inputs: 0"
        html shouldContain "outputs: 1"
        html shouldContain "name: { value: \"\" }"
        // R-EXTRA-19: inject's property list; existing nodes without props keep sending {_msgid}
        html shouldContain "props: { value: [] }"
        html shouldContain """<ol id="node-input-property-container"></ol>"""
        html shouldContain "eList.editableList({"
        html shouldContain "default: prop.vt || 'date'"
        html shouldContain "typedInput('value') || \"payload\""
        html shouldContain "this.props = props;"
        html shouldContain "return this.name || \"start\";"
        html shouldContain """data-help-name="start""""
        html shouldNotContain "button:"
        ExtraNodeSet.START.messagesEnUs shouldBe null
    }

    @Test
    fun `datetime_switch editor definition follows R-EXTRA-12`() {
        val set = ExtraNodeSet.DATETIME_SWITCH
        set.id shouldBe "knotengruen-extra/datetime_switch"
        set.types shouldContainExactly listOf("datetime_switch")
        val html = set.html
        html shouldContain """data-template-name="datetime_switch""""
        html shouldContain """RED.nodes.registerType("datetime_switch","""
        html shouldContain """category: "function""""
        html shouldContain """color: "#E2D96E""""
        html shouldContain """icon: "switch.svg""""
        html shouldContain "inputs: 1"
        // two parameters: Node-RED treats a returned string as "invalid" only for 3.x-style validators
        html shouldContain "validate: function(rules, opt) {"
        html shouldContain """id="node-input-outputs""""
        html shouldContain """data-help-name="datetime_switch""""
        html shouldNotContain """data-help-name="switch""""
        html shouldContain """data-i18n="[html]datetime_switch.tip""""
        listOf("property", "checkall", "repair", "vt2").forEach { html shouldNotContain "$it:" }
        val messages = KgJson.parse(set.messagesEnUs!!) as KgObject
        val catalog = messages["datetime_switch"] as KgObject
        catalog["paletteLabel"] shouldBe KgString("Datetime Switch")
        // every key used by the editor exists in the catalog
        Regex("""_\("(?:knotengruen-extra/datetime_switch:)?datetime_switch\.([A-Za-z_.-]+)"""").findAll(html)
            .map { it.groupValues[1] }.toSet().also { it.size shouldBe 9 }.forEach { key ->
                val value = key.split('.').fold(catalog as KgValue) { node, part -> (node as KgObject)[part] }
                withClue(key) { (value is KgString) shouldBe true }
            }
    }

    @Test
    fun `location_switch editor definition follows R-EXTRA-17`() {
        val set = ExtraNodeSet.LOCATION_SWITCH
        set.id shouldBe "knotengruen-extra/location_switch"
        set.types shouldContainExactly listOf("location_switch")
        val html = set.html
        html shouldContain """data-template-name="location_switch""""
        html shouldContain """RED.nodes.registerType("location_switch","""
        html shouldContain """category: "function""""
        html shouldContain """color: "#a6bbcf""""
        html shouldContain """icon: "switch.svg""""
        html shouldNotContain "switch.png"
        html shouldContain "inputs: 1"
        html shouldContain "validate: function(rules, opt) {"
        html shouldContain """id="node-input-outputs""""
        html shouldContain """data-help-name="location_switch""""
        html shouldNotContain """data-help-name="switch""""
        // unique map ids per editor session, no sorting of "otherwise"
        html shouldContain """"node-input-lsw-map-" + (++mapCounter)"""
        html shouldNotContain "sort("
        html shouldContain "CIRCLE_POINTS = 32"
        // tiles: from the set's map-tiles.json (R-EXTRA-18), not hard-coded
        html shouldNotContain "tile.openstreetmap.org"
        html shouldContain "\"location_switch/map-tiles.json\""
        // one world without copies (no longitudes beyond ±180), full coordinate precision
        html shouldContain "noWrap: true"
        html shouldContain "maxBounds: world"
        html shouldContain "toGeoJSON(false)"
        val messages = KgJson.parse(set.messagesEnUs!!) as KgObject
        val catalog = messages["location_switch"] as KgObject
        catalog["paletteLabel"] shouldBe KgString("Location Switch")
        html shouldContain """data-i18n="[html]location_switch.tip""""
        (catalog["tip"] is KgString) shouldBe true
        // every key used by the editor exists in the catalog
        Regex("""_\((?:NS \+ )?"location_switch\.([A-Za-z_.-]+)"""").findAll(html)
            .map { it.groupValues[1] }.toSet().also { it.size shouldBe 8 }.forEach { key ->
                val value = key.split('.').fold(catalog as KgValue) { node, part -> (node as KgObject)[part] }
                withClue(key) { (value is KgString) shouldBe true }
            }
    }

    @Test
    fun `location_switch ships Leaflet and leaflet-geoman as editor files`() {
        val files = ExtraNodeSet.LOCATION_SWITCH.files.associateBy { it.path }
        files.keys shouldBe setOf(
            "resources/knotengruen-extra/leaflet-geoman/LICENSE.txt",
            "resources/knotengruen-extra/leaflet-geoman/THIRD-PARTY-LICENSES.txt",
            "resources/knotengruen-extra/leaflet-geoman/leaflet-geoman.css",
            "resources/knotengruen-extra/leaflet-geoman/leaflet-geoman.min.js",
            "resources/knotengruen-extra/leaflet/LICENSE.txt",
            "resources/knotengruen-extra/leaflet/images/layers-2x.png",
            "resources/knotengruen-extra/leaflet/images/layers.png",
            "resources/knotengruen-extra/leaflet/images/marker-icon-2x.png",
            "resources/knotengruen-extra/leaflet/images/marker-icon.png",
            "resources/knotengruen-extra/leaflet/images/marker-shadow.png",
            "resources/knotengruen-extra/leaflet/leaflet.css",
            "resources/knotengruen-extra/leaflet/leaflet.js",
            "resources/knotengruen-extra/location_switch/map-tiles.json"
        )
        val leaflet = files.getValue("resources/knotengruen-extra/leaflet/leaflet.js")
        leaflet.contentType shouldBe "application/javascript"
        leaflet.bytes().size shouldBe 147_552
        leaflet.bytes().decodeToString() shouldContain "Leaflet 1.9.4"
        files.getValue("resources/knotengruen-extra/leaflet-geoman/leaflet-geoman.min.js").bytes().size shouldBe
            293_712
        files.getValue("resources/knotengruen-extra/leaflet/leaflet.css").contentType shouldBe "text/css"
        files.getValue("resources/knotengruen-extra/leaflet/images/layers.png").contentType shouldBe "image/png"
        // the editor loads them relative to the editor URL
        listOf(
            "leaflet/leaflet.js",
            "leaflet/leaflet.css",
            "leaflet-geoman/leaflet-geoman.min.js",
            "leaflet-geoman/leaflet-geoman.css"
        )
            .forEach { ExtraNodeSet.LOCATION_SWITCH.html shouldContain "\"$it\"" }
        ExtraNodeSet.LOCATION_SWITCH.html shouldContain "\"resources/knotengruen-extra/\""
        ExtraNodeSet.START.files shouldBe emptyList()
        ExtraNodeSet.DATETIME_SWITCH.files shouldBe emptyList()
    }

    private fun tilesJson(set: ExtraNodeSet): KgObject {
        val file = set.files.single { it.path == "resources/knotengruen-extra/location_switch/map-tiles.json" }
        file.contentType shouldBe "application/json"
        return KgJson.parse(file.bytes().decodeToString()) as KgObject
    }

    @Test
    fun `location_switch map tiles default to OpenStreetMap with its attribution (R-EXTRA-18)`() {
        val tiles = tilesJson(ExtraNodeSet.LOCATION_SWITCH)
        tiles["url"] shouldBe KgString("https://tile.openstreetmap.org/{z}/{x}/{y}.png")
        (tiles["attribution"] as KgString).value shouldContain
            "<a href=\"https://www.openstreetmap.org/copyright\" target=\"_blank\">OpenStreetMap</a> contributors"
        KgJson.stringify(tiles["maxZoom"]!!) shouldBe "19"
        ExtraNodeSet.forTypes(ExtraNodes().types) shouldContainExactly ExtraNodeSet.ALL
    }

    @Test
    fun `location_switch map tiles are configurable by the host (R-EXTRA-18)`() {
        val custom = MapTiles("https://tiles.example.com/{z}/{x}/{y}.png", "&copy; Example \"tiles\"", maxZoom = 17)
        val sets = ExtraNodeSet.forTypes(ExtraNodes().types, custom)
        sets.map { it.id } shouldContainExactly ExtraNodeSet.ALL.map { it.id }
        val set = sets.single { it.id == ExtraNodeSet.LOCATION_SWITCH_ID }
        val tiles = tilesJson(set)
        tiles["url"] shouldBe KgString("https://tiles.example.com/{z}/{x}/{y}.png")
        tiles["attribution"] shouldBe KgString("&copy; Example \"tiles\"")
        KgJson.stringify(tiles["maxZoom"]!!) shouldBe "17"
        set.html shouldBe ExtraNodeSet.LOCATION_SWITCH.html
        set.files.size shouldBe ExtraNodeSet.LOCATION_SWITCH.files.size
        ExtraNodeSet.forTypes(
            ExtraNodes().types.filter {
                it.type == LocationSwitchNode.TYPE
            },
            MapTiles.OPEN_STREET_MAP
        ).single().files
            .map { it.path } shouldContainExactly ExtraNodeSet.LOCATION_SWITCH.files.map { it.path }
    }

    @Test
    fun `MapTiles rejects a URL template without z, x and y`() {
        shouldThrow<IllegalArgumentException> { MapTiles("https://tiles.example.com/tile.png", "x") }
        shouldThrow<IllegalArgumentException> {
            MapTiles("https://tiles.example.com/{z}/{x}/{y}.png", "x", maxZoom = 0)
        }
        MapTiles.OPEN_STREET_MAP.maxZoom shouldBe 19
    }
}
