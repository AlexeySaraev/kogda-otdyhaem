package ru.kogdaotdyhaem.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.domain.payroll.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val ru = Locale.forLanguageTag("ru-RU")
private fun rub(minor: Long): String {
    val format = NumberFormat.getNumberInstance(ru).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return format.format(BigDecimal.valueOf(minor, 2)) + " ₽"
}

private fun moneyInput(minor: Long): String = BigDecimal.valueOf(minor, 2).toPlainString()

private fun minor(s: String): Long = s.trim().replace(" ", "").replace(',', '.')
    .toBigDecimal().movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
    .also { require(it in 0..100_000_000_000L) }

private fun toRate(mode: String, amount: Long, night: Long, side: Long?): PayRate = when (mode) {
    "shift" -> PayRate.PerShift(amount)
    "month" -> PayRate.Monthly(amount)
    "separate" -> PayRate.ByShiftKind(PayRate.PerShift(amount), PayRate.PerShift(night), side?.let { PayRate.PerShift(it) })
    else -> PayRate.Hourly(amount)
}

private fun PayConfig.sideAmount() = sideMinor.takeIf { sideRateSpecified || it > 0L }
private fun PayConfig.baseRate() = toRate(mode, minor, nightMinor, sideAmount())

internal fun PayConfig.at(date: LocalDate): PayConfig {
    val revision = rateHistory.map { LocalDate.parse(it.from) to it }.filter { it.first <= date }
        .maxByOrNull { it.first }?.second ?: return this
    return copy(mode = revision.mode, minor = revision.minor, nightMinor = revision.nightMinor,
        sideMinor = revision.sideMinor ?: 0L, sideRateSpecified = revision.sideMinor != null)
}

internal fun PayConfig.withDatedRate(draft: PayConfig, date: LocalDate): PayConfig {
    val revisions = if (at(date).baseRate() == draft.baseRate()) rateHistory else
        (rateHistory.filterNot { it.from == date.toString() } +
            PayRateEdit(date.toString(), draft.mode, draft.minor, draft.nightMinor, draft.sideAmount()))
            .sortedBy { LocalDate.parse(it.from) }
    return draft.copy(mode = mode, minor = minor, nightMinor = nightMinor, sideMinor = sideMinor,
        sideRateSpecified = sideRateSpecified, rateHistory = revisions)
}

private val adjustmentNames = mapOf("BONUS" to "Премия", "DEDUCTION" to "Удержание", "ADVANCE" to "Аванс", "PAYMENT" to "Выплата")

internal data class FinanceInputs(
    val period: PayPeriod,
    val planned: List<WorkEntry>,
    val actual: List<WorkEntry>,
    val settings: PayrollSettings,
    val adjustments: List<PayAdjustment>,
) {
    fun calculate(now: Instant) = PayrollCalculator.calculate(period, planned, actual, settings, adjustments, asOfInstant = now)
}

internal fun financeInputs(payload: Payload, job: Job, config: PayConfig, period: PayPeriod): FinanceInputs {
    val zone = ZoneId.of(job.on(period.start).zone)
    val rawEnd = period.endExclusive.minusDays(1)
    val monthStart = YearMonth.from(period.start)
    val monthEnd = YearMonth.from(rawEnd)
    val months = generateSequence(monthStart) { it.plusMonths(1) }.takeWhile { it <= monthEnd }.toList()

    val jobMarkers = payload.markers.filter { it.job == job.id }
    val durations = job.patterns.flatMap { it.kinds }.flatMap { listOf(it.extra) + it.segments.map { span -> span.extra } } +
        jobMarkers.flatMap { listOfNotNull(it.actual?.extra) + it.extras.map { span -> span.extra } + it.side.map { span -> span.extra } }
    // A previous roster day can contribute paid hours after midnight; use all stored offsets,
    // with an extra margin if a schedule changes timezone within the selected period.
    val carry = (durations.maxOrNull() ?: 0).coerceIn(0, 366).toLong() + 2
    fun work(from: LocalDate, until: LocalDate, actual: Boolean): List<WorkEntry> = buildList {
        var date = from
        while (date < until) {
            val entries = job.occurrences(payload, date, actual)
            val groups = entries.groupBy { it.slot.takeIf { slot -> slot.startsWith("side:") } ?: "primary" }
            groups.forEach { (slot, occurrences) ->
                val representative = occurrences.firstOrNull { it.slot == "primary" } ?: occurrences.first()
                val type = when {
                    slot.startsWith("side:") || representative.kind?.tone == "SIDE_JOB" -> WorkKind.SIDE
                    representative.kind?.tone == "NIGHT" -> WorkKind.NIGHT
                    else -> WorkKind.DAY
                }
                val override = representative.kind?.rub?.takeIf { it.isNotBlank() }?.let { PayRate.PerShift(minor(it)) }
                add(combinePayrollSegments(
                    id = job.id + ":" + date + ":" + slot,
                    shiftDate = date,
                    parts = occurrences.map { PayrollSegment(it.start, it.end, it.pause.toLong(), it.breakStart) },
                    kind = type,
                    rateOverride = override,
                ))
            }
            date = date.plusDays(1)
        }
    }

    val lastMonthEnd = monthEnd.plusMonths(1).atDay(1)
    val fullPlan = work(monthStart.atDay(1).minusDays(carry), lastMonthEnd.plusDays(2), false)
    val actual = work(period.start.minusDays(carry), period.endExclusive.plusDays(2), true)
    val normals = plannedMonthlyNorms(months, fullPlan, zone)
    val settings = PayrollSettings(
        rate = config.baseRate(),
        rateVersions = config.rateHistory.map {
            SalaryRateVersion(LocalDate.parse(it.from), toRate(it.mode, it.minor, it.nightMinor, it.sideMinor))
        },
        nightWindow = NightWindow(LocalTime.parse(config.nightStart), LocalTime.parse(config.nightEnd)),
        nightPremiumPercent = BigDecimal(config.nightPercent),
        holidayMultiplier = config.holidayFactor.toBigDecimal(),
        holidays = (period.start.year..rawEnd.year).flatMap { Federal.holidays(it) }.toSet(),
        overtime = config.overtimeAfter.takeIf { it > 0 }?.let { OvertimeRule(it.toLong() * 60, config.overtimeFactor.toBigDecimal()) },
        allowancePercent = BigDecimal(config.allowancePercent),
        estimatedTaxPercent = BigDecimal(config.deductionsPercent),
        monthlyNormMinutes = normals,
        paymentDaysOfMonth = config.payDays.toSet(),
        zoneId = zone,
    )
    val adjustments = payload.changes.asSequence().filter { it.job == job.id }
        .map { PayAdjustment(LocalDate.parse(it.date), AdjustmentKind.valueOf(it.kind), it.minor, label = it.note, id = it.id) }.toList()
    return FinanceInputs(period, fullPlan, actual, settings, adjustments)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinanceScreen(p: Payload, today: LocalDate, store: Store) {
    if (p.jobs.isEmpty()) {
        EmptyContent("Здесь будет расчёт", "Создай график, а затем добавь ставку. Реальные выплаты нужно отмечать вручную.")
        return
    }

    var selected by rememberSaveable { mutableStateOf(p.jobs.first().id) }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var edit by remember { mutableStateOf(false) }
    var payEntry by remember { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var remove by remember { mutableStateOf<PayChange?>(null) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var fromText by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toString()) }
    var toText by rememberSaveable { mutableStateOf(YearMonth.from(today).atEndOfMonth().toString()) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Instant.now()
            delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
        }
    }
    val job = p.jobs.firstOrNull { it.id == selected } ?: p.jobs.first()
    val config = p.pay.firstOrNull { it.job == job.id }
    val from = if (custom) runCatching { LocalDate.parse(fromText.trim()) }.getOrNull() else month.atDay(1)
    val to = if (custom) runCatching { LocalDate.parse(toText.trim()) }.getOrNull() else month.atEndOfMonth()
    val valid = from != null && to != null && to >= from && ChronoUnit.DAYS.between(from, to) <= 366
    val inputs = remember(p, job, config, from, to) {
        if (!valid || config == null || from == null || to == null) null else
            runCatching { financeInputs(p, job, config, PayPeriod(from, to.plusDays(1))) }.getOrNull()
    }
    val report = remember(inputs, now) { inputs?.let { runCatching { it.calculate(now) }.getOrNull() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Block("График") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                p.jobs.forEach { item -> FilterChip(item.id == job.id, { selected = item.id }, { Text(item.title) }) }
            }
        }
        Block(if (custom) "Свой период" else month.ruMonth()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton({ month = month.minusMonths(1); custom = false }) { Text("Назад") }
                OutlinedButton({ month = month.plusMonths(1); custom = false }) { Text("Вперёд") }
                FilterChip(custom, { custom = !custom }, { Text("Диапазон") })
            }
            if (custom) {
                OutlinedTextField(fromText, { fromText = it }, label = { Text("С: ГГГГ-ММ-ДД") }, singleLine = true)
                OutlinedTextField(toText, { toText = it }, label = { Text("По: ГГГГ-ММ-ДД") }, singleLine = true)
                if (!valid) Text("Проверь даты: не больше 367 дней.")
            }
        }
        Block("План и факт", "Оценка по твоим настройкам. Это не расчётный листок работодателя и не налоговая консультация.") {
            if (config == null) Text("Ставка не настроена.")
            else if (report == null && valid) Text("Не удалось рассчитать: проверь настройки и интервалы смен.")
            report?.let { a ->
                Text("План, к выплате: " + rub(a.planned.netMinor), style = MaterialTheme.typography.titleMedium)
                Text("Подтверждённый факт: " + rub(a.actual.netMinor))
                Text("Прогноз: " + rub(a.forecast.netMinor))
                Text("Аванс " + rub(a.advanceMinor) + " · Выплачено " + rub(a.paidMinor))
                Text("Остаток факт: " + rub(a.remainingMinor))
                Text("Прогноз остатка: " + rub(a.forecastRemainingMinor))
                Text("План: " + a.planned.shiftCount + " смен, " + minutesRu(a.planned.workedMinutes) +
                    ". Факт: " + a.actual.shiftCount + " смен, " + minutesRu(a.actual.workedMinutes) + ".")
                Text("Ночные: " + minutesRu(a.actual.nightMinutes) + " · Сверх порога: " + minutesRu(a.actual.overtimeMinutes) + ".")
                a.issues.map { it.kind }.distinct().forEach { kind ->
                    Text(when (kind) {
                        PayrollIssueKind.MISSING_MONTHLY_NORM -> "Нет нормы рабочего времени. Смены без нормы не включены в начисление."
                        PayrollIssueKind.SIDE_NEEDS_RATE -> "Подработка без отдельной ставки не включена в начисление."
                        PayrollIssueKind.OVERLAPPING_ENTRIES -> "Некоторые смены пересекаются и рассчитаны отдельно. Проверь график."
                    }, color = MaterialTheme.colorScheme.error)
                }
                inputs?.let { prepared ->
                    val dates = generateSequence(YearMonth.from(prepared.period.start)) { it.plusMonths(1) }
                        .takeWhile { it <= YearMonth.from(prepared.period.endExclusive.minusDays(1)) }
                        .flatMap { prepared.settings.paymentDates(it).asSequence() }
                        .filter { it in prepared.period }.toList()
                    if (dates.isNotEmpty()) {
                        val fmt = DateTimeFormatter.ofPattern("d MMM", ru)
                        Text("Настроенные даты выплаты: " + dates.take(8).joinToString(", ") { fmt.format(it) } +
                            if (dates.size > 8) " и ещё " + (dates.size - 8) else "")
                    }
                }
                TextButton({ details = !details }) { Text(if (details) "Скрыть расчёт" else "Как посчитано") }
                if (details) {
                    val fact = a.actual
                    listOf("Базовая оплата" to fact.baseMinor, "Ночные" to fact.nightExtraMinor,
                        "Праздничные" to fact.holidayExtraMinor, "Переработка" to fact.overtimeExtraMinor,
                        "Процентные надбавки" to fact.percentageExtraMinor,
                        "Премии" to fact.bonusesMinor, "Удержания" to -fact.deductionsMinor,
                        "Оценка налога" to -fact.estimatedTaxMinor, "Всего начислено" to fact.grossMinor).forEach { (title, amount) ->
                        Text(title + ": " + rub(amount))
                    }
                    a.assumptions.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button({ edit = true }) { Text("Настроить ставку") }
                OutlinedButton({ payEntry = true }) { Text("Запись") }
            }
        }
        val records = p.changes.filter { record ->
            record.job == job.id && valid && from != null && to != null &&
                runCatching { LocalDate.parse(record.date) in from..to }.getOrDefault(false)
        }.sortedByDescending { it.date }
        if (records.isNotEmpty()) Block("Выплаты и корректировки") {
            records.forEach { r ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(r.date + " · " + adjustmentNames[r.kind] + " · " + rub(r.minor), Modifier.weight(1f))
                    TextButton({ remove = r }) { Text("Убрать") }
                }
            }
        }
    }

    if (edit) FinanceRateDialog(job.id, config, today, { edit = false }) { value ->
        store.update { current -> current.copy(pay = current.pay.filterNot { it.job == value.job } + value) }
        edit = false
    }
    if (payEntry) FinanceAdjustmentDialog(job.id, today, { payEntry = false }) { value ->
        store.update { current -> current.copy(changes = current.changes + value) }
        payEntry = false
    }
    remove?.let { record ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("Убрать запись?") },
            text = { Text(record.date + " · " + adjustmentNames[record.kind] + " · " + rub(record.minor)) },
            confirmButton = { TextButton({
                store.update { current -> current.copy(changes = current.changes.filterNot { it.id == record.id }) }
                remove = null
            }) { Text("Убрать") } },
            dismissButton = { TextButton({ remove = null }) { Text("Отмена") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FinanceRateDialog(job: String, config: PayConfig?, today: LocalDate, close: () -> Unit, save: (PayConfig) -> Unit) {
    val rate = remember(config, today) { config?.let { runCatching { it.at(today) }.getOrDefault(it) } }
    var mode by rememberSaveable { mutableStateOf(rate?.mode ?: "hour") }
    var amount by rememberSaveable { mutableStateOf(rate?.minor?.let(::moneyInput).orEmpty()) }
    var effective by rememberSaveable { mutableStateOf(today.toString()) }
    var nightRate by rememberSaveable { mutableStateOf(moneyInput(rate?.nightMinor ?: 0L)) }
    var sideRate by rememberSaveable { mutableStateOf(rate?.sideAmount()?.let(::moneyInput).orEmpty()) }
    var night by rememberSaveable { mutableStateOf((config?.nightPercent ?: 0).toString()) }
    var tax by rememberSaveable { mutableStateOf((config?.deductionsPercent ?: 0).toString()) }
    var nStart by rememberSaveable { mutableStateOf(config?.nightStart ?: "22:00") }
    var nEnd by rememberSaveable { mutableStateOf(config?.nightEnd ?: "06:00") }
    var holiday by rememberSaveable { mutableStateOf(config?.holidayFactor ?: "1") }
    var over by rememberSaveable { mutableStateOf((config?.overtimeAfter ?: 0).toString()) }
    var factor by rememberSaveable { mutableStateOf(config?.overtimeFactor ?: "1") }
    var allowance by rememberSaveable { mutableStateOf((config?.allowancePercent ?: 0).toString()) }
    var paydays by rememberSaveable { mutableStateOf(config?.payDays?.joinToString(",").orEmpty()) }
    var notice by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Правила расчёта") },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    mapOf("hour" to "Почасовая", "shift" to "За смену", "month" to "Оклад", "separate" to "По типу смены").forEach { (k, v) ->
                        FilterChip(mode == k, { mode = k }, { Text(v) })
                    }
                }
                OutlinedTextField(amount, { amount = it }, label = { Text(if (mode == "separate") "Дневная ставка за смену, ₽" else "Ставка, ₽") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                if (mode == "separate") {
                    OutlinedTextField(nightRate, { nightRate = it }, label = { Text("Ночная ставка за смену, ₽") }, singleLine = true)
                    OutlinedTextField(sideRate, { sideRate = it }, label = { Text("Подработка, ₽") }, supportingText = {
                        Text("Пусто: дневная ставка. 0: без оплаты.")
                    }, singleLine = true)
                }
                if (config != null) {
                    OutlinedTextField(effective, { effective = it }, label = { Text("Новая ставка с: ГГГГ-ММ-ДД") }, singleLine = true)
                    Text("Меняются только ставки с указанной даты. Остальные параметры применяются ко всем периодам.",
                        style = MaterialTheme.typography.bodySmall)
                    if (config.rateHistory.isNotEmpty()) {
                        Text("Даты изменения ставки: " + config.rateHistory.takeLast(4).joinToString(", ") { it.from },
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(night, { night = it }, label = { Text("Ночная надбавка, %") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(nStart, { nStart = it }, Modifier.weight(1f), label = { Text("Ночь с") }, singleLine = true)
                    OutlinedTextField(nEnd, { nEnd = it }, Modifier.weight(1f), label = { Text("Ночь до") }, singleLine = true)
                }
                OutlinedTextField(holiday, { holiday = it }, label = { Text("Множитель за праздник") }, singleLine = true)
                OutlinedTextField(over, { over = it }, label = { Text("Сверхурочные после, часов (0: нет)") }, singleLine = true)
                if ((over.toIntOrNull() ?: 0) > 0) {
                    OutlinedTextField(factor, { factor = it }, label = { Text("Множитель сверхурочных") }, singleLine = true)
                }
                OutlinedTextField(allowance, { allowance = it }, label = { Text("Дополнительная надбавка, %") }, singleLine = true)
                OutlinedTextField(tax, { tax = it }, label = { Text("Оценка удержания, %") }, singleLine = true)
                OutlinedTextField(paydays, { paydays = it }, label = { Text("Дни выплаты через запятую") }, singleLine = true)
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({
            runCatching {
                val days = paydays.split(',').filter { it.isNotBlank() }.map { it.trim().toInt() }.distinct()
                require(days.all { it in 1..31 })
                val h = holiday.trim().replace(',', '.').toBigDecimal()
                val f = factor.trim().replace(',', '.').toBigDecimal()
                require(h in BigDecimal.ONE..BigDecimal.TEN && f in BigDecimal.ONE..BigDecimal.TEN)
                require(over.toInt() in 0..24 && tax.toInt() in 0..100 && night.toInt() in 0..300 && allowance.toInt() in 0..300)
                val nightWindow = NightWindow(LocalTime.parse(nStart.trim()), LocalTime.parse(nEnd.trim()))
                val side = if (mode == "separate") sideRate.takeIf { it.isNotBlank() }?.let(::minor) else null
                val draft = PayConfig(job, mode, minor(amount), night.toInt(), tax.toInt(),
                    if (mode == "separate") minor(nightRate) else 0L, side ?: 0L, nightWindow.start.toString(),
                    nightWindow.end.toString(), h.toPlainString(), over.toInt(), f.toPlainString(), allowance.toInt(), days,
                    sideRateSpecified = side != null)
                config?.withDatedRate(draft, LocalDate.parse(effective.trim())) ?: draft
            }.onSuccess(save).onFailure { notice = "Проверь суммы, проценты, время ЧЧ:ММ и даты." }
        }) { Text("Сохранить") } },
        dismissButton = { TextButton(close) { Text("Отмена") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FinanceAdjustmentDialog(job: String, today: LocalDate, close: () -> Unit, save: (PayChange) -> Unit) {
    var type by rememberSaveable { mutableStateOf("PAYMENT") }
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Добавить запись") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                adjustmentNames.forEach { (k, v) -> FilterChip(type == k, { type = k }, { Text(v) }) }
            }
            OutlinedTextField(date, { date = it }, label = { Text("Дата учёта: ГГГГ-ММ-ДД") }, singleLine = true)
            OutlinedTextField(amount, { amount = it }, label = { Text("Сумма, ₽") }, singleLine = true)
            OutlinedTextField(note, { note = it }, label = { Text("Комментарий") })
            if (notice) Text("Проверь дату и сумму.", color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton({
            runCatching {
                PayChange(job = job, date = LocalDate.parse(date.trim()).toString(), kind = type, minor = minor(amount), note = note.take(200))
            }.onSuccess(save).onFailure { notice = true }
        }) { Text("Сохранить") } },
        dismissButton = { TextButton(close) { Text("Отмена") } },
    )
}
