package ru.kogdaotdyhaem.app.domain

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.TreeMap

enum class DayType(val isWorking: Boolean) {
    WORK(true), OFF(false), DAY_SHIFT(true), NIGHT_SHIFT(true),
    RECOVERY(false), VACATION(false), SICK_LEAVE(false), EXTRA_WORK(true),
    BUSINESS_TRIP(true), UNKNOWN(false);

    val isWork: Boolean get() = isWorking
}

/** A real half-open [start, end) interval. The commute engine treats the whole shift as busy. */
data class WorkInterval(
    val start: Instant,
    val end: Instant,
    val unpaidBreak: Duration = Duration.ZERO,
    val breakStart: Instant? = null,
) {
    init {
        require(start < end) { "Interval must have a positive duration" }
        require(!unpaidBreak.isNegative && unpaidBreak <= Duration.between(start, end))
        require(breakStart == null || (breakStart >= start && breakStart.plus(unpaidBreak) <= end))
    }

    val duration: Duration get() = Duration.between(start, end)
    val paidDuration: Duration get() = duration.minus(unpaidBreak)

    fun overlaps(start: Instant, end: Instant): Boolean =
        start < end && this.start < end && this.end > start

    fun overlaps(other: WorkInterval): Boolean = overlaps(other.start, other.end)
}

/** The end-date offset is explicit: 08:00 to 08:00 with offset 1 is a 24-hour shift. */
data class ShiftWindow(
    val start: LocalTime,
    val end: LocalTime,
    val endDayOffset: Int = 0,
    val unpaidBreak: Duration = Duration.ZERO,
    val breakStart: LocalTime? = null,
    val breakStartDayOffset: Int = 0,
) {
    init {
        require(endDayOffset in 0..366)
        require(endDayOffset > 0 || end > start) { "Set the end-date offset for an overnight shift" }
        require(breakStartDayOffset in 0..endDayOffset)
        require(breakStart != null || breakStartDayOffset == 0)
        val nominalStart = REFERENCE_DATE.atTime(start)
        val nominalEnd = REFERENCE_DATE.plusDays(endDayOffset.toLong()).atTime(end)
        require(!unpaidBreak.isNegative && unpaidBreak <= Duration.between(nominalStart, nominalEnd))
        if (breakStart != null) {
            val nominalBreak = REFERENCE_DATE.plusDays(breakStartDayOffset.toLong()).atTime(breakStart)
            require(nominalBreak >= nominalStart && nominalBreak.plus(unpaidBreak) <= nominalEnd)
        }
    }

    /**
     * Skipped wall-clock times resolve to the first real instant after the gap.
     * In a repeated hour choose the earlier occurrence, consistently for both endpoints.
     * A window that falls entirely inside the missing hour therefore does not produce a shift.
     */
    fun toInterval(date: LocalDate, zoneId: ZoneId): WorkInterval? {
        // The shifted date may exceed LocalDate.MAX; no partial interval is representable there.
        val endDate = date.shiftOrNull(endDayOffset.toLong()) ?: return null
        val starts = date.atTime(start).realInstant(zoneId)
        val ends = endDate.atTime(end).realInstant(zoneId)
        if (starts >= ends) return null
        val realBreakStart = breakStart?.let {
            date.plusDays(breakStartDayOffset.toLong()).atTime(it).realInstant(zoneId)
                .coerceIn(starts, ends)
        }
        // A configured unpaid pause is an elapsed duration. The local timestamp only
        // locates its start; DST must not turn a one-hour pause into zero or two hours.
        val realBreakDuration = unpaidBreak.coerceAtMost(Duration.between(realBreakStart ?: starts, ends))
        return WorkInterval(starts, ends, realBreakDuration, realBreakStart)
    }
}

data class ShiftType(
    val id: String,
    val name: String,
    val abbreviation: String,
    val kind: DayType,
    val colorArgb: Long? = null,
    val windows: List<ShiftWindow>? = null,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && abbreviation.isNotBlank())
        require(colorArgb == null || colorArgb in 0L..0xffffffffL)
    }
}

private val REFERENCE_DATE = LocalDate.of(2026, 1, 1)

fun defaultShiftWindows(): Map<DayType, List<ShiftWindow>> {
    val day = listOf(ShiftWindow(LocalTime.of(9, 0), LocalTime.of(18, 0)))
    return mapOf(
        DayType.WORK to day,
        DayType.DAY_SHIFT to day,
        DayType.NIGHT_SHIFT to listOf(ShiftWindow(LocalTime.of(20, 0), LocalTime.of(8, 0), 1)),
        DayType.EXTRA_WORK to day,
        DayType.BUSINESS_TRIP to day,
    )
}

data class ScheduleVersion(
    val cycle: List<DayType>,
    val anchorDate: LocalDate,
    val anchorIndex: Int = 0,
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val weekly: Map<DayOfWeek, DayType> = emptyMap(),
    val manual: Boolean = false,
    val windows: Map<DayType, List<ShiftWindow>> = defaultShiftWindows(),
    val customCycle: Map<Int, ShiftType> = emptyMap(),
    val customWeekly: Map<DayOfWeek, ShiftType> = emptyMap(),
) {
    init {
        require(manual || cycle.isNotEmpty() || weekly.isNotEmpty() || customWeekly.isNotEmpty()) {
            "A cyclic schedule requires at least one day"
        }
        require(!manual || (weekly.isEmpty() && customWeekly.isEmpty())) {
            "A manual schedule cannot also be weekly"
        }
        require(anchorIndex >= 0 && (anchorIndex == 0 || anchorIndex in cycle.indices))
        require(customCycle.keys.all { it in cycle.indices })
    }

    private val isWeekly get() = weekly.isNotEmpty() || customWeekly.isNotEmpty()
    internal val period get() = when {
        manual -> 1
        isWeekly -> 7
        else -> cycle.size
    }

    private fun cycleIndex(date: LocalDate): Int =
        Math.floorMod(ChronoUnit.DAYS.between(anchorDate, date) + anchorIndex, cycle.size.toLong()).toInt()

    fun customShift(date: LocalDate): ShiftType? = when {
        manual -> null
        isWeekly -> customWeekly[date.dayOfWeek]
        else -> customCycle[cycleIndex(date)]
    }

    fun day(date: LocalDate): DayType = customShift(date)?.kind ?: when {
        manual -> DayType.UNKNOWN
        isWeekly -> weekly[date.dayOfWeek] ?: DayType.OFF
        else -> cycle[cycleIndex(date)]
    }

    internal val maximumEndDayOffset: Int =
        (windows.values.flatten() + customCycle.values.flatMap { it.windows.orEmpty() }
            + customWeekly.values.flatMap { it.windows.orEmpty() }).maxOfOrNull { it.endDayOffset } ?: 0
}

/**
 * The constructor defines the base schedule, valid up to the first dated version. Only
 * user changes are stored: a date override, a changed interval list or an effective version.
 */
data class Schedule(
    val anchorDate: LocalDate,
    val cycle: List<DayType>,
    val overrides: Map<LocalDate, DayType> = emptyMap(),
    val anchorIndex: Int = 0,
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val weekly: Map<DayOfWeek, DayType> = emptyMap(),
    val manual: Boolean = false,
    val windows: Map<DayType, List<ShiftWindow>> = defaultShiftWindows(),
    val workIntervalsByDate: Map<LocalDate, List<ShiftWindow>> = emptyMap(),
    val versions: Map<LocalDate, ScheduleVersion> = emptyMap(),
    val customCycle: Map<Int, ShiftType> = emptyMap(),
    val customWeekly: Map<DayOfWeek, ShiftType> = emptyMap(),
    val customOverrides: Map<LocalDate, ShiftType> = emptyMap(),
) {
    val baseVersion = ScheduleVersion(
        cycle, anchorDate, anchorIndex, zoneId, weekly, manual, windows, customCycle, customWeekly,
    )
    private val orderedVersions = TreeMap(versions)
    private val configuredZones = (orderedVersions.values.map { it.zoneId } + zoneId).toSet()
    private val explicitWindows = workIntervalsByDate.values.flatten() +
        customOverrides.values.flatMap { it.windows.orEmpty() }
    private val maximumEndDayOffset = maxOf(
        baseVersion.maximumEndDayOffset,
        versions.values.maxOfOrNull { it.maximumEndDayOffset } ?: 0,
        explicitWindows.maxOfOrNull { it.endDayOffset } ?: 0,
        // Missing working types fall back to the product default, which may be overnight.
        1,
    )

    fun versionOn(date: LocalDate): ScheduleVersion =
        orderedVersions.floorEntry(date)?.value ?: baseVersion

    fun baseDay(date: LocalDate): DayType = versionOn(date).day(date)

    fun day(date: LocalDate): DayType = customOverrides[date]?.kind ?: overrides[date] ?: baseDay(date)

    fun customShift(date: LocalDate): ShiftType? = when {
        date in customOverrides -> customOverrides[date]
        date in overrides -> null
        else -> versionOn(date).customShift(date)
    }

    fun windowsStartingOn(date: LocalDate): List<ShiftWindow> {
        workIntervalsByDate[date]?.let { return it }
        customShift(date)?.windows?.let { return it }
        val day = day(date)
        return if (!day.isWorking) emptyList() else {
            versionOn(date).windows[day] ?: defaultShiftWindows()[day].orEmpty()
        }
    }

    fun withOverride(date: LocalDate, type: DayType): Schedule = copy(
        overrides = overrides + (date to type),
        workIntervalsByDate = workIntervalsByDate - date,
        customOverrides = customOverrides - date,
    )

    fun withOverride(date: LocalDate, type: ShiftType): Schedule = copy(
        overrides = overrides - date,
        workIntervalsByDate = workIntervalsByDate - date,
        customOverrides = customOverrides + (date to type),
    )

    fun withOverrides(from: LocalDate, toInclusive: LocalDate, type: DayType): Schedule {
        require(from <= toInclusive)
        val changes = mutableMapOf<LocalDate, DayType>()
        dates(from, toInclusive).forEach { changes[it] = type }
        return copy(
            overrides = overrides + changes,
            workIntervalsByDate = workIntervalsByDate - changes.keys,
            customOverrides = customOverrides - changes.keys,
        )
    }

    fun withWorkIntervals(date: LocalDate, windows: List<ShiftWindow>): Schedule =
        copy(workIntervalsByDate = workIntervalsByDate + (date to windows.toList()))

    fun withAdditionalWorkInterval(date: LocalDate, window: ShiftWindow): Schedule =
        withWorkIntervals(date, windowsStartingOn(date) + window)

    fun withoutOverride(date: LocalDate): Schedule = copy(
        overrides = overrides - date,
        workIntervalsByDate = workIntervalsByDate - date,
        customOverrides = customOverrides - date,
    )

    fun isOverridden(date: LocalDate) =
        date in overrides || date in workIntervalsByDate || date in customOverrides

    /** Replace the future planned pattern; retain older versions and all date-specific changes. */
    fun withVersionFrom(date: LocalDate, version: ScheduleVersion): Schedule =
        copy(versions = versions.filterKeys { it < date } + (date to version))

    /** Replace the repeating plan for the whole timeline; retain separately recorded dates. */
    fun replaceAll(version: ScheduleVersion): Schedule = copy(
        anchorDate = version.anchorDate, cycle = version.cycle, anchorIndex = version.anchorIndex,
        zoneId = version.zoneId, weekly = version.weekly, manual = version.manual,
        windows = version.windows, versions = emptyMap(), customCycle = version.customCycle,
        customWeekly = version.customWeekly,
    )

    fun intervalsStartingOn(date: LocalDate): List<WorkInterval> {
        val zone = versionOn(date).zoneId
        return windowsStartingOn(date).mapNotNull { it.toInterval(date, zone) }.sortedBy { it.start }
    }

    /** Returns the whole intervals, not forcibly clipped to the query. */
    fun intervalsOverlapping(start: Instant, end: Instant): List<WorkInterval> {
        if (start >= end) return emptyList()
        return relevantDates(start, end, maximumEndDayOffset + 2)
            .flatMap { intervalsStartingOn(it).asSequence() }
            .filter { it.overlaps(start, end) }
            .sortedBy { it.start }
            .toList()
    }

    fun hasIntervalConflict(date: LocalDate): Boolean =
        intervalsStartingOn(date).any { interval ->
            // The interval itself must be present. A second overlap is a real conflict,
            // even if both entries have exactly the same bounds.
            intervalsOverlapping(interval.start, interval.end).size > 1
        }

    /** Finds the next matching date without walking every date to a distant override. */
    fun nextDay(date: LocalDate, type: DayType, inclusive: Boolean = false): LocalDate? {
        var cursor = if (inclusive) date else date.shiftOrNull(1) ?: return null
        val nextOverride = (overrides.keys + customOverrides.keys)
            .asSequence().filter { it >= cursor && day(it) == type }.minOrNull()
        while (nextOverride == null || cursor < nextOverride) {
            val version = versionOn(cursor)
            val nextVersion = orderedVersions.higherKey(cursor)
            var found: LocalDate? = null
            for (offset in 0 until version.period) {
                val candidate = cursor.shiftOrNull(offset.toLong()) ?: break
                if (nextVersion != null && candidate >= nextVersion) break
                if (nextOverride != null && candidate >= nextOverride) return nextOverride
                if (version.day(candidate) == type) {
                    found = candidate
                    break
                }
            }
            if (found != null) {
                if (day(found) == type) return found
                cursor = found.shiftOrNull(1) ?: break
            } else {
                cursor = nextVersion ?: break
            }
        }
        return nextOverride
    }

    internal fun relevantDates(start: Instant, end: Instant, lookbackDays: Int = 0): Sequence<LocalDate> {
        if (start >= end) return emptySequence()
        return configuredZones.asSequence().flatMap { zone ->
            val startDate = start.atZone(zone).toLocalDate()
            val lower = startDate.shiftOrNull(-lookbackDays.toLong()) ?: LocalDate.MIN
            val upper = end.minusNanos(1).atZone(zone).toLocalDate()
            dates(lower, upper).filter { versionOn(it).zoneId == zone }
        }
    }
}

enum class SchedulePreset(
    val cycle: List<DayType>,
    val weekly: Map<DayOfWeek, DayType> = emptyMap(),
    val manual: Boolean = false,
    val twentyFourHour: Boolean = false,
) {
    FIVE_TWO(emptyList(), workingWeek(5)),
    SIX_ONE(emptyList(), workingWeek(6)),
    TWO_TWO(rotation(2, 2)), THREE_THREE(rotation(3, 3)),
    FOUR_TWO(rotation(4, 2)), FOUR_FOUR(rotation(4, 4)),
    ONE_TWO(rotation(1, 2)), ONE_THREE(rotation(1, 3)),
    TWENTY_FOUR_TWO(rotation(1, 2), twentyFourHour = true),
    TWENTY_FOUR_THREE(rotation(1, 3), twentyFourHour = true),
    DAY_NIGHT_RECOVERY_OFF(listOf(DayType.DAY_SHIFT, DayType.NIGHT_SHIFT, DayType.RECOVERY, DayType.OFF)),
    TWO_DAYS_TWO_NIGHTS_FOUR_OFF(List(2) { DayType.DAY_SHIFT } + List(2) { DayType.NIGHT_SHIFT } +
        List(4) { DayType.OFF }),
    ROTATION_7_7(rotation(7, 7)), ROTATION_14_14(rotation(14, 14)),
    ROTATION_15_15(rotation(15, 15)), ROTATION_30_30(rotation(30, 30)), ROTATION_45_15(rotation(45, 15)),
    CUSTOM(rotation(1, 1)),
    MANUAL(emptyList(), manual = true);

    fun create(
        anchorDate: LocalDate,
        anchorIndex: Int = 0,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Schedule {
        val templates = defaultShiftWindows()
        val windows = if (twentyFourHour) templates +
            (DayType.WORK to listOf(ShiftWindow(LocalTime.of(8, 0), LocalTime.of(8, 0), 1))) else templates
        return Schedule(anchorDate, cycle, anchorIndex = anchorIndex, zoneId = zoneId,
            weekly = weekly, manual = manual, windows = windows)
    }
}

private fun workingWeek(count: Int) =
    DayOfWeek.values().take(count).associateWith { DayType.WORK }

private fun rotation(work: Int, off: Int) = List(work) { DayType.WORK } + List(off) { DayType.OFF }

data class AvailabilitySettings(
    val vacationAvailable: Boolean = false,
    val sickLeaveAvailable: Boolean = false,
    val recoveryAvailableAfter: LocalTime? = null,
    val commuteBefore: Duration = Duration.ZERO,
    val commuteAfter: Duration = Duration.ZERO,
) {
    init {
        require(!commuteBefore.isNegative && !commuteAfter.isNegative)
    }
}

data class AvailabilityPerson(
    val schedules: List<Schedule>,
    val settings: AvailabilitySettings = AvailabilitySettings(),
)

data class FreeWindow(val date: LocalDate, val start: Instant, val end: Instant) {
    init { require(start < end) }
    val duration: Duration get() = Duration.between(start, end)
}

data class DateRun(val start: LocalDate, val endInclusive: LocalDate) {
    init { require(start <= endInclusive) }
    val length: Long get() = ChronoUnit.DAYS.between(start, endInclusive) + 1
}

object CommonAvailability {
    fun isFullDayFree(date: LocalDate, zone: ZoneId, people: List<AvailabilityPerson>): Boolean {
        if (people.isEmpty()) return false
        val tomorrow = date.shiftOrNull(1) ?: return false
        val start = date.atStartOfDay(zone).toInstant()
        val end = tomorrow.atStartOfDay(zone).toInstant()
        return start < end && busyRanges(start, end, people).isEmpty()
    }

    fun fullDays(
        from: LocalDate,
        toInclusive: LocalDate,
        zone: ZoneId,
        people: List<AvailabilityPerson>,
    ): List<LocalDate> {
        require(from <= toInclusive)
        return dates(from, toInclusive).filter { isFullDayFree(it, zone, people) }.toList()
    }

    /**
     * Equal start/end wall times mean a 24-hour search window. Earlier ends mean overnight.
     * Busy intervals, including commute bounds, are united before taking their complement.
     */
    fun freeHours(
        from: LocalDate,
        toInclusive: LocalDate,
        zone: ZoneId,
        people: List<AvailabilityPerson>,
        windowStart: LocalTime,
        windowEnd: LocalTime,
        minimum: Duration = Duration.ZERO,
        excludedDates: Set<LocalDate> = emptySet(),
        notBefore: Instant? = null,
        limit: Int = Int.MAX_VALUE,
    ): List<FreeWindow> {
        require(from <= toInclusive && !minimum.isNegative && limit >= 0)
        if (people.isEmpty() || limit == 0) return emptyList()
        val overnight = windowEnd <= windowStart
        return buildList {
            for (date in dates(from, toInclusive)) {
                if (date in excludedDates) continue
                val endDate = (if (overnight) date.shiftOrNull(1) else date) ?: continue
                val dayStart = date.atTime(windowStart).realInstant(zone)
                val start = notBefore?.let { maxOf(it, dayStart) } ?: dayStart
                val end = endDate.atTime(windowEnd).realInstant(zone)
                if (start >= end) continue
                val busy = busyRanges(start, end, people).toMutableList()
                if (overnight && endDate in excludedDates) {
                    val midnight = endDate.atStartOfDay(zone).toInstant()
                    if (midnight < end) busy.add(BusyRange(maxOf(start, midnight), end))
                }
                var cursor = start
                for (range in busy.sortedBy { it.start }) {
                    if (cursor < range.start && Duration.between(cursor, range.start) >= minimum) {
                        add(FreeWindow(date, cursor, range.start))
                        if (size == limit) return@buildList
                    }
                    cursor = maxOf(cursor, range.end)
                }
                if (cursor < end && Duration.between(cursor, end) >= minimum) {
                    add(FreeWindow(date, cursor, end))
                    if (size == limit) return@buildList
                }
            }
        }
    }

    /**
     * Find the first three future meeting windows over 60 local calendar days.
     * Each day is searched from [after] through midnight in the chosen zone.
     * Round the live cutoff forward to a whole minute so the displayed start
     * is never in the past.
     */
    fun nextFreeHours(
        now: Instant,
        zone: ZoneId,
        people: List<AvailabilityPerson>,
        after: LocalTime,
        minimum: Duration,
    ): List<FreeWindow> {
        require(minimum > Duration.ZERO)
        if (people.size < 2) return emptyList()
        val firstDay = now.atZone(zone).toLocalDate()
        val minute = now.truncatedTo(ChronoUnit.MINUTES)
        val cutoff = if (minute < now) minute.plusSeconds(60) else minute
        val lastDay = firstDay.shiftOrNull(59) ?: LocalDate.MAX
        return freeHours(
            firstDay, lastDay, zone, people, after, LocalTime.MIDNIGHT, minimum,
            notBefore = cutoff, limit = 3,
        )
    }

    fun consecutiveRuns(available: Iterable<LocalDate>): List<DateRun> {
        val iterator = available.toSortedSet().iterator()
        if (!iterator.hasNext()) return emptyList()
        return buildList {
            var start = iterator.next()
            var end = start
            while (iterator.hasNext()) {
                val day = iterator.next()
                if (end.shiftOrNull(1) != day) {
                    add(DateRun(start, end))
                    start = day
                }
                end = day
            }
            add(DateRun(start, end))
        }
    }

    private fun busyRanges(start: Instant, end: Instant, people: List<AvailabilityPerson>): List<BusyRange> =
        buildList {
            fun addClipped(busyStart: Instant, busyEnd: Instant) {
                val lower = maxOf(start, busyStart)
                val upper = minOf(end, busyEnd)
                if (lower < upper) add(BusyRange(lower, upper))
            }

            for ((schedules, settings) in people) {
                if (schedules.isEmpty()) {
                    add(BusyRange(start, end))
                    continue
                }
                for (schedule in schedules) {
                    // Expand the *query* before selecting intervals, or a commute from a shift
                    // just beyond the query boundary would never be considered.
                    for (shift in schedule.intervalsOverlapping(
                        start.minus(settings.commuteAfter), end.plus(settings.commuteBefore),
                    )) {
                        addClipped(shift.start.minus(settings.commuteBefore), shift.end.plus(settings.commuteAfter))
                    }

                    for (date in schedule.relevantDates(start, end)) {
                        val zone = schedule.versionOn(date).zoneId
                        val next = date.shiftOrNull(1) ?: continue
                        val localStart = date.atStartOfDay(zone).toInstant()
                        val localEnd = next.atStartOfDay(zone).toInstant()
                        when (schedule.day(date)) {
                            DayType.UNKNOWN -> addClipped(localStart, localEnd)
                            DayType.VACATION -> if (!settings.vacationAvailable) addClipped(localStart, localEnd)
                            DayType.SICK_LEAVE -> if (!settings.sickLeaveAvailable) addClipped(localStart, localEnd)
                            DayType.RECOVERY -> {
                                val available = settings.recoveryAvailableAfter
                                addClipped(localStart, available?.let { date.atTime(it).realInstant(zone) } ?: localEnd)
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }

    private data class BusyRange(val start: Instant, val end: Instant)
}

private fun LocalDateTime.realInstant(zone: ZoneId): Instant {
    val transition = zone.rules.getTransition(this)
    return if (transition?.isGap == true) transition.instant else atZone(zone).toInstant()
}

private fun LocalDate.shiftOrNull(days: Long): LocalDate? {
    val epochDay = toEpochDay() + days
    return if (epochDay in LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay())
        LocalDate.ofEpochDay(epochDay) else null
}

private fun dates(from: LocalDate, toInclusive: LocalDate): Sequence<LocalDate> =
    generateSequence(from.takeIf { it <= toInclusive }) { next ->
        next.shiftOrNull(1)?.takeIf { it <= toInclusive }
    }

