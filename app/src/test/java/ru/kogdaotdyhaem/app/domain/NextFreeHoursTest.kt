package ru.kogdaotdyhaem.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class NextFreeHoursTest {
    private val zone = ZoneOffset.UTC
    private val monday = LocalDate.parse("2026-12-14")
    private val start = Instant.parse("2026-12-14T08:00:00Z")
    private val off = Schedule(monday, listOf(DayType.OFF), zoneId = zone)
    private fun find(people: List<AvailabilityPerson>, now: Instant = start,
                     after: LocalTime = LocalTime.of(17, 0), minutes: Long = 180, inZone: ZoneId = zone) =
        CommonAvailability.nextFreeHours(now, inZone, people, after, Duration.ofMinutes(minutes))

    @Test fun splitsAndOvernightAndThreeResults() {
        val split = off.copy(workIntervalsByDate = mapOf(monday to listOf(
            ShiftWindow(LocalTime.of(8, 0), LocalTime.of(12, 0)),
            ShiftWindow(LocalTime.of(16, 0), LocalTime.of(20, 0)),
        )))
        val overnight = off.copy(workIntervalsByDate = mapOf(monday.minusDays(1) to listOf(
            ShiftWindow(LocalTime.of(20, 0), LocalTime.of(8, 0), 1),
        )))
        val result = find(listOf(AvailabilityPerson(listOf(split)), AvailabilityPerson(listOf(overnight))))
        assertEquals(3, result.size)
        assertEquals(listOf(monday, monday.plusDays(1), monday.plusDays(2)), result.map { it.date })
        assertEquals(Instant.parse("2026-12-14T20:00:00Z"), result.first().start)
        assertEquals(Instant.parse("2026-12-15T00:00:00Z"), result.first().end)
    }

    @Test fun pastIntervalsCannotQualifyAndFractionalMinutesRoundForward() {
        val people = List(2) { AvailabilityPerson(listOf(off)) }
        val result = find(people, Instant.parse("2026-12-14T21:59:01Z"), minutes = 120)
        assertEquals(Instant.parse("2026-12-14T22:00:00Z"), result.first().start)
        assertEquals(Duration.ofHours(2), result.first().duration)
        assertEquals(monday.plusDays(1), find(people, Instant.parse("2026-12-14T22:00:01Z"), minutes = 120).first().date)
    }

    @Test fun crossZoneCommuteAndExactMinimum() {
        val moscow = ZoneId.of("Europe/Moscow")
        val shift = off.copy(zoneId = moscow, workIntervalsByDate = mapOf(monday to listOf(
            ShiftWindow(LocalTime.of(19, 0), LocalTime.of(22, 0)),
        )))
        val person = AvailabilityPerson(listOf(shift), AvailabilitySettings(commuteAfter = Duration.ofHours(1)))
        val result = find(listOf(person, AvailabilityPerson(listOf(off))), minutes = 240)
        assertEquals(Instant.parse("2026-12-14T20:00:00Z"), result.first().start)
        assertEquals(Duration.ofHours(4), result.first().duration)
        val local = find(listOf(person, AvailabilityPerson(listOf(off))),
            now = Instant.parse("2026-12-14T22:00:00Z"), inZone = moscow)
        assertEquals(monday.plusDays(1), local.first().date)
    }

    @Test fun searchBoundariesUnknownAndFewerThanTwoParticipants() {
        val day60 = monday.plusDays(59)
        val day61 = monday.plusDays(60)
        val unknown = Schedule(monday, emptyList(), zoneId = zone, manual = true,
            overrides = mapOf(day60 to DayType.OFF, day61 to DayType.OFF))
        val pair = listOf(AvailabilityPerson(listOf(off)), AvailabilityPerson(listOf(unknown)))
        assertEquals(listOf(day60), find(pair).map { it.date })
        assertTrue(find(pair, minutes = 421).isEmpty())
        assertTrue(find(pair.take(1)).isEmpty())
        assertThrows(IllegalArgumentException::class.java){find(pair, minutes = 0)}
    }
}
