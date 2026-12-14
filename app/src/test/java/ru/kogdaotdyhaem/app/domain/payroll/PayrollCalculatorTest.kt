package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PayrollCalculatorTest {
    private val first = LocalDate.of(2026, 12, 1)
    private val month = PayPeriod.month(first)

    private fun entry(id: String, day: Int, hours: Long = 12): WorkEntry {
        val start = first.withDayOfMonth(day).atTime(8, 0)
        return WorkEntry(id, start, start.plusHours(hours))
    }

    private fun money(kind: AdjustmentKind, minor: Long, day: Int = 1, confirmed: Boolean = true) =
        PayAdjustment(first.withDayOfMonth(day), kind, minor, confirmed)

    @Test
    fun twelveHoursLessOneHourAtThreeHundredRubles() {
        val work = entry("1", 1).copy(unpaidBreakMinutes = 60)
        val report = PayrollCalculator.calculate(month, listOf(work), listOf(work), PayrollSettings(PayRate.Hourly(30_000)))
        assertEquals(660L, report.actual.workedMinutes)
        assertEquals(330_000L, report.actual.baseMinor)
        assertEquals(330_000L, report.remainingMinor)
        assertEquals(0L, report.actual.estimatedTaxMinor)
    }

    @Test
    fun fifteenShiftPaymentsPlusBonusLessDeductionAndAdvance() {
        val work = (1..15).map { entry(it.toString(), it) }
        val events = listOf(
            money(AdjustmentKind.BONUS, 500_000),
            money(AdjustmentKind.DEDUCTION, 800_000),
            money(AdjustmentKind.ADVANCE, 2_000_000),
        )
        val report = PayrollCalculator.calculate(month, work, work, PayrollSettings(PayRate.PerShift(450_000)), events)
        assertEquals(15, report.actual.shiftCount)
        assertEquals(10_800L, report.actual.workedMinutes)
        assertEquals(6_750_000L, report.actual.baseMinor)
        assertEquals(7_250_000L, report.actual.grossMinor)
        assertEquals(6_450_000L, report.actual.netMinor)
        assertEquals(2_000_000L, report.advanceMinor)
        assertEquals(0L, report.paidMinor)
        assertEquals(4_450_000L, report.remainingMinor)
    }

    @Test
    fun nightHolidayAndOvertimeDoNotDoubleDeductOverlappingBreaks() {
        val newYear = first.plusMonths(1)
        val endOfYear = newYear.minusDays(1)
        val work = WorkEntry(
            id = "ночь",
            start = endOfYear.atTime(20, 0),
            end = newYear.atTime(8, 0),
            kind = WorkKind.NIGHT,
            unpaidBreakMinutes = 90,
            breaks = listOf(
                WorkBreak(endOfYear.atTime(23, 30), newYear.atTime(0, 30)),
                WorkBreak(newYear.atStartOfDay(), newYear.atTime(1, 0)),
            ),
        )
        val config = PayrollSettings(
            rate = PayRate.Hourly(60_000),
            nightWindow = NightWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)),
            nightPremiumPercent = BigDecimal(20),
            holidayMultiplier = BigDecimal(2),
            holidays = setOf(newYear),
            overtime = OvertimeRule(360, BigDecimal("1.5")),
        )
        val whole = PayrollCalculator.calculate(PayPeriod(endOfYear, newYear.plusDays(1)), listOf(work), listOf(work), config).actual
        val january = PayrollCalculator.calculate(PayPeriod.month(newYear), listOf(work), listOf(work), config).actual
        assertEquals(630L, whole.workedMinutes)
        assertEquals(390L, whole.nightMinutes)
        assertEquals(60L, whole.overtimeMinutes)
        assertEquals(78000L, whole.nightExtraMinor)
        assertEquals(420000L, whole.holidayExtraMinor)
        assertEquals(30000L, whole.overtimeExtraMinor)
        assertEquals(1_158_000L, whole.grossMinor)
        assertEquals(228_000L, whole.dailyGrossMinor.getValue(endOfYear))
        assertEquals(930_000L, january.grossMinor)
        assertEquals(420L, january.workedMinutes)
        assertEquals(0, january.shiftCount)
    }

    @Test
    fun futureForecastReplacesFactAndDoesNotConfirmPastPlanOrUnreceivedPayment() {
        val firstShift = entry("1", 1)
        val planned = listOf(firstShift, entry("2", 2), entry("4", 4))
        val actual = listOf(firstShift.copy(rateOverride = PayRate.PerShift(12_000)))
        val payments = listOf(
            money(AdjustmentKind.BONUS, 500),
            money(AdjustmentKind.BONUS, 1_000, 2, false),
            money(AdjustmentKind.BONUS, 100, 4, false),
            money(AdjustmentKind.ADVANCE, 1_000),
            money(AdjustmentKind.PAYMENT, 500),
            money(AdjustmentKind.PAYMENT, 10_000, 9, false),
        )
        val report = PayrollCalculator.calculate(
            month, planned, actual, PayrollSettings(PayRate.PerShift(10_000)), payments, first.plusDays(2).atStartOfDay(),
        )
        assertEquals(31_600L, report.planned.grossMinor)
        assertEquals(12_500L, report.actual.grossMinor)
        assertEquals(22_600L, report.forecast.grossMinor)
        assertEquals(1_000L, report.advanceMinor)
        assertEquals(500L, report.paidMinor)
        assertEquals(11_000L, report.remainingMinor)
        assertEquals(21_100L, report.forecastRemainingMinor)
    }

    @Test
    fun halfKopeckRoundsUpExactlyAndDailyChartReconciles() {
        val a = entry("1", 1, 1).let { it.copy(end = it.start.plusMinutes(15)) }
        val b = entry("2", 2, 1).let { it.copy(end = it.start.plusMinutes(15)) }
        val work = listOf(a, b)
        val result = PayrollCalculator.calculate(month, work, work, PayrollSettings(PayRate.Hourly(5))).actual
        assertEquals(3L, result.grossMinor)
        assertEquals(listOf(1L, 2L), result.dailyGrossMinor.values.toList())
        assertEquals(result.grossMinor, result.dailyGrossMinor.values.sum())
    }

    @Test
    fun fixedShiftRateAtMidnightIsNotCreditedTwice() {
        val start = first.atTime(23, 0)
        val work = listOf(WorkEntry("1", start, start.plusHours(2)))
        val result = PayrollCalculator.calculate(month, work, work, PayrollSettings(PayRate.PerShift(101))).actual
        assertEquals(1, result.shiftCount)
        assertEquals(101L, result.baseMinor)
        assertEquals(listOf(51L, 50L), result.dailyGrossMinor.values.toList())
    }

    @Test
    fun monthlySalaryIsProratedToConfirmedPaidTime() {
        val work = listOf(entry("1", 1, 8), entry("2", 2, 8))
        val config = PayrollSettings(PayRate.Monthly(6_400_000))
        val full = PayrollCalculator.calculate(month, work, work.take(1), config)
        assertEquals(6_400_000L, full.planned.grossMinor)
        assertEquals(3_200_000L, full.actual.grossMinor)
        assertTrue(full.issues.isEmpty())

        val day = PayPeriod(first, first.plusDays(1))
        val incomplete = PayrollCalculator.calculate(day, work, work.take(1), config)
        val explicit = PayrollCalculator.calculate(day, work, work.take(1), config.copy(monthlyNormMinutes = mapOf(YearMonth.from(first) to 960L)))
        assertTrue(incomplete.issues.any { it.kind == PayrollIssueKind.MISSING_MONTHLY_NORM })
        assertEquals(3_200_000L, explicit.actual.grossMinor)
        assertTrue(explicit.issues.isEmpty())
    }

    @Test
    fun historyAndPerEntryOverridesHaveStablePrecedence() {
        val history = listOf(SalaryRateVersion(first.plusDays(1), PayRate.Hourly(222)))
        val config = PayrollSettings(PayRate.Hourly(111), history)
        val planned = listOf(entry("prior", 1, 1), entry("effective", 2, 1), entry("override", 3, 1).copy(rateOverride = PayRate.PerShift(444)))
        val result = PayrollCalculator.calculate(month, planned, planned, config).actual
        assertEquals(listOf(111L, 222L, 444L), result.dailyGrossMinor.values.toList())
    }

    @Test
    fun shiftKindsCanUseIndependentBaseRatesAndASeparateSideJob() {
        val config = PayrollSettings(PayRate.ByShiftKind(PayRate.Hourly(25), PayRate.PerShift(230), PayRate.Hourly(400)))
        val work = listOf(entry("1", 1, 2), entry("2", 2, 1).copy(kind = WorkKind.NIGHT), entry("3", 3, 1).copy(kind = WorkKind.SIDE))
        val result = PayrollCalculator.calculate(month, work, work, config)
        assertEquals(listOf(50L, 230L, 400L), result.actual.dailyGrossMinor.values.toList())
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun monthlyRateDoesNotSilentlyPriceASideJob() {
        val side = listOf(entry("extra", 1, 1).copy(kind = WorkKind.SIDE))
        val config = PayrollSettings(PayRate.Monthly(6_400_000))
        val unpriced = PayrollCalculator.calculate(month, side, side, config)
        assertEquals(0L, unpriced.actual.grossMinor)
        assertEquals(1, unpriced.issues.size)
        assertTrue(unpriced.issues.any { it.kind == PayrollIssueKind.SIDE_NEEDS_RATE })
        val priced = side.map { it.copy(rateOverride = PayRate.PerShift(250_000)) }
        assertEquals(250_000L, PayrollCalculator.calculate(month, priced, priced, config).actual.grossMinor)
    }

    @Test
    fun repeatedWallClockMinutesArePreservedInRealIntervalsAndNightHours() {
        val newYork = ZoneId.of("America/New_York")
        val date = LocalDate.of(2026, 11, 1)
        val start = date.atTime(1, 15).atZone(newYork).withEarlierOffsetAtOverlap()
        val end = date.atTime(1, 45).atZone(newYork).withLaterOffsetAtOverlap()
        val work = listOf(WorkEntry.fromZoned("dst", start, end))
        val config = PayrollSettings(
            PayRate.Hourly(60_000),
            zoneId = newYork,
            nightWindow = NightWindow(LocalTime.of(1, 15), LocalTime.of(1, 45)),
        )
        val period = PayPeriod(date, date.plusDays(1))
        val result = PayrollCalculator.calculate(period, work, work, config).actual
        val stats = PayStatisticsCalculator.calculate(period, work, result, config)
        assertEquals(90L, result.workedMinutes)
        assertEquals(60L, result.nightMinutes)
        assertEquals(90_000L, result.grossMinor)
        assertEquals(1_410L, stats.freeMinutes)
    }

    @Test
    fun configuredTaxIsTakenOnceAndDoesNotReduceBonusGrossTwice() {
        val work = listOf(entry("1", 1, 1))
        val config = PayrollSettings(PayRate.PerShift(100_000), estimatedTaxPercent = BigDecimal("10.5"), allowancePercent = BigDecimal(5))
        val extra = listOf(money(AdjustmentKind.BONUS, 2_000), money(AdjustmentKind.DEDUCTION, 100))
        val report = PayrollCalculator.calculate(month, work, work, config, extra)
        assertEquals(5_000L, report.actual.percentageExtraMinor)
        assertEquals(107_000L, report.actual.grossMinor)
        assertEquals(11_235L, report.actual.estimatedTaxMinor)
        assertEquals(95_665L, report.actual.netMinor)
    }

    @Test
    fun emptyMonthAndLargeValuesAreHandledWithoutFloatOrSilentOverflow() {
        val zero = PayrollSettings(PayRate.Hourly(0))
        val empty = PayrollCalculator.calculate(month, emptyList(), emptyList(), zero)
        val stats = PayStatisticsCalculator.calculate(month, emptyList(), empty.actual, zero, previousGrossMinor = 0)
        assertEquals(0L, empty.actual.grossMinor)
        assertNull(stats.averageHourGrossMinor)
        assertNull(stats.grossChangePercent)
        assertEquals(31L, stats.daysOff)
        assertTrue(stats.days.isEmpty())

        val large = PayrollSettings(PayRate.PerShift(Long.MAX_VALUE))
        val one = listOf(entry("large", 1))
        assertEquals(Long.MAX_VALUE, PayrollCalculator.calculate(month, one, one, large).actual.baseMinor)
        val brief = one.map { it.copy(end = it.start.plusMinutes(1)) }
        val briefPay = PayrollCalculator.calculate(month, brief, brief, large).actual
        val briefStats = PayStatisticsCalculator.calculate(month, brief, briefPay, large)
        assertNull(briefStats.averageHourGrossMinor)
        assertEquals(Long.MAX_VALUE, briefStats.averageShiftGrossMinor)
        val two = one + entry("too large", 2)
        assertThrows(ArithmeticException::class.java) { PayrollCalculator.calculate(month, two, two, large) }
    }

    @Test
    fun duplicateInputIdsCannotDoubleCountAWorkEntryOrDeduction() {
        val work = entry("1", 1)
        val config = PayrollSettings(PayRate.Hourly(25))
        val deduction = money(AdjustmentKind.DEDUCTION, 20).copy(id = "deduction-1")
        assertThrows(IllegalArgumentException::class.java) {
            PayrollCalculator.calculate(month, listOf(work, work), emptyList(), config)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PayrollCalculator.calculate(month, emptyList(), emptyList(), config, listOf(deduction, deduction))
        }
    }

    @Test
    fun statisticsKeepsOccupiedTimeUnionSeparateFromPayrollTotals() {
        val a = entry("a", 1, 3)
        val b = WorkEntry("b", first.atTime(9, 0), first.atTime(12, 0), kind = WorkKind.SIDE)
        val work = listOf(a, b)
        val period = PayPeriod(first, first.plusDays(2))
        val config = PayrollSettings(PayRate.Hourly(1000))
        val report = PayrollCalculator.calculate(period, work, work, config)
        val stats = PayStatisticsCalculator.calculate(
            period, work, report.actual, config,
            commonDays = setOf(first, first.plusDays(1), first.plusDays(2)), previousGrossMinor = 4000,
        )
        assertTrue(report.issues.any { it.kind == PayrollIssueKind.OVERLAPPING_ENTRIES })
        assertEquals(2, stats.workShifts)
        assertEquals(1, stats.dayShifts)
        assertEquals(1, stats.sideShifts)
        assertEquals(1, stats.commonDaysOff)
        assertEquals(1L, stats.daysOff)
        assertEquals(360L, stats.workedMinutes)
        assertEquals(240L, stats.scheduledMinutes)
        assertEquals(2640L, stats.freeMinutes)
        assertEquals(180L, stats.averageShiftMinutes)
        assertEquals(3000L, stats.averageShiftGrossMinor)
        assertEquals(1000L, stats.averageHourGrossMinor)
        assertEquals(2000L, stats.grossChangeMinor)
        assertEquals(BigDecimal("50.00"), stats.grossChangePercent)
        assertTrue(stats.toCsv().contains("Начислено,2026-12-01/2026-12-02,60.00,руб."))
        assertFalse(stats.toCsv().contains("NaN"))
    }

    @Test
    fun calendarPeriodsUseCalendarBoundariesAndPaymentDatesClampToMonth() {
        val leap = LocalDate.of(2028, 2, 29)
        val feb = PayPeriod.month(leap)
        assertEquals(29L, feb.days)
        assertEquals(PayPeriod(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 4, 1)), PayPeriod.quarter(leap))
        assertEquals(PayPeriod.month(LocalDate.of(2028, 1, 1)), StatisticsPeriod.MONTH.previous(feb))
        assertEquals(29L, StatisticsPeriod.CUSTOM.previous(feb).days)
        assertEquals(listOf(leap), PayrollSettings(PayRate.Hourly(0), paymentDaysOfMonth = setOf(30, 31)).paymentDates(YearMonth.from(leap)))
    }
}
