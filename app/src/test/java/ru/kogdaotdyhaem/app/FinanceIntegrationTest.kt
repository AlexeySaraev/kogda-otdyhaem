package ru.kogdaotdyhaem.app

import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json
import ru.kogdaotdyhaem.app.data.Job
import ru.kogdaotdyhaem.app.data.Kind
import ru.kogdaotdyhaem.app.data.Marker
import ru.kogdaotdyhaem.app.data.Pattern
import ru.kogdaotdyhaem.app.data.PayConfig
import ru.kogdaotdyhaem.app.data.Payload
import ru.kogdaotdyhaem.app.data.TimeSpan
import ru.kogdaotdyhaem.app.domain.payroll.PayPeriod
import org.junit.Assert.*
import org.junit.Test

class FinanceIntegrationTest {
    private val date = LocalDate.of(2026, 12, 12)
    private val json = Json

    @Test
    fun legacyConfigRetainsBaseRateAndDateVersionRoundTripsWithExplicitZero() {
        val old = json.decodeFromString<PayConfig>("""{"job":"j","mode":"hour","minor":30000}""")
        assertTrue(old.rateHistory.isEmpty())
        assertFalse(old.sideRateSpecified)
        val new = old.withDatedRate(old.copy(mode = "separate", minor = 450_000, nightMinor = 500_000,
            sideMinor = 0, sideRateSpecified = true), date)
        val stored = json.decodeFromString<PayConfig>(json.encodeToString(PayConfig.serializer(), new))
        assertEquals(30_000L, stored.at(date.minusDays(1)).minor)
        assertEquals("hour", stored.at(date.minusDays(1)).mode)
        assertEquals("separate", stored.at(date).mode)
        assertEquals(450_000L, stored.at(date).minor)
        assertEquals(500_000L, stored.at(date).nightMinor)
        assertEquals(0L, stored.at(date).sideMinor)
        assertTrue(stored.at(date).sideRateSpecified)
    }

    @Test
    fun financeBridgeChargesOneShiftAndDoesNotPriceTheExplicitZeroSideJob() {
        val kind = Kind("day", "Работа", "Р", "DAY", start = "08:00", end = "12:00",
            segments = listOf(TimeSpan("13:00", "16:00")))
        val pattern = Pattern(template = "CYCLIC", anchor = date.toString(), zone = "Europe/Moscow",
            cycle = listOf("day"), kinds = listOf(kind))
        val job = Job("j", "person", "График", listOf(pattern))
        val marker = Marker("j", date.toString(), completed = true, extras = listOf(TimeSpan("17:00", "18:00")),
            side = listOf(TimeSpan("19:00", "20:00")))
        val config = PayConfig("j", mode = "separate", minor = 450_000, nightMinor = 500_000, sideRateSpecified = true)
        val payload = Payload(jobs = listOf(job), markers = listOf(marker), pay = listOf(config))
        val report = financeInputs(payload, job, config, PayPeriod(date, date.plusDays(1)))
            .calculate(Instant.parse("2026-12-13T04:00:00Z"))
        assertEquals(2, report.actual.shiftCount)
        assertEquals(540L, report.actual.workedMinutes)
        assertEquals(450_000L, report.actual.baseMinor)
        assertEquals(450_000L, report.forecast.baseMinor)
    }
}
