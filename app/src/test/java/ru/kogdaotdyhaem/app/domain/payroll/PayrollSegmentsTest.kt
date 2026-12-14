package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PayrollSegmentsTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val last = LocalDate.of(2026, 12, 31)
    private val first = last.plusDays(1)

    @Test
    fun splitNightShiftWithTimedMidnightBreakGetsOneFixedPayment() {
        val work = combinePayrollSegments("primary", last, listOf(
            PayrollSegment(last.atTime(20, 0).atZone(zone), first.atTime(2, 0).atZone(zone),
                breakMinutes = 60, breakStart = last.atTime(23, 30).atZone(zone)),
            PayrollSegment(first.atTime(3, 0).atZone(zone), first.atTime(8, 0).atZone(zone)),
        ), WorkKind.NIGHT)
        val period = PayPeriod(last, first.plusDays(1))
        val settings = PayrollSettings(PayRate.PerShift(450_000), zoneId = zone,
            nightWindow = NightWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)),
            nightPremiumPercent = BigDecimal(20), holidayMultiplier = BigDecimal(2), holidays = setOf(first))
        val report = PayrollCalculator.calculate(period, listOf(work), listOf(work), settings)
        val actual = report.actual
        assertEquals(1, actual.shiftCount)
        assertEquals(600L, actual.workedMinutes)
        assertEquals(360L, actual.nightMinutes)
        assertEquals(450_000L, actual.baseMinor)
        assertEquals(54_000L, actual.nightExtraMinor)
        assertEquals(292_500L, actual.holidayExtraMinor)
        assertFalse(report.assumptions.any { it.contains("с конца смены") })
        assertEquals(mapOf(YearMonth.from(last) to 210L, YearMonth.from(first) to 390L),
            plannedMonthlyNorms(listOf(YearMonth.from(last), YearMonth.from(first)), listOf(work), zone))
    }

    @Test
    fun matchingFactReplacesEntireEditedSplitShiftByIdentity() {
        val start = first.atTime(8, 0).atZone(zone)
        val planned = combinePayrollSegments("stable", first, listOf(PayrollSegment(start, start.plusHours(4)),
            PayrollSegment(start.plusHours(5), start.plusHours(8))), WorkKind.DAY)
        val actual = combinePayrollSegments("stable", first, listOf(PayrollSegment(start.plusHours(1), start.plusHours(3))),
            WorkKind.DAY)
        val report = PayrollCalculator.calculate(PayPeriod.month(first), listOf(planned), listOf(actual),
            PayrollSettings(PayRate.Hourly(50_000), zoneId = zone), asOfInstant = start.instant())
        assertEquals(350_000L, report.planned.grossMinor)
        assertEquals(100_000L, report.actual.grossMinor)
        assertEquals(100_000L, report.forecast.grossMinor)
        assertEquals(1, report.forecast.shiftCount)
    }

    @Test
    fun currentUnconfirmedShiftRemainsInForecastButFinishedShiftDoesNot() {
        val start = first.atTime(8, 0).atZone(zone)
        val past = WorkEntry.fromZoned("past", start, start.plusHours(4))
        val current = WorkEntry.fromZoned("current", start.plusHours(2), start.plusHours(8))
        val future = WorkEntry.fromZoned("future", start.plusHours(11), start.plusHours(13))
        val report = PayrollCalculator.calculate(PayPeriod.month(first), listOf(past, current, future), emptyList(),
            PayrollSettings(PayRate.PerShift(10_000), zoneId = zone), asOfInstant = start.plusHours(4).instant())
        assertEquals(30_000L, report.planned.grossMinor)
        assertEquals(0L, report.actual.grossMinor)
        assertEquals(20_000L, report.forecast.grossMinor)
    }

    @Test
    fun monthNormIgnoresSideJobsAndMakesPartialWeekCalculationPossible() {
        val s = first.atTime(8, 0).atZone(zone)
        val firstShift = WorkEntry.fromZoned("a", s, s.plusHours(8))
        val laterShift = WorkEntry.fromZoned("b", s.plusDays(12), s.plusDays(12).plusHours(8))
        val side = WorkEntry.fromZoned("side", s.plusDays(20), s.plusDays(20).plusHours(6), kind = WorkKind.SIDE)
        val source = listOf(firstShift, laterShift, side)
        val norms = plannedMonthlyNorms(listOf(YearMonth.from(first)), source, zone)
        assertEquals(960L, norms.getValue(YearMonth.from(first)))
        val week = PayPeriod(first, first.plusDays(7))
        val settings = PayrollSettings(PayRate.Monthly(6_400_000), monthlyNormMinutes = norms, zoneId = zone)
        val report = PayrollCalculator.calculate(week, source, listOf(firstShift), settings)
        assertEquals(3_200_000L, report.actual.baseMinor)
        assertTrue(report.issues.isEmpty())
    }

    @Test
    fun overlappingShiftFragmentsAreUnionedAndUntimedBreakIsDisclosed() {
        val s = first.atTime(8, 0).atZone(zone)
        val work = combinePayrollSegments("shift", first, listOf(
            PayrollSegment(s, s.plusHours(4)),
            PayrollSegment(s.plusHours(2), s.plusHours(6), 30),
        ), WorkKind.DAY)
        val report = PayrollCalculator.calculate(PayPeriod.month(first), listOf(work), listOf(work),
            PayrollSettings(PayRate.Hourly(60_000), zoneId = zone))
        assertEquals(330L, report.actual.workedMinutes)
        assertEquals(330_000L, report.actual.baseMinor)
        assertTrue(report.assumptions.any { it.contains("с конца смены") })
    }

    private fun java.time.ZonedDateTime.instant(): Instant = toInstant()
}
