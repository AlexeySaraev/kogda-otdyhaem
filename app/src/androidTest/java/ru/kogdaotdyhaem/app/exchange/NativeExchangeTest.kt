package ru.kogdaotdyhaem.app.exchange

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

@RunWith(AndroidJUnit4::class)
class NativeExchangeTest {
    @Test fun qrIsReadableFromBitmapAndPng() {
        val source = SharedSchedule("Смены", "Europe/Moscow", SharedScheduleMode.CYCLE,
            LocalDate.of(2028, 2, 29), 0, listOf(0, 1),
            listOf(
                SharedShiftType("Ночная", "Н", 0xff1a6558.toInt(), kind = SharedShiftKind.NIGHT,
                    spans = listOf(SharedShiftSpan(1200, 480, 1))),
                SharedShiftType("Выходной", "В", 0xff845042.toInt(), kind = SharedShiftKind.OFF),
            ))
        val text = ScheduleExchange.toQrText(source)
        val bitmap = QrRenderer.render(text)
        try {
            assertEquals(text, QrRenderer.decode(bitmap))
            val encoded = ByteArrayOutputStream().apply { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, this)) }
            assertEquals(source, ScheduleExchange.fromQrText(QrRenderer.decode(ByteArrayInputStream(encoded.toByteArray()))))
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun rendersReadableCalendarFormats() {
        val month = YearMonth.of(2028, 2)
        val calendar = CalendarSnapshot("Мой график", month, listOf(CalendarDay(month.atEndOfMonth(), "День")))
        val png = ByteArrayOutputStream().also { CalendarRender.writePng(calendar, it) }.toByteArray()
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertNotNull(bitmap)
        assertEquals(1080, bitmap.width)
        bitmap.recycle()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("calendar-test", ".pdf", context.cacheDir)
        try {
            file.outputStream().use { CalendarRender.writePdf(calendar, it) }
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                assertEquals(1, pdf.pageCount)
                pdf.openPage(0).use { page ->
                    assertEquals(595, page.width)
                    assertEquals(842, page.height)
                }
            }
        } finally {
            file.delete()
        }
    }
}

