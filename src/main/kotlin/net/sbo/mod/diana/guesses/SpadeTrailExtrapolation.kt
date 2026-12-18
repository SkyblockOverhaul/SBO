@file:CommonCode

package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Extrapolates the end of a spade trail from the fitted x, y and z polynomials. */
internal fun extrapolateSpadeTrail(coefficients: List<List<Double>>): List<Double> {
    val (dx, dy, dz) = coefficients.map { evaluateDerivative(it, 0.0) }
    val pitch = getPitchFromDerivative(dx, dy, dz)
    val controlPointDistance = sqrt(24 * sin(pitch - PI) + 25)
    val t = 3 * controlPointDistance / sqrt(dx * dx + dy * dy + dz * dz)
    return coefficients.map { evaluatePolynomial(it, t) }
}

private fun getPitchFromDerivative(x: Double, y: Double, z: Double): Double {
    val xzLength = sqrt(x.pow(2) + z.pow(2))
    val pitchRadians = -atan2(y, xzLength)

    var guessPitch = pitchRadians
    var windowMin = -PI / 2
    var windowMax = PI / 2

    repeat(100) {
        val resultPitch = atan2(sin(guessPitch) - 0.75, cos(guessPitch))

        if (resultPitch == pitchRadians) {
            return guessPitch
        }

        if (resultPitch < pitchRadians) {
            windowMin = guessPitch
        } else {
            windowMax = guessPitch
        }
        guessPitch = (windowMin + windowMax) / 2
    }
    return guessPitch
}

private fun evaluatePolynomial(coefficients: List<Double>, t: Double): Double {
    var result = 0.0
    for (coefficient in coefficients.asReversed()) {
        result = result * t + coefficient
    }
    return result
}

private fun evaluateDerivative(coefficients: List<Double>, t: Double): Double {
    var result = 0.0
    val derivativeCoefficients = coefficients
        .mapIndexedNotNull { index, coefficient ->
            if (index == 0) null else coefficient * index
        }

    for (coefficient in derivativeCoefficients.asReversed()) {
        result = result * t + coefficient
    }

    return result
}
