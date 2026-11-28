package io.github.valtechmobility.knotengruen.acceptance.steps

import io.cucumber.java.After
import io.cucumber.java.Before
import io.cucumber.java.Scenario

/** Creates a fresh [World] per scenario and closes it (all runtimes, servers, temp dirs) afterwards. */
class Hooks {
    @Before(order = 0)
    fun begin(scenario: Scenario) {
        Scenarios.begin(World(scenario.sourceTagNames.toSet()))
    }

    @After(order = 0)
    fun end() {
        Scenarios.end()
    }
}

/** Shortcut for step classes. */
val world: World get() = Scenarios.world
