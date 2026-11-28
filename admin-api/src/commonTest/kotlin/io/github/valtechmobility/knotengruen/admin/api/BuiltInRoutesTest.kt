package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpMethod
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentOptionalParameterRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.PathSegmentTailcardRouteSelector
import io.ktor.server.routing.Route
import kotlin.test.Test

/**
 * The hand-kept list of built-in GET routes (used to warn about shadowed editor files, R-ADMIN-19) must be exactly the
 * GET routes Ktor registers, apart from the static-file catch-all (user request 2026-10-19).
 */
class BuiltInRoutesTest {
    private fun registeredGetRoutes(node: Route): Set<String> {
        val routes = mutableSetOf<String>()
        fun visit(n: Route) {
            val selector = n.selector
            if (selector is HttpMethodRouteSelector && selector.method == HttpMethod.Get) routes += pathOf(n)
            n.children.forEach { visit(it) }
        }
        visit(node)
        return routes
    }

    private fun pathOf(node: Route): String {
        val segments = mutableListOf<String>()
        var n: Route? = node
        while (n != null) {
            when (val s = n.selector) {
                is PathSegmentConstantRouteSelector -> segments += s.value
                is PathSegmentParameterRouteSelector, is PathSegmentOptionalParameterRouteSelector -> segments += "*"
                is PathSegmentTailcardRouteSelector -> segments += "**"
                else -> {}
            }
            n = n.parent
        }
        return segments.reversed().joinToString("/")
    }

    private fun check(config: AdminConfig, runtime: FakeRuntime = FakeRuntime()) = withAdminServer(config, runtime) {
        val api = checkNotNull(server.api)
        val registered = registeredGetRoutes(api.routingRoot) - "**"
        registered shouldBe api.builtInGetRoutes().toSet()
    }

    @Test
    fun builtInGetRoutesMatchTheRegisteredRoutes() = check(testConfig)

    @Test
    fun builtInGetRoutesMatchWithRuntimeStateAndWithoutTheDebugView() = check(
        testConfig.copy(
            runtimeState = RuntimeStateSettings(enabled = true, ui = true),
            nodeSets = testConfig.nodeSets - "node-red/debug"
        )
    )

    @Test
    fun builtInGetRoutesIncludeNodeAdminRoutes() {
        val runtime = FakeRuntime(
            listOf(
                NodeType(
                    "probe",
                    "acme/probe",
                    adminRoutes = listOf(
                        AdminRoute("GET", "/probe/{id}/{rest...}") { _, _ -> AdminResponse(200) },
                        AdminRoute("POST", "/probe/{id}") { _, _ -> AdminResponse(200) }
                    ),
                    factory = { error("not used") }
                )
            )
        )
        check(testConfig, runtime)
    }
}
