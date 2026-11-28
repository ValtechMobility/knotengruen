// detekt: port of mustache.js Context.lookup; control flow mirrors the upstream code
@file:Suppress("NestedBlockDepth")

package io.github.valtechmobility.knotengruen.mustache

import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.jsGet
import io.github.valtechmobility.knotengruen.core.model.jsHasOwn
import io.github.valtechmobility.knotengruen.core.model.jsHasProperty

/**
 * The rendering context stack (mustache.js `Context`). This is the lookup hook for the template node:
 * Node-RED's `80-template.js` renders with a custom context (`NodeContext`) that looks names up in the
 * message first (via a [ViewContext]), then in pre-resolved `env.*` / `flow.*` / `global.*` values, and
 * whose [push] wraps the pushed view the same way.
 */
public interface MustacheContext {
    /** Resolves [name] (`.`, `a`, `a.b.c`); [KgUndefined] means "not found". */
    public fun lookup(name: String): KgValue

    /** Returns a child context for a section rendered against [view]. */
    public fun push(view: KgValue): MustacheContext
}

/**
 * mustache.js 4.2.0 `Context`: looks names up in [view] and then in [parent], with JS property semantics
 * (`length` and indices of arrays, strings and Buffers; plain object keys). A dotted name is resolved
 * completely against each context in turn. Prototype members (e.g. `toString`) are not modelled.
 */
public open class ViewContext(public val view: KgValue, public val parent: ViewContext? = null) : MustacheContext {
    override fun push(view: KgValue): MustacheContext = ViewContext(view, this)

    override fun lookup(name: String): KgValue {
        if (name == ".") return view
        var context: ViewContext? = this
        while (context != null) {
            var value: KgValue
            var hit = false
            if (name.indexOf('.') > 0) {
                value = context.view
                val names = name.split('.')
                var index = 0
                while (value != KgNull && value != KgUndefined && index < names.size) {
                    if (index == names.lastIndex) {
                        hit = jsHasProperty(value, names[index]) || primitiveHasOwnProperty(value, names[index])
                    }
                    value = jsGet(value, names[index++])
                }
            } else {
                value = jsGet(context.view, name)
                hit = jsHasProperty(context.view, name)
            }
            if (hit) return value
            context = context.parent
        }
        return KgUndefined
    }
}

/** mustache.js `primitiveHasOwnProperty`: only strings have own properties among primitives. */
private fun primitiveHasOwnProperty(obj: KgValue, key: String): Boolean = obj is KgString && jsHasOwn(obj, key)
