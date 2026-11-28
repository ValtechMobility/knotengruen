package io.github.valtechmobility.knotengruen.admin.api

import io.ktor.util.logging.Logger

/**
 * Logger of the admin HTTP server. Platform adapter: Ktor's default logger prints info messages ("Application
 * started", "Responding at ...") to the Node.js console, which an embedding application does not want; JVM/Android
 * log through SLF4J as configured by the host.
 */
internal expect fun adminLogger(): Logger
