package ru.kogdaotdyhaem.app.domain.payroll

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

data class PayrollSegment(
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val breakMinutes: Long = 0,
    val breakStart: ZonedDateTime? = null,
) {
    init { require(end.toInstant() > start.toInstant() && breakMinutes >= 0) }
}

/** Treat a split shift as one pay item, without paying its gaps or double-counting overlaps. */
fun combinePayrollSegments(
    id: String,
    shiftDate: LocalDate,
    parts: List<PayrollSegment>,
    kind: WorkKind,
    rateOverride: PayRate? = null,
): WorkEntry {
    require(parts.isNotEmpty())
    val ordered = parts.sortedBy { it.start.toInstant() }
    val start = ordered.first().start
    val zone = start.zone
    val end = parts.maxOf { it.end.toInstant() }.atZone(zone)
    var estimated = false
    val spans = ordered.flatMap { part ->
        val s = part.start.toInstant()
        val e = part.end.toInstant()
        val pause = part.breakMinutes.coerceAtMost(ChronoUnit.MINUTES.between(s, e))
        if (pause == 0L) listOf(TimeSpan(s, e))
        else {
            val specified = part.breakStart?.toInstant()?.takeIf {
                it >= s && it.plus(pause, ChronoUnit.MINUTES) <= e
            }
            if (specified == null) estimated = true
            val a = specified ?: e.minus(pause, ChronoUnit.MINUTES)
            val b = a.plus(pause, ChronoUnit.MINUTES)
            listOfNotNull(TimeSpan(s, a).takeIf { a > s }, TimeSpan(b, e).takeIf { e > b })
        }
    }
    val gaps = mutableListOf<WorkBreak>()
    var cursor = start.toInstant()
    for (paid in mergeSpans(spans)) {
        if (paid.start > cursor) gaps += WorkBreak.fromZoned(cursor.atZone(zone), paid.start.atZone(zone))
        cursor = paid.end
    }
    if (cursor < end.toInstant()) gaps += WorkBreak.fromZoned(cursor.atZone(zone), end)
    return WorkEntry.fromZoned(id, start, end, kind, breaks = gaps, rateOverride = rateOverride, shiftDate = shiftDate)
        .copy(breakTimeEstimated = estimated)
}

/** Full-month norm for the regular plan, ignoring side jobs and clipping overnight intervals at midnight. */
fun plannedMonthlyNorms(
    months: Iterable<YearMonth>,
    planned: List<WorkEntry>,
    zone: ZoneId,
): Map<YearMonth, Long> {
    val allowed = months.toSet()
    return planned.asSequence().filter { it.kind != WorkKind.SIDE }
        .flatMap { it.paidSpans(zone).asSequence() }
        .flatMap { it.splitByDate(zone).asSequence() }
        .map { YearMonth.from(it.date) to it.span.minutes }
        .filter { (month, minutes) -> month in allowed && minutes > 0 }
        .groupingBy { it.first }.fold(0L) { total, part -> Math.addExact(total, part.second) }
}
