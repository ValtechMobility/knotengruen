package io.github.valtechmobility.knotengruen.acceptance

import org.junit.platform.suite.api.IncludeEngines
import org.junit.platform.suite.api.SelectClasspathResource
import org.junit.platform.suite.api.Suite

/**
 * Runs every feature below `src/test/resources/features` with the Cucumber JUnit Platform engine; configuration
 * (glue, plugins) in `junit-platform.properties`.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features")
class RunCucumberTest
