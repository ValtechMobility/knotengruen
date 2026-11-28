package io.github.valtechmobility.knotengruen.nodes.extra.editor

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString

/**
 * Tile server of the location_switch editor map (R-EXTRA-18): a Leaflet [urlTemplate] with `{z}`, `{x}`, `{y}`
 * (optionally `{s}`, `{r}`), the [attribution] the map shows (HTML, as Leaflet's `attribution` option; trusted host
 * input) and the [maxZoom] the server provides. The default is [OPEN_STREET_MAP]; hosts that use the editor beyond
 * occasional editing should point it to their own or a commercial tile service (see
 * the OpenStreetMap Foundation's tile usage policy). The browser loads the tiles directly from that server.
 */
public class MapTiles(
    public val urlTemplate: String,
    public val attribution: String,
    public val maxZoom: Int = DEFAULT_MAX_ZOOM,
) {
    init {
        require(listOf("{z}", "{x}", "{y}").all { it in urlTemplate }) {
            "map tile URL template must contain {z}, {x} and {y}: $urlTemplate"
        }
        require(maxZoom in 1..MAX_ZOOM) { "maxZoom must be between 1 and $MAX_ZOOM: $maxZoom" }
    }

    override fun equals(other: Any?): Boolean =
        other is MapTiles && urlTemplate == other.urlTemplate && attribution == other.attribution &&
            maxZoom == other.maxZoom

    override fun hashCode(): Int = (urlTemplate.hashCode() * HASH + attribution.hashCode()) * HASH + maxZoom

    override fun toString(): String = "MapTiles(urlTemplate=$urlTemplate, attribution=$attribution, maxZoom=$maxZoom)"

    /** The editor file `location_switch/map-tiles.json`, read by the editor before it creates a map. */
    internal fun toJson(): String = KgJson.stringify(
        KgObject().also {
            it["url"] = KgString(urlTemplate)
            it["attribution"] = KgString(attribution)
            it["maxZoom"] = KgNumber(maxZoom.toDouble())
        }
    )

    public companion object {
        private const val DEFAULT_MAX_ZOOM = 19
        private const val MAX_ZOOM = 30
        private const val HASH = 31

        /** OpenStreetMap's standard tile layer with its required attribution (the default). */
        public val OPEN_STREET_MAP: MapTiles = MapTiles(
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            "&copy; <a href=\"https://www.openstreetmap.org/copyright\" target=\"_blank\">OpenStreetMap</a> " +
                "contributors",
            DEFAULT_MAX_ZOOM
        )
    }
}
