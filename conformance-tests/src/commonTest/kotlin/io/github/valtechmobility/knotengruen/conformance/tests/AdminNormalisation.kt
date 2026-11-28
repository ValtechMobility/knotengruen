package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone

/**
 * One rule of `conformance/admin/normalisation.json`: what the admin comparison ignores and why. The
 * actions are implemented twice, here and in `tools/reference/admin-golden.js` (keep in sync).
 */
class AdminRule(json: KgObject, lists: KgObject) {
    val id: String = str(json["id"]) ?: error("rule without id: ${KgJson.stringify(json)}")
    val reason: String = str(json["reason"])?.takeIf { it.isNotBlank() } ?: error("rule $id has no reason")
    val target: String = str(json["target"]) ?: error("rule $id has no target")
    val action: String = str(json["action"]) ?: error("rule $id has no action")
    private val match = Regex(str(json["match"]) ?: error("rule $id has no match"))
    private val cases = str(json["cases"])?.let(::Regex)
    val path: String? = str(json["path"])
    val paths: List<String> = strings(json["paths"])
    val key: String? = str(json["key"])
    val keep: List<String>? = list(json["keep"], lists)
    val drop: List<String>? = list(json["drop"], lists)
    val pattern: Regex? = str(json["pattern"])?.let(::Regex)
    val replacement: String = str(json["replacement"]) ?: ""

    /** Exempt from the stale check (the rule's reason says why it may change nothing in a run). */
    val optional: Boolean = json["optional"] == KgBool(true)

    init {
        require(action in ACTIONS) { "rule $id: unknown action $action" }
        require(target in setOf("body", "contentType", "comms")) { "rule $id: unknown target $target" }
    }

    fun matches(key: String, target: String) = this.target == target && match.containsMatchIn(key)

    /** Whether the rule applies to the case [caseKey] (path below `conformance/admin` without `.case.json`). */
    fun appliesTo(caseKey: String) = cases?.containsMatchIn(caseKey) ?: true

    private fun list(value: KgValue, lists: KgObject): List<String>? = when (value) {
        is KgString -> if (value.value.startsWith("$")) {
            strings(lists[value.value.substring(1)]).takeIf { lists.containsKey(value.value.substring(1)) }
                ?: error("rule $id: unknown list ${value.value}")
        } else {
            listOf(value.value)
        }

        is KgArray -> strings(value)

        else -> null
    }

    companion object {
        val ACTIONS = setOf(
            "removeKeys", "filterArray", "replaceText", "filterHtmlModules", "lowerCase", "generatedId",
            "stripDebugMsgid", "sortByTopic", "dropTopics", "dropLogRecords"
        )

        fun load(text: String): List<AdminRule> {
            val doc = KgJson.parse(text) as KgObject
            val lists = doc["lists"] as? KgObject ?: KgObject()
            return (doc["rules"] as KgArray).items.map { AdminRule(it as KgObject, lists) }.also { rules ->
                val duplicates = rules.groupBy { it.id }.filterValues { it.size > 1 }.keys
                require(duplicates.isEmpty()) { "duplicate rule ids: $duplicates" }
            }
        }
    }
}

private fun str(value: KgValue): String? = (value as? KgString)?.value

private fun strings(value: KgValue): List<String> = (value as? KgArray)?.items?.mapNotNull { str(it) }.orEmpty()

/** Applies the [rules] to one side's answers of the case [caseKey]; records which rules changed something in [used]. */
class AdminNormaliser(rules: List<AdminRule>, caseKey: String) {
    private val rules = rules.filter { it.appliesTo(caseKey) }
    private val generated = linkedMapOf<String, String>()
    val used = mutableSetOf<String>()

    private fun matching(key: String, target: String) = rules.filter { it.matches(key, target) }

    fun json(key: String, value: KgValue): KgValue {
        var json = value.deepClone()
        for (rule in matching(key, "body")) {
            if (rule.action == "generatedId") {
                val id = str(getPath(json, rule.path))
                if (id != null && id !in generated) {
                    generated[id] = "<generated:${generated.size + 1}>"
                    used += rule.id
                }
                continue
            }
            val before = KgJson.stringify(json)
            json = applyJson(rule, json)
            if (KgJson.stringify(json) != before) used += rule.id
        }
        return replaceGenerated(json)
    }

    fun text(key: String, value: String): String {
        var text = value
        for (rule in matching(key, "body")) {
            val before = text
            text = when (rule.action) {
                "replaceText" -> rule.pattern!!.replace(text) { rule.replacement }
                "filterHtmlModules" -> filterHtmlModules(text, rule)
                else -> text
            }
            if (text != before) used += rule.id
        }
        return text
    }

    fun contentType(key: String, value: String): String {
        var v = value
        for (rule in matching(key, "contentType")) {
            if (rule.action == "lowerCase" && v.lowercase() != v) {
                v = v.lowercase()
                used += rule.id
            }
        }
        return v
    }

    fun comms(key: String, entries: List<KgObject>): KgArray {
        var list = entries.map { it.deepClone() as KgObject }
        for (rule in matching(key, "comms")) {
            val before = KgJson.stringify(KgArray(list.toMutableList()))
            list = when (rule.action) {
                "stripDebugMsgid" -> list.map(::stripDebugMsgid)

                // stable: the order within a topic is kept
                "sortByTopic" -> list.sortedBy { str(it["topic"]) ?: "" }

                "dropTopics" -> list.filter { e ->
                    rule.drop.orEmpty().none { Regex(it).containsMatchIn(str(e["topic"]) ?: "") }
                }

                "dropLogRecords" -> list.filterNot { droppedLogRecord(rule, it) }

                else -> list.map { e -> (e.deepClone() as KgObject).also { it["data"] = applyJson(rule, it["data"]) } }
            }
            if (KgJson.stringify(KgArray(list.toMutableList())) != before) used += rule.id
        }
        return replaceGenerated(KgArray(list.toMutableList<KgValue>())) as KgArray
    }

    private fun replaceGenerated(value: KgValue): KgValue {
        if (generated.isEmpty()) return value
        var text = KgJson.stringify(value)
        generated.forEach { (id, placeholder) -> text = text.replace(id, placeholder) }
        return KgJson.parse(text)
    }

    private fun applyJson(rule: AdminRule, json: KgValue): KgValue = when (rule.action) {
        "removeKeys" -> json.also {
            rule.paths.forEach { p ->
                (getPath(json, p.substringBeforeLast('.', "")) as? KgObject)?.remove(p.substringAfterLast('.'))
            }
        }

        "filterArray" -> {
            fun keepItem(item: KgValue): Boolean {
                val v = str(if (rule.key != null) (item as? KgObject)?.get(rule.key) ?: KgUndefined else item)
                return rule.keep?.contains(v) ?: (v !in rule.drop.orEmpty())
            }
            val array = getPath(json, rule.path) as? KgArray
            if (array != null) array.items.retainAll { keepItem(it) }
            json
        }

        else -> json
    }

    private fun getPath(json: KgValue, path: String?): KgValue {
        if (path.isNullOrEmpty()) return json
        return path.split('.').fold(json) { o, k -> (o as? KgObject)?.get(k) ?: KgUndefined }
    }

    private fun filterHtmlModules(html: String, rule: AdminRule): String {
        val marker = "\n<!-- --- [red-module:"
        val parts = html.split(marker)
        return buildString {
            append(parts[0])
            parts.drop(1).forEach { part ->
                val id = part.substringBefore("] --- -->")
                if (rule.keep?.contains(id) ?: (id !in rule.drop.orEmpty())) append(marker).append(part)
            }
        }
    }

    /** A runtime log record in the debug sidebar whose text (msg, or an encoded error's message) matches `drop`. */
    private fun droppedLogRecord(rule: AdminRule, entry: KgObject): Boolean {
        val data = entry["data"] as? KgObject ?: return false
        if (str(entry["topic"]) != "debug" || !data.containsKey("level")) return false
        val msg = data["msg"]
        val error = (msg as? KgObject)?.get("data") as? KgObject
        val text = str(msg) ?: error?.let { str(it["message"]) } ?: ""
        return rule.drop.orEmpty().any { Regex(it).containsMatchIn(text) }
    }

    /**
     * How many of [entries] survive the dropping rules (`dropTopics`, `dropLogRecords`) of [key], without recording
     * rule use: the runner waits for as many kept comms messages as the golden has.
     */
    fun keptCount(key: String, entries: List<KgObject>): Int {
        val drops = matching(key, "comms").filter { it.action == "dropTopics" || it.action == "dropLogRecords" }
        return entries.count { e ->
            drops.none { rule ->
                if (rule.action == "dropLogRecords") {
                    droppedLogRecord(rule, stripDebugMsgid(e.deepClone() as KgObject))
                } else {
                    rule.drop.orEmpty().any { Regex(it).containsMatchIn(str(e["topic"]) ?: "") }
                }
            }
        }
    }

    /** Debug sidebar messages: the encoded msg parsed (unless a string format) and its random `_msgid` removed. */
    private fun stripDebugMsgid(entry: KgObject): KgObject {
        val data = entry["data"] as? KgObject ?: return entry
        val msg = str(data["msg"]) ?: return entry
        if (str(entry["topic"]) != "debug" || (str(data["format"]) ?: "").startsWith("string")) return entry
        val parsed = runCatching { KgJson.parse(msg) }.getOrNull() ?: return entry
        (parsed as? KgObject)?.remove("_msgid")
        data["msg"] = parsed
        return entry
    }
}
