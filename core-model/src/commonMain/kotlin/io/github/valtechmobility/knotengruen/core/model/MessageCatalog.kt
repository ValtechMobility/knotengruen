package io.github.valtechmobility.knotengruen.core.model

/**
 * An en-US message catalog (i18next JSON) for the i18n [namespace], e.g. `node-red` (Node-RED's node messages) or a
 * node set id like `node-red-contrib-throttle/throttle` (DECISIONS D48). [json] supplies the catalog text; it is read
 * and parsed once, on first use of [content], thread-safely, so catalogs held by a singleton are shared by every
 * runtime of the process (D36).
 */
public class MessageCatalog(public val namespace: String, json: () -> String) {
    /** The parsed catalog (a JSON object). */
    public val content: KgValue by lazy { KgJson.parse(json()) }

    override fun toString(): String = "MessageCatalog($namespace)"
}
