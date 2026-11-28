package io.github.valtechmobility.knotengruen.admin.api

import io.ktor.util.logging.KtorSimpleLogger
import io.ktor.util.logging.Logger

internal actual fun adminLogger(): Logger = KtorSimpleLogger("knotengruen.admin")
