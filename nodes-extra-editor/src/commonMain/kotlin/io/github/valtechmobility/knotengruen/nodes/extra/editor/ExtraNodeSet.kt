package io.github.valtechmobility.knotengruen.nodes.extra.editor

import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.extra.DatetimeSwitchNode
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.LocationSwitchNode
import io.github.valtechmobility.knotengruen.nodes.extra.StartNode

/**
 * Editor side of [ExtraNodes] (which holds the node behaviour; D48) for admin hosts, which serve each set to the
 * Node-RED editor like a node set of the third-party module [MODULE] (one set per node type, R-EXTRA-1). [html]
 * holds the node definition including the embedded en-US help (`data-help-name` script); [messagesEnUs] is the
 * set's en-US editor catalog (i18n namespace [id]) or null; [files] are static editor files the admin serves at their
 * path (R-ADMIN-19; Leaflet and leaflet-geoman taken from their npm tarballs).
 * Neither this module nor the runtime depends on the admin modules (D15): admin-embed turns these into its
 * `EditorNodeSet`.
 */
public class ExtraNodeSet private constructor(
    /** Node set name within [module]. */
    public val name: String,
    /** Node types of the set. */
    public val types: List<String>,
    /** Node definitions and en-US help. */
    public val html: String,
    /** en-US messages (i18n namespace [id]), or null if the set has none. */
    public val messagesEnUs: String? = null,
    /** Static editor files, served at [File.path] relative to the admin root. */
    public val files: List<File> = emptyList(),
) {
    /**
     * A static editor file (script, style sheet, image) of a set, bundled from `src/commonMain/editor`; [bytes]
     * decodes the content on every call.
     */
    public class File internal constructor(
        /** Path relative to the admin root, e.g. `resources/knotengruen-extra/leaflet/leaflet.js`. */
        public val path: String,
        /** HTTP content type. */
        public val contentType: String,
        private val content: () -> ByteArray,
    ) {
        /** The file content. */
        public fun bytes(): ByteArray = content()
    }

    /** Module name ([MODULE]). */
    public val module: String get() = MODULE

    /** Module version ([VERSION]). */
    public val version: String get() = VERSION

    /** Node set id (`NodeType.nodeSet`). */
    public val id: String get() = "$MODULE/$name"

    public companion object {
        /** Module name. */
        public const val MODULE: String = ExtraNodes.MODULE

        /** Version reported for the module (no published artifact yet; same placeholder as the host node set). */
        public const val VERSION: String = ExtraNodes.VERSION

        /** Node set id of `start`. */
        public const val START_ID: String = ExtraNodes.START_ID

        /** The `start` node (R-EXTRA-2). */
        public val START: ExtraNodeSet = ExtraNodeSet(StartNode.TYPE, listOf(StartNode.TYPE), START_HTML)

        /** Node set id of `datetime_switch`. */
        public const val DATETIME_SWITCH_ID: String = ExtraNodes.DATETIME_SWITCH_ID

        /** The `datetime_switch` node (R-EXTRA-12). */
        public val DATETIME_SWITCH: ExtraNodeSet = ExtraNodeSet(
            DatetimeSwitchNode.TYPE,
            listOf(DatetimeSwitchNode.TYPE),
            DATETIME_SWITCH_HTML,
            DATETIME_SWITCH_MESSAGES
        )

        /** Node set id of `location_switch`. */
        public const val LOCATION_SWITCH_ID: String = ExtraNodes.LOCATION_SWITCH_ID

        /** The `location_switch` node (R-EXTRA-17) with OpenStreetMap tiles ([MapTiles.OPEN_STREET_MAP]). */
        public val LOCATION_SWITCH: ExtraNodeSet = locationSwitch(MapTiles.OPEN_STREET_MAP)

        /** Path of the editor file with the map's tile server (R-EXTRA-18), read by the location_switch editor. */
        internal const val MAP_TILES_PATH: String = "resources/$MODULE/location_switch/map-tiles.json"

        /**
         * The `location_switch` node (R-EXTRA-17) whose editor map loads its tiles as configured by [mapTiles]
         * (R-EXTRA-18).
         */
        public fun locationSwitch(mapTiles: MapTiles): ExtraNodeSet {
            val tiles = mapTiles.toJson().encodeToByteArray()
            return ExtraNodeSet(
                LocationSwitchNode.TYPE,
                listOf(LocationSwitchNode.TYPE),
                LOCATION_SWITCH_HTML,
                LOCATION_SWITCH_MESSAGES,
                // Leaflet and leaflet-geoman-free (see NOTICE), loaded by the editor on first use
                EditorFiles.ALL.values.filter { it.path.startsWith("resources/$MODULE/leaflet") }
                    .map { File(it.path, it.contentType, it::bytes) } +
                    File(MAP_TILES_PATH, "application/json") { tiles.copyOf() }
            )
        }

        /** All sets of [ExtraNodes]. */
        public val ALL: List<ExtraNodeSet> = listOf(START, DATETIME_SWITCH, LOCATION_SWITCH)

        /** The sets of which at least one type is among [types] (e.g. the registered types of a runtime). */
        public fun forTypes(types: List<NodeType>): List<ExtraNodeSet> = forTypes(types, MapTiles.OPEN_STREET_MAP)

        /** [forTypes] with the location_switch editor map using [mapTiles] (R-EXTRA-18). */
        public fun forTypes(types: List<NodeType>, mapTiles: MapTiles): List<ExtraNodeSet> =
            ALL.filter { set -> types.any { it.nodeSet == set.id } }.map { set ->
                val custom = set.id == LOCATION_SWITCH_ID && mapTiles != MapTiles.OPEN_STREET_MAP
                if (custom) locationSwitch(mapTiles) else set
            }
    }
}

private const val START_HTML = """<script type="text/html" data-template-name="start">
    <div class="form-row">
        <label for="node-input-name"><i class="fa fa-tag"></i> <span data-i18n="node-red:common.label.name"></span></label>
        <input type="text" id="node-input-name" data-i18n="[placeholder]node-red:common.label.name">
    </div>
    <div class="form-row node-input-property-container-row">
        <ol id="node-input-property-container"></ol>
    </div>
</script>
<script type="text/javascript">
(function() {
    // the property list of inject (20-inject.html), R-EXTRA-19: an empty name is payload, the default type is date
    function resizeDialog(size) {
        size = size || { height: $(".red-ui-tray-content form").height() };
        var rows = $("#dialog-form>div:not(.node-input-property-container-row):visible");
        var height = size.height;
        for (var i = 0; i < rows.length; i++) {
            height -= $(rows[i]).outerHeight(true);
        }
        var editorRow = $("#dialog-form>div.node-input-property-container-row");
        height -= (parseInt(editorRow.css("marginTop")) + parseInt(editorRow.css("marginBottom")));
        height += 16;
        $("#node-input-property-container").editableList('height', height);
    }
    RED.nodes.registerType('start', {
        category: 'common',
        color: '#a6bbcf',
        defaults: {
            name: { value: "" },
            props: { value: [] }
        },
        inputs: 0,
        outputs: 1,
        icon: "inject.svg",
        label: function() {
            return this.name || "start";
        },
        labelStyle: function() {
            return this.name ? "node_label_italic" : "";
        },
        oneditprepare: function() {
            var eList = $('#node-input-property-container').css('min-height', '120px').css('min-width', '450px');
            eList.editableList({
                addItem: function(container, i, opt) {
                    var prop = opt.hasOwnProperty('p') ? opt : { p: "payload", v: "", vt: "date" };
                    container.css({ overflow: 'hidden', whiteSpace: 'nowrap' });
                    var row = $('<div/>').appendTo(container);
                    var propertyName = $('<input/>', { class: "node-input-prop-property-name", type: "text" })
                        .css("width", "30%")
                        .appendTo(row)
                        .typedInput({ types: ['msg'] });
                    $('<div/>', { style: 'display:inline-block; padding:0px 6px;' }).text('=').appendTo(row);
                    var propertyValue = $('<input/>', { class: "node-input-prop-property-value", type: "text" })
                        .css("width", "calc(70% - 30px)")
                        .appendTo(row)
                        .typedInput({
                            default: prop.vt || 'date',
                            types: ['flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'date', 'env', 'msg']
                        });
                    propertyName.typedInput('value', prop.p || "payload");
                    propertyValue.typedInput('value', prop.v === undefined ? "" : prop.v);
                },
                removable: true,
                sortable: true
            });
            var props = this.props || [];
            for (var i = 0; i < props.length; i++) {
                eList.editableList('addItem', { p: props[i].p, v: props[i].v, vt: props[i].vt });
            }
        },
        oneditsave: function() {
            var props = [];
            $("#node-input-property-container").editableList('items').each(function() {
                var item = $(this);
                props.push({
                    p: item.find(".node-input-prop-property-name").typedInput('value') || "payload",
                    v: item.find(".node-input-prop-property-value").typedInput('value'),
                    vt: item.find(".node-input-prop-property-value").typedInput('type')
                });
            });
            this.props = props;
        },
        oneditresize: resizeDialog
    });
})();
</script>
<script type="text/html" data-help-name="start">
    <p>Sends one message the first time its flow starts.</p>
    <h3>Outputs</h3>
    <dl class="message-properties">
        <dt>_msgid <span class="property-type">string</span></dt>
        <dd>without properties the message has no payload and no topic.</dd>
        <dt class="optional">payload / other properties <span class="property-type">various</span></dt>
        <dd>the properties of the list, set in order like the inject node's.</dd>
    </dl>
    <h3>Details</h3>
    <p>100 ms after the flows start, the node checks the flag <code>started</code> in its node context (default
       context store). Unless it is <code>true</code>, the node builds the message, sets the flag, writes the store at
       once and sends the message.</p>
    <p>Each property is set like in the inject node. Unlike inject, an empty property name means
       <code>msg.payload</code>, and a property without a type is a timestamp (milliseconds since 1970). If a property
       cannot be evaluated, the node reports an error and sends nothing; it tries again on the next start.</p>
    <p>The flag survives restarts and redeploys as long as the node stays in the flows; deleting the node resets it.
       To fire only once per installation, the default context store must be persistent (<code>localfilesystem</code>);
       with the <code>memory</code> store the node fires on every start of the runtime process, and without any
       <code>contextStorage</code> setting also after every restart of the flows.</p>
</script>
"""
