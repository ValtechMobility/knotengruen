package io.github.valtechmobility.knotengruen.nodes.extra

/**
 * Supplies the current position to `location_switch` (R-EXTRA-13), passed as `ExtraNodes(locationProvider = …)`.
 *
 * [getLocation] is called once per incoming message, on the runtime's single-threaded dispatcher; it may suspend (the
 * node keeps the message order and cancels a pending call when it closes) and should switch to another dispatcher for
 * blocking work. Return null when there is no position fix (the message is dropped); a thrown exception is reported
 * to catch nodes with the message.
 */
public fun interface LocationProvider {
    /** The current position, or null without a position fix. */
    public suspend fun getLocation(): Location?
}

/**
 * A WGS 84 position in decimal degrees: [lat] in -90..90, [lng] in -180..180. Positions outside these ranges or with
 * NaN coordinates are treated like a missing fix.
 */
public data class Location(val lat: Double, val lng: Double)
