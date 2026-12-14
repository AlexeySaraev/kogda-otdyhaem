package ru.kogdaotdyhaem.app.exchange

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.zip.CRC32

enum class SharedScheduleMode(internal val wire: Int) { CYCLE(1), WEEKLY(2), MANUAL(3) }
enum class SharedShiftKind(internal val wire: Int) {
    WORK(1), NIGHT(2), OFF(3), RECOVERY(4), CUSTOM(5), VACATION(6), SICK(7), SIDE_JOB(8), TRIP(9), UNDEFINED(10)
}

/** Format v1 intentionally cannot encode a person's profile, private notes, rates, or earnings. */
data class SharedSchedule(
    val name: String,
    val zoneId: String,
    val mode: SharedScheduleMode,
    val anchorDate: LocalDate,
    val anchorIndex: Int,
    val sequence: List<Int>,
    val shiftTypes: List<SharedShiftType>,
    val overrides: List<SharedOverride> = emptyList(),
    val federalCalendar: Boolean = false,
)

data class SharedShiftType(
    val name: String,
    val symbol: String,
    val colorArgb: Int,
    val icon: String = "",
    val kind: SharedShiftKind,
    val spans: List<SharedShiftSpan> = emptyList(),
)

data class SharedShiftSpan(
    val startMinute: Int,
    val endMinute: Int,
    val endDayOffset: Int,
    val unpaidBreakMinutes: Int = 0,
    val breakStartMinute: Int? = null,
    val breakStartDayOffset: Int = 0,
)

data class SharedOverride(val date: LocalDate, val shiftTypeIndex: Int?)

object ScheduleExchange {
    const val FILE_EXTENSION = "kogdaschedule"
    const val MIME_TYPE = "application/octet-stream"
    const val MAX_FILE_BYTES = 1024 * 1024
    const val MAX_QR_TEXT_LENGTH = 2_200
    private const val MAGIC = 0x4b4f4753 // KOGS
    private const val VERSION = 1
    private const val QR_PREFIX = "kogda1."
    private const val HEADER_LENGTH = 5
    private const val CHECKSUM_LENGTH = 4
    private const val MAX_SHIFT_TYPES = 128
    private const val MAX_SEQUENCE = 3_660
    private const val MAX_OVERRIDES = 3_660
    private const val MAX_SPANS = 12

    fun encode(schedule: SharedSchedule): ByteArray {
        val problem = ExchangeProblem.INVALID_DATA
        validate(schedule, problem)
        val buffer = ByteArrayOutputStream()
        val out = DataOutputStream(buffer)
        out.writeInt(MAGIC)
        out.writeByte(VERSION)
        out.writeText(schedule.name)
        out.writeText(schedule.zoneId)
        out.writeByte(schedule.mode.wire)
        out.writeByte(if (schedule.federalCalendar) 1 else 0)
        out.writeInt(schedule.anchorDate.toEpochDay().toInt())
        out.writeShort(schedule.anchorIndex)
        out.writeShort(schedule.shiftTypes.size)
        schedule.shiftTypes.forEach { shift ->
            out.writeText(shift.name)
            out.writeText(shift.symbol)
            out.writeInt(shift.colorArgb)
            out.writeText(shift.icon)
            out.writeByte(shift.kind.wire)
            out.writeByte(shift.spans.size)
            shift.spans.forEach { span ->
                out.writeShort(span.startMinute)
                out.writeShort(span.endMinute)
                out.writeShort(span.endDayOffset)
                out.writeInt(span.unpaidBreakMinutes)
                out.writeShort(span.breakStartMinute ?: -1)
                out.writeShort(span.breakStartDayOffset)
            }
        }
        out.writeShort(schedule.sequence.size)
        schedule.sequence.forEach(out::writeShort)
        out.writeShort(schedule.overrides.size)
        schedule.overrides.forEach {
            out.writeInt(it.date.toEpochDay().toInt())
            out.writeShort(it.shiftTypeIndex ?: -1)
        }
        val payload = buffer.toByteArray()
        requireExchange(payload.size <= MAX_FILE_BYTES - CHECKSUM_LENGTH, ExchangeProblem.TOO_LARGE)
        out.writeInt(crc(payload, payload.size))
        return buffer.toByteArray()
    }

    /** Reads up to the format limit and leaves ownership of the stream with the caller. */
    fun read(input: InputStream): SharedSchedule = decode(readLimited(input, MAX_FILE_BYTES))

    fun decode(bytes: ByteArray): SharedSchedule {
        requireExchange(bytes.size <= MAX_FILE_BYTES, ExchangeProblem.TOO_LARGE)
        requireExchange(bytes.size >= HEADER_LENGTH, ExchangeProblem.WRONG_FORMAT)
        val prefix = DataInputStream(ByteArrayInputStream(bytes))
        requireExchange(prefix.readInt() == MAGIC, ExchangeProblem.WRONG_FORMAT)
        requireExchange(prefix.readUnsignedByte() == VERSION, ExchangeProblem.UNSUPPORTED_VERSION)
        val problem = ExchangeProblem.CORRUPT
        requireExchange(bytes.size >= HEADER_LENGTH + CHECKSUM_LENGTH, problem)
        val payloadEnd = bytes.size - CHECKSUM_LENGTH
        val checksum = DataInputStream(ByteArrayInputStream(bytes, payloadEnd, CHECKSUM_LENGTH)).readInt()
        requireExchange(crc(bytes, payloadEnd) == checksum, problem)
        return try {
            val input = DataInputStream(ByteArrayInputStream(bytes, HEADER_LENGTH, payloadEnd - HEADER_LENGTH))
            val name = input.readText(480)
            val zoneId = input.readText(256)
            val modeWire = input.readUnsignedByte()
            val mode = SharedScheduleMode.entries.firstOrNull { it.wire == modeWire } ?: exchangeFailure(problem)
            val federal = input.readUnsignedByte()
            requireExchange(federal in 0..1, problem)
            val anchorDate = LocalDate.ofEpochDay(input.readInt().toLong())
            val anchorIndex = input.readUnsignedShort()
            val shiftTypes = List(input.readCount(MAX_SHIFT_TYPES)) {
                val shiftName = input.readText(320)
                val symbol = input.readText(64)
                val colorArgb = input.readInt()
                val icon = input.readText(128)
                val kindWire = input.readUnsignedByte()
                val kind = SharedShiftKind.entries.firstOrNull { it.wire == kindWire } ?: exchangeFailure(problem)
                val spans = List(input.readUnsignedByte().also { requireExchange(it <= MAX_SPANS, problem) }) {
                    val start = input.readUnsignedShort()
                    val end = input.readUnsignedShort()
                    val offset = input.readUnsignedShort()
                    val breakMinutes = input.readInt()
                    val breakStart = input.readShort().toInt()
                    requireExchange(breakStart >= -1, problem)
                    val breakOffset = input.readUnsignedShort()
                    SharedShiftSpan(start, end, offset, breakMinutes, breakStart.takeIf { it != -1 }, breakOffset)
                }
                SharedShiftType(shiftName, symbol, colorArgb, icon, kind, spans)
            }
            val sequence = List(input.readCount(MAX_SEQUENCE)) { input.readUnsignedShort() }
            val overrides = List(input.readCount(MAX_OVERRIDES)) {
                val date = LocalDate.ofEpochDay(input.readInt().toLong())
                val shift = input.readShort().toInt()
                requireExchange(shift >= -1, problem)
                SharedOverride(date, shift.takeIf { it != -1 })
            }
            requireExchange(input.available() == 0, problem)
            SharedSchedule(name, zoneId, mode, anchorDate, anchorIndex, sequence, shiftTypes, overrides, federalCalendar = federal == 1).also {
                validate(it, problem)
            }
        } catch (_: IOException) {
            exchangeFailure(problem)
        } catch (_: DateTimeException) {
            exchangeFailure(problem)
        }
    }

    fun toQrText(schedule: SharedSchedule): String {
        val bytes = encode(schedule)
        // Base64url without CR/LF and padding, small enough for a byte-mode QR at EC M.
        requireExchange((bytes.size * 4 + 2) / 3 <= MAX_QR_TEXT_LENGTH - QR_PREFIX.length, ExchangeProblem.QR_TOO_LARGE)
        return QR_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun fromQrText(text: String): SharedSchedule {
        requireExchange(text.length <= MAX_QR_TEXT_LENGTH, ExchangeProblem.QR_TOO_LARGE)
        if (!text.startsWith(QR_PREFIX)) {
            exchangeFailure(if (text.startsWith("kogda")) ExchangeProblem.UNSUPPORTED_VERSION else ExchangeProblem.WRONG_FORMAT)
        }
        val encoded = text.substring(QR_PREFIX.length)
        requireExchange(encoded.isNotEmpty() && encoded.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }, ExchangeProblem.CORRUPT)
        val decoded = try {
            Base64.getUrlDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            exchangeFailure(ExchangeProblem.CORRUPT)
        }
        requireExchange(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) == encoded, ExchangeProblem.CORRUPT)
        return decode(decoded)
    }

    /** Exceptions are only added to the shared copy when the user selected an explicit range. */
    fun withSelectedOverrides(schedule: SharedSchedule, range: ClosedRange<LocalDate>?): SharedSchedule =
        schedule.copy(overrides = if (range == null) emptyList() else schedule.overrides.filter { it.date in range })

    private fun validate(s: SharedSchedule, problem: ExchangeProblem) {
        requireExchange(validText(s.name, 120, allowBlank = false), problem)
        requireExchange(validText(s.zoneId, 64, allowBlank = false), problem)
        try {
            ZoneId.of(s.zoneId)
        } catch (_: DateTimeException) {
            exchangeFailure(problem)
        }
        requireExchange(s.anchorDate.year in 1..9999, problem)
        requireExchange(s.shiftTypes.size <= MAX_SHIFT_TYPES, problem)
        requireExchange(s.sequence.size <= MAX_SEQUENCE && s.sequence.all { it in s.shiftTypes.indices }, problem)
        requireExchange(!s.federalCalendar || s.mode == SharedScheduleMode.WEEKLY, problem)
        when (s.mode) {
            SharedScheduleMode.CYCLE -> requireExchange(s.sequence.isNotEmpty() && s.anchorIndex in s.sequence.indices, problem)
            SharedScheduleMode.WEEKLY -> requireExchange(s.sequence.size == 7 && s.anchorIndex == 0, problem)
            SharedScheduleMode.MANUAL -> requireExchange(s.sequence.isEmpty() && s.anchorIndex == 0, problem)
        }
        s.shiftTypes.forEach { shift ->
            requireExchange(validText(shift.name, 80, allowBlank = false), problem)
            requireExchange(validText(shift.symbol, 16, allowBlank = true), problem)
            requireExchange(validText(shift.icon, 32, allowBlank = true), problem)
            requireExchange(shift.spans.size <= MAX_SPANS, problem)
            shift.spans.forEach { span ->
                requireExchange(span.startMinute in 0..1439 && span.endMinute in 0..1439 && span.endDayOffset in 0..366, problem)
                val end = span.endDayOffset * 1440 + span.endMinute
                val length = end - span.startMinute
                requireExchange(length > 0 && span.unpaidBreakMinutes in 0..length, problem)
                if (span.breakStartMinute == null) {
                    requireExchange(span.breakStartDayOffset == 0, problem)
                } else {
                    val breakStart = span.breakStartDayOffset * 1440 + span.breakStartMinute
                    requireExchange(span.breakStartMinute in 0..1439 && span.breakStartDayOffset in 0..span.endDayOffset &&
                        breakStart >= span.startMinute && span.unpaidBreakMinutes <= end - breakStart, problem)
                }
            }
        }
        requireExchange(s.overrides.size <= MAX_OVERRIDES, problem)
        val dateSet = HashSet<LocalDate>(s.overrides.size)
        s.overrides.forEach {
            requireExchange(it.date.year in 1..9999 && dateSet.add(it.date), problem)
            requireExchange(it.shiftTypeIndex == null || it.shiftTypeIndex in s.shiftTypes.indices, problem)
        }
    }

    private fun validText(text: String, maxCodePoints: Int, allowBlank: Boolean): Boolean =
        (allowBlank || text.isNotBlank()) && text.length <= maxCodePoints * 2 &&
            text.codePointCount(0, text.length) <= maxCodePoints &&
            text.none { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

    private fun DataOutputStream.writeText(value: String) {
        val bytes = utf8(value, ExchangeProblem.INVALID_DATA)
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readText(max: Int): String {
        val size = readUnsignedShort()
        requireExchange(size <= max && size <= available(), ExchangeProblem.CORRUPT)
        return utf8(ByteArray(size).also { readFully(it) }, ExchangeProblem.CORRUPT)
    }

    private fun DataInputStream.readCount(max: Int): Int =
        readUnsignedShort().also { requireExchange(it <= max, ExchangeProblem.CORRUPT) }

    private fun crc(bytes: ByteArray, length: Int): Int =
        CRC32().also { it.update(bytes, 0, length) }.value.toInt()
}

