package ru.kogdaotdyhaem.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTest {
    private val anchor = LocalDate.of(2026, 1, 1)
    private val utc: ZoneId = ZoneOffset.UTC
    private val moscow = ZoneId.of("Europe/Moscow")

    @Test
    fun twoByTwoRepeatsOnBothSidesOfAnchorAndAcrossYear() {
        val schedule = SchedulePreset.TWO_TWO.create(anchor, zoneId = utc)
        assertEquals(
            listOf(DayType.WORK, DayType.OFF, DayType.OFF,
                DayType.WORK, DayType.WORK, DayType.OFF, DayType.OFF, DayType.WORK),
            (-3L..4L).map { schedule.day(anchor.plusDays(it)) },
        )
        assertEquals(anchor.plusDays(2), schedule.nextDay(anchor, DayType.OFF))
        assertEquals(anchor, schedule.nextDay(anchor, DayType.WORK, inclusive = true))
        assertNull(schedule.nextDay(anchor, DayType.VACATION))
    }

    @Test
    fun cyclePositionAndLeapDayDoNotDependOnTimeZone() {
        val leap = LocalDate.of(2028, 2, 28)
        val schedule = Schedule(leap, listOf(DayType.WORK, DayType.NIGHT_SHIFT, DayType.OFF),
            anchorIndex = 1, zoneId = moscow)
        assertEquals(DayType.WORK, schedule.day(leap.minusDays(1)))
        assertEquals(DayType.NIGHT_SHIFT, schedule.day(leap))
        assertEquals(DayType.OFF, schedule.day(LocalDate.of(2028, 2, 29)))
        assertEquals(DayType.WORK, schedule.day(LocalDate.of(2028, 3, 1)))
        assertEquals(DayType.OFF, schedule.copy(zoneId = utc).day(leap.plusDays(1)))
    }

    @Test
    fun cycleMayExceed365DaysAndCanFindDistantExplicitOverride() {
        val longCycle = List(369) { DayType.OFF } + DayType.WORK
        val schedule = Schedule(anchor, longCycle, zoneId = utc)
        assertEquals(DayType.WORK, schedule.day(anchor.minusDays(1)))
        assertEquals(anchor.plusDays(369), schedule.nextDay(anchor, DayType.WORK))
        val farAway = LocalDate.of(900_000_000, 1, 1)
        assertEquals(farAway, schedule.withOverride(farAway, DayType.VACATION).nextDay(anchor, DayType.VACATION))
        assertNull(schedule.nextDay(LocalDate.MAX, DayType.WORK))
    }

    @Test
    fun fixedWeekFollowsWeekdaysNotArbitraryAnchor() {
        val saturday = LocalDate.of(2026, 1, 3)
        val five = SchedulePreset.FIVE_TWO.create(saturday, zoneId = utc)
        val six = SchedulePreset.SIX_ONE.create(saturday, zoneId = utc)
        assertEquals(DayType.OFF, five.day(saturday))
        assertEquals(DayType.WORK, six.day(saturday))
        assertEquals(DayType.OFF, six.day(saturday.plusDays(1)))
        assertEquals(DayType.WORK, five.day(saturday.plusDays(2)))
        assertEquals(DayType.WORK, five.day(saturday.minusDays(1)))
    }

    @Test
    fun oneDateOverrideAndRestorationDoNotMoveCycle() {
        val source = SchedulePreset.TWO_TWO.create(anchor, zoneId = utc)
        val changed = source.withOverride(anchor.plusDays(1), DayType.VACATION)
        assertEquals(DayType.VACATION, changed.day(anchor.plusDays(1)))
        assertEquals(DayType.WORK, changed.baseDay(anchor.plusDays(1)))
        assertEquals(DayType.OFF, changed.day(anchor.plusDays(2)))
        assertEquals(source, changed.withoutOverride(anchor.plusDays(1)))
        val bulk = source.withOverrides(anchor.minusDays(1), anchor.plusDays(1), DayType.VACATION)
        assertEquals(3, bulk.overrides.size)
        assertEquals(DayType.OFF, bulk.day(anchor.plusDays(2)))
    }

    @Test
    fun futureVersionAndReplaceAllPreserveOverridesAndPreviousHistory() {
        val old = SchedulePreset.TWO_TWO.create(anchor, zoneId = utc)
            .withOverride(anchor.plusDays(4), DayType.VACATION)
        val effective = anchor.plusDays(2)
        val replacement = ScheduleVersion(listOf(DayType.RECOVERY, DayType.OFF), effective, zoneId = moscow)
        val changed = old.withVersionFrom(effective, replacement)
        assertEquals(DayType.WORK, changed.day(effective.minusDays(1)))
        assertEquals(DayType.RECOVERY, changed.day(effective))
        assertEquals(DayType.OFF, changed.day(effective.plusDays(1)))
        assertEquals(DayType.VACATION, changed.day(anchor.plusDays(4)))
        assertEquals(effective, changed.nextDay(anchor, DayType.RECOVERY))
        assertEquals(moscow, changed.versionOn(effective).zoneId)
        assertEquals(utc, changed.versionOn(effective.minusDays(1)).zoneId)

        val whole = changed.replaceAll(replacement)
        assertTrue(whole.versions.isEmpty())
        assertEquals(DayType.OFF, whole.day(effective.minusDays(1)))
        assertEquals(DayType.VACATION, whole.day(anchor.plusDays(4)))
    }

    @Test
    fun skippedCandidateWithOverrideFindsNextRotation() {
        val source = SchedulePreset.TWO_TWO.create(anchor, zoneId = utc)
            .withOverrides(anchor, anchor.plusDays(1), DayType.OFF)
        assertEquals(anchor.plusDays(4), source.nextDay(anchor, DayType.WORK, inclusive = true))
    }

    @Test
    fun twentyFourHourShiftIntersectsTheNextCalendarDay() {
        val schedule = SchedulePreset.TWENTY_FOUR_THREE.create(anchor, zoneId = moscow)
        val interval = schedule.intervalsStartingOn(anchor).single()
        assertEquals(anchor.atTime(8, 0).atZone(moscow).toInstant(), interval.start)
        assertEquals(anchor.plusDays(1).atTime(8, 0).atZone(moscow).toInstant(), interval.end)
        assertEquals(Duration.ofHours(24), interval.duration)
        assertEquals(anchor.plusDays(4), schedule.nextDay(anchor, DayType.WORK))
        assertTrue(schedule.intervalsOverlapping(interval.end, interval.end.plusSeconds(60)).isEmpty())
        val people = listOf(AvailabilityPerson(listOf(schedule)))
        assertFalse(CommonAvailability.isFullDayFree(anchor.plusDays(1), moscow, people))
        assertTrue(CommonAvailability.isFullDayFree(anchor.plusDays(2), moscow, people))
    }

    @Test
    fun midnightStartAndMidnightEndUseHalfOpenBounds() {
        val day = anchor
        val morning = ShiftWindow(LocalTime.MIDNIGHT, LocalTime.of(8, 0)).toInterval(day, utc)!!
        val late = ShiftWindow(LocalTime.of(20, 0), LocalTime.MIDNIGHT, 1).toInterval(day, utc)!!
        assertEquals(Duration.ofHours(8), morning.duration)
        assertEquals(Duration.ofHours(4), late.duration)
        assertEquals(day.plusDays(1).atStartOfDay(utc).toInstant(), late.end)
        assertFalse(late.overlaps(late.end, late.end.plusSeconds(1)))
        assertThrows(IllegalArgumentException::class.java) {
            ShiftWindow(LocalTime.of(8, 0), LocalTime.of(8, 0))
        }
    }

    @Test
    fun shiftAndBreakDurationsUseRealInstantsAcrossDst() {
        val berlin = ZoneId.of("Europe/Berlin")
        val shift = ShiftWindow(LocalTime.of(20, 0), LocalTime.of(8, 0), 1)
        assertEquals(Duration.ofHours(11), shift.toInterval(LocalDate.of(2026, 3, 28), berlin)?.duration)
        assertEquals(Duration.ofHours(13), shift.toInterval(LocalDate.of(2026, 10, 24), berlin)?.duration)
        assertEquals(Duration.ofHours(12), shift.toInterval(anchor, moscow)?.duration)

        val timedBreak = shift.copy(unpaidBreak = Duration.ofHours(1), breakStart = LocalTime.of(2, 0),
            breakStartDayOffset = 1)
        assertEquals(Duration.ofHours(1), timedBreak.toInterval(LocalDate.of(2026, 3, 28), berlin)?.unpaidBreak)
        assertEquals(Duration.ofHours(11), timedBreak.toInterval(anchor, moscow)?.paidDuration)
        val missing = ShiftWindow(LocalTime.of(2, 5), LocalTime.of(2, 10))
        assertNull(missing.toInterval(LocalDate.of(2026, 3, 29), berlin))
    }

    @Test
    fun customShiftCanProvideSeveralIntervalsAndFlagConflicts() {
        val morning = ShiftWindow(LocalTime.of(8, 0), LocalTime.of(12, 0))
        val afternoon = ShiftWindow(LocalTime.of(15, 0), LocalTime.of(18, 0))
        val custom = ShiftType("split", "Разрывная", "Р", DayType.WORK, windows = listOf(morning, afternoon))
        val source = Schedule(anchor, listOf(DayType.OFF), zoneId = utc, customCycle = mapOf(0 to custom))
        assertEquals(DayType.WORK, source.day(anchor))
        assertEquals(custom, source.customShift(anchor))
        assertEquals(2, source.intervalsStartingOn(anchor).size)
        assertFalse(source.hasIntervalConflict(anchor))
        assertTrue(source.withAdditionalWorkInterval(anchor, morning).hasIntervalConflict(anchor))
        val late = ShiftWindow(LocalTime.of(23, 0), LocalTime.of(9, 0), 1)
        assertTrue(source.withAdditionalWorkInterval(anchor.minusDays(1), late).hasIntervalConflict(anchor))
        assertEquals(0, source.withOverride(anchor, DayType.OFF).intervalsStartingOn(anchor).size)
    }

    @Test
    fun expectedFebruary2027CommonDaysAndConsecutiveRuns() {
        val feb = LocalDate.of(2027, 2, 1)
        val people = listOf(
            AvailabilityPerson(listOf(SchedulePreset.TWO_TWO.create(feb, zoneId = moscow))),
            AvailabilityPerson(listOf(SchedulePreset.FIVE_TWO.create(feb, zoneId = moscow))),
        )
        val expected = listOf(7, 20, 27, 28).map { feb.withDayOfMonth(it) }
        val dates = CommonAvailability.fullDays(feb, feb.withDayOfMonth(28), moscow, people)
        assertEquals(expected, dates)
        assertEquals(listOf(1L, 1L, 2L), CommonAvailability.consecutiveRuns(dates.reversed()).map { it.length })
        assertEquals(DateRun(expected[2], expected[3]), CommonAvailability.consecutiveRuns(dates).last())
    }

    @Test
    fun unknownMultipleJobsAndAvailabilitySettingsAreConservative() {
        val manual = SchedulePreset.MANUAL.create(anchor, zoneId = utc)
        val off = Schedule(anchor, listOf(DayType.OFF), zoneId = utc)
        val work = Schedule(anchor, listOf(DayType.WORK), zoneId = utc)
        assertFalse(CommonAvailability.isFullDayFree(anchor, utc, emptyList()))
        assertFalse(CommonAvailability.isFullDayFree(anchor, utc, listOf(AvailabilityPerson(emptyList()))))
        assertFalse(CommonAvailability.isFullDayFree(anchor, utc, listOf(AvailabilityPerson(listOf(off, manual)))))
        assertFalse(CommonAvailability.isFullDayFree(anchor, utc, listOf(AvailabilityPerson(listOf(off, work)))))
        val vacation = manual.withOverride(anchor, DayType.VACATION)
        val sick = manual.withOverride(anchor, DayType.SICK_LEAVE)
        val explicit = AvailabilityPerson(listOf(vacation, sick))
        assertFalse(CommonAvailability.isFullDayFree(anchor, utc, listOf(explicit)))
        val allowed = explicit.copy(settings = AvailabilitySettings(vacationAvailable = true, sickLeaveAvailable = true))
        assertTrue(CommonAvailability.isFullDayFree(anchor, utc, listOf(allowed)))
    }

    @Test
    fun recoveryAfterSpecifiedTimeAndWorkUnionYieldFreeHours() {
        val day = anchor
        val jobOne = Schedule(day, listOf(DayType.WORK), zoneId = utc, windows = mapOf(
            DayType.WORK to listOf(ShiftWindow(LocalTime.of(8, 0), LocalTime.of(17, 0))),
        ))
        val jobTwo = Schedule(day, listOf(DayType.WORK), zoneId = utc, windows = mapOf(
            DayType.WORK to listOf(ShiftWindow(LocalTime.of(10, 0), LocalTime.of(19, 0))),
        ))
        val recovery = Schedule(day, listOf(DayType.RECOVERY), zoneId = utc)
        val people = listOf(AvailabilityPerson(listOf(jobOne, jobTwo)),
            AvailabilityPerson(listOf(recovery), AvailabilitySettings(recoveryAvailableAfter = LocalTime.of(12, 0))))
        val windows = CommonAvailability.freeHours(day, day, utc, people, LocalTime.of(8, 0), LocalTime.of(23, 0))
        assertEquals(listOf(FreeWindow(day, at(day, 19), at(day, 23))), windows)
        assertFalse(CommonAvailability.isFullDayFree(day, utc, people))
        assertTrue(CommonAvailability.freeHours(day, day, utc, people, LocalTime.of(8, 0), LocalTime.of(23, 0),
            minimum = Duration.ofHours(5)).isEmpty())
    }

    @Test
    fun timezoneAndCommuteFindIntervalsFromBeyondTheQueryBoundary() {
        val day = anchor
        val vladivostok = ZoneId.of("Asia/Vladivostok")
        val early = ShiftWindow(LocalTime.of(7, 0), LocalTime.of(8, 0))
        val job = Schedule(day, emptyList(), zoneId = vladivostok, manual = true)
            .withOverride(day, DayType.OFF)
            .withOverride(day.plusDays(1), DayType.WORK)
            .withWorkIntervals(day.plusDays(1), listOf(early))
        val people = listOf(AvailabilityPerson(listOf(job), AvailabilitySettings(commuteBefore = Duration.ofHours(2))))
        val windows = CommonAvailability.freeHours(day, day, utc, people, LocalTime.of(17, 0), LocalTime.of(20, 0))
        assertEquals(listOf(FreeWindow(day, at(day, 17), at(day, 19))), windows)
    }

    @Test
    fun excludedDateClipsSecondHalfOfOvernightWindow() {
        val off = Schedule(anchor, listOf(DayType.OFF), zoneId = utc)
        val people = listOf(AvailabilityPerson(listOf(off)))
        val windows = CommonAvailability.freeHours(anchor, anchor, utc, people, LocalTime.of(22, 0),
            LocalTime.of(2, 0), excludedDates = setOf(anchor.plusDays(1)))
        assertEquals(listOf(FreeWindow(anchor, at(anchor, 22), at(anchor.plusDays(1), 0))), windows)
    }

    private fun at(day: LocalDate, hour: Int): Instant = day.atTime(hour, 0).atZone(utc).toInstant()
}

