@file:CommonCode

package net.sbo.mod.utils.math

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.pow

object PolynomialFitter {
    /** Least-squares weights for samples taken at consecutive integers starting at zero. */
    fun projection(degree: Int, count: Int): Array<DoubleArray> {
        val x = Matrix(List(count) { i -> List(degree + 1) { i.toDouble().pow(it.toDouble()) } })
        val transpose = x.transpose()
        val weights = transpose.multiply(x).inverse().multiply(transpose)
        return Array(degree + 1) { weights.data[it].toDoubleArray() }
    }
}
