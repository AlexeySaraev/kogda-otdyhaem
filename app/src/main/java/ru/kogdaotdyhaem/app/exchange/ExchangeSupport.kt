package ru.kogdaotdyhaem.app.exchange

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

enum class ExchangeProblem(val userText: String) {
    WRONG_FORMAT("Этот файл не похож на график или резервную копию."),
    UNSUPPORTED_VERSION("Файл сделан в другой версии приложения. Обновите приложение и попробуйте снова."),
    TOO_LARGE("Файл слишком большой для импорта."),
    CORRUPT("Файл повреждён или содержит недопустимые данные."),
    INVALID_DATA("Проверьте данные: часть значений не подходит для экспорта."),
    QR_TOO_LARGE("График не помещается в QR-код. Поделитесь файлом расписания."),
    QR_NOT_FOUND("На изображении не удалось найти читаемый QR-код."),
    PASSWORD_REQUIRED("Введите пароль резервной копии."),
    PASSWORD_OR_DAMAGE("Не удалось открыть копию. Проверьте пароль и целостность файла."),
    CRYPTO_UNAVAILABLE("На этом устройстве не удалось обработать защищённую копию."),
    READ_FAILED("Не удалось прочитать файл."),
    WRITE_FAILED("Не удалось записать файл.")
}

class ExchangeException(val problem: ExchangeProblem) : IllegalArgumentException(problem.userText)

internal fun exchangeFailure(problem: ExchangeProblem): Nothing = throw ExchangeException(problem)

internal fun requireExchange(condition: Boolean, problem: ExchangeProblem) {
    if (!condition) exchangeFailure(problem)
}

internal fun readLimited(input: InputStream, max: Int): ByteArray {
    val result = ByteArrayOutputStream(minOf(max, 16 * 1024))
    val buffer = ByteArray(8192)
    try {
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, max - result.size() + 1))
            if (count < 0) break
            if (count == 0) {
                val one = input.read()
                if (one < 0) break
                requireExchange(result.size() < max, ExchangeProblem.TOO_LARGE)
                result.write(one)
            } else {
                requireExchange(count <= max - result.size(), ExchangeProblem.TOO_LARGE)
                result.write(buffer, 0, count)
            }
        }
        return result.toByteArray()
    } catch (_: IOException) {
        exchangeFailure(ExchangeProblem.READ_FAILED)
    }
}

internal fun utf8(bytes: ByteArray, problem: ExchangeProblem): String =
    try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        exchangeFailure(problem)
    }

internal fun utf8(text: String, problem: ExchangeProblem): ByteArray =
    try {
        val buffer = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        ByteArray(buffer.remaining()).also { buffer.get(it) }
    } catch (_: java.nio.charset.CharacterCodingException) {
        exchangeFailure(problem)
    }

