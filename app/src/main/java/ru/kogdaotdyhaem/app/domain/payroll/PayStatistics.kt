package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class StatisticsPeriod { WEEK, MONTH, QUARTER, YEAR, CUSTOM;
    fun containing(date: LocalDate): PayPeriod = when (this) {
        WEEK -> PayPeriod.week(date)
        MONTH -> PayPeriod.month(date)
        QUARTER -> PayPeriod.quarter(date)
        YEAR -> PayPeriod.year(date)
        CUSTOM -> error("Для произвольного периода нужны даты начала и окончания.")
    }

    fun previous(period: PayPeriod): PayPeriod = when (this) {
        CUSTOM -> PayPeriod(period.start.minusDays(period.days), period.start)
        else -> containing(period.start.minusDays(1))
    }
}

data class PayrollDayStatistics(
    val date: LocalDate,
    val grossMinor: Long,
    val workedMinutes: Long,
    val scheduledMinutes: Long,
)

data class PayStatistics(
    val period: PayPeriod,
    val workShifts: Int,
    val daysOff: Long,
    val dayShifts: Int,
    val nightShifts: Int,
    val sideShifts: Int,
    val workedMinutes: Long,
    /** Service intervals for the calendar (plan + overrides), counted once even when they overlap. */
    val scheduledMinutes: Long,
    val freeMinutes: Long,
    val averageShiftMinutes: Long?,
    val averageHourGrossMinor: Long?,
    val averageShiftGrossMinor: Long?,
    val grossMinor: Long,
    val commonDaysOff: Int,
    val grossChangeMinor: Long?,
    val grossChangePercent: BigDecimal?,
    val days: List<PayrollDayStatistics>,
) {
    /** Numeric values only: no user text is emitted into spreadsheet formula cells. */
    fun toCsv(): String = buildString {
        append("Показатель,Период или дата,Значение,Единица\r\n")
        val periodKey = "${period.start}/${period.endExclusive.minusDays(1)}"
        fun row(label: String, key: String, value: Any?, units: String) {
            if (value != null) append("$label,$key,$value,$units\r\n")
        }
        fun money(value: Long?): String? = value?.let { BigDecimal.valueOf(it, 2).toPlainString() }
        row("Начислено", periodKey, money(grossMinor), "руб.")
        row("Рабочие смены", periodKey, workShifts, "шт.")
        row("Выходные", periodKey, daysOff, "дн.")
        row("Дневные смены", periodKey, dayShifts, "шт.")
        row("Ночные смены", periodKey, nightShifts, "шт.")
        row("Подработки", periodKey, sideShifts, "шт.")
        row("Отработано", periodKey, workedMinutes, "мин.")
        row("Рабочее время по календарю", periodKey, scheduledMinutes, "мин.")
        row("Свободное время по календарю", periodKey, freeMinutes, "мин.")
        row("Средняя длительность смены", periodKey, averageShiftMinutes, "мин.")
        row("Среднее начисление за час", periodKey, money(averageHourGrossMinor), "руб.")
        row("Среднее начисление за смену", periodKey, money(averageShiftGrossMinor), "руб.")
        row("Общие выходные", periodKey, commonDaysOff, "дн.")
        row("Изменение начислений", periodKey, money(grossChangeMinor), "руб.")
        row("Изменение начислений", periodKey, grossChangePercent?.toPlainString(), "%")
        for (day in days) {
            row("Начислено за день", day.date.toString(), money(day.grossMinor), "руб.")
            row("Отработано за день", day.date.toString(), day.workedMinutes, "мин.")
            row("Запланировано за день", day.date.toString(), day.scheduledMinutes, "мин.")
        }
    }
}

object PayStatisticsCalculator {
    /**
     * entries must describe the same basis as earnings (e.g. confirmed shifts for actual gross).
     * calendarEntries can independently represent all work in the schedule for relative free time.
     */
    fun calculate(
        period: PayPeriod,
        entries: List<WorkEntry>,
        earnings: EarningsBreakdown,
        settings: PayrollSettings,
        commonDays: Set<LocalDate> = emptySet(),
        previousGrossMinor: Long? = null,
        calendarEntries: List<WorkEntry> = entries,
    ): PayStatistics {
        require(previousGrossMinor == null || previousGrossMinor >= 0)
        val zone = settings.zoneId
        val window = period.span(zone)
        val periodEntries = entries.filter { it.shiftDate in period }

        val workedByDate = entries.asSequence().flatMap { it.paidSpans(zone).asSequence() }
            .mapNotNull { it.intersection(window) }.flatMap { it.splitByDate(zone).asSequence() }
            .groupingBy { it.date }.fold(0L) { total, span -> Math.addExact(total, span.span.minutes) }
        val scheduleSpans = mergeSpans(calendarEntries.flatMap { it.paidSpans(zone) }.mapNotNull { it.intersection(window) })
        val scheduledByDate = scheduleSpans.asSequence().flatMap { it.splitByDate(zone).asSequence() }
            .groupingBy { it.date }.fold(0L) { total, span -> Math.addExact(total, span.span.minutes) }
        val scheduledMinutes = scheduleSpans.sumOf { it.minutes }
        val free = (window.minutes - scheduledMinutes).coerceAtLeast(0)
        val duration = periodEntries.sumOf { entry -> entry.paidSpans(zone).sumOf { it.minutes } }
        val previousDelta = previousGrossMinor?.let { Math.subtractExact(earnings.grossMinor, it) }

        return PayStatistics(
            period = period,
            workShifts = periodEntries.size,
            daysOff = period.days - scheduledByDate.count { it.value > 0 },
            dayShifts = periodEntries.count { it.kind == WorkKind.DAY },
            nightShifts = periodEntries.count { it.kind == WorkKind.NIGHT },
            sideShifts = periodEntries.count { it.kind == WorkKind.SIDE },
            workedMinutes = earnings.workedMinutes,
            scheduledMinutes = scheduledMinutes,
            freeMinutes = free,
            averageShiftMinutes = average(duration.decimal(), periodEntries.size.toLong()),
            averageHourGrossMinor = average(earnings.grossMinor.decimal() * BigDecimal.valueOf(60), earnings.workedMinutes),
            averageShiftGrossMinor = average(earnings.grossMinor.decimal(), periodEntries.size.toLong()),
            grossMinor = earnings.grossMinor,
            commonDaysOff = commonDays.count { it in period && (scheduledByDate[it] ?: 0L) == 0L },
            grossChangeMinor = previousDelta,
            grossChangePercent = if (previousDelta == null || previousGrossMinor == 0L) null else
                previousDelta.decimal().movePointRight(2).divide(previousGrossMinor.decimal().abs(), 2, RoundingMode.HALF_UP),
            days = (workedByDate.keys + scheduledByDate.keys + earnings.dailyGrossMinor.keys).sorted().map {
                PayrollDayStatistics(it, earnings.dailyGrossMinor[it] ?: 0, workedByDate[it] ?: 0, scheduledByDate[it] ?: 0)
            },
        )
    }

    private fun average(numerator: BigDecimal, denominator: Long): Long? {
        if (denominator == 0L) return null
        val rounded = numerator.divide(denominator.decimal(), 0, RoundingMode.HALF_UP)
        return if (rounded > Long.MAX_VALUE.decimal()) null else rounded.longValueExact()
    }
}
