package io.github.valtechmobility.knotengruen.samples.service

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Fake vehicle speed signal (km/h) standing in for a vehicle HAL / CarPropertyManager subscription: a slow sine
 * between 30 and 150 km/h, one value per [period].
 */
object VehicleSignalSimulator {
    fun speeds(period: Duration = 5.seconds): Flow<Double> = flow {
        var step = 0
        while (true) {
            val speed = MEAN_SPEED + SPEED_AMPLITUDE * sin(2 * PI * step / STEPS_PER_CYCLE)
            emit((speed * DECIMALS).roundToInt() / DECIMALS)
            step++
            delay(period)
        }
    }
}

private const val MEAN_SPEED = 90.0
private const val SPEED_AMPLITUDE = 60.0
private const val STEPS_PER_CYCLE = 24

/** One decimal place. */
private const val DECIMALS = 10.0
