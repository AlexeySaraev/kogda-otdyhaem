package ru.kogdaotdyhaem.app.domain

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import ru.kogdaotdyhaem.app.data.*

class NativeScheduleTest {
    private val date = LocalDate.of(2026, 1, 1)
    private val utc = ZoneOffset.UTC
    private val split = Kind(
        "split", "Разрывная", "Р", "DAY", "08:00", "12:00",
        segments = listOf(TimeSpan("15:00", "18:00")),
    )
    private val off = Kind("off", "Выходной", "В", "OFF")

    private fun jobOf(kind: Kind, zone: String = "UTC") = Job("work", "me", "График", listOf(
        Pattern(template = "CUSTOM", anchor = date.toString(), zone = zone, cycle = listOf(kind.id), kinds = listOf(kind)),
    ))

    @Test fun splitShiftAndAddedIntervalAreAllBusyInTheNativeAvailabilityScreen() {
        val job = jobOf(split)
        val marker = Marker(job.id, date.toString(), extras = listOf(TimeSpan("19:00", "20:00")))
        val data = Payload(jobs = listOf(job), markers = listOf(marker))
        val native = job.occurrences(data, date)
        assertEquals(listOf("primary", "primary", "extra:0"), native.map { it.slot })
        val schedule = job.toAvailabilitySchedule(data, date, date)
        assertEquals(native.map { it.start.toInstant() to it.end.toInstant() },
            schedule.intervalsStartingOn(date).map { it.start to it.end })
        val found = CommonAvailability.freeHours(date, date, utc, listOf(AvailabilityPerson(listOf(schedule))),
            LocalTime.of(8, 0), LocalTime.of(21, 0))
        assertEquals(listOf("12:00–15:00", "18:00–19:00", "20:00–21:00"),
            found.map { it.start.atZone(utc).toLocalTime().toString() + "–" + it.end.atZone(utc).toLocalTime() })
    }

    @Test fun splitShiftWithoutDateOverrideStillBlocksItsSecondPeriod() {
        val job = jobOf(split)
        val data = Payload(jobs = listOf(job))
        val schedule = job.toAvailabilitySchedule(data, date, date)
        assertEquals(2, schedule.intervalsStartingOn(date).size)
        val found = CommonAvailability.freeHours(date, date, utc, listOf(AvailabilityPerson(listOf(schedule))),
            LocalTime.of(15, 0), LocalTime.of(18, 0))
        assertTrue(found.isEmpty())
    }

    @Test fun explicitlySavedActualTimeDoesNotDisappearWhenPlanChangesToOff() {
        val job = jobOf(off)
        val marker = Marker(job.id, date.toString(), selected = off.id,
            completed = true, actual = TimeSpan("20:00", "08:00", 1, 30))
        val data = Payload(jobs = listOf(job), markers = listOf(marker))
        assertTrue(job.occurrences(data, date).isEmpty())
        val actual = job.occurrences(data, date, actual = true).single()
        assertTrue(actual.actual)
        assertEquals(690L, actual.minutes)
        assertEquals(date.plusDays(1), actual.end.toLocalDate())
    }

    @Test fun importedWeeklyCalendarUsesMovedMondayAndPreservesSplitOnShortDay() {
        val source = Pattern(template = "WEEKDAYS", anchor = date.toString(), zone = "UTC",
            cycle = emptyList(), kinds = listOf(split, off),
            week = mapOf("MONDAY" to split.id, "SATURDAY" to off.id), federal = true)
        val job = Job("work", "me", "График", listOf(source))
        val data = Payload(jobs = listOf(job))
        val saturday = LocalDate.of(2027, 2, 20)
        val monday = LocalDate.of(2027, 2, 22)
        assertEquals(split.id, job.kind(data, saturday)?.id)
        assertEquals(off.id, job.kind(data, monday)?.id)
        val work = job.occurrences(data, saturday)
        assertEquals(listOf("08:00–12:00", "15:00–17:00"),
            work.map { it.start.toLocalTime().toString() + "–" + it.end.toLocalTime() })
        val domain = job.toAvailabilitySchedule(data, saturday, monday)
        assertEquals(2, domain.intervalsStartingOn(saturday).size)
        assertEquals(DayType.OFF, domain.day(monday))
        assertTrue(domain.intervalsStartingOn(monday).isEmpty())
    }

    @Test fun primaryAndSecondaryTimedBreakOffsetsSurviveNativeData() {
        val kind = Kind("long", "Вахта", "В", "DAY", "08:00", "03:00", 2, 30, "01:00",
            segments = listOf(TimeSpan("04:00", "08:00", 1, 20, "05:00", 1)), pauseStartOffset = 2)
        val job = jobOf(kind)
        val data = Payload(jobs = listOf(job))
        val spans = job.occurrences(data, date)
        assertEquals(listOf(2L, 1L), spans.map { Duration.between(date.atStartOfDay(utc), it.breakStart).toDays() })
        assertEquals(listOf(30, 20), spans.map { it.pause })
        assertEquals(listOf("primary", "primary"), spans.map { it.slot })
        val legacy = Json.decodeFromString<TimeSpan>("""{"start":"08:00","end":"18:00","pause":30}""")
        assertNull(legacy.pauseStart)
        assertEquals(0, legacy.pauseStartOffset)
        val serialized = Json.encodeToString(TimeSpan.serializer(), kind.segments.single())
        assertEquals(kind.segments.single(), Json.decodeFromString<TimeSpan>(serialized))
    }

    @Test fun corruptStoredWorkTimeIsUnknownAndNeverFalseFree() {
        val invalid = Kind("broken", "Смена", "С", "DAY", "08:00", "08:00")
        val job = jobOf(invalid)
        val data = Payload(jobs = listOf(job))
        val schedule = job.toAvailabilitySchedule(data, date, date)
        assertEquals(DayType.UNKNOWN, schedule.day(date))
        assertFalse(CommonAvailability.isFullDayFree(date, utc, listOf(AvailabilityPerson(listOf(schedule)))))
    }

    @Test fun sparseWeeklyPlanRemainsUnknownOnUnspecifiedDay() {
        val job = Job("work", "me", "График", listOf(Pattern(template = "WEEKDAYS", anchor = date.toString(),
            zone = "UTC", cycle = emptyList(), kinds = listOf(off), week = mapOf("THURSDAY" to off.id))))
        val data = Payload(jobs = listOf(job))
        val schedule = job.toAvailabilitySchedule(data, date, date.plusDays(1))
        assertEquals(DayType.OFF, schedule.day(date))
        assertEquals(DayType.UNKNOWN, schedule.day(date.plusDays(1)))
    }

    @Test fun longAddedShiftBeforeSearchWindowStillPreventsFalseSharedRest() {
        val job = jobOf(off)
        val marker = Marker(job.id, date.minusDays(7).toString(), extras = listOf(TimeSpan("08:00", "08:00", 7)))
        val data = Payload(jobs = listOf(job), markers = listOf(marker))
        val schedule = job.toAvailabilitySchedule(data, date, date)
        assertFalse(CommonAvailability.isFullDayFree(date, utc, listOf(AvailabilityPerson(listOf(schedule)))))
    }
}

