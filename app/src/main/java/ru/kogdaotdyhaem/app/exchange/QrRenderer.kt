package ru.kogdaotdyhaem.app.exchange

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.InputStream

/** No camera or network ownership; Android callers may supply a camera image or picked photo. */
object QrRenderer {
    private const val MAX_IMAGE_FILE_BYTES = 16 * 1024 * 1024
    private const val MAX_SCAN_DIMENSION = 2048

    fun render(text: String, size: Int = 768): Bitmap {
        val matrix = encodeMatrix(text, size)
        val colors = IntArray(matrix.width * matrix.height) { if (matrix[it % matrix.width, it / matrix.width]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(colors, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }

    internal fun encodeMatrix(text: String, size: Int): BitMatrix {
        requireExchange(text.length <= ScheduleExchange.MAX_QR_TEXT_LENGTH, ExchangeProblem.QR_TOO_LARGE)
        requireExchange(text.isNotEmpty() && size in 256..2048, ExchangeProblem.INVALID_DATA)
        return try {
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 4,
            ))
        } catch (_: WriterException) {
            exchangeFailure(ExchangeProblem.QR_TOO_LARGE)
        }
    }

    fun decode(input: InputStream): String {
        val bytes = readLimited(input, MAX_IMAGE_FILE_BYTES)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        requireExchange(bounds.outWidth > 0 && bounds.outHeight > 0, ExchangeProblem.QR_NOT_FOUND)
        var sample = 1
        val maxDimension = maxOf(bounds.outWidth, bounds.outHeight)
        while ((maxDimension - 1) / sample >= MAX_SCAN_DIMENSION) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: exchangeFailure(ExchangeProblem.QR_NOT_FOUND)
        return try {
            decode(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun decode(bitmap: Bitmap): String {
        requireExchange(!bitmap.isRecycled, ExchangeProblem.QR_NOT_FOUND)
        val longDimension = maxOf(bitmap.width, bitmap.height)
        val smaller = if (longDimension <= MAX_SCAN_DIMENSION) bitmap else Bitmap.createScaledBitmap(
            bitmap,
            maxOf(1, (bitmap.width.toLong() * MAX_SCAN_DIMENSION / longDimension).toInt()),
            maxOf(1, (bitmap.height.toLong() * MAX_SCAN_DIMENSION / longDimension).toInt()),
            true,
        )
        val scan = if (smaller.config == Bitmap.Config.HARDWARE) smaller.copy(Bitmap.Config.ARGB_8888, false)
            ?: exchangeFailure(ExchangeProblem.QR_NOT_FOUND) else smaller
        try {
            val colors = IntArray(scan.width * scan.height)
            scan.getPixels(colors, 0, scan.width, 0, 0, scan.width, scan.height)
            // Treat transparent background as white, just as when it is opened in most galleries.
            for (i in colors.indices) if (Color.alpha(colors[i]) < 40) colors[i] = Color.WHITE
            return decodeLuminance(RGBLuminanceSource(scan.width, scan.height, colors))
        } finally {
            if (scan !== smaller) scan.recycle()
            if (smaller !== bitmap) smaller.recycle()
        }
    }
    internal fun decodeLuminance(luminance: LuminanceSource): String {
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        val reader = QRCodeReader()
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(luminance)), hints).text
        } catch (_: ReaderException) {
            try {
                reader.decode(BinaryBitmap(HybridBinarizer(luminance.invert())), hints).text
            } catch (_: ReaderException) {
                exchangeFailure(ExchangeProblem.QR_NOT_FOUND)
            }
        }
    }
}

