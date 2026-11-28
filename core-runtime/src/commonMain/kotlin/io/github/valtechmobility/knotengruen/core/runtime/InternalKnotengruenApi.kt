package io.github.valtechmobility.knotengruen.core.runtime

/**
 * Marks runtime internals that are public for the library's own modules (admin wiring in `admin-embed`, the
 * `testkit`) and for advanced hosts, but are not part of the stable embedding API (`Knotengruen`,
 * `Knotengruen.advanced`). They can change without notice and can break invariants `Knotengruen` maintains (lifecycle
 * state, flow storage, credentials, context stores). Use them with `@OptIn(InternalKnotengruenApi::class)` (DECISIONS
 * D37).
 */
@RequiresOptIn(
    message =
    "Runtime internal: not part of the stable embedding API (Knotengruen / Knotengruen.advanced). It may change " +
        "without notice and can bypass Knotengruen's lifecycle, storage and credential handling. " +
        "Opt in with @OptIn(InternalKnotengruenApi::class).",
    level = RequiresOptIn.Level.ERROR
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.TYPEALIAS
)
public annotation class InternalKnotengruenApi
