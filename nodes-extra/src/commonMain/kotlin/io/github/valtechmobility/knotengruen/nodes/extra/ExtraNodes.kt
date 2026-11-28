package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KnotengruenBuild
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.extra.messages.ExtraMessages

/**
 * Knotengruen's own node types (DECISIONS D46), editor module [MODULE]. Opt-in:
 * `Knotengruen { nodes(CommonNodes, ExtraNodes()) }`; admin hosts serve the editor side from `ExtraNodeSet`
 * (nodes-extra-editor, D48).
 *
 * A class (not an object) so that host-supplied dependencies of node types are additive constructor parameters:
 * `datetime_switch` reads the local time from the runtime's clock (`KnotengruenConfig.clock`) in [timeZone] (null:
 * the system time zone, looked up for every message so a time-zone change of the device takes effect at once);
 * `location_switch` reads the position from [locationProvider] (null: `location_switch` nodes fail to start).
 */
public class ExtraNodes(
    public val timeZone: KnotengruenTimeZone? = null,
    public val locationProvider: LocationProvider? = null,
) :
    NodeModule {
    override val types: List<NodeType> = listOf(
        StartNode.type,
        DatetimeSwitchNode.type(timeZone),
        LocationSwitchNode.type(locationProvider)
    )

    /**
     * The catalogs of the warnings, errors and status texts (nodes-extra-messages, D48); a getter, see
     * [NodeModule.messages].
     */
    override val messages: List<MessageCatalog> get() = ExtraMessages.catalogs

    /**
     * Names of the editor module and its node sets (one per type, R-EXTRA-1). The editor side (node definitions,
     * help, editor catalogs, Leaflet) is `ExtraNodeSet` in the nodes-extra-editor module (D48).
     */
    public companion object {
        /** Module name, as the editor sees it. */
        public const val MODULE: String = "knotengruen-extra"

        /** Version reported for the module: the Knotengruen version. */
        public const val VERSION: String = KnotengruenBuild.VERSION

        /** Node set id of `start` (i18n namespace of its catalog). */
        public const val START_ID: String = "$MODULE/${StartNode.TYPE}"

        /** Node set id of `datetime_switch` (i18n namespace of its catalog). */
        public const val DATETIME_SWITCH_ID: String = "$MODULE/${DatetimeSwitchNode.TYPE}"

        /** Node set id of `location_switch` (i18n namespace of its catalog). */
        public const val LOCATION_SWITCH_ID: String = "$MODULE/${LocationSwitchNode.TYPE}"
    }
}
