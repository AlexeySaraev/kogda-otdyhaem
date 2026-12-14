package ru.kogdaotdyhaem.app.exchange

import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ExportEvent(
    val title: String,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val allDay: Boolean = false,
    val stableId: String? = null,
)

/** Standalone local calendar exports contain labels and scheduled times, not notes or pay. */
object CalendarExport {
    private val date = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT)
    private val instant = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)
    private val moment = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    private val day = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private const val MAX_EVENTS = 10_000

    fun toIcs(events: List<ExportEvent>, now: Instant = Instant.now(), title: String = "График смен"): String {
        validate(events, title)
        val stamp = try {
            requireExchange(now.atOffset(ZoneOffset.UTC).year in 1..9999, ExchangeProblem.INVALID_DATA)
            instant.format(now)
        } catch (_: DateTimeException) {
            exchangeFailure(ExchangeProblem.INVALID_DATA)
        }
        val occurrences = HashMap<String, Int>()
        return buildString {
            icsLine("BEGIN:VCALENDAR")
            icsLine("VERSION:2.0")
            icsLine("PRODID:-//Kogda Otdyhaem//Schedule snapshot//RU")
            icsLine("CALSCALE:GREGORIAN")
            icsLine("X-WR-CALNAME:" + icsEscape(title))
            events.sortedBy { it.start.toInstant() }.forEach { event ->
                val key = shaHex(event.stableId ?: "${event.title}\u0000${event.start.toInstant()}\u0000${event.end.toInstant()}\u0000${event.allDay}")
                val number = occurrences.getOrDefault(key, 0)
                occurrences[key] = number + 1
                val uid = if (number == 0) key else "$key-$number"
                icsLine("BEGIN:VEVENT")
                icsLine("UID:$uid@kogda-otdyhaem.local")
                icsLine("DTSTAMP:$stamp")
                if (event.allDay) {
                    icsLine("DTSTART;VALUE=DATE:${date.format(event.start.toLocalDate())}")
                    icsLine("DTEND;VALUE=DATE:${date.format(event.end.toLocalDate())}")
                } else {
                    icsLine("DTSTART:${instant.format(event.start.toInstant())}")
                    icsLine("DTEND:${instant.format(event.end.toInstant())}")
                }
                icsLine("SUMMARY:" + icsEscape(event.title))
                icsLine("END:VEVENT")
            }
            icsLine("END:VCALENDAR")
        }
    }

    fun toText(events: List<ExportEvent>, title: String = "График смен", includeSignature: Boolean = true): String {
        validate(events, title)
        return buildString {
            appendLine(forDisplay(title))
            if (events.isEmpty()) appendLine("Нет смен в выбранном периоде.")
            events.sortedBy { it.start.toInstant() }.forEach { event ->
                val text = if (event.allDay) {
                    val lastDay = event.end.toLocalDate().minusDays(1)
                    if (lastDay == event.start.toLocalDate()) day.format(event.start) else "${day.format(event.start)} – ${day.format(lastDay)}"
                } else {
                    "${moment.format(event.start)} – ${moment.format(event.end)} (${event.start.zone.id})"
                }
                appendLine("$text · ${forDisplay(event.title)}")
            }
            append("Снимок расписания. Изменения не синхронизируются.")
            if (includeSignature) append("\nКогда отдыхаем?")
        }
    }

    private fun validate(events: List<ExportEvent>, title: String) {
        requireExchange(events.size <= MAX_EVENTS, ExchangeProblem.TOO_LARGE)
        validateTitle(title)
        events.forEach {
            validateTitle(it.title)
            requireExchange(it.start.isBefore(it.end), ExchangeProblem.INVALID_DATA)
            if (it.allDay) {
                requireExchange(it.start.year in 1..9999 && it.end.year in 1..9999 &&
                    it.start.toLocalDate() < it.end.toLocalDate(), ExchangeProblem.INVALID_DATA)
            } else {
                requireExchange(it.start.withZoneSameInstant(ZoneOffset.UTC).year in 1..9999 &&
                    it.end.withZoneSameInstant(ZoneOffset.UTC).year in 1..9999, ExchangeProblem.INVALID_DATA)
            }
            if (it.stableId != null) {
                requireExchange(it.stableId.length <= 512, ExchangeProblem.INVALID_DATA)
                utf8(it.stableId, ExchangeProblem.INVALID_DATA)
            }
        }
    }

    private fun validateTitle(title: String) {
        requireExchange(title.length <= 400 && title.isNotBlank() &&
            title.none { it.isISOControl() && it !in "\n\r\t" }, ExchangeProblem.INVALID_DATA)
        utf8(title, ExchangeProblem.INVALID_DATA)
    }

    private fun forDisplay(s: String) = s.replace(Regex("[\\p{Cntrl}\\u2028\\u2029]+"), " ").trim()

    private fun icsEscape(s: String) = s
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace(Regex("[\\r\\n\\u2028\\u2029]"), "\\\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")

    private fun StringBuilder.icsLine(line: String) {
        var index = 0
        var column = 0
        while (index < line.length) {
            val cp = line.codePointAt(index)
            val bytes = when {
                cp <= 0x7f -> 1
                cp <= 0x7ff -> 2
                cp <= 0xffff -> 3
                else -> 4
            }
            if (column + bytes > 75) {
                append("\r\n ")
                column = 1
            }
            appendCodePoint(cp)
            column += bytes
            index += Character.charCount(cp)
        }
        append("\r\n")
    }

    private fun shaHex(key: String) = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).take(20)
        .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
}

