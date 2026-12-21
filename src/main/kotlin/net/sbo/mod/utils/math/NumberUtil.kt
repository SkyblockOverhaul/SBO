@file:CommonCode

package net.sbo.mod.utils.math

import net.sbo.mod.utils.events.annotations.CommonCode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

object NumberUtil {
    /**
     * This code was unmodified and taken under CC BY-SA 3.0 license
     * @link https://stackoverflow.com/a/22186845
     * @author jpdymond
     */
    fun Double.roundTo(precision: Int): Double {
        val scale = 10.0.pow(precision)
        return round(this * scale) / scale
    }

    fun Float.roundTo(precision: Int): Float = toDouble().roundTo(precision).toFloat()

    private val SYMBOLS = DecimalFormatSymbols.getInstance(Locale.ROOT)
    private val NUMBER_FORMAT = DecimalFormat("#,###", SYMBOLS)
    private val BILLION_FORMAT = DecimalFormat("0.00b", SYMBOLS)
    private val MILLION_FORMAT = DecimalFormat("0.0m", SYMBOLS)
    private val THOUSAND_FORMAT = DecimalFormat("0.0k", SYMBOLS)
    private val INTEGER_FORMAT = DecimalFormat("0", SYMBOLS)

    fun formatNumber(number: Number?, withCommas: Boolean = false): String {
        val num = number?.toDouble() ?: 0.0

        return if (withCommas) {
            NUMBER_FORMAT.format(num)
        } else {
            when {
                abs(num) >= 1_000_000_000 -> BILLION_FORMAT.format(num / 1_000_000_000)
                abs(num) >= 1_000_000 -> MILLION_FORMAT.format(num / 1_000_000)
                abs(num) >= 1_000 -> THOUSAND_FORMAT.format(num / 1_000)
                else -> INTEGER_FORMAT.format(num)
            }
        }
    }
}
