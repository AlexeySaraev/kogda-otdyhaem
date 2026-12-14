package ru.kogdaotdyhaem.app.ui.schedule

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class ScheduleProfileOption(val id: String, val name: String)

internal val ScheduleCalendarYears = 1900..2200
internal val ScheduleCalendarMinDate: LocalDate = LocalDate.of(ScheduleCalendarYears.first, 1, 1)
internal val ScheduleCalendarMaxDate: LocalDate = LocalDate.of(ScheduleCalendarYears.last, 12, 31)
const val ScheduleCalendarMaxRangeDays = 366L

internal fun newlyCreatedScheduleProfile(
    profiles: List<ScheduleProfileOption>, name: String, existingIds: Collection<String>,
): ScheduleProfileOption? = profiles.lastOrNull { it.name == name && it.id !in existingIds }

internal fun calendarBookingRange(from: LocalDate, to: LocalDate): ClosedRange<LocalDate>? {
    if (from !in ScheduleCalendarMinDate..ScheduleCalendarMaxDate || to !in ScheduleCalendarMinDate..ScheduleCalendarMaxDate) return null
    val first = minOf(from, to)
    val last = maxOf(from, to)
    return if (ChronoUnit.DAYS.between(first, last) < ScheduleCalendarMaxRangeDays) first.rangeTo(last) else null
}

/** Current list period is rolling, so a month-end day shows January or next month's shifts. */
internal fun calendarListWindow(month: YearMonth, today: LocalDate): ClosedRange<LocalDate> =
    if (month == YearMonth.from(today)) today.rangeTo(today.plusDays(30).coerceAtMost(ScheduleCalendarMaxDate))
    else month.atDay(1).rangeTo(month.atEndOfMonth())

enum class ShiftTone(val isWork: Boolean) {
    DAY(true), NIGHT(true), OFF(false), RECOVERY(false), VACATION(false),
    SICK(false), SIDE_JOB(true), TRIP(true), UNDEFINED(false), CUSTOM(true),
}

/** Stable identifiers for the editor; backend identifiers may differ. Map by tone or saved id. */
object EditorShiftIds {
    const val DAY = "day"
    const val NIGHT = "night"
    const val OFF = "off"
    const val RECOVERY = "recovery"
    const val DAY_24_HOURS = "day24"
    const val VACATION = "vacation"
    const val SICK = "sick"
    const val SIDE_JOB = "sidejob"
    const val TRIP = "trip"
}

enum class ScheduleTemplate(val cycle: List<String>) {
    WEEKDAYS(workThenRest(5, 2)),
    SIX_ONE(workThenRest(6, 1)),
    TWO_TWO(workThenRest(2, 2)),
    THREE_THREE(workThenRest(3, 3)),
    FOUR_TWO(workThenRest(4, 2)),
    FOUR_FOUR(workThenRest(4, 4)),
    ONE_TWO(workThenRest(1, 2)),
    ONE_THREE(workThenRest(1, 3)),
    DAY_TWO_OFF(workThenRest(1, 2, EditorShiftIds.DAY_24_HOURS)),
    DAY_THREE_OFF(workThenRest(1, 3, EditorShiftIds.DAY_24_HOURS)),
    DAY_NIGHT_RECOVERY_OFF(listOf(EditorShiftIds.DAY, EditorShiftIds.NIGHT, EditorShiftIds.RECOVERY, EditorShiftIds.OFF)),
    TWO_DAY_TWO_NIGHT_FOUR_OFF(List(2) { EditorShiftIds.DAY } + List(2) { EditorShiftIds.NIGHT } + List(4) { EditorShiftIds.OFF }),
    ROTATION_7_7(workThenRest(7, 7)),
    ROTATION_14_14(workThenRest(14, 14)),
    ROTATION_15_15(workThenRest(15, 15)),
    ROTATION_30_30(workThenRest(30, 30)),
    ROTATION_45_15(workThenRest(45, 15)),
    CUSTOM(workThenRest(2, 2)),
    MANUAL(emptyList()),
}

private fun workThenRest(work: Int, off: Int, workId: String = EditorShiftIds.DAY): List<String> =
    List(work) { workId } + List(off) { EditorShiftIds.OFF }

data class ShiftEditorItem(
    val id: String,
    val name: String,
    val abbreviation: String,
    val tone: ShiftTone,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val endOffsetDays: Int = 0,
    val breakMinutes: Int = 0,
    val breakStart: LocalTime? = null,
    val rateRubles: BigDecimal? = null,
    val colorArgb: Long? = null,
    val icon: String? = null,
    val segments: List<ScheduleDayTimeInput> = emptyList(),
    val breakStartOffsetDays: Int? = null,
)

data class ScheduleEditorInput(
    val name: String,
    val personId: String,
    val template: ScheduleTemplate,
    val anchorDate: LocalDate,
    val anchorIndex: Int,
    val zoneId: ZoneId,
    val cycle: List<String>,
    val shifts: List<ShiftEditorItem>,
    val workWeek: Map<DayOfWeek, String> = if (template == ScheduleTemplate.WEEKDAYS) {
        DayOfWeek.values().associateWith { if (it.value in 1..5) EditorShiftIds.DAY else EditorShiftIds.OFF }
    } else {
        emptyMap()
    },
)

/** Mirrors the save contract and is used only for the unsaved editor preview. */
internal fun ScheduleEditorInput.previewShiftId(date: LocalDate): String? = when {
    template == ScheduleTemplate.WEEKDAYS -> workWeek[date.dayOfWeek]
    template == ScheduleTemplate.MANUAL || cycle.isEmpty() -> null
    else -> cycle[Math.floorMod(ChronoUnit.DAYS.between(anchorDate, date) + anchorIndex, cycle.size.toLong()).toInt()]
}

data class CalendarScheduleOption(val id: String, val name: String, val personId: String? = null, val zoneId: ZoneId? = null)
data class CalendarMonthSummary(val shifts: Int, val plannedMinutes: Long)
data class CalendarShiftChoiceUi(
    val id: String,
    val scheduleId: String,
    val name: String,
    val abbreviation: String,
    val tone: ShiftTone,
    val colorArgb: Long? = null,
)

data class CalendarEntryUi(
    val id: String,
    val scheduleId: String,
    val scheduleName: String,
    val name: String,
    val abbreviation: String,
    val tone: ShiftTone,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val endOffsetDays: Int = 0,
    val isCompleted: Boolean = false,
    val plannedMinutes: Long? = null,
    val colorArgb: Long? = null,
    val icon: String? = null,
    val isWork: Boolean = tone.isWork,
    val originDate: LocalDate? = null,
    val personId: String? = null,
    val zoneId: ZoneId? = null,
    val breakMinutes: Int = 0,
    val isPrimary: Boolean = true,
    val breakStart: LocalTime? = null,
    val breakStartOffsetDays: Int = 0,
)

data class CalendarDayUi(
    val date: LocalDate,
    val entries: List<CalendarEntryUi> = emptyList(),
    val note: String? = null,
    val isOverride: Boolean = false,
    val holiday: String? = null,
    val hasConflict: Boolean = false,
    val shiftChoices: List<CalendarShiftChoiceUi> = emptyList(),
    val notesBySchedule: Map<String, String> = emptyMap(),
    val overriddenScheduleIds: Set<String> = emptySet(),
    val editScopesBySchedule: Map<String, Set<ScheduleEditScope>> = emptyMap(),
)

enum class ScheduleDayAction {
    CHANGE_SHIFT, SET_COMPLETED, ADD_WORK_INTERVAL, ADD_SIDE_JOB, ADD_VACATION,
    ADD_SICK, ADD_OFF, SAVE_NOTE, CHANGE_ACTUAL_TIME, REMINDER, RESET,
}

enum class ScheduleEditScope { THIS_DAY, FROM_DATE, WHOLE_SCHEDULE }

data class ScheduleDayTimeInput(
    val start: LocalTime,
    val end: LocalTime,
    val endOffsetDays: Int,
    val breakMinutes: Int = 0,
    val breakStart: LocalTime? = null,
    val breakStartOffsetDays: Int = 0,
)

data class ScheduleDayCommand(
    val action: ScheduleDayAction,
    val date: LocalDate,
    val endDate: LocalDate = date,
    val scheduleId: String? = null,
    val entryId: String? = null,
    val shiftTypeId: String? = null,
    val scope: ScheduleEditScope = ScheduleEditScope.THIS_DAY,
    val time: ScheduleDayTimeInput? = null,
    val note: String? = null,
    val completed: Boolean? = null,
)

internal fun LocalDate.scheduleWeekStart(start: DayOfWeek): LocalDate =
    minusDays(Math.floorMod(dayOfWeek.value - start.value, 7).toLong())

internal fun monthCalendarDates(month: YearMonth, start: DayOfWeek): List<LocalDate> {
    val first = month.atDay(1).scheduleWeekStart(start)
    val final = month.atEndOfMonth().scheduleWeekStart(start).plusDays(6)
    return (0L..ChronoUnit.DAYS.between(first, final)).map { first.plusDays(it) }
}

internal fun scheduleDayDurationMinutes(
    date: LocalDate, start: LocalTime, end: LocalTime, endOffsetDays: Int, zone: ZoneId,
): Long? {
    if (endOffsetDays !in 0..7) return null
    val from = date.atTime(start).atZone(zone).toInstant()
    val to = date.plusDays(endOffsetDays.toLong()).atTime(end).atZone(zone).toInstant()
    return Duration.between(from, to).toMinutes().takeIf { it > 0L }
}

internal fun scheduleDayBreakFits(date: LocalDate, time: ScheduleDayTimeInput, zone: ZoneId): Boolean {
    val duration = scheduleDayDurationMinutes(date, time.start, time.end, time.endOffsetDays, zone) ?: return false
    if (time.breakMinutes < 0 || time.breakMinutes >= duration) return false
    val pauseAt = time.breakStart ?: return true
    if (time.breakMinutes == 0 || time.breakStartOffsetDays !in 0..time.endOffsetDays) return false
    val start = date.atTime(time.start).atZone(zone).toInstant()
    val end = date.plusDays(time.endOffsetDays.toLong()).atTime(time.end).atZone(zone).toInstant()
    val pauseStart = date.plusDays(time.breakStartOffsetDays.toLong()).atTime(pauseAt).atZone(zone).toInstant()
    return pauseStart >= start && pauseStart.plusSeconds(time.breakMinutes * 60L) <= end
}

internal fun summarizeCalendarMonth(month: YearMonth, forDate: (LocalDate) -> CalendarDayUi): CalendarMonthSummary {
    val entries = (1..month.lengthOfMonth()).asSequence().map(month::atDay)
        .flatMap { date -> forDate(date).entries.asSequence().filter { it.isWork }.map { date to it } }.toList()
    return CalendarMonthSummary(entries.size, entries.sumOf { (date, entry) ->
        entry.plannedMinutes?.coerceAtLeast(0L) ?: if (entry.start != null && entry.end != null) {
            val duration = scheduleDayDurationMinutes(
                entry.originDate ?: date, entry.start, entry.end, entry.endOffsetDays, entry.zoneId ?: ZoneId.systemDefault(),
            ) ?: 0L
            (duration - entry.breakMinutes.coerceAtLeast(0)).coerceAtLeast(0L)
        } else 0L
    })
}

internal fun calendarIntervalOverlap(
    date: LocalDate,
    time: ScheduleDayTimeInput,
    option: CalendarScheduleOption,
    allSchedules: List<CalendarScheduleOption>,
    forDate: (LocalDate) -> CalendarDayUi,
    excludingEntry: String? = null,
): String? {
    val targetZone = option.zoneId ?: ZoneId.systemDefault()
    val start = date.atTime(time.start).atZone(targetZone).toInstant()
    val end = date.plusDays(time.endOffsetDays.toLong()).atTime(time.end).atZone(targetZone).toInstant()
    if (end <= start) return null
    val byId = allSchedules.associateBy { it.id }
    for (offset in -8..(time.endOffsetDays + 1)) {
        val candidateDay = date.plusDays(offset.toLong())
        for (entry in forDate(candidateDay).entries) {
            if (!entry.isWork || entry.start == null || entry.end == null) continue
            val enrolled = byId[entry.scheduleId]
            val personId = entry.personId ?: enrolled?.personId
            if (entry.scheduleId != option.id && (option.personId == null || personId != option.personId)) continue
            val zone = entry.zoneId ?: enrolled?.zoneId ?: targetZone
            val shiftDate = entry.originDate ?: candidateDay
            if (entry.scheduleId == option.id && entry.id == excludingEntry && shiftDate == date) continue
            val seenStart = shiftDate.atTime(entry.start).atZone(zone).toInstant()
            val seenEnd = shiftDate.plusDays(entry.endOffsetDays.toLong()).atTime(entry.end).atZone(zone).toInstant()
            if (seenStart < end && seenEnd > start) return entry.scheduleName + ": " + entry.name
        }
    }
    return null
}

