package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.math.BigInteger

/** Exact minor-unit fractions until final rounding, including half-kopeck ties. */
internal class MoneyFraction private constructor(
    private val numerator: BigInteger,
    private val denominator: BigInteger,
) {
    operator fun plus(other: MoneyFraction): MoneyFraction {
        if (other.numerator.signum() == 0) return this
        if (numerator.signum() == 0) return other
        val gcd = denominator.gcd(other.denominator)
        val leftFactor = other.denominator / gcd
        val rightFactor = denominator / gcd
        return normalized(numerator * leftFactor + other.numerator * rightFactor, denominator * leftFactor)
    }

    operator fun times(value: Long): MoneyFraction =
        normalized(numerator * BigInteger.valueOf(value), denominator)

    operator fun times(value: BigDecimal): MoneyFraction {
        if (value.signum() == 0 || numerator.signum() == 0) return ZERO
        val unscaled = value.unscaledValue()
        return if (value.scale() >= 0) {
            normalized(numerator * unscaled, denominator * BigInteger.TEN.pow(value.scale()))
        } else {
            normalized(numerator * unscaled * BigInteger.TEN.pow(Math.negateExact(value.scale())), denominator)
        }
    }

    fun roundMinor(): Long {
        val (units, remainder) = numerator.abs().divideAndRemainder(denominator)
        val magnitude = if (remainder.shiftLeft(1) >= denominator) units + BigInteger.ONE else units
        val signed = if (numerator.signum() < 0) -magnitude else magnitude
        if (signed.bitLength() > 63) throw ArithmeticException("Сумма в копейках превышает допустимый диапазон.")
        return signed.toLong()
    }

    companion object {
        val ZERO = MoneyFraction(BigInteger.ZERO, BigInteger.ONE)

        fun of(minor: Long, divisor: Long = 1): MoneyFraction {
            require(divisor > 0) { "Длительность для расчёта ставки должна быть положительной." }
            return normalized(BigInteger.valueOf(minor), BigInteger.valueOf(divisor))
        }

        private fun normalized(numerator: BigInteger, denominator: BigInteger): MoneyFraction {
            if (numerator.signum() == 0) return ZERO
            val divisor = numerator.gcd(denominator)
            return MoneyFraction(numerator / divisor, denominator / divisor)
        }
    }
}
