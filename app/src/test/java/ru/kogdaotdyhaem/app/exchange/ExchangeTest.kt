package ru.kogdaotdyhaem.app.exchange

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.zip.CRC32

class ExchangeTest {
    private val anchor = LocalDate.of(2028, 2, 29)
    private val shifts = listOf(
        SharedShiftType("Сутки", "24", 0xff215849.toInt(), "⏱", SharedShiftKind.WORK,
            listOf(SharedShiftSpan(8 * 60, 8 * 60, 1, 25, 30, 1))),
        SharedShiftType("Выходной", "В", 0xff8a6041.toInt(), kind = SharedShiftKind.OFF),
        SharedShiftType("Подработка", "П", 0xff223344.toInt(), kind = SharedShiftKind.SIDE_JOB,
            spans = listOf(SharedShiftSpan(30, 60, 0), SharedShiftSpan(90, 120, 0))),
    )

    private fun schedule() = SharedSchedule("Цех № 1", "Europe/Moscow", SharedScheduleMode.CYCLE,
        anchor, 1, listOf(0, 1, 2, 1), shifts,
        listOf(SharedOverride(anchor.plusDays(2), 2), SharedOverride(anchor.plusDays(3), null)))

    @Test fun schedule_roundTrip_preserves_leap_day_cycle_position_and_long_shifts() {
        val expected = schedule()
        val exported = ScheduleExchange.encode(expected)
        assertEquals(expected, ScheduleExchange.read(ByteArrayInputStream(exported)))
        assertArrayEquals(exported, ScheduleExchange.encode(ScheduleExchange.decode(exported)))
        val weekly = expected.copy(mode = SharedScheduleMode.WEEKLY, anchorIndex = 0,
            sequence = listOf(0, 0, 0, 0, 0, 1, 1), federalCalendar = true)
        assertEquals(weekly, ScheduleExchange.decode(ScheduleExchange.encode(weekly)))
        val manual = expected.copy(mode = SharedScheduleMode.MANUAL, anchorIndex = 0,
            sequence = emptyList(), shiftTypes = emptyList(), overrides = emptyList())
        assertEquals(manual, ScheduleExchange.decode(ScheduleExchange.encode(manual)))
    }

    @Test fun range_is_explicit_and_qr_is_versioned() {
        val expected = schedule()
        val noExceptions = ScheduleExchange.withSelectedOverrides(expected, null)
        assertTrue(noExceptions.overrides.isEmpty())
        val onlyOne = ScheduleExchange.withSelectedOverrides(expected, anchor..anchor.plusDays(2))
        assertEquals(listOf(expected.overrides[0]), onlyOne.overrides)
        val qr = ScheduleExchange.toQrText(onlyOne)
        assertTrue(qr.startsWith("kogda1."))
        assertEquals(onlyOne, ScheduleExchange.fromQrText(qr))
        expect(ExchangeProblem.UNSUPPORTED_VERSION) { ScheduleExchange.fromQrText(qr.replaceFirst("kogda1.", "kogda2.")) }
        expect(ExchangeProblem.CORRUPT) { ScheduleExchange.fromQrText("kogda1.ñ") }
        val long = expected.copy(sequence = List(3660) { 0 })
        assertEquals(long, ScheduleExchange.decode(ScheduleExchange.encode(long)))
        expect(ExchangeProblem.QR_TOO_LARGE) { ScheduleExchange.toQrText(long) }
    }

    @Test fun qr_writer_and_reader_round_trip_and_handle_capacity_limit() {
        val original = schedule()
        val text = ScheduleExchange.toQrText(original)
        for (value in listOf(text, "z".repeat(ScheduleExchange.MAX_QR_TEXT_LENGTH))) {
            val m = QrRenderer.encodeMatrix(value, 768)
            val colors = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xff000000.toInt() else 0xffffffff.toInt() }
            val plane = com.google.zxing.RGBLuminanceSource(m.width, m.height, colors)
            assertEquals(value, QrRenderer.decodeLuminance(plane))
            assertEquals(value, QrRenderer.decodeLuminance(plane.invert()))
            if (value == text) assertEquals(original, ScheduleExchange.fromQrText(QrRenderer.decodeLuminance(plane)))
        }
    }

    @Test fun malformed_and_unknown_files_do_not_return_a_schedule() {
        val good = ScheduleExchange.encode(schedule())
        expect(ExchangeProblem.WRONG_FORMAT) { ScheduleExchange.decode("%PDF-1.6".toByteArray()) }
        expect(ExchangeProblem.UNSUPPORTED_VERSION) { ScheduleExchange.decode(good.copyOf().apply { this[4] = 9 }) }
        expect(ExchangeProblem.CORRUPT) { ScheduleExchange.decode(good.dropLast(2).toByteArray()) }
        expect(ExchangeProblem.CORRUPT) { ScheduleExchange.decode(good.copyOf().apply { this[8] = (this[8].toInt() xor 1).toByte() }) }
        expect(ExchangeProblem.TOO_LARGE) {
            ScheduleExchange.read(ByteArrayInputStream(ByteArray(ScheduleExchange.MAX_FILE_BYTES + 1)))
        }

        // Recompute accidental-integrity checksum after injecting an invalid zone. Validation still rejects it.
        val poisoned = good.copyOf()
        val zoneBytes = "Europe/Moscow".toByteArray()
        val index = poisoned.indices.first { it + zoneBytes.size <= poisoned.size &&
            poisoned.copyOfRange(it, it + zoneBytes.size).contentEquals(zoneBytes) }
        poisoned[index] = '!'.code.toByte()
        val checksum = CRC32().also { it.update(poisoned, 0, poisoned.size - 4) }.value.toInt()
        java.nio.ByteBuffer.wrap(poisoned, poisoned.size - 4, 4).putInt(checksum)
        expect(ExchangeProblem.CORRUPT) { ScheduleExchange.decode(poisoned) }
    }

    @Test fun invalid_work_ranges_offsets_and_duplicate_exceptions_cannot_be_exported() {
        val s = schedule()
        expect(ExchangeProblem.INVALID_DATA) { ScheduleExchange.encode(s.copy(anchorIndex = 4)) }
        expect(ExchangeProblem.INVALID_DATA) { ScheduleExchange.encode(s.copy(overrides = listOf(s.overrides[0], s.overrides[0]))) }
        expect(ExchangeProblem.INVALID_DATA) { ScheduleExchange.encode(s.copy(sequence = listOf(99), anchorIndex = 0)) }
        expect(ExchangeProblem.INVALID_DATA) { ScheduleExchange.encode(s.copy(shiftTypes = listOf(
            s.shiftTypes[0].copy(spans = listOf(SharedShiftSpan(0, 0, 0)))
        ), sequence = listOf(0), anchorIndex = 0, overrides = emptyList())) }
    }

    @Test fun backup_roundTrip_and_integrity_do_not_require_android_runtime() {
        val payload = """{"people":[{"name":"Надя"}],"note":"кавычки \" и скобки {} []","payMinor":450000,"nested":{"vacation":true}}"""
        val bytes = BackupExchange.encode(payload)
        assertFalse(BackupExchange.requiresPassword(bytes))
        assertEquals(payload, BackupExchange.read(ByteArrayInputStream(bytes)))
        expect(ExchangeProblem.CORRUPT) { BackupExchange.decode(bytes.copyOf().apply { this[12] = (this[12].toInt() xor 1).toByte() }) }
        expect(ExchangeProblem.CORRUPT) { BackupExchange.decode(bytes + 0.toByte()) }
        expect(ExchangeProblem.UNSUPPORTED_VERSION) { BackupExchange.decode(bytes.copyOf().apply { this[4] = 8 }) }
        expect(ExchangeProblem.WRONG_FORMAT) { BackupExchange.decode(ScheduleExchange.encode(schedule())) }
        expect(ExchangeProblem.INVALID_DATA) { BackupExchange.encode("[1,2,3]") }
        expect(ExchangeProblem.INVALID_DATA) { BackupExchange.encode("""{"hidden":nonsense}""") }
        expect(ExchangeProblem.INVALID_DATA) { BackupExchange.encode("""{"x":1}""".plus(",")) }
        expect(ExchangeProblem.INVALID_DATA) { BackupExchange.encode("""{"nested":""" + "[".repeat(65) + "0" + "]".repeat(65) + "}") }
        expect(ExchangeProblem.TOO_LARGE) { BackupExchange.encode("a".repeat(BackupExchange.MAX_PAYLOAD_BYTES + 1)) }
    }

    @Test fun authenticated_backup_requires_password_and_rejects_ciphertext_changes() {
        val payload = """{"note":"личное"}"""
        val pass = "незабываемая фраза 2026".toCharArray()
        try {
            val encoded = BackupExchange.encode(payload, pass)
            assertTrue(BackupExchange.requiresPassword(encoded))
            assertFalse(encoded.toString(Charsets.UTF_8).contains("личное"))
            expect(ExchangeProblem.PASSWORD_REQUIRED) { BackupExchange.decode(encoded) }
            expect(ExchangeProblem.PASSWORD_OR_DAMAGE) { BackupExchange.decode(encoded, "не тот".toCharArray()) }
            assertEquals(payload, BackupExchange.decode(encoded, pass))
            expect(ExchangeProblem.PASSWORD_OR_DAMAGE) {
                BackupExchange.decode(encoded.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }, pass)
            }
        } finally {
            pass.fill('\u0000')
        }
    }

    @Test fun ics_uses_utc_folds_by_bytes_and_prevents_property_injection() {
        val zone = ZoneId.of("Europe/Moscow")
        val start = anchor.atTime(20, 0).atZone(zone)
        val end = anchor.plusDays(1).atTime(8, 0).atZone(zone)
        val title = "Ночная, смена; " + "Ш".repeat(68) + "\r\nBEGIN:VEVENT"
        val output = CalendarExport.toIcs(listOf(ExportEvent(title, start, end)), Instant.parse("2028-01-01T00:00:00Z"))
        assertTrue(output.contains("DTSTART:20280229T170000Z\r\n"))
        assertTrue(output.contains("DTEND:20280301T050000Z\r\n"))
        val lines = output.split("\r\n")
        assertTrue(lines.all { it.toByteArray(Charsets.UTF_8).size <= 75 })
        assertEquals(1, lines.count { it == "BEGIN:VEVENT" })
        val unfolded = output.replace("\r\n ", "")
        assertTrue(unfolded.contains("SUMMARY:Ночная\\, смена\\; "))
        assertTrue(unfolded.contains("\\nBEGIN:VEVENT"))

        val allDay = CalendarExport.toIcs(listOf(ExportEvent("Отпуск", start, end, allDay = true)))
        assertTrue(allDay.contains("DTSTART;VALUE=DATE:20280229"))
        assertTrue(allDay.contains("DTEND;VALUE=DATE:20280301"))
        assertTrue(CalendarExport.toText(emptyList(), includeSignature = false).contains("Нет смен"))
        assertFalse(CalendarExport.toText(emptyList(), includeSignature = false).contains("Когда отдыхаем?"))
    }

    @Test fun exporting_duplicates_assigns_distinct_uids_without_leaking_internal_ids() {
        val start = ZonedDateTime.parse("2028-02-29T08:00:00+03:00")
        val event = ExportEvent("Дневная", start, start.plusHours(12), stableId = "profile:sensitive")
        val ics = CalendarExport.toIcs(listOf(event, event))
        assertFalse(ics.contains("profile:sensitive"))
        assertEquals(2, ics.split("\r\n").filter { it.startsWith("UID:") }.toSet().size)
    }

    private fun expect(problem: ExchangeProblem, block: () -> Unit) {
        assertEquals(problem, assertThrows(ExchangeException::class.java, block).problem)
    }
}

