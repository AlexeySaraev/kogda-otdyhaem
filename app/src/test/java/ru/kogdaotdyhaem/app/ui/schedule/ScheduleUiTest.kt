package ru.kogdaotdyhaem.app.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

class ScheduleUiTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val anchor = LocalDate.of(2028, 2, 29)

    private fun draft(template: ScheduleTemplate, cycle: List<String> = template.cycle, index: Int = 0) =
        ScheduleEditorInput("Работа", "me", template, anchor, index, zone, cycle, emptyList())

    @Test
    fun previewsFixedWeekdaysRegardlessOfAnchor() {
        val input = draft(ScheduleTemplate.WEEKDAYS, index = 3)
        assertEquals(EditorShiftIds.DAY, input.previewShiftId(LocalDate.of(2028, 2, 28)))
        assertEquals(EditorShiftIds.OFF, input.previewShiftId(LocalDate.of(2028, 3, 5)))
        assertEquals(EditorShiftIds.DAY, input.previewShiftId(LocalDate.of(2028, 3, 6)))
    }

    @Test
    fun previewsCycleBeforeLeapDayAndSupportsLongCycles() {
        val sequence = (0..365).map(Int::toString)
        val input = draft(ScheduleTemplate.CUSTOM, sequence, index = 3)
        assertEquals("3", input.previewShiftId(anchor))
        assertEquals("365", input.previewShiftId(anchor.minusDays(4)))
        assertEquals("0", input.previewShiftId(anchor.plusDays(363)))
        assertNull(draft(ScheduleTemplate.MANUAL).previewShiftId(anchor))
    }

    @Test
    fun asynchronousProfileCreationNeverChoosesAnOldProfileWithTheSameName() {
        val existing = ScheduleProfileOption("old", "Лена")
        val another = ScheduleProfileOption("another", "Лёша")
        val fresh = ScheduleProfileOption("new", "Лена")
        val existingIds = listOf(existing.id, another.id)
        assertNull(newlyCreatedScheduleProfile(listOf(existing, another), "Лена", existingIds))
        assertEquals(fresh, newlyCreatedScheduleProfile(listOf(existing, fresh, another), "Лена", existingIds))
    }

    @Test
    fun dateRangesAccept366InclusiveDaysAndNormalizeReverseSelection() {
        val final = anchor.plusDays(ScheduleCalendarMaxRangeDays - 1)
        val forward = calendarBookingRange(anchor, final)
        assertEquals(anchor, forward?.start)
        assertEquals(final, forward?.endInclusive)
        assertEquals(forward, calendarBookingRange(final, anchor))
        assertNull(calendarBookingRange(anchor, final.plusDays(1)))
        assertNull(calendarBookingRange(ScheduleCalendarMaxDate, ScheduleCalendarMaxDate.plusDays(1)))
        assertEquals(anchor, calendarBookingRange(anchor, anchor)?.endInclusive)
    }

    @Test
    fun nearestShiftListKeepsLookingAtYearEnd() {
        val newYearsEve = LocalDate.of(2026, 12, 31)
        val upcoming = calendarListWindow(YearMonth.from(newYearsEve), newYearsEve)
        assertEquals(newYearsEve, upcoming.start)
        assertEquals(LocalDate.of(2027, 1, 30), upcoming.endInclusive)
        val alternate = calendarListWindow(YearMonth.of(2028, 2), newYearsEve)
        assertEquals(LocalDate.of(2028, 2, 1), alternate.start)
        assertEquals(LocalDate.of(2028, 2, 29), alternate.endInclusive)
        assertEquals(ScheduleCalendarMaxDate, calendarListWindow(YearMonth.from(ScheduleCalendarMaxDate), ScheduleCalendarMaxDate).endInclusive)
    }

    @Test
    fun actualElapsedMinutesAccountForClockChangesAndRejectImpossibleBreaks() {
        val berlin = ZoneId.of("Europe/Berlin")
        val clockChange = LocalDate.of(2026, 3, 29)
        val start = LocalTime.of(1, 30)
        val end = LocalTime.of(3, 20)
        assertEquals(50L, scheduleDayDurationMinutes(clockChange, start, end, 0, berlin))
        assertNull(scheduleDayDurationMinutes(clockChange, LocalTime.of(2, 30), LocalTime.of(3, 15), 0, berlin))
        assertTrue(scheduleDayBreakFits(clockChange, ScheduleDayTimeInput(start, end, 0, 15, LocalTime.of(3, 0)), berlin))
        assertFalse(scheduleDayBreakFits(clockChange, ScheduleDayTimeInput(start, end, 0, 15, LocalTime.of(3, 10)), berlin))
        assertFalse(scheduleDayBreakFits(clockChange, ScheduleDayTimeInput(start, end, 0, 50), berlin))
    }

    @Test
    fun overnightBreakUsesExplicitCalendarDayOffset() {
        val night = ScheduleDayTimeInput(LocalTime.of(20, 0), LocalTime.of(8, 0), 1, 20, LocalTime.of(2, 0), 1)
        assertTrue(scheduleDayBreakFits(anchor, night, zone))
        assertFalse(scheduleDayBreakFits(anchor, night.copy(breakStartOffsetDays = 0), zone))
        assertFalse(scheduleDayBreakFits(anchor, night.copy(breakStartOffsetDays = 2), zone))
    }

    @Test
    fun allTemplatesHaveExpectedDurations() {
        assertEquals(19, ScheduleTemplate.values().size)
        assertEquals(60, ScheduleTemplate.ROTATION_45_15.cycle.size)
        assertEquals(45, ScheduleTemplate.ROTATION_45_15.cycle.count { it == EditorShiftIds.DAY })
        assertEquals(listOf(EditorShiftIds.DAY_24_HOURS, EditorShiftIds.OFF, EditorShiftIds.OFF), ScheduleTemplate.DAY_TWO_OFF.cycle)
        assertEquals(listOf(EditorShiftIds.DAY, EditorShiftIds.NIGHT, EditorShiftIds.RECOVERY, EditorShiftIds.OFF), ScheduleTemplate.DAY_NIGHT_RECOVERY_OFF.cycle)
    }

    @Test
    fun monthGridCoversLeapDayAndGoesFromStartThroughEndOfWeek() {
        val month = YearMonth.of(2028, 2)
        val monday = monthCalendarDates(month, DayOfWeek.MONDAY)
        val sunday = monthCalendarDates(month, DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2028, 1, 31), monday.first())
        assertEquals(LocalDate.of(2028, 3, 5), monday.last())
        assertEquals(LocalDate.of(2028, 1, 30), sunday.first())
        assertEquals(LocalDate.of(2028, 3, 4), sunday.last())
        assertTrue(anchor in monday)
        assertEquals(0, monday.size % 7)
        assertEquals(0, sunday.size % 7)
    }

    @Test
    fun fallbackMonthSummaryCountsWorkingIntervalsOnlyAndHonorsMinutes() {
        val day = CalendarEntryUi("a", "m", "График", "Суточная", "24", ShiftTone.DAY, LocalTime.of(8, 0), LocalTime.of(8, 0), 1)
        val night = day.copy(id = "b", name = "Ночная", abbreviation = "Н", tone = ShiftTone.NIGHT, plannedMinutes = 660L)
        val off = day.copy(id = "c", name = "Выходной", tone = ShiftTone.OFF, isWork = false)
        val summary = summarizeCalendarMonth(YearMonth.from(anchor)) { date ->
            CalendarDayUi(date, if (date == anchor) listOf(day, night, off) else emptyList())
        }
        assertEquals(CalendarMonthSummary(2, 2_100L), summary)
        val withBreak = summarizeCalendarMonth(YearMonth.from(anchor)) { date ->
            CalendarDayUi(date, if (date == anchor) listOf(day.copy(breakMinutes = 45, zoneId = zone)) else emptyList())
        }
        assertEquals(CalendarMonthSummary(1, 1_395L), withBreak)
    }

    @Test
    fun warningUsesHalfOpenIntervalsAndKeepsPreviousNightWhenEditingCurrent() {
        val job = CalendarScheduleOption("m", "Основная", "me", zone)
        val previous = CalendarEntryUi(
            id = "daily", scheduleId = job.id, scheduleName = job.name, name = "Ночная", abbreviation = "Н", tone = ShiftTone.NIGHT,
            start = LocalTime.of(20, 0), end = LocalTime.of(8, 0), endOffsetDays = 1, originDate = anchor.minusDays(1),
        )
        val current = previous.copy(start = LocalTime.of(12, 0), end = LocalTime.of(20, 0), endOffsetDays = 0, originDate = anchor)
        val provider: (LocalDate) -> CalendarDayUi = { date ->
            CalendarDayUi(date, if (date == anchor) listOf(current) else if (date == anchor.minusDays(1)) listOf(previous) else emptyList())
        }
        assertEquals(
            "Основная: Ночная",
            calendarIntervalOverlap(anchor, ScheduleDayTimeInput(LocalTime.of(7, 59), LocalTime.of(10, 0), 0), job, listOf(job), provider, excludingEntry = current.id),
        )
        assertNull(calendarIntervalOverlap(anchor, ScheduleDayTimeInput(LocalTime.of(8, 0), LocalTime.of(12, 0), 0), job, listOf(job), provider))
    }

    @Test
    fun overlapWarningsCompareActualTimezoneAndOnlyTheSamePerson() {
        val target = CalendarScheduleOption("m", "Основная", "me", zone)
        val remote = CalendarScheduleOption("r", "Вторая", "me", ZoneId.of("Asia/Vladivostok"))
        val friend = CalendarScheduleOption("f", "Друг", "friend", zone)
        val remoteEntry = CalendarEntryUi("r", remote.id, remote.name, "Подработка", "П", ShiftTone.SIDE_JOB, LocalTime.of(15, 0), LocalTime.of(16, 0))
        val friendEntry = remoteEntry.copy(id = friend.id, scheduleId = friend.id, scheduleName = friend.name, start = LocalTime.of(8, 0), end = LocalTime.of(10, 0))
        val remoteExpected = calendarIntervalOverlap(
            anchor, ScheduleDayTimeInput(LocalTime.of(8, 15), LocalTime.of(9, 0), 0), target, listOf(target, remote, friend),
            { date -> CalendarDayUi(date, if (date == anchor) listOf(friendEntry, remoteEntry) else emptyList()) },
        )
        assertEquals("Вторая: Подработка", remoteExpected)
        val friendOnly = calendarIntervalOverlap(
            anchor, ScheduleDayTimeInput(LocalTime.of(8, 15), LocalTime.of(9, 0), 0), target, listOf(target, remote, friend),
            { date -> CalendarDayUi(date, if (date == anchor) listOf(friendEntry) else emptyList()) },
        )
        assertNull(friendOnly)
    }
}

