package ru.kogdaotdyhaem.app.extras

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.math.BigDecimal
import java.math.BigInteger
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import ru.kogdaotdyhaem.app.R
import ru.kogdaotdyhaem.app.data.Job
import ru.kogdaotdyhaem.app.data.Kind
import ru.kogdaotdyhaem.app.data.Payload
import ru.kogdaotdyhaem.app.data.kind
import ru.kogdaotdyhaem.app.data.on

internal data class WidgetOptions(
    val jobId: String? = null,
    val theme: String = "system",
    val opacity: Int = 95,
    val showNext: Boolean = true,
    val showCommon: Boolean = true,
    val showPayments: Boolean = false,
)

internal fun widgetOptions(context: Context, id: Int): WidgetOptions {
    val p = localPrefs(context)
    val key = "widget:" + id + ":"
    return WidgetOptions(
        jobId = p.getString(key + "job", null),
        theme = p.getString(key + "theme", "system") ?: "system",
        opacity = p.getInt(key + "opacity", 95).coerceIn(65, 100),
        showNext = p.getBoolean(key + "next", true),
        showCommon = p.getBoolean(key + "common", true),
        showPayments = p.getBoolean(key + "payments", false),
    )
}

internal fun saveWidgetOptions(context: Context, id: Int, options: WidgetOptions) {
    val key = "widget:" + id + ":"
    localPrefs(context).edit().putString(key + "job", options.jobId).putString(key + "theme", options.theme)
        .putInt(key + "opacity", options.opacity).putBoolean(key + "next", options.showNext)
        .putBoolean(key + "common", options.showCommon).putBoolean(key + "payments", options.showPayments).apply()
}

class ScheduleWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED -> updateAsync(context, widgetIds(context))
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Extras.reschedule(context)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) =
        updateAsync(context, appWidgetIds)

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) = updateAsync(context, intArrayOf(appWidgetId))

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val p = localPrefs(context)
        val edit = p.edit()
        appWidgetIds.forEach { id ->
            val start = "widget:" + id + ":"
            p.all.keys.filter { it.startsWith(start) }.forEach { edit.remove(it) }
        }
        edit.apply()
    }

    private fun updateAsync(context: Context, ids: IntArray) {
        if (ids.isEmpty()) return
        val pending = goAsync()
        val app = context.applicationContext
        background.execute {
            try {
                buildSnapshot(app)?.let { data -> ids.forEach { render(app, it, data) } }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        internal fun renderAll(context: Context, data: Payload) =
            widgetIds(context).forEach { render(context, it, data) }

        internal fun render(context: Context, id: Int, data: Payload) {
            val widgetManager = AppWidgetManager.getInstance(context)
            val bounds = widgetManager.getAppWidgetOptions(id)
            val wide = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) >= 194
            val large = bounds.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= 205 && wide
            val opts = widgetOptions(context, id)
            val selected = opts.jobId ?: localPrefs(context).getString("selected-job", null)
            val job = data.jobs.firstOrNull { it.id == selected } ?: data.jobs.firstOrNull()
            val now = Instant.now()
            val actualZone = if (job != null) ZoneId.of(job.on(job.dateAt(now)).zone) else ZoneId.systemDefault()
            val today = now.atZone(actualZone).toLocalDate()
            val colors = WidgetColors(resolveDark(context, opts.theme))
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context, id))
            views.setInt(R.id.widget_background, "setColorFilter", colors.background)
            views.setInt(R.id.widget_background, "setImageAlpha", opts.opacity * 255 / 100)
            views.setTextColor(R.id.widget_title, colors.main)
            views.setTextColor(R.id.widget_date, colors.subtle)
            views.setTextColor(R.id.widget_status, colors.main)
            views.setTextColor(R.id.widget_next, colors.accent)
            views.setTextColor(R.id.widget_common, colors.accent)
            views.setTextColor(R.id.widget_payments, colors.subtle)
            views.setTextViewText(R.id.widget_title, job?.title ?: context.getString(R.string.app_name))
            views.setTextViewText(R.id.widget_date, if (large) monthWithYear.format(today) else fullDay.format(today))
            views.removeAllViews(R.id.widget_rows)
            listOf(R.id.widget_next, R.id.widget_common, R.id.widget_payments).forEach {
                views.setViewVisibility(it, View.GONE)
            }
            if (job == null) {
                views.setTextViewText(R.id.widget_status, context.getString(R.string.extras_widget_no_job))
                views.setViewVisibility(R.id.widget_status, View.VISIBLE)
                views.setViewVisibility(R.id.widget_rows, View.GONE)
                widgetManager.updateAppWidget(id, views)
                return
            }
            val live = (-2L..0L).asSequence().flatMap { job.workStarts(data, today.plusDays(it)).asSequence() }
                .firstOrNull { it.start.toInstant() <= now && now < it.end.toInstant() }
            val todayKind = live?.kind ?: job.kind(data, today)
            val statusName = todayKind?.let { it.short + " · " + it.name }
                ?: context.getString(if (live == null) R.string.extras_widget_undefined else R.string.extras_widget_shift_in_progress)
            views.setTextViewText(R.id.widget_status, statusName)
            views.setViewVisibility(R.id.widget_status, if (large) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_rows, if (wide) View.VISIBLE else View.GONE)
            if (large) addMonth(context, views, data, job, today, colors)
            else if (wide) addWeek(context, views, data, job, today, colors)
            if (opts.showNext) {
                val rest = (0L..366L).asSequence().map(today::plusDays)
                    .firstOrNull { day -> job.kind(data, day)?.tone == "OFF" &&
                        job.fullRest(data, day, ZoneId.of(job.on(day).zone)) }
                val nextShift = if (wide && !large) (0L..366L).asSequence().map(today::plusDays)
                    .flatMap { day -> job.workStarts(data, day).asSequence() }
                    .firstOrNull { it.start.toInstant() > now }?.start else null
                val restText = rest?.let {
                    val offset = ChronoUnit.DAYS.between(today, it).toInt()
                    if (offset == 0) context.getString(R.string.extras_widget_off_today)
                    else context.resources.getQuantityString(R.plurals.extras_widget_until_days, offset, offset)
                }
                val shiftText = nextShift?.let { context.getString(R.string.extras_widget_next_shift,
                    shortDate.format(it), shortTime.format(it)) }
                val visible = listOfNotNull(shiftText, restText).joinToString(" · ")
                if (visible.isNotEmpty()) {
                    views.setViewVisibility(R.id.widget_next, View.VISIBLE)
                    views.setTextViewText(R.id.widget_next, visible)
                }
            }
            if (large && opts.showCommon) {
                nearestCommonDay(data, today, actualZone)?.let { common ->
                    views.setViewVisibility(R.id.widget_common, View.VISIBLE)
                    views.setTextViewText(R.id.widget_common, context.getString(R.string.extras_widget_common, shortDate.format(common)))
                }
            }
            if (opts.showPayments && wide) {
                val thisMonth = YearMonth.from(today).toString() + "-"
                val paid = data.changes.asSequence().filter {
                    it.job == job.id && it.date.startsWith(thisMonth) &&
                        (it.kind == "PAYMENT" || it.kind == "ADVANCE")
                }.map { BigInteger.valueOf(it.minor) }.fold(BigInteger.ZERO, BigInteger::add)
                val display = NumberFormat.getCurrencyInstance(russian).format(BigDecimal(paid, 2))
                views.setViewVisibility(R.id.widget_payments, View.VISIBLE)
                views.setTextViewText(R.id.widget_payments, context.getString(R.string.extras_widget_paid, display))
            }
            widgetManager.updateAppWidget(id, views)
        }
    }
}

private fun widgetIds(context: Context): IntArray = AppWidgetManager.getInstance(context)
    .getAppWidgetIds(ComponentName(context, ScheduleWidget::class.java))

private val fullDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", russian)
private val monthWithYear = DateTimeFormatter.ofPattern("LLLL yyyy", russian)

private fun resolveDark(context: Context, theme: String): Boolean = when (theme) {
    "dark" -> true
    "light" -> false
    else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}

private class WidgetColors(private val dark: Boolean) {
    val background = if (dark) 0xff132821.toInt() else 0xfff1fbf6.toInt()
    val main = if (dark) 0xffe6f5ee.toInt() else 0xff142e25.toInt()
    val subtle = if (dark) 0xff9fbaa9.toInt() else 0xff46675a.toInt()
    val accent = if (dark) 0xffa4efcd.toInt() else 0xff126249.toInt()
    val today = if (dark) 0xff26493a.toInt() else 0xffd0eedf.toInt()
    fun shift(kind: Kind?): Int = when (kind?.tone) {
        "DAY" -> if (dark) 0xff9bd1ff.toInt() else 0xff17558a.toInt()
        "NIGHT" -> if (dark) 0xffd7bcff.toInt() else 0xff5b308a.toInt()
        "OFF" -> accent
        "RECOVERY" -> if (dark) 0xffa8f2ed.toInt() else 0xff065956.toInt()
        "VACATION" -> if (dark) 0xffffcc83.toInt() else 0xff874705.toInt()
        "SICK" -> if (dark) 0xffffb0b0.toInt() else 0xff922525.toInt()
        "SIDE_JOB" -> if (dark) 0xffe8dd94.toInt() else 0xff615408.toInt()
        "TRIP", "CUSTOM" -> if (dark) 0xffbdc8ff.toInt() else 0xff364583.toInt()
        else -> subtle
    }
}

private fun addMonth(context: Context, views: RemoteViews, data: Payload, job: Job, today: LocalDate, colors: WidgetColors) {
    val first = today.withDayOfMonth(1)
    val weekdays = if (data.prefs.monday) DayOfWeek.values().toList()
        else listOf(DayOfWeek.SUNDAY) + DayOfWeek.values().take(6)
    val head = row(context)
    for (day in weekdays) {
        head.addView(R.id.widget_row, cell(context, day.getDisplayName(TextStyle.SHORT, russian), null, colors, null))
    }
    views.addView(R.id.widget_rows, head)
    val offset = weekdays.indexOf(first.dayOfWeek).toLong()
    val month = YearMonth.from(today)
    for (gridRow in 0 until ((offset + month.lengthOfMonth() + 6) / 7).toInt()) {
        val row = row(context)
        for (i in 0..6) {
            val date = first.plusDays((gridRow * 7 + i) - offset)
            val belongs = YearMonth.from(date) == month
            val kind = if (belongs) job.kind(data, date) else null
            row.addView(R.id.widget_row, cell(context, if (belongs) date.dayOfMonth.toString() else "",
                kind, colors, if (belongs) date else null, date == today))
        }
        views.addView(R.id.widget_rows, row)
    }
}

private fun addWeek(context: Context, views: RemoteViews, data: Payload, job: Job, today: LocalDate, colors: WidgetColors) {
    val line = row(context)
    for (offset in 0L..6L) {
        val date = today.plusDays(offset)
        val kind = job.kind(data, date)
        line.addView(R.id.widget_row, cell(context, date.dayOfMonth.toString(), kind, colors, date, offset == 0L))
    }
    views.addView(R.id.widget_rows, line)
}

private fun row(context: Context) = RemoteViews(context.packageName, R.layout.widget_schedule_row)

private fun cell(
    context: Context, title: String, kind: Kind?, colors: WidgetColors, date: LocalDate?, today: Boolean = false,
): RemoteViews = RemoteViews(context.packageName, R.layout.widget_schedule_cell).apply {
    setTextViewText(R.id.widget_cell_title, title)
    setTextColor(R.id.widget_cell_title, if (today) colors.accent else colors.main)
    setTextViewText(R.id.widget_cell_code, if (date == null) "" else kind?.short?.take(4) ?: "·")
    setTextColor(R.id.widget_cell_code, colors.shift(kind))
    setInt(R.id.widget_cell, "setBackgroundColor", if (today) colors.today else Color.TRANSPARENT)
    if (date != null) setContentDescription(R.id.widget_cell,
        context.getString(R.string.extras_widget_cell_access, fullDay.format(date),
            kind?.name ?: context.getString(R.string.extras_widget_undefined)))
}

