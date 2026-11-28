package io.github.valtechmobility.knotengruen.nodes.extra.editor

// Editor side of `location_switch` (R-EXTRA-17). Leaflet and leaflet-geoman-free are editor files of the set, loaded
// once per editor page on first use. Rule order is kept as entered; the hidden `outputs` field carries Node-RED's
// output map (core switch node pattern), so the editor moves wires with their rules when rules are reordered or
// removed. The tile server comes from the set's `location_switch/map-tiles.json` (R-EXTRA-18). `rewindRing` follows
// @mapbox/geojson-rewind (ISC, see NOTICE).
// The template interpolations use Kotlin's "$" only via ${'$'} (jQuery).

internal const val LOCATION_SWITCH_HTML: String = """<script type="text/html" data-template-name="location_switch">
    <div class="form-row">
        <label for="node-input-name"><i class="fa fa-tag"></i> <span data-i18n="node-red:common.label.name"></span></label>
        <input type="text" id="node-input-name" data-i18n="[placeholder]node-red:common.label.name">
        <input type="hidden" id="node-input-outputs">
    </div>
    <div class="form-row">
        <span class="form-tips" data-i18n="[html]location_switch.tip"></span>
    </div>
    <div class="form-row node-input-lsw-rule-container-row">
        <ol id="node-input-lsw-rule-container"></ol>
    </div>
</script>
<script type="text/javascript">
(function() {
    var NS = "knotengruen-extra/location_switch:";
    var ASSETS = "resources/knotengruen-extra/"; // relative to the editor URL (R-ADMIN-19)
    var CIRCLE_POINTS = 32;
    var EARTH_RADIUS = 6371008.8;
    var mapCounter = 0;
    var leafletReady = null;
    var mapTiles = null;

    // Leaflet and leaflet-geoman are loaded once per editor page, on first use (relative to the editor's URL)
    function loadLeaflet() {
        if (leafletReady) { return leafletReady; }
        function css(href) {
            ${'$'}("<link/>", { rel: "stylesheet", href: ASSETS + href }).appendTo("head");
        }
        function script(src) {
            return new Promise(function(resolve, reject) {
                var s = document.createElement("script");
                s.src = ASSETS + src;
                s.onload = resolve;
                s.onerror = function() { reject(new Error(src)); };
                document.head.appendChild(s);
            });
        }
        var hasLeaflet = window.L && window.L.version;
        if (!hasLeaflet) { css("leaflet/leaflet.css"); }
        if (!(window.L && window.L.PM)) { css("leaflet-geoman/leaflet-geoman.css"); }
        // the tile server is a host setting (R-EXTRA-18); without it no map is shown (no silent fallback)
        var tiles = new Promise(function(resolve, reject) {
            ${'$'}.getJSON(ASSETS + "location_switch/map-tiles.json").done(function(t) { mapTiles = t; resolve(); })
                .fail(function() { reject(new Error("location_switch/map-tiles.json")); });
        });
        tiles.catch(function() {}); // observed through leafletReady; avoids an unhandled rejection if leaflet fails first
        leafletReady = (hasLeaflet ? Promise.resolve() : script("leaflet/leaflet.js")).then(function() {
            return window.L.PM ? undefined : script("leaflet-geoman/leaflet-geoman.min.js");
        }).then(function() { return tiles; });
        leafletReady.catch(function() { leafletReady = null; });
        return leafletReady;
    }

    // ---- GeoJSON helpers -------------------------------------------------------------------------------------

    function isPolygonal(geometry) {
        return !!geometry && (geometry.type === "Polygon" || geometry.type === "MultiPolygon");
    }

    // true if any position of the value lies outside lng -180..180 / lat -90..90
    function outOfRange(value) {
        if (typeof value === "string") {
            try { value = JSON.parse(value); } catch (e) { return false; }
        }
        var found = false;
        (function walk(v) {
            if (found || !Array.isArray(v)) { return; }
            if (typeof v[0] === "number") {
                found = Math.abs(v[0]) > 180 || Math.abs(v[1]) > 90;
                return;
            }
            v.forEach(walk);
        })(value && value.type === "FeatureCollection" && Array.isArray(value.features)
            ? value.features.map(function(f) { return f && f.geometry && f.geometry.coordinates; })
            : value && (value.geometry ? value.geometry.coordinates : value.coordinates));
        return found;
    }

    // number of polygons in a rule value (FeatureCollection, Feature or geometry; anything else counts 0)
    function polygonCount(value) {
        if (typeof value === "string") {
            try { value = JSON.parse(value); } catch (e) { return 0; }
        }
        if (!value || typeof value !== "object") { return 0; }
        if (value.type === "FeatureCollection") {
            return (Array.isArray(value.features) ? value.features : []).reduce(function(n, f) {
                return n + polygonCount(f);
            }, 0);
        }
        if (value.type === "Feature") { return polygonCount(value.geometry); }
        if (value.type === "Polygon") { return 1; }
        if (value.type === "MultiPolygon") { return Array.isArray(value.coordinates) ? value.coordinates.length : 0; }
        return 0;
    }

    // ring orientation as in @mapbox/geojson-rewind (ISC): RFC 7946 wants outer rings counter-clockwise, holes
    // clockwise
    function rewindRing(ring, clockwise) {
        var area = 0, err = 0;
        for (var i = 0, len = ring.length, j = len - 1; i < len; j = i++) {
            var k = (ring[i][0] - ring[j][0]) * (ring[j][1] + ring[i][1]);
            var m = area + k;
            err += Math.abs(area) >= Math.abs(k) ? area - m + k : k - m + area;
            area = m;
        }
        if ((area + err >= 0) !== clockwise) { ring.reverse(); }
    }

    function rewindPolygon(rings) {
        for (var i = 0; i < rings.length; i++) { rewindRing(rings[i], i > 0); }
    }

    function rewind(geometry) {
        if (geometry.type === "Polygon") { rewindPolygon(geometry.coordinates); }
        if (geometry.type === "MultiPolygon") { geometry.coordinates.forEach(rewindPolygon); }
        return geometry;
    }

    // a circle as a closed CIRCLE_POINTS-gon of great-circle destination points
    function circleToPolygon(center, radius) {
        var lat1 = center.lat * Math.PI / 180, lng1 = center.lng * Math.PI / 180, d = radius / EARTH_RADIUS;
        var ring = [];
        for (var i = 0; i < CIRCLE_POINTS; i++) {
            var bearing = 2 * Math.PI * i / CIRCLE_POINTS;
            var lat2 = Math.asin(Math.sin(lat1) * Math.cos(d) + Math.cos(lat1) * Math.sin(d) * Math.cos(bearing));
            var lng2 = lng1 + Math.atan2(Math.sin(bearing) * Math.sin(d) * Math.cos(lat1),
                Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
            ring.push([lng2 * 180 / Math.PI, lat2 * 180 / Math.PI]);
        }
        ring.push(ring[0].slice());
        return { type: "Polygon", coordinates: [ring] };
    }

    // ---- map per "inside" rule -------------------------------------------------------------------------------

    function createMap(element, value) {
        var L = window.L;
        // a single world without copies: shapes drawn on a wrapped copy would get longitudes beyond ±180 that never
        // match a position (areas crossing the antimeridian are not supported, R-EXTRA-16)
        var world = L.latLngBounds([-90, -180], [90, 180]);
        var map = L.map(element, { maxBounds: world, maxBoundsViscosity: 1, minZoom: 1 });
        L.tileLayer(mapTiles.url, {
            maxZoom: mapTiles.maxZoom,
            noWrap: true,
            bounds: world,
            attribution: mapTiles.attribution
        }).addTo(map);
        map.pm.addControls({
            position: "topleft",
            drawMarker: false,
            drawCircleMarker: false,
            drawPolyline: false,
            drawText: false,
            drawPolygon: true,
            drawRectangle: true,
            drawCircle: true,
            editMode: true,
            dragMode: true,
            cutPolygon: true,
            removalMode: true,
            rotateMode: false
        });
        var loaded = null;
        if (value) {
            try {
                loaded = L.geoJSON(typeof value === "string" ? JSON.parse(value) : value).addTo(map);
            } catch (e) {
                loaded = null;
            }
        }
        if (loaded && loaded.getLayers().length > 0 && loaded.getBounds().isValid()) {
            map.fitBounds(loaded.getBounds(), { padding: [20, 20] });
        } else {
            map.setView([20, 0], 2);
        }
        return map;
    }

    // the drawn areas as a FeatureCollection; circles become polygons, rings are rewound to RFC 7946
    function mapValue(map) {
        var L = window.L;
        var features = [];
        map.pm.getGeomanLayers().forEach(function(layer) {
            var geometry;
            if (layer instanceof L.Circle) {
                geometry = circleToPolygon(layer.getLatLng(), layer.getRadius());
            } else if (typeof layer.toGeoJSON === "function") {
                var feature = layer.toGeoJSON(false); // full precision (default rounds to 6 decimals)
                geometry = feature.type === "Feature" ? feature.geometry : feature;
            }
            if (geometry) {
                features.push({ type: "Feature", properties: {}, geometry: isPolygonal(geometry) ? rewind(geometry) : geometry });
            }
        });
        return { type: "FeatureCollection", features: features };
    }

    // ---- node definition -------------------------------------------------------------------------------------

    RED.nodes.registerType("location_switch", {
        category: "function",
        color: "#a6bbcf",
        defaults: {
            name: { value: "" },
            rules: {
                value: [{ t: "inside", v: { type: "FeatureCollection", features: [] }, vt: "object" }],
                validate: function(rules, opt) {
                    if (!Array.isArray(rules)) { return false; }
                    for (var i = 0; i < rules.length; i++) {
                        if (rules[i].t === "inside" && polygonCount(rules[i].v) === 0) {
                            return RED._(NS + "location_switch.errors.no-area", { index: i + 1 });
                        }
                        if (rules[i].t === "inside" && outOfRange(rules[i].v)) {
                            return RED._(NS + "location_switch.errors.out-of-range", { index: i + 1 });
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
            return this._("location_switch.paletteLabel");
        },
        label: function() {
            return this.name || this._("location_switch.location_switch");
        },
        labelStyle: function() {
            return this.name ? "node_label_italic" : "";
        },
        outputLabels: function(index) {
            var rule = (this.rules || [])[index];
            if (!rule) { return; }
            if (rule.t === "inside") {
                return this._("location_switch.label.inside-areas", { count: polygonCount(rule.v) });
            }
            if (rule.t === "else") { return this._("location_switch.label.otherwise"); }
            return rule.t;
        },
        oneditprepare: function() {
            var node = this;
            var container = ${'$'}("#node-input-lsw-rule-container");
            var outputMap = ${'$'}("#node-input-outputs").val("{}");
            var maps = [];
            node._lswMaps = maps;
            var labels = {
                inside: node._("location_switch.label.inside"),
                otherwise: node._("location_switch.label.otherwise"),
                loadError: node._("location_switch.errors.load")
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
                    ${'$'}(this).find(".node-input-lsw-rule-index").text(i + 1);
                    setOutput(${'$'}(this).data("data"), i);
                });
            }

            // creates the item's map the first time the item is an "inside" rule
            function ensureMap(data, mapDiv) {
                if (data.map || data.mapPending) { return; }
                data.mapPending = true;
                loadLeaflet().then(function() {
                    data.mapPending = false;
                    if (data.removed || node._lswMaps !== maps) { return; }
                    data.map = createMap(mapDiv[0], data.r.t === "inside" ? data.r.v : null);
                    maps.push(data.map);
                    setTimeout(function() { if (data.map) { data.map.invalidateSize(); } }, 0);
                }, function() {
                    data.mapPending = false;
                    mapDiv.text(labels.loadError);
                });
            }

            container.css("min-height", "250px").css("min-width", "450px").editableList({
                addItem: function(element, index, data) {
                    if (!data.hasOwnProperty("r")) {
                        data.r = { t: "inside", v: { type: "FeatureCollection", features: [] }, vt: "object" };
                    }
                    if (!data.hasOwnProperty("i")) {
                        data._i = Math.floor((0x99999 - 0x10000) * Math.random()).toString();
                    }
                    var rule = data.r;
                    var head = ${'$'}("<div/>", { style: "display:flex; align-items:center; gap:6px" }).appendTo(element);
                    var type = ${'$'}("<select/>", { class: "lsw-type", style: "width:140px" }).appendTo(head);
                    type.append(${'$'}("<option/>", { value: "inside" }).text(labels.inside));
                    type.append(${'$'}("<option/>", { value: "else" }).text(labels.otherwise));
                    if (rule.t !== "inside" && rule.t !== "else") {
                        type.append(${'$'}("<option/>", { value: rule.t }).text(String(rule.t)));
                    }
                    ${'$'}("<span/>", { style: "flex:1" }).appendTo(head);
                    ${'$'}("<span/>").append(${'$'}("<i/>", { class: "fa fa-sign-out" }))
                        .append(" ").append(${'$'}("<span/>", { class: "node-input-lsw-rule-index" }).text(index + 1))
                        .appendTo(head);
                    var mapDiv = ${'$'}("<div/>", {
                        id: "node-input-lsw-map-" + (++mapCounter),
                        class: "lsw-map",
                        style: "height:300px; margin-top:6px"
                    }).appendTo(element);
                    function update() {
                        var inside = type.val() === "inside";
                        mapDiv.toggle(inside);
                        if (inside) {
                            ensureMap(data, mapDiv);
                            if (data.map) { data.map.invalidateSize(); }
                        }
                    }
                    type.val(rule.t);
                    type.on("change", update);
                    update();
                    setOutput(data, index);
                },
                removeItem: function(data) {
                    data.removed = true;
                    if (data.map) {
                        maps.splice(maps.indexOf(data.map), 1);
                        data.map.remove();
                        data.map = null;
                    }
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
            var rules = [];
            ${'$'}("#node-input-lsw-rule-container").editableList("items").each(function() {
                var item = ${'$'}(this);
                var data = item.data("data");
                var t = item.find(".lsw-type").val();
                var rule = { t: t };
                if (t === "inside") {
                    if (data.map) {
                        rule.v = mapValue(data.map);
                    } else {
                        // the map never loaded (e.g. offline assets): keep the stored areas unchanged
                        rule.v = data.r.t === "inside" && data.r.v ? data.r.v : { type: "FeatureCollection", features: [] };
                    }
                    rule.vt = "object";
                } else if (t !== "else") {
                    if (data.r.hasOwnProperty("v")) { rule.v = data.r.v; }
                    if (data.r.hasOwnProperty("vt")) { rule.vt = data.r.vt; }
                }
                rules.push(rule);
            });
            node.rules = rules;
            disposeMaps(node);
        },
        oneditcancel: function() {
            disposeMaps(this);
        },
        oneditdelete: function() {
            disposeMaps(this);
        },
        oneditresize: function(size) {
            var rows = ${'$'}("#dialog-form>div:not(.node-input-lsw-rule-container-row)");
            var height = size.height;
            for (var i = 0; i < rows.length; i++) {
                height -= ${'$'}(rows[i]).outerHeight(true);
            }
            var editorRow = ${'$'}("#dialog-form>div.node-input-lsw-rule-container-row");
            height -= (parseInt(editorRow.css("marginTop")) + parseInt(editorRow.css("marginBottom")));
            height += 16;
            ${'$'}("#node-input-lsw-rule-container").editableList("height", height);
            (this._lswMaps || []).forEach(function(map) { map.invalidateSize(); });
        }
    });

    function disposeMaps(node) {
        (node._lswMaps || []).forEach(function(map) { map.remove(); });
        delete node._lswMaps;
    }
})();
</script>
<script type="text/html" data-help-name="location_switch">
    <p>Routes messages by the current position of the device.</p>
    <h3>Inputs</h3>
    <p>Any message. Its content is not evaluated.</p>
    <h3>Outputs</h3>
    <p>One output per rule. The message is sent unchanged on the output of the first matching rule; if no rule
       matches, nothing is sent.</p>
    <h3>Details</h3>
    <p>For every message the node asks the host application for the current position. Rules are checked in order:
       <b>inside</b> matches when the position lies inside one of the areas drawn on the rule's map (polygons,
       rectangles, circles; holes cut into a polygon are outside); <b>otherwise</b> always matches.</p>
    <p>Without a position fix the message is dropped. If the host cannot determine the position, the error can be
       handled with a <code>catch</code> node. Messages leave the node in the order they arrived.</p>
    <p>Circles are stored as polygons with 32 corners. Areas crossing the 180° meridian are not supported. The map
       shows tiles from the tile server the host application configured (default: OpenStreetMap), which needs a
       network connection; drawing and saving work without them.</p>
    <p>The node only starts if the host application provides a location provider.</p>
</script>
"""

internal const val LOCATION_SWITCH_MESSAGES: String = """{
    "location_switch": {
        "location_switch": "location switch",
        "paletteLabel": "Location Switch",
        "tip": "Routes by the current position. Draw the areas of each <i>inside</i> rule on its map; circles are stored as polygons.",
        "label": {
            "inside": "inside",
            "otherwise": "otherwise",
            "inside-areas": "inside (__count__ area)",
            "inside-areas_plural": "inside (__count__ areas)"
        },
        "errors": {
            "no-area": "rule __index__: no area drawn",
            "out-of-range": "rule __index__: an area lies outside -180..180° longitude / -90..90° latitude",
            "load": "The map could not be loaded."
        }
    }
}
"""
