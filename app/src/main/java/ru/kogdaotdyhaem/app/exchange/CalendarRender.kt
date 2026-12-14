package ru.kogdaotdyhaem.app.exchange

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class CalendarDay(
    val date: LocalDate,
    val label: String,
    val colorArgb: Int = 0xff27695f.toInt(),
)

data class CalendarSnapshot(
    val title: String,
    val month: YearMonth,
    val days: List<CalendarDay>,
    val includeSignature: Boolean = true,
    /** Set only after the actual published card is verified, never a placeholder. */
    val publishedListingUrl: String? = null,
    val mondayFirst: Boolean = true,
)

/** Both formats use the same printable monthly layout. No network, embeds, or reads. */
object CalendarRender {
    private const val WIDTH = 600f
    private const val HEIGHT = 744f
    private val INK = 0xff172d2a.toInt()
    private val MUTED = 0xff445d57.toInt()
    private val TEAL = 0xff235047.toInt()
    private val WEEKEND = 0xff874238.toInt()
    private val PALE = 0xffe6f4ed.toInt()
    private val LINE = 0xffd5e0dc.toInt()
    private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru-RU"))
    private val weekdayNames = listOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС")

    fun toImage(snapshot: CalendarSnapshot, widthPx: Int = 1080): Bitmap {
        validate(snapshot)
        requireExchange(widthPx in 320..2048, ExchangeProblem.INVALID_DATA)
        return Bitmap.createBitmap(widthPx, (widthPx * HEIGHT / WIDTH).roundToInt(), Bitmap.Config.ARGB_8888).also {
            draw(snapshot, Canvas(it), it.width.toFloat(), it.height.toFloat())
        }
    }

    /** Leaves the output stream open for its owner. */
    fun writePng(snapshot: CalendarSnapshot, output: OutputStream, widthPx: Int = 1080) {
        val image = toImage(snapshot, widthPx)
        try {
            requireExchange(image.compress(Bitmap.CompressFormat.PNG, 100, output), ExchangeProblem.WRITE_FAILED)
        } finally {
            image.recycle()
        }
    }

    /** Leaves the output stream open for its owner. */
    fun writePdf(snapshot: CalendarSnapshot, output: OutputStream) {
        validate(snapshot)
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            try {
                draw(snapshot, page.canvas, 595f, 842f)
            } finally {
                document.finishPage(page)
            }
            document.writeTo(output)
        } catch (_: IOException) {
            exchangeFailure(ExchangeProblem.WRITE_FAILED)
        } finally {
            document.close()
        }
    }

    private fun draw(s: CalendarSnapshot, canvas: Canvas, width: Float, height: Float) {
        canvas.drawColor(Color.WHITE)
        val scale = minOf(width / WIDTH, height / HEIGHT)
        val insetX = (width - WIDTH * scale) / 2f
        val insetY = (height - HEIGHT * scale) / 2f
        canvas.save()
        canvas.translate(insetX, insetY)
        canvas.scale(scale, scale)
        try {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            fun fill(color: Int) { paint.color = color; paint.style = Paint.Style.FILL }
            fun text(text: String, x: Float, y: Float, size: Float, color: Int = INK, bold: Boolean = false,
                     maxWidth: Float = 1000f, align: Paint.Align = Paint.Align.LEFT) {
                fill(color)
                paint.textAlign = align
                paint.textSize = size
                paint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
                val display = text.replace(Regex("[\\p{Cntrl}\\u2028\\u2029]+"), " ")
                canvas.drawText(TextUtils.ellipsize(display, paint, maxWidth, TextUtils.TruncateAt.END).toString(), x, y, paint)
            }
            fill(PALE)
            canvas.drawRoundRect(26f, 26f, 574f, 116f, 18f, 18f, paint)
            val month = monthFormat.format(s.month).replaceFirstChar { it.titlecase(Locale.forLanguageTag("ru-RU")) }
            text(month, 46f, 65f, 30f, TEAL, bold = true, maxWidth = 500f)
            text(s.title, 46f, 93f, 16f, MUTED, maxWidth = 500f)
            val first = s.month.atDay(1)
            val off = if (s.mondayFirst) first.dayOfWeek.value - 1 else first.dayOfWeek.value % 7
            val order = if (s.mondayFirst) (0..6).toList() else listOf(6, 0, 1, 2, 3, 4, 5)
            val cols = 7
            val gap = 5f
            val cellW = (548f - (cols - 1) * gap) / cols
            val cellH = 70f
            val left = 26f
            val top = 159f
            order.forEachIndexed { column, weekDay ->
                val x = left + column * (cellW + gap) + cellW / 2
                text(weekdayNames[weekDay], x, 146f, 12f, if (weekDay >= 5) WEEKEND else MUTED,
                    bold = true, align = Paint.Align.CENTER)
            }
            val byDate = s.days.associateBy { it.date }
            val rows = (off + s.month.lengthOfMonth() + 6) / 7
            for (slot in 0 until rows * cols) {
                val n = slot - off + 1
                val x = left + slot % cols * (cellW + gap)
                val y = top + slot / cols * (cellH + gap)
                val d = n.takeIf { it in 1..s.month.lengthOfMonth() }?.let(s.month::atDay)
                val info = d?.let(byDate::get)
                val accent = accent(info?.colorArgb ?: TEAL)
                val tint = when {
                    d == null -> 0xfffafbf9.toInt()
                    !info?.label.isNullOrBlank() -> blend(Color.WHITE, accent, 0.13f)
                    d.dayOfWeek.value >= 6 -> 0xfffbf3ef.toInt()
                    else -> 0xfff4f8f6.toInt()
                }
                fill(tint)
                canvas.drawRoundRect(x, y, x + cellW, y + cellH, 9f, 9f, paint)
                if (d == null) continue
                text(n.toString(), x + 8f, y + 23f, 18f, if (d.dayOfWeek.value >= 6) WEEKEND else INK, bold = true)
                if (!info?.label.isNullOrBlank()) {
                    fill(accent)
                    canvas.drawCircle(x + cellW - 11f, y + 15f, 4f, paint)
                    text(checkNotNull(info).label, x + 8f, y + 50f, 12f, INK, maxWidth = cellW - 16f)
                }
            }
            val footer = top + rows * (cellH + gap) + 32f
            fill(LINE)
            canvas.drawRect(26f, footer - 14f, 574f, footer - 13f, paint)
            text("Снимок расписания. Изменения не синхронизируются.", 26f, footer + 4f, 12f, MUTED)
            if (s.includeSignature) {
                text("Когда отдыхаем?", 26f, footer + 29f, 15f, TEAL, bold = true)
                ruStoreUrl(s.publishedListingUrl)?.let {
                    text(it, 26f, footer + 49f, 10f, MUTED, maxWidth = 548f)
                }
            }
        } finally {
            canvas.restore()
        }
    }

    private fun validate(s: CalendarSnapshot) {
        requireExchange(s.title.isNotBlank() && s.title.length <= 400 && s.month.year in 1..9999,
            ExchangeProblem.INVALID_DATA)
        requireExchange(s.days.size <= s.month.lengthOfMonth() && s.days.map { it.date }.toSet().size == s.days.size &&
            s.days.all { YearMonth.from(it.date) == s.month && it.label.length <= 120 }, ExchangeProblem.INVALID_DATA)
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        fun channel(x: Int, y: Int) = (x + (y - x) * ratio).roundToInt()
        return Color.rgb(channel(Color.red(a), Color.red(b)), channel(Color.green(a), Color.green(b)),
            channel(Color.blue(a), Color.blue(b)))
    }

    private fun accent(color: Int): Int = if (Color.alpha(color) < 70) TEAL else blend(TEAL, color, 0.75f)

    private fun ruStoreUrl(url: String?): String? {
        if (url == null || url.length > 200) return null
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase(Locale.ROOT)
            url.takeIf { uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
                (host == "rustore.ru" || host == "www.rustore.ru") && uri.path.startsWith("/catalog/app/") }
        } catch (_: java.net.URISyntaxException) {
            null
        }
    }
}

