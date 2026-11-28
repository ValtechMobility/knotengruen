// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

/** R-EXTRA-14 (parsing) and R-EXTRA-16 ("inside"), including the "location_switch geofencing" feature rows. */
class GeoJsonAreasTest {
    /** A closed GeoJSON ring `[lng, lat]` of the axis-aligned square (lat0, lng0)-(lat1, lng1). */
    private fun square(lat0: Double, lng0: Double, lat1: Double, lng1: Double, clockwise: Boolean = false): String {
        val ring = listOf(lng0 to lat0, lng1 to lat0, lng1 to lat1, lng0 to lat1, lng0 to lat0)
            .let { if (clockwise) it.reversed() else it }
        return ring.joinToString(",", "[", "]") { "[${it.first},${it.second}]" }
    }

    private fun collection(vararg geometries: String): KgValue = KgJson.parse(
        geometries.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") {
            """{"type":"Feature","properties":{},"geometry":$it}"""
        }
    )

    private fun polygon(vararg rings: String) = """{"type":"Polygon","coordinates":[${rings.joinToString(",")}]}"""

    private fun parse(value: KgValue): GeoJsonAreas = GeoJsonAreas.parse(value).getOrThrow()

    /** The problem as the default build reports it (the key translated with the node's catalog, D48). */
    private fun errorOf(value: KgValue): String {
        val e = GeoJsonAreas.parse(value).exceptionOrNull() as GeoJsonAreas.MalformedGeoJson
        e.message shouldBe e.key
        return I18n(
            ExtraNodes().messages
        ).translate("${ExtraNodes.LOCATION_SWITCH_ID}:location_switch.geojson.${e.key}", e.params)
    }

    private val unitSquare = parse(collection(polygon(square(0.0, 0.0, 2.0, 2.0))))

    @Test
    fun `The position decides the output`() {
        unitSquare.contains(1.0, 1.0) shouldBe true
        unitSquare.contains(1.0, 3.0) shouldBe false
        unitSquare.contains(3.0, 1.0) shouldBe false
        unitSquare.contains(-1.0, -1.0) shouldBe false
    }

    @Test
    fun `A hole is outside`() {
        val area = parse(collection(polygon(square(0.0, 0.0, 4.0, 4.0), square(1.0, 1.0, 3.0, 3.0))))
        area.contains(2.0, 2.0) shouldBe false
        area.contains(0.5, 0.5) shouldBe true
        area.contains(3.5, 2.0) shouldBe true
    }

    @Test
    fun `Any polygon of a MultiPolygon counts`() {
        val area = parse(
            collection(
                """{"type":"MultiPolygon","coordinates":[[${square(
                    0.0,
                    0.0,
                    1.0,
                    1.0
                )}],[${square(5.0, 5.0, 6.0, 6.0)}]]}"""
            )
        )
        area.contains(5.5, 5.5) shouldBe true
        area.contains(0.5, 0.5) shouldBe true
        area.contains(3.0, 3.0) shouldBe false
    }

    @Test
    fun `any feature of the collection counts`() {
        val area = parse(collection(polygon(square(0.0, 0.0, 1.0, 1.0)), polygon(square(10.0, 10.0, 11.0, 11.0))))
        area.contains(10.5, 10.5) shouldBe true
        area.contains(5.0, 5.0) shouldBe false
    }

    @Test
    fun `the winding order does not matter`() {
        val area = parse(
            collection(polygon(square(0.0, 0.0, 4.0, 4.0, clockwise = true), square(1.0, 1.0, 3.0, 3.0)))
        )
        area.contains(0.5, 0.5) shouldBe true
        area.contains(2.0, 2.0) shouldBe false
    }

    @Test
    fun `coordinates are GeoJSON lng-lat order`() {
        // a tall thin rectangle: lng 0..1, lat 0..10
        val area = parse(collection(polygon("[[0,0],[1,0],[1,10],[0,10],[0,0]]")))
        area.contains(lat = 5.0, lng = 0.5) shouldBe true
        area.contains(lat = 0.5, lng = 5.0) shouldBe false
    }

    @Test
    fun `double precision is kept`() {
        // a 1e-7 degree (~1 cm) wide strip next to a large coordinate: lost with Float
        val area = parse(
            collection(
                polygon(
                    "[[13.4050001,52.52],[13.4050002,52.52],[13.4050002,52.53],[13.4050001,52.53],[13.4050001,52.52]]"
                )
            )
        )
        area.contains(52.525, 13.40500015) shouldBe true
        area.contains(52.525, 13.40500025) shouldBe false
        area.contains(52.525, 13.40500005) shouldBe false
    }

    @Test
    fun `a concave polygon`() {
        // U shape opening to the north
        val area = parse(collection(polygon("[[0,0],[3,0],[3,3],[2,3],[2,1],[1,1],[1,3],[0,3],[0,0]]")))
        area.contains(2.0, 0.5) shouldBe true
        area.contains(2.0, 1.5) shouldBe false
        area.contains(2.0, 2.5) shouldBe true
    }

    @Test
    fun `unclosed rings are closed implicitly`() {
        val area = parse(collection(polygon("[[0,0],[2,0],[2,2],[0,2]]")))
        area.contains(1.0, 1.0) shouldBe true
        area.contains(1.0, 3.0) shouldBe false
    }

    @Test
    fun `non-polygon features are ignored and reported`() {
        val area = parse(
            collection(
                """{"type":"Point","coordinates":[1,1]}""",
                polygon(square(0.0, 0.0, 2.0, 2.0)),
                """{"type":"LineString","coordinates":[[0,0],[1,1]]}"""
            )
        )
        area.ignored shouldContainExactly listOf("Point", "LineString")
        area.contains(1.0, 1.0) shouldBe true
    }

    @Test
    fun `a feature without geometry is ignored`() {
        val area =
            parse(KgJson.parse("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":null}]}"""))
        area.ignored shouldContainExactly listOf("null")
        area.contains(0.0, 0.0) shouldBe false
    }

    @Test
    fun `an empty collection contains nothing`() {
        val area = parse(collection())
        area.ignored.shouldBeEmpty()
        area.contains(0.0, 0.0) shouldBe false
    }

    @Test
    fun `a bare Feature or geometry is accepted`() {
        parse(KgJson.parse("""{"type":"Feature","geometry":${polygon(square(0.0, 0.0, 2.0, 2.0))}}"""))
            .contains(1.0, 1.0) shouldBe true
        parse(KgJson.parse(polygon(square(0.0, 0.0, 2.0, 2.0)))).contains(1.0, 1.0) shouldBe true
    }

    @Test
    fun `a JSON string is parsed`() {
        parse(KgString(polygon(square(0.0, 0.0, 2.0, 2.0)))).contains(1.0, 1.0) shouldBe true
        errorOf(KgString("{not json")) shouldContain "invalid JSON"
    }

    @Test
    fun `malformed GeoJSON is an error`() {
        errorOf(KgUndefined) shouldContain "GeoJSON object"
        errorOf(KgNumber(1.0)) shouldContain "GeoJSON object"
        errorOf(KgJson.parse("""{"type":"Banana"}""")) shouldContain "Banana"
        errorOf(KgJson.parse("""{"type":"FeatureCollection"}""")) shouldContain "features"
        errorOf(KgJson.parse("""{"type":"FeatureCollection","features":[1]}""")) shouldContain "feature 1"
        errorOf(KgJson.parse("""{"type":"Polygon"}""")) shouldContain "coordinates"
        errorOf(KgJson.parse("""{"type":"Polygon","coordinates":[[[0,0],[1,0]]]}""")) shouldContain "3 positions"
        errorOf(KgJson.parse("""{"type":"Polygon","coordinates":[[[0,0],[1,0],[0,0]]]}""")) shouldContain
            "3 positions"
        errorOf(KgJson.parse("""{"type":"Polygon","coordinates":[[[0,0],[1,"x"],[1,1]]]}""")) shouldContain "position"
        errorOf(KgJson.parse("""{"type":"Polygon","coordinates":[[[0,0],[1],[1,1]]]}""")) shouldContain "position"
        errorOf(KgJson.parse("""{"type":"Polygon","coordinates":[]}""")) shouldContain "ring"
        errorOf(KgJson.parse("""{"type":"MultiPolygon","coordinates":[1]}""")) shouldContain "coordinates"
        errorOf(KgJson.parse("""{"type":"Feature","geometry":{"type":"Polygon","coordinates":5}}""")) shouldContain
            "coordinates"
    }

    @Test
    fun `coordinates outside the WGS 84 ranges are reported`() {
        parse(collection(polygon(square(0.0, 0.0, 2.0, 2.0)))).outOfRange shouldBe false
        // drawn on a world copy east of the antimeridian
        parse(collection(polygon("[[190,0],[200,0],[200,10],[190,10],[190,0]]"))).outOfRange shouldBe true
        parse(collection(polygon("[[0,80],[1,80],[1,95],[0,95],[0,80]]"))).outOfRange shouldBe true
    }

    @Test
    fun `positions may carry an altitude`() {
        parse(KgJson.parse("""{"type":"Polygon","coordinates":[[[0,0,5],[2,0,5],[2,2,5],[0,2,5],[0,0,5]]]}"""))
            .contains(1.0, 1.0) shouldBe true
    }
}
