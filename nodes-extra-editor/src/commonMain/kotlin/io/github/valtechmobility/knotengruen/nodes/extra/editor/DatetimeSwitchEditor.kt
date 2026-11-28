package io.github.valtechmobility.knotengruen.nodes.extra.editor

// Editor side of `datetime_switch` (R-EXTRA-12). The value grammar in `parseValue` mirrors DateTimeRange.parse.
// Rule order is kept as entered; the hidden `outputs` field carries Node-RED's output map (core switch node pattern),
// so the editor moves wires with their rules when rules are reordered or removed.
// The template interpolations use Kotlin's "$" only via ${'$'} (jQuery).

internal const val DATETIME_SWITCH_HTML: String = """<script type="text/html" data-template-name="datetime_switch">
    <div class="form-row">
        <label for="node-input-name"><i class="fa fa-tag"></i> <span data-i18n="node-red:common.label.name"></span></label>
        <input type="text" id="node-input-name" data-i18n="[placeholder]node-red:common.label.name">
        <input type="hidden" id="node-input-outputs">
    </div>
    <div class="form-row">
        <span class="form-tips" data-i18n="[html]datetime_switch.tip"></span>
    </div>
    <div class="form-row node-input-dts-rule-container-row">
        <ol id="node-input-dts-rule-container"></ol>
    </div>
</script>
<script type="text/javascript">
(function() {
    var VALUE = /^(?:([0-9]{4})?-([0-9]{2})?-([0-9]{2})?(?=T|${'$'}))?(?:T?([0-9]{2})?:([0-9]{2})?(?::([0-9]{2})?)?)?${'$'}/;
    var MIN = [0, 1, 1, 0, 0, 0];
    var MAX = [9999, 12, 31, 23, 59, 59];

    // true for an empty value (open bound) or a valid partial date/time (R-EXTRA-8)
    function isValidValue(value) {
        if (value === undefined || value === null || value === "") { return true; }
        if (typeof value !== "string") { return false; }
        var m = VALUE.exec(value);
        if (!m) { return false; }
        var given = false;
        for (var i = 1; i <= 6; i++) {
            if (m[i] !== undefined && m[i] !== "") {
                var n = parseInt(m[i], 10);
                if (n < MIN[i - 1] || n > MAX[i - 1]) { return false; }
                given = true;
            }
        }
        return given;
    }

    // splits a stored value into its date and time field; anything outside the grammar (also non-strings) stays
    // unchanged in the date field, so saving the editor never alters it
    function splitValue(value) {
        if (value === undefined || value === null || value === "") { return { date: "", time: "" }; }
        if (typeof value !== "string" || !VALUE.test(value)) { return { date: String(value), time: "" }; }
        var m = /^((?:[0-9]{4})?-(?:[0-9]{2})?-(?:[0-9]{2})?)?(?:T?(.*:.*))?${'$'}/.exec(value);
        return { date: m[1] || "", time: m[2] || "" };
    }

    // a "T" typed at the start of the time field is the separator, not part of the time
    function joinValue(date, time) {
        time = time.replace(/^T/, "");
        return date + (time ? "T" + time : "");
    }

    function rangeLabel(rule) {
        return (rule.v || "…") + " – " + (rule.v2 || "…");
    }

    RED.nodes.registerType("datetime_switch", {
        category: "function",
        color: "#E2D96E",
        defaults: {
            name: { value: "" },
            rules: {
                value: [{ t: "btwn", v: "", vt: "str", v2: "", v2t: "str" }],
                validate: function(rules, opt) {
                    if (!Array.isArray(rules)) { return false; }
                    for (var i = 0; i < rules.length; i++) {
                        var r = rules[i];
                        if (r.t === "btwn" && (!isValidValue(r.v) || !isValidValue(r.v2))) {
                            return RED._("knotengruen-extra/datetime_switch:datetime_switch.errors.invalid-rule",
                                { index: i + 1 });
                        }
                    }
                    return true;
                }
            },
            outputs: { value: 1 }
        },
        inputs: 1,
        outputs: 1,
        icon: "switch.svg",
        paletteLabel: function() {
            return this._("datetime_switch.paletteLabel");
        },
        label: function() {
            return this.name || this._("datetime_switch.datetime_switch");
        },
        labelStyle: function() {
            return this.name ? "node_label_italic" : "";
        },
        outputLabels: function(index) {
            var rule = (this.rules || [])[index];
            if (!rule) { return; }
            if (rule.t === "btwn") { return rangeLabel(rule); }
            if (rule.t === "else") { return this._("datetime_switch.label.otherwise"); }
            return rule.t;
        },
        oneditprepare: function() {
            var node = this;
            var container = ${'$'}("#node-input-dts-rule-container");
            var outputMap = ${'$'}("#node-input-outputs").val("{}");
            var labels = {
                between: node._("datetime_switch.label.between"),
                otherwise: node._("datetime_switch.label.otherwise"),
                and: node._("datetime_switch.label.and"),
                date: node._("datetime_switch.placeholder.date"),
                time: node._("datetime_switch.placeholder.time"),
                invalid: node._("datetime_switch.errors.invalid")
            };

            function setOutput(data, index) {
                var map = JSON.parse(outputMap.val() || "{}");
                if (index < 0 && !data.hasOwnProperty("i")) {
                    delete map[data._i];
                } else {
                    map[data.hasOwnProperty("i") ? data.i : data._i] = index;
                }
                outputMap.val(JSON.stringify(map));
            }

            function renumber() {
                container.editableList("items").each(function(i) {
                    ${'$'}(this).find(".node-input-dts-rule-index").text(i + 1);
                    setOutput(${'$'}(this).data("data"), i);
                });
            }

            function validateBound(row) {
                var value = joinValue(row.find(".dts-date").val(), row.find(".dts-time").val());
                var valid = isValidValue(value);
                row.find("input").toggleClass("input-error", !valid).attr("title", valid ? "" : labels.invalid);
                return valid;
            }

            function boundRow(parent, prefix, value) {
                var parts = splitValue(value);
                var row = ${'$'}("<div/>", { class: "dts-bound", style: "display:flex; gap:6px; margin-top:4px; align-items:center" })
                    .appendTo(parent);
                ${'$'}("<span/>", { style: "width:50px; flex:none; text-align:right" }).text(prefix).appendTo(row);
                ${'$'}("<input/>", { type: "text", class: "dts-date", placeholder: labels.date, style: "flex:1; min-width:0" })
                    .val(parts.date).appendTo(row);
                ${'$'}("<input/>", { type: "text", class: "dts-time", placeholder: labels.time, style: "flex:1; min-width:0" })
                    .val(parts.time).appendTo(row);
                row.find("input").on("change keyup paste", function() { validateBound(row); });
                validateBound(row);
                return row;
            }

            container.css("min-height", "150px").css("min-width", "450px").editableList({
                addItem: function(element, index, data) {
                    if (!data.hasOwnProperty("r")) { data.r = { t: "btwn", v: "", v2: "" }; }
                    if (!data.hasOwnProperty("i")) {
                        data._i = Math.floor((0x99999 - 0x10000) * Math.random()).toString();
                    }
                    var rule = data.r;
                    element.css({ overflow: "hidden", whiteSpace: "nowrap" });
                    var head = ${'$'}("<div/>", { style: "display:flex; align-items:center; gap:6px" }).appendTo(element);
                    var type = ${'$'}("<select/>", { class: "dts-type", style: "width:140px" }).appendTo(head);
                    type.append(${'$'}("<option/>", { value: "btwn" }).text(labels.between));
                    type.append(${'$'}("<option/>", { value: "else" }).text(labels.otherwise));
                    if (rule.t !== "btwn" && rule.t !== "else") {
                        type.append(${'$'}("<option/>", { value: rule.t }).text(String(rule.t)));
                    }
                    ${'$'}("<span/>", { style: "flex:1" }).appendTo(head);
                    ${'$'}("<span/>").append(${'$'}("<i/>", { class: "fa fa-sign-out" }))
                        .append(" ").append(${'$'}("<span/>", { class: "node-input-dts-rule-index" }).text(index + 1))
                        .appendTo(head);
                    var bounds = ${'$'}("<div/>", { class: "dts-bounds" }).appendTo(element);
                    boundRow(bounds, "", rule.v);
                    boundRow(bounds, labels.and, rule.v2);
                    type.on("change", function() { bounds.toggle(type.val() === "btwn"); });
                    type.val(rule.t);
                    bounds.toggle(rule.t === "btwn");
                    setOutput(data, index);
                },
                removeItem: function(data) {
                    setOutput(data, -1);
                    renumber();
                },
                sortItems: function() {
                    renumber();
                },
                sortable: true,
                removable: true
            });

            var rules = node.rules || [];
            for (var i = 0; i < rules.length; i++) {
                container.editableList("addItem", { r: rules[i], i: i });
            }
        },
        oneditsave: function() {
            var node = this;
            node.rules = [];
            ${'$'}("#node-input-dts-rule-container").editableList("items").each(function() {
                var item = ${'$'}(this);
                var t = item.find(".dts-type").val();
                var rule = { t: t };
                if (t === "btwn") {
                    var rows = item.find(".dts-bound");
                    rule.v = joinValue(${'$'}(rows[0]).find(".dts-date").val(), ${'$'}(rows[0]).find(".dts-time").val());
                    rule.vt = "str";
                    rule.v2 = joinValue(${'$'}(rows[1]).find(".dts-date").val(), ${'$'}(rows[1]).find(".dts-time").val());
                    rule.v2t = "str";
                }
                node.rules.push(rule);
            });
        },
        oneditresize: function(size) {
            var rows = ${'$'}("#dialog-form>div:not(.node-input-dts-rule-container-row)");
            var height = size.height;
            for (var i = 0; i < rows.length; i++) {
                height -= ${'$'}(rows[i]).outerHeight(true);
            }
            var editorRow = ${'$'}("#dialog-form>div.node-input-dts-rule-container-row");
            height -= (parseInt(editorRow.css("marginTop")) + parseInt(editorRow.css("marginBottom")));
            height += 16;
            ${'$'}("#node-input-dts-rule-container").editableList("height", height);
        }
    });
})();
</script>
<script type="text/html" data-help-name="datetime_switch">
    <p>Routes messages by the current local date and time.</p>
    <h3>Inputs</h3>
    <p>Any message. Its content is not evaluated.</p>
    <h3>Outputs</h3>
    <p>One output per rule. The message is sent unchanged on the output of the first matching rule; if no rule
       matches, nothing is sent.</p>
    <h3>Details</h3>
    <p>Rules are checked in order. <b>between</b> matches while the current local time lies between the two values;
       <b>otherwise</b> always matches.</p>
    <p>A value is a date <code>[YYYY]-[MM]-[DD]</code> and/or a time <code>[HH]:[mm][:[ss]]</code>, a time after a date
       separated by <code>T</code>; every part is optional, but each given part has exactly two digits (the year four), and both dashes of a date and at least one
       colon of a time are required. Examples: <code>2024-01-05</code>, <code>-12-24</code>, <code>--15</code>,
       <code>T13:00</code>, <code>T:00:00</code>, <code>2024-01-05T08:30</code>.</p>
    <ul>
        <li>Parts before the first given part are taken from now and set how often the range repeats: without a year
            every year, with only a day every month, with only a time every day, with only minutes or seconds every
            hour (<code>T:00</code> &ndash; <code>T:15</code> is the first quarter of every hour).</li>
        <li>Missing later parts are the earliest value for the start and the latest value for the end, so the end
            includes its last second (<code>T18:00</code> as end matches until 18:00:59).</li>
        <li>A day beyond the end of the month means the last day of the month.</li>
        <li>Without a year, a start after the end wraps around: <code>T22:00</code> &ndash; <code>T06:00</code> is
            overnight, <code>-12-20</code> &ndash; <code>-01-06</code> spans New Year. With a year, such a rule never
            matches.</li>
        <li>An empty value is an open bound.</li>
    </ul>
    <p>Invalid values are reported when the flow starts and their rule never matches.</p>
</script>
"""

internal const val DATETIME_SWITCH_MESSAGES: String = """{
    "datetime_switch": {
        "datetime_switch": "datetime switch",
        "paletteLabel": "Datetime Switch",
        "tip": "Routes by the current local time. Date <code>[YYYY]-[MM]-[DD]</code>, time <code>[HH]:[mm][:[ss]]</code>; missing leading parts repeat the range.",
        "label": {
            "between": "between",
            "otherwise": "otherwise",
            "and": "and"
        },
        "placeholder": {
            "date": "[YYYY]-[MM]-[DD]",
            "time": "[HH]:[mm][:[ss]]"
        },
        "errors": {
            "invalid": "Invalid date/time: see the format in the help",
            "invalid-rule": "rule __index__: invalid date/time"
        }
    }
}
"""
