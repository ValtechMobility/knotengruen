package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * The polygons of a GeoJSON value (R-EXTRA-14, R-EXTRA-16), parsed once when the node starts. [contains] is true if
 * the point lies inside the outer ring and outside all holes of any polygon (even-odd ray casting, so the winding
 * order does not matter). Geometries other than `Polygon`/`MultiPolygon` are skipped and listed in [ignored].
 */
internal class GeoJsonAreas private constructor(
    private val polygons: List<PolygonArea>,
    /** Types of the skipped geometries (`"null"` for a feature without geometry), in document order. */
    val ignored: List<String>,
    /** True if a polygon position lies outside lng -180..180 / lat -90..90 (such parts never match a position). */
    val outOfRange: Boolean,
) {
    fun contains(lat: Double, lng: Double): Boolean = polygons.any { it.contains(lat, lng) }

    /** One polygon: [rings]`[0]` is the outer ring, the others are holes; each ring is `[lng0, lat0, lng1, …]`. */
    private class PolygonArea(val rings: List<DoubleArray>) {
        fun contains(lat: Double, lng: Double): Boolean =
            inside(rings[0], lat, lng) && (1 until rings.size).none { inside(rings[it], lat, lng) }

        private fun inside(ring: DoubleArray, lat: Double, lng: Double): Boolean {
            var inside = false
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = ring[2 * i]
                val yi = ring[2 * i + 1]
                val xj = ring[2 * j]
                val yj = ring[2 * j + 1]
                if ((yi > lat) != (yj > lat) && lng < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }

    /**
     * Thrown for malformed GeoJSON: [key] (below `location_switch.geojson` in the node's catalog, D48) and [params]
     * describe the problem; the message is the key.
     */
    class MalformedGeoJson(val key: String, val params: Map<String, Any?> = emptyMap()) : IllegalArgumentException(key)

    private class Builder {
        val polygons = mutableListOf<PolygonArea>()
        val ignored = mutableListOf<String>()
        var outOfRange = false

        fun value(value: KgValue) {
            val obj = value as? KgObject ?: when (value) {
                KgUndefined -> fail("not-an-object-nothing")
                is KgArray -> fail("not-an-object-array")
                else -> fail("not-an-object", "value" to value.toJsString())
            }
            when (val type = obj["type"]) {
                KgString("FeatureCollection") -> {
                    val features = obj["features"] as? KgArray ?: fail("no-features")
                    features.items.forEachIndexed { index, feature ->
                        val f = feature as? KgObject
                        if (f == null || f["type"] != KgString("Feature")) fail("not-a-feature", "feature" to index + 1)
                        feature(f)
                    }
                }

                KgString("Feature") -> feature(obj)

                else -> geometry(obj, type)
            }
        }

        private fun feature(feature: KgObject) {
            when (val geometry = feature["geometry"]) {
                KgNull, KgUndefined -> ignored.add("null")
                is KgObject -> geometry(geometry, geometry["type"])
                else -> fail("geometry-not-an-object")
            }
        }

        private fun geometry(geometry: KgObject, type: KgValue) {
            when (type) {
                KgString("Polygon") -> polygons.add(polygon(geometry["coordinates"]))

                KgString("MultiPolygon") -> {
                    val list = geometry["coordinates"] as? KgArray ?: fail("multipolygon-without-coordinates")
                    list.items.forEach { polygons.add(polygon(it)) }
                }

                KgString("Point"), KgString("MultiPoint"), KgString("LineString"), KgString("MultiLineString"),
                KgString("GeometryCollection"),
                -> ignored.add((type as KgString).value)

                else -> fail("unknown-type", "type" to type.toJsString())
            }
        }

        private fun polygon(coordinates: KgValue): PolygonArea {
            val rings = coordinates as? KgArray ?: fail("polygon-coordinates-not-an-array")
            if (rings.items.isEmpty()) fail("polygon-without-outer-ring")
            return PolygonArea(rings.items.map { ring(it) })
        }

        private fun ring(value: KgValue): DoubleArray {
            val positions = (value as? KgArray ?: fail("ring-not-an-array")).items
                .map { position(it) }
                .toMutableList()
            // a closed ring repeats its first position; an unclosed one is closed implicitly
            if (positions.size > 1 &&
                positions.first().contentEquals(positions.last())
            ) {
                positions.removeAt(positions.lastIndex)
            }
            if (positions.size < MIN_RING_POSITIONS) fail("ring-too-short", "min" to MIN_RING_POSITIONS)
            return DoubleArray(positions.size * 2) { positions[it / 2][it % 2] }
        }

        private fun position(value: KgValue): DoubleArray {
            val items = (value as? KgArray)?.items
            val numbers = items?.take(2)?.map { (it as? KgNumber)?.value?.takeIf(Double::isFinite) }
            if (numbers == null || numbers.size < 2 || numbers.any { it == null }) {
                fail("invalid-position", "position" to value.toJsString())
            }
            val (lng, lat) = numbers[0]!! to numbers[1]!!
            if (lng !in -MAX_LNG..MAX_LNG || lat !in -MAX_LAT..MAX_LAT) outOfRange = true
            return doubleArrayOf(lng, lat)
        }

        private fun fail(key: String, vararg params: Pair<String, Any?>): Nothing =
            throw MalformedGeoJson(key, mapOf(*params))
    }

    companion object {
        private const val MIN_RING_POSITIONS = 3
        private const val MAX_LNG = 180.0
        private const val MAX_LAT = 90.0

        /**
         * Parses a GeoJSON `FeatureCollection`, `Feature`, `Polygon` or `MultiPolygon` (an object, or its JSON text).
         * Fails with a [MalformedGeoJson] describing the first problem found.
         */
        fun parse(value: KgValue): Result<GeoJsonAreas> = runCatching {
            val obj = if (value is KgString) {
                runCatching {
                    KgJson.parse(value.value)
                }.getOrElse { throw MalformedGeoJson("invalid-json", mapOf("error" to it.message)) }
            } else {
                value
            }
            Builder().run {
                value(obj)
                GeoJsonAreas(polygons, ignored, outOfRange)
            }
        }
    }
}
