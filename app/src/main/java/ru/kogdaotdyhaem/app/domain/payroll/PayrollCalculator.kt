package ru.kogdaotdyhaem.app.domain.payroll

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Deterministic personal-accounting estimate, not a payroll/legal calculation.
 * Call separately per work schedule; the caller owns the sources and confirms actual shifts.
 */
object PayrollCalculator {
    fun calculate(
        period: PayPeriod,
        planned: List<WorkEntry>,
        actual: List<WorkEntry>,
        settings: PayrollSettings,
        adjustments: List<PayAdjustment> = emptyList(),
        asOf: LocalDateTime = period.start.atStartOfDay(),
        asOfInstant: Instant? = null,
    ): PayrollReport {
        requireUniqueIds(planned)
        requireUniqueIds(actual)
        val adjustmentIds = adjustments.mapNotNull { it.id }
        require(adjustmentIds.toSet().size == adjustmentIds.size) { "У выплаты или удержания повторяется идентификатор." }

        val planner = Calculation(period, settings, planned)
        val datedAdjustments = adjustments.filter { it.date in period }
        val confirmed = datedAdjustments.filter { it.confirmed }
        val cutoff = asOfInstant ?: asOf.atZone(settings.zoneId).toInstant()
        val cutoffDate = cutoff.atZone(settings.zoneId).toLocalDate()
        val projected = datedAdjustments.filter { it.confirmed || it.date >= cutoffDate }
        val actualIds = actual.mapTo(mutableSetOf()) { it.id }
        val future = planned.filter {
            it.id !in actualIds && (it.elapsedEnd ?: it.end.atZone(settings.zoneId).toInstant()) > cutoff
        }

        val plan = planner.earnings(planned, datedAdjustments)
        val fact = planner.earnings(actual, confirmed)
        val forecast = planner.earnings(actual + future, projected)
        val advances = confirmed.total(AdjustmentKind.ADVANCE)
        val payments = confirmed.total(AdjustmentKind.PAYMENT)
        val received = Math.addExact(advances, payments)
        return PayrollReport(
            planned = plan,
            actual = fact,
            forecast = forecast,
            advanceMinor = advances,
            paidMinor = payments,
            remainingMinor = Math.subtractExact(fact.netMinor, received),
            forecastRemainingMinor = Math.subtractExact(forecast.netMinor, received),
            issues = planner.issues.toSet(),
            assumptions = planner.assumptions(),
        )
    }

    private fun requireUniqueIds(entries: List<WorkEntry>) {
        require(entries.map { it.id }.toSet().size == entries.size) {
            "Одна смена не должна повторяться в одном списке."
        }
    }

    private class Calculation(
        private val period: PayPeriod,
        private val settings: PayrollSettings,
        private val planned: List<WorkEntry>,
    ) {
        private val zone = settings.zoneId
        private val periodSpan = period.span(zone)
        private val history = settings.rateVersions.sortedBy { it.effectiveDate }
        val issues = linkedSetOf<PayrollIssue>()
        private val monthlyNorm = mutableMapOf<YearMonth, Long?>()
        private var usesUntimedBreak = false
        private var usesMonthlyRate = false
        private var usesInferredMonthlyNorm = false

        fun assumptions(): List<String> = buildList {
            add("Ориентировочный расчёт для личного учёта. Налог, праздничные дни и коэффициенты заданы пользователем.")
            add("Прогноз: подтверждённые смены и ещё не закончившиеся смены из плана, без прошедших неподтверждённых.")
            add("Ночные, праздничные, прочие надбавки и переработка прибавляются к базовой оплате отдельно и не перемножаются.")
            add("Округление каждого вида начислений до копейки выполняется один раз за выбранный период.")
            if (settings.estimatedTaxPercent.signum() != 0) {
                add("Расчётное удержание налога берётся со всех начислений, включая премии; прочие удержания считаются отдельно.")
            }
            if (usesUntimedBreak) add("Если время перерыва не указано, он условно вычитается с конца смены.")
            if (usesMonthlyRate) {
                add("Оклад распределяется пропорционально оплаченным минутам и норме месяца; подработка требует отдельной ставки.")
            }
            if (usesInferredMonthlyNorm) {
                add("Если отдельная норма не задана, для полного месяца берутся минуты обычных смен из плана.")
            }
            if (issues.any { it.kind == PayrollIssueKind.OVERLAPPING_ENTRIES }) {
                add("Пересекающиеся смены посчитаны отдельно. Проверьте, не внесена ли одна смена дважды.")
            }
        }

        fun earnings(entries: List<WorkEntry>, adjustments: List<PayAdjustment>): EarningsBreakdown {
            val perDay = sortedMapOf<LocalDate, Components>()
            val shifts = entries.map { entry ->
                if (entry.breakTimeEstimated || entry.breaks.isEmpty() && entry.unpaidBreakMinutes > 0) usesUntimedBreak = true
                val spans = entry.paidSpans(zone)
                RatedEntry(entry, spans, rateFor(entry))
            }
            val slices = shifts.flatMap { shift ->
                shift.spans.flatMap { span ->
                    span.intersection(periodSpan)?.splitByDate(zone).orEmpty().map { DaySlice(shift, it) }
                }
            }.sortedWith(compareBy<DaySlice> { it.day.span.start }.thenBy { it.shift.entry.id })

            var worked = 0L
            var nightWorked = 0L
            var overtimeWorked = 0L
            var day: LocalDate? = null
            var usedPaidMinutes = 0L
            var latestEnd: java.time.Instant? = null
            var latestEntry = ""
            for (slice in slices) {
                val date = slice.day.date
                val span = slice.day.span
                val minutes = span.minutes
                val night = slice.day.nightMinutes(settings.nightWindow, zone)
                if (date != day) {
                    day = date
                    usedPaidMinutes = 0
                    latestEnd = null
                    latestEntry = ""
                }
                if (latestEnd?.let { span.start < it } == true && latestEntry != slice.shift.entry.id) {
                    issues += PayrollIssue(PayrollIssueKind.OVERLAPPING_ENTRIES, slice.shift.entry.id, YearMonth.from(date))
                }
                if (latestEnd?.let { span.end > it } != false) {
                    latestEnd = span.end
                    latestEntry = slice.shift.entry.id
                }
                val overtimeRule = settings.overtime
                val nextPaid = Math.addExact(usedPaidMinutes, minutes)
                val overtime = if (overtimeRule == null) 0 else {
                    val threshold = overtimeRule.afterMinutesPerDay
                    (nextPaid - threshold).coerceAtLeast(0) - (usedPaidMinutes - threshold).coerceAtLeast(0)
                }
                usedPaidMinutes = nextPaid
                worked = Math.addExact(worked, minutes)
                nightWorked = Math.addExact(nightWorked, night)
                overtimeWorked = Math.addExact(overtimeWorked, overtime)
                if (minutes == 0L) continue

                val ratePerMinute = minuteRate(slice) ?: continue
                val base = ratePerMinute * minutes
                val sums = perDay.getOrPut(date, ::Components)
                sums.base += base
                sums.night += ratePerMinute * night * settings.nightPremiumPercent.movePointLeft(2)
                if (date in settings.holidays) {
                    sums.holiday += base * (settings.holidayMultiplier - BigDecimal.ONE)
                }
                if (overtimeRule != null) {
                    sums.overtime += ratePerMinute * overtime * (overtimeRule.multiplier - BigDecimal.ONE)
                }
                sums.allowance += base * settings.allowancePercent.movePointLeft(2)
            }

            adjustments.filter { it.kind == AdjustmentKind.BONUS }.forEach {
                perDay.getOrPut(it.date, ::Components).bonus += MoneyFraction.of(it.minor)
            }
            val totals = Components()
            var prior = LongArray(6)
            val daily = linkedMapOf<LocalDate, Long>()
            // Round cumulative components, then use their difference for each day. Thus the
            // chart and CSV reconcile to the period total even with fractional hourly rates.
            for ((date, parts) in perDay) {
                totals.add(parts)
                val current = totals.rounded()
                daily[date] = current.indices.fold(0L) { total, i ->
                    Math.addExact(total, Math.subtractExact(current[i], prior[i]))
                }
                prior = current
            }
            val gross = prior.fold(0L) { total, amount -> Math.addExact(total, amount) }
            val deductions = adjustments.total(AdjustmentKind.DEDUCTION)
            val tax = (gross.decimal() * settings.estimatedTaxPercent.movePointLeft(2)).roundMinor()
            return EarningsBreakdown(
                baseMinor = prior[0],
                nightExtraMinor = prior[1],
                holidayExtraMinor = prior[2],
                overtimeExtraMinor = prior[3],
                percentageExtraMinor = prior[4],
                bonusesMinor = prior[5],
                deductionsMinor = deductions,
                estimatedTaxMinor = tax,
                grossMinor = gross,
                netMinor = Math.subtractExact(Math.subtractExact(gross, deductions), tax),
                shiftCount = entries.count { it.shiftDate in period },
                workedMinutes = worked,
                nightMinutes = nightWorked,
                overtimeMinutes = overtimeWorked,
                dailyGrossMinor = daily,
            )
        }

        private fun rateFor(entry: WorkEntry): PayRate? {
            val rule = entry.rateOverride
                ?: history.lastOrNull { it.effectiveDate <= entry.shiftDate }?.rate
                ?: settings.rate
            val selected = when (rule) {
                is PayRate.ByShiftKind -> when (entry.kind) {
                    WorkKind.DAY -> rule.day
                    WorkKind.NIGHT -> rule.night
                    WorkKind.SIDE -> rule.side ?: rule.day
                }
                else -> rule
            }
            return selected.takeUnless { it is PayRate.Monthly && entry.kind == WorkKind.SIDE }
        }

        private fun minuteRate(slice: DaySlice): MoneyFraction? {
            val rated = slice.shift
            val month = YearMonth.from(slice.day.date)
            return when (val rate = rated.rate) {
                is PayRate.Hourly -> MoneyFraction.of(rate.minor, 60)
                is PayRate.PerShift -> MoneyFraction.of(rate.minor, rated.totalMinutes)
                is PayRate.Monthly -> {
                    usesMonthlyRate = true
                    if (rate.minor == 0L) return MoneyFraction.ZERO
                    val norm = if (monthlyNorm.containsKey(month)) monthlyNorm[month] else
                        resolveMonthlyNorm(month).also { monthlyNorm[month] = it }
                    if (norm == null) {
                        issues += PayrollIssue(PayrollIssueKind.MISSING_MONTHLY_NORM, rated.entry.id, month)
                        null
                    } else {
                        MoneyFraction.of(rate.minor, norm)
                    }
                }
                is PayRate.ByShiftKind -> error("Ожидалась ставка, выбранная по типу смены.")
                null -> {
                    issues += PayrollIssue(PayrollIssueKind.SIDE_NEEDS_RATE, rated.entry.id, month)
                    null
                }
            }
        }

        private fun resolveMonthlyNorm(month: YearMonth): Long? {
            settings.monthlyNormMinutes[month]?.let { return it }
            val monthPeriod = PayPeriod(month.atDay(1), month.plusMonths(1).atDay(1))
            if (monthPeriod.start < period.start || monthPeriod.endExclusive > period.endExclusive) return null
            val monthSpan = monthPeriod.span(zone)
            val scheduledMinutes = planned.asSequence()
                .filter { it.kind != WorkKind.SIDE }
                .flatMap { it.paidSpans(zone).asSequence() }
                .mapNotNull { it.intersection(monthSpan) }
                .sumOf { it.minutes }
            return scheduledMinutes.takeIf { it > 0 }?.also { usesInferredMonthlyNorm = true }
        }
    }

    private data class RatedEntry(val entry: WorkEntry, val spans: List<TimeSpan>, val rate: PayRate?) {
        val totalMinutes: Long = spans.sumOf { it.minutes }
    }
    private data class DaySlice(val shift: RatedEntry, val day: DaySpan)

    private class Components {
        var base = MoneyFraction.ZERO
        var night = MoneyFraction.ZERO
        var holiday = MoneyFraction.ZERO
        var overtime = MoneyFraction.ZERO
        var allowance = MoneyFraction.ZERO
        var bonus = MoneyFraction.ZERO

        fun add(other: Components) {
            base += other.base
            night += other.night
            holiday += other.holiday
            overtime += other.overtime
            allowance += other.allowance
            bonus += other.bonus
        }

        fun rounded(): LongArray = longArrayOf(
            base.roundMinor(), night.roundMinor(), holiday.roundMinor(),
            overtime.roundMinor(), allowance.roundMinor(), bonus.roundMinor(),
        )
    }

    private fun List<PayAdjustment>.total(kind: AdjustmentKind): Long = asSequence()
        .filter { it.kind == kind }.fold(0L) { sum, adjustment -> Math.addExact(sum, adjustment.minor) }
}

internal fun Long.decimal(): BigDecimal = BigDecimal.valueOf(this)
internal fun BigDecimal.roundMinor(): Long = setScale(0, RoundingMode.HALF_UP).longValueExact()
