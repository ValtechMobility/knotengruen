package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject

/** Parses a JSON object literal into a message. */
internal fun msgOf(json: String): KgObject = KgJson.parse(json) as KgObject

/** JSON text of a value (`JSON.stringify`). */
internal fun json(value: io.github.valtechmobility.knotengruen.core.model.KgValue): String = KgJson.stringify(value)
