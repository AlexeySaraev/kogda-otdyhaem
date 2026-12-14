package ru.kogdaotdyhaem.app.domain.payroll

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal data class TimeSpan(val start: Instant, val end: Instant) {
    val minutes: Long get() = ChronoUnit.MINUTES.between(start, end)

    fun intersection(other: TimeSpan): TimeSpan? {
        val a = maxOf(start, other.start)
        val b = minOf(end, other.end)
        return if (a < b) TimeSpan(a, b) else null
    }
}

internal fun PayPeriod.span(zone: ZoneId) =
    TimeSpan(start.atStartOfDay(zone).toInstant(), endExclusive.atStartOfDay(zone).toInstant())

internal fun WorkEntry.paidSpans(zone: ZoneId): List<TimeSpan> {
    val begin = elapsedStart ?: start.atZone(zone).toInstant()
    val finish = elapsedEnd ?: end.atZone(zone).toInstant()
    if (begin >= finish) return emptyList()
    val shift = TimeSpan(begin, finish)

    // When explicit breaks were supplied, never also subtract the duration-only break.
    if (breaks.isEmpty()) {
        val paidEnd = shift.end.minus(unpaidBreakMinutes.coerceAtMost(shift.minutes), ChronoUnit.MINUTES)
        return if (begin < paidEnd) listOf(TimeSpan(begin, paidEnd)) else emptyList()
    }

    val clipped = breaks.mapNotNull {
        val end = it.elapsedEnd ?: it.end.atZone(zone).toInstant()
        val start = it.elapsedStart ?: it.start.atZone(zone).toInstant()
        if (start >= end) null else shift.intersection(TimeSpan(start, end))
    }
    val result = mutableListOf<TimeSpan>()
    var cursor = shift.start
    for (pause in mergeSpans(clipped)) {
        if (cursor < pause.start) result += TimeSpan(cursor, pause.start)
        cursor = pause.end
    }
    if (cursor < shift.end) result += TimeSpan(cursor, shift.end)
    return result
}

internal fun mergeSpans(spans: List<TimeSpan>): List<TimeSpan> {
    val merged = mutableListOf<TimeSpan>()
    for (span in spans.sortedBy { it.start }) {
        val last = merged.lastOrNull()
        if (last == null || span.start > last.end) {
            merged += span
        } else if (span.end > last.end) {
            merged[merged.lastIndex] = TimeSpan(last.start, span.end)
        }
    }
    return merged
}

internal data class DaySpan(val date: LocalDate, val span: TimeSpan)

internal fun TimeSpan.splitByDate(zone: ZoneId): List<DaySpan> {
    val days = mutableListOf<DaySpan>()
    var cursor = start
    while (cursor < end) {
        val day = cursor.atZone(zone).toLocalDate()
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant()
        val dayEnd = minOf(end, midnight)
        days += DaySpan(day, TimeSpan(cursor, dayEnd))
        cursor = dayEnd
    }
    return days
}

internal fun DaySpan.nightMinutes(window: NightWindow?, zone: ZoneId): Long {
    if (window == null) return 0
    var total = 0L
    var cursor = span.start
    // Within each constant-offset fragment, local-time windows are unambiguous. Repeated
    // wall-clock minutes can count twice, and skipped local minutes never count.
    while (cursor < span.end) {
        val offset = zone.rules.getOffset(cursor)
        val transition = zone.rules.nextTransition(cursor)?.instant
        val stop = if (transition == null) span.end else minOf(transition, span.end)
        val fragment = TimeSpan(cursor, stop)
        val dayStart = date.atStartOfDay().toInstant(offset)
        val dayEnd = date.plusDays(1).atStartOfDay().toInstant(offset)
        val beginsAt = date.atTime(window.start).toInstant(offset)
        val endsAt = date.atTime(window.end).toInstant(offset)
        val windows = if (window.start < window.end) {
            listOf(TimeSpan(beginsAt, endsAt))
        } else {
            listOf(TimeSpan(dayStart, endsAt), TimeSpan(beginsAt, dayEnd))
        }
        total += windows.sumOf { fragment.intersection(it)?.minutes ?: 0L }
        cursor = stop
    }
    return total
}
