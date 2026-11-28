package io.github.valtechmobility.knotengruen.nodes.host.editor

import io.github.valtechmobility.knotengruen.nodes.host.HostNodes

/**
 * Editor side of the host bridge nodes (`HostNodes`, which holds the node behaviour; D48), for admin hosts
 * that serve them to the Node-RED editor like a third-party node module: module [MODULE] with the single node set
 * [SET] (id [ID]) containing [TYPES].
 * [HTML] is the set's node definition HTML including the embedded en-US help (`data-help-name` scripts);
 * [MESSAGES_EN_US] is the message catalog served for the i18n namespace [ID] (the node set id, like Node-RED's
 * `/nodes/messages`: `{"knotengruen-host/host": {...}}`).
 * Palette category: `host`; icons from Node-RED's built-in set (`bridge.svg`).
 */
public object HostNodeSet {
    /** Module name. */
    public const val MODULE: String = HostNodes.MODULE

    /** Node set name within [MODULE]. */
    public const val SET: String = HostNodes.SET

    /** Node set id (`NodeType.nodeSet` of both types). */
    public const val ID: String = HostNodes.SET_ID

    /** Version reported for the module (no published artifact yet). */
    public const val VERSION: String = HostNodes.VERSION

    /** Type name of the input bridge node. */
    public const val HOST_IN: String = HostNodes.HOST_IN

    /** Type name of the output bridge node. */
    public const val HOST_OUT: String = HostNodes.HOST_OUT

    /** Node types of the set. */
    public val TYPES: List<String> = HostNodes.TYPES

    /** en-US messages, i18n namespace [ID]. */
    public const val MESSAGES_EN_US: String = """{
    "host": {
        "label": {
            "channel": "Channel"
        },
        "placeholder": {
            "channel": "channel name used by the host application"
        },
        "in": {
            "paletteLabel": "host in"
        },
        "out": {
            "paletteLabel": "host out"
        }
    }
}
"""

    private fun template(type: String) = """<script type="text/html" data-template-name="$type">
    <div class="form-row">
        <label for="node-input-channel"><i class="fa fa-exchange"></i> <span data-i18n="host.label.channel"></span></label>
        <input type="text" id="node-input-channel" data-i18n="[placeholder]host.placeholder.channel">
    </div>
    <div class="form-row">
        <label for="node-input-name"><i class="fa fa-tag"></i> <span data-i18n="node-red:common.label.name"></span></label>
        <input type="text" id="node-input-name" data-i18n="[placeholder]node-red:common.label.name">
    </div>
</script>
"""

    private fun registration(type: String, key: String, inputs: Int, outputs: Int, align: String) =
        """<script type="text/javascript">
    RED.nodes.registerType('$type',{
        category: 'host',
        color: '#C0DEED',
        defaults: {
            name: {value:""},
            channel: {value:"", required:true}
        },
        inputs:$inputs,
        outputs:$outputs,
        icon: "bridge.svg",$align
        paletteLabel: function() {
            return this._("host.$key.paletteLabel");
        },
        label: function() {
            return this.name || this.channel || this._("host.$key.paletteLabel");
        },
        labelStyle: function() {
            return this.name ? "node_label_italic" : "";
        }
    });
</script>
"""

    private const val HELP_IN = """<script type="text/html" data-help-name="host in">
    <p>Receives messages from the host application embedding this runtime.</p>
    <h3>Outputs</h3>
    <dl class="message-properties">
        <dt>payload <span class="property-type">any</span></dt>
        <dd>whatever the host application put into the message.</dd>
    </dl>
    <h3>Details</h3>
    <p>The host sends messages on a named <b>channel</b>
       (<code>knotengruen.host.channel("name").send(msg)</code>); every <code>host in</code> node with that channel
       emits them. Messages sent while no such node is running are not delivered.</p>
</script>
"""

    private const val HELP_OUT = """<script type="text/html" data-help-name="host out">
    <p>Hands messages to the host application embedding this runtime.</p>
    <h3>Inputs</h3>
    <dl class="message-properties">
        <dt>payload <span class="property-type">any</span></dt>
        <dd>the message is passed on as a whole.</dd>
    </dl>
    <h3>Details</h3>
    <p>The host receives the messages of a named <b>channel</b>
       (<code>knotengruen.host.channel("name").messages</code>). Messages arriving while the host does not listen, or
       faster than it consumes them, are dropped with a warning (depending on the host's buffer settings).</p>
</script>
"""

    /** Node definitions and en-US help of both node types. */
    public val HTML: String = template(HOST_IN) + registration(HOST_IN, "in", 0, 1, "") + HELP_IN +
        template(HOST_OUT) + registration(HOST_OUT, "out", 1, 0, "\n        align: \"right\",") + HELP_OUT
}
