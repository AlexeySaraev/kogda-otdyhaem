package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Half-open dates in the schedule's local wall-clock timezone. */
data class PayPeriod(val start: LocalDate, val endExclusive: LocalDate) {
    init { require(endExclusive > start) { "Конец периода должен быть позже начала." } }
    val days: Long get() = ChronoUnit.DAYS.between(start, endExclusive)
    operator fun contains(date: LocalDate): Boolean = date >= start && date < endExclusive

    companion object {
        fun week(date: LocalDate): PayPeriod {
            val first = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return PayPeriod(first, first.plusWeeks(1))
        }
        fun month(date: LocalDate): PayPeriod {
            val first = date.withDayOfMonth(1)
            return PayPeriod(first, first.plusMonths(1))
        }
        fun quarter(date: LocalDate): PayPeriod {
            val first = LocalDate.of(date.year, ((date.monthValue - 1) / 3) * 3 + 1, 1)
            return PayPeriod(first, first.plusMonths(3))
        }
        fun year(date: LocalDate): PayPeriod {
            val first = date.withDayOfYear(1)
            return PayPeriod(first, first.plusYears(1))
        }
    }
}

enum class WorkKind { DAY, NIGHT, SIDE }

/** Local break bounds. Instants can distinguish a repeated local time at a clock change. */
data class WorkBreak(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val elapsedStart: Instant? = null,
    val elapsedEnd: Instant? = null,
) {
    init {
        requireOrderedTimes(start, end, elapsedStart, elapsedEnd, "Перерыв")
        require(start.onMinute() && end.onMinute()) { "Время перерыва задаётся с точностью до минуты." }
    }

    companion object {
        fun fromZoned(start: ZonedDateTime, end: ZonedDateTime): WorkBreak =
            WorkBreak(start.toLocalDateTime(), end.toLocalDateTime(), start.toInstant(), end.toInstant())
    }
}

/**
 * Use the same ID in plan and fact to replace the planned entry in the forecast.
 * shiftDate is the shift's roster date; interval minutes are attributed to the actual calendar dates.
 * If explicit breaks are present, aggregate unpaidBreakMinutes is not subtracted again.
 */
data class WorkEntry(
    val id: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val kind: WorkKind = WorkKind.DAY,
    val unpaidBreakMinutes: Long = 0,
    val breaks: List<WorkBreak> = emptyList(),
    val rateOverride: PayRate? = null,
    val shiftDate: LocalDate = start.toLocalDate(),
    val elapsedStart: Instant? = null,
    val elapsedEnd: Instant? = null,
    val breakTimeEstimated: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Смене нужен уникальный идентификатор." }
        requireOrderedTimes(start, end, elapsedStart, elapsedEnd, "Смена")
        require(start.onMinute() && end.onMinute()) { "Время смены задаётся с точностью до минуты." }
        val localLength = if (elapsedStart != null && elapsedEnd != null) {
            ChronoUnit.MINUTES.between(elapsedStart, elapsedEnd)
        } else {
            ChronoUnit.MINUTES.between(start, end)
        }
        require(unpaidBreakMinutes in 0..localLength) {
            "Неоплачиваемый перерыв не может быть длиннее смены."
        }
    }

    companion object {
        fun fromZoned(
            id: String,
            start: ZonedDateTime,
            end: ZonedDateTime,
            kind: WorkKind = WorkKind.DAY,
            unpaidBreakMinutes: Long = 0,
            breaks: List<WorkBreak> = emptyList(),
            rateOverride: PayRate? = null,
            shiftDate: LocalDate = start.toLocalDate(),
        ): WorkEntry = WorkEntry(
            id, start.toLocalDateTime(), end.toLocalDateTime(), kind, unpaidBreakMinutes, breaks,
            rateOverride, shiftDate, start.toInstant(), end.toInstant(),
        )
    }
}

sealed interface PayRate {
    data class Hourly(val minor: Long) : PayRate { init { requireMoney(minor) } }
    data class PerShift(val minor: Long) : PayRate { init { requireMoney(minor) } }
    data class Monthly(val minor: Long) : PayRate { init { requireMoney(minor) } }

    data class ByShiftKind(val day: PayRate, val night: PayRate, val side: PayRate? = null) : PayRate {
        init {
            require(day !is ByShiftKind && night !is ByShiftKind && side !is ByShiftKind) {
                "Ставки по типам смен нельзя вкладывать друг в друга."
            }
        }
    }
}

/** Base-rate version picked by the shift's roster date. */
data class SalaryRateVersion(val effectiveDate: LocalDate, val rate: PayRate)

data class NightWindow(val start: LocalTime, val end: LocalTime) {
    init {
        require(start != end && start.onMinute() && end.onMinute()) {
            "Начало и конец ночного периода должны различаться; точность до минуты."
        }
    }
}

data class OvertimeRule(val afterMinutesPerDay: Long, val multiplier: BigDecimal) {
    init {
        require(afterMinutesPerDay in 0..1440) { "Дневной порог переработки должен быть от 0 до 1440 минут." }
        require(multiplier >= BigDecimal.ONE) { "Коэффициент переработки должен быть не меньше 1." }
    }
}

/** All rates are user inputs, not inferred statutory defaults. */
data class PayrollSettings(
    val rate: PayRate,
    val rateVersions: List<SalaryRateVersion> = emptyList(),
    val nightWindow: NightWindow? = null,
    val nightPremiumPercent: BigDecimal = BigDecimal.ZERO,
    val holidayMultiplier: BigDecimal = BigDecimal.ONE,
    val holidays: Set<LocalDate> = emptySet(),
    val overtime: OvertimeRule? = null,
    val allowancePercent: BigDecimal = BigDecimal.ZERO,
    val estimatedTaxPercent: BigDecimal = BigDecimal.ZERO,
    /** Explicit monthly norm, in paid minutes. Full-period plan may be used if absent. */
    val monthlyNormMinutes: Map<YearMonth, Long> = emptyMap(),
    val paymentDaysOfMonth: Set<Int> = emptySet(),
    val zoneId: ZoneId = ZoneOffset.UTC,
) {
    init {
        require(rateVersions.map { it.effectiveDate }.distinct().size == rateVersions.size) {
            "На каждую дату начала действует только одна версия ставки."
        }
        require(nightPremiumPercent >= BigDecimal.ZERO && allowancePercent >= BigDecimal.ZERO)
        require(nightPremiumPercent.signum() == 0 || nightWindow != null) {
            "Для ночной надбавки задайте начало и конец ночного периода."
        }
        require(holidayMultiplier >= BigDecimal.ONE)
        require(estimatedTaxPercent in BigDecimal.ZERO..BigDecimal(100))
        require(monthlyNormMinutes.values.all { it > 0 })
        require(paymentDaysOfMonth.all { it in 1..31 })
    }

    fun paymentDates(month: YearMonth): List<LocalDate> = paymentDaysOfMonth
        .map { month.atDay(it.coerceAtMost(month.lengthOfMonth())) }
        .distinct().sorted()
}

enum class AdjustmentKind { BONUS, DEDUCTION, ADVANCE, PAYMENT }

/**
 * date is the date the payment or adjustment is assigned to for reporting.
 * receivedOn optionally records the actual payment date, which can fall in a later month.
 * confirmed=false applies only to the plan and eligible forecast, never to actual or received.
 */
data class PayAdjustment(
    val date: LocalDate,
    val kind: AdjustmentKind,
    val minor: Long,
    val confirmed: Boolean = true,
    val label: String = "",
    val receivedOn: LocalDate? = null,
    val id: String? = null,
) {
    init {
        requireMoney(minor)
        require(id == null || id.isNotBlank())
    }
}

data class EarningsBreakdown(
    val baseMinor: Long,
    val nightExtraMinor: Long,
    val holidayExtraMinor: Long,
    val overtimeExtraMinor: Long,
    val percentageExtraMinor: Long,
    val bonusesMinor: Long,
    val deductionsMinor: Long,
    val estimatedTaxMinor: Long,
    val grossMinor: Long,
    val netMinor: Long,
    val shiftCount: Int,
    val workedMinutes: Long,
    val nightMinutes: Long,
    val overtimeMinutes: Long,
    val dailyGrossMinor: Map<LocalDate, Long>,
)

enum class PayrollIssueKind { MISSING_MONTHLY_NORM, SIDE_NEEDS_RATE, OVERLAPPING_ENTRIES }

data class PayrollIssue(
    val kind: PayrollIssueKind,
    val shiftId: String,
    val month: YearMonth,
)

data class PayrollReport(
    val planned: EarningsBreakdown,
    val actual: EarningsBreakdown,
    val forecast: EarningsBreakdown,
    val advanceMinor: Long,
    /** Received salary payments excluding advances. */
    val paidMinor: Long,
    val remainingMinor: Long,
    val forecastRemainingMinor: Long,
    val issues: Set<PayrollIssue>,
    val assumptions: List<String>,
)

internal fun LocalDateTime.onMinute(): Boolean = second == 0 && nano == 0
internal fun LocalTime.onMinute(): Boolean = second == 0 && nano == 0
internal fun requireMoney(minor: Long) = require(minor >= 0) { "Сумма должна быть неотрицательной." }

private fun requireOrderedTimes(
    localStart: LocalDateTime,
    localEnd: LocalDateTime,
    elapsedStart: Instant?,
    elapsedEnd: Instant?,
    label: String,
) {
    require((elapsedStart == null) == (elapsedEnd == null)) { "Укажите обе точные границы: $label." }
    val ordered = if (elapsedStart != null && elapsedEnd != null) {
        elapsedEnd > elapsedStart
    } else {
        localEnd > localStart
    }
    require(ordered) { "$label: конец должен быть после начала." }
}
