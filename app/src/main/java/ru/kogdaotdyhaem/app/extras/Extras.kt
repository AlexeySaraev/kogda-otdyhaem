package ru.kogdaotdyhaem.app.extras

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import ru.kogdaotdyhaem.app.MainActivity
import ru.kogdaotdyhaem.app.R
import ru.kogdaotdyhaem.app.data.Event
import ru.kogdaotdyhaem.app.data.Job
import ru.kogdaotdyhaem.app.data.LocalDatabase
import ru.kogdaotdyhaem.app.data.Marker
import ru.kogdaotdyhaem.app.data.PayChange
import ru.kogdaotdyhaem.app.data.PayConfig
import ru.kogdaotdyhaem.app.data.Payload
import ru.kogdaotdyhaem.app.data.Person
import ru.kogdaotdyhaem.app.data.Prefs
import ru.kogdaotdyhaem.app.data.StoreJson
import ru.kogdaotdyhaem.app.data.kind
import ru.kogdaotdyhaem.app.data.occurrences
import ru.kogdaotdyhaem.app.data.on

enum class ReminderType {
    SHIFT_START, SHIFT_END, DAY_BEFORE_SHIFT, DAY_BEFORE_OFF, COMMON_DAY,
    ADVANCE, PAYDAY, CONFIRM_SHIFT, VACATION_START,
}

/** Android adapters. Call refresh after the settings/schedule transaction commits. */
object Extras {
    fun refresh(
        context: Context,
        selectedJobId: String? = null,
        reminderTypes: Set<ReminderType> = setOf(ReminderType.SHIFT_START),
        advanceDay: Int? = null,
        payday: Int? = null,
    ) {
        require(advanceDay == null || advanceDay in 1..31)
        require(payday == null || payday in 1..31)
        val app = context.applicationContext
        val editor = localPrefs(app).edit().putStringSet("types", reminderTypes.map { it.name }.toSet())
            .putInt("advance-day", advanceDay ?: 0).putInt("payday", payday ?: 0)
        if (selectedJobId != null) editor.putString("selected-job", selectedJobId)
        editor.apply()
        reschedule(app)
    }

    /** Recheck after the system clock or zone changes, without overwriting user-selected reminders. */
    internal fun reschedule(context: Context) {
        val app = context.applicationContext
        background.execute {
            buildSnapshot(app)?.let { data ->
                val work = WorkManager.getInstance(app)
                if (data.prefs.notify) {
                    work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<KogdaExtrasWorker>(15, TimeUnit.MINUTES).build())
                } else {
                    work.cancelUniqueWork(PERIODIC)
                    clearPosted(app)
                }
                ScheduleWidget.renderAll(app, data)
                if (data.prefs.notify) {
                    work.enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE,
                        OneTimeWorkRequestBuilder<KogdaExtrasWorker>().build())
                }
            }
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        WorkManager.getInstance(app).apply {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(NOW)
        }
        localPrefs(app).edit().remove("selected-job").remove("last-reminder-check")
            .remove("posted-reminders").apply()
        clearPosted(app)
        background.execute { buildSnapshot(app)?.let { ScheduleWidget.renderAll(app, it) } }
    }

    const val PERIODIC = "ru.kogdaotdyhaem.periodic-extras"
    const val NOW = "ru.kogdaotdyhaem.refresh-extras"
}

class KogdaExtrasWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val data = buildSnapshot(applicationContext) ?: return Result.retry()
        ScheduleWidget.renderAll(applicationContext, data)
        if (data.prefs.notify) deliverReminders(applicationContext, data, Instant.now())
        else clearPosted(applicationContext)
        return Result.success()
    }
}

internal val background = Executors.newSingleThreadExecutor()
internal val russian = Locale.forLanguageTag("ru-RU")
internal val shortDate = DateTimeFormatter.ofPattern("d MMM", russian)
internal val shortTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val notificationLock = Any()
private const val CHANNEL_ID = "schedule_reminders_v1"
private const val SEEN_PREFIX = "reminder:"
private val latestAllowedDelay = Duration.ofHours(6)
@Volatile private var database: LocalDatabase? = null

internal fun localPrefs(context: Context): SharedPreferences =
    context.getSharedPreferences("schedule_extras", Context.MODE_PRIVATE)

internal fun buildSnapshot(context: Context): Payload? = runCatching {
    val db = database ?: synchronized(Extras) {
        database ?: Room.databaseBuilder(context.applicationContext, LocalDatabase::class.java, "shifts.db")
            .build().also { database = it }
    }
    val rows = db.records().all()
    Payload(
        people = snapshotRows<Person>(rows, "person"),
        jobs = snapshotRows<Job>(rows, "job"),
        markers = snapshotRows<Marker>(rows, "marker"),
        events = snapshotRows<Event>(rows, "event"),
        pay = snapshotRows<PayConfig>(rows, "pay"),
        changes = snapshotRows<PayChange>(rows, "change"),
        prefs = snapshotRows<Prefs>(rows, "prefs").firstOrNull() ?: Prefs(),
    )
}.getOrNull()

private inline fun <reified T> snapshotRows(rows: List<LocalDatabase.Record>, kind: String): List<T> =
    rows.filter { it.kind == kind }.map { StoreJson.decodeFromString<T>(it.body) }

internal fun openApp(context: Context, id: Int): PendingIntent = PendingIntent.getActivity(
    context, id, Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

internal fun Job.dateAt(instant: Instant): LocalDate {
    val local = instant.atZone(ZoneId.systemDefault()).toLocalDate()
    val first = instant.atZone(ZoneId.of(on(local).zone)).toLocalDate()
    return instant.atZone(ZoneId.of(on(first).zone)).toLocalDate()
}

internal fun Job.workStarts(data: Payload, date: LocalDate): List<ru.kogdaotdyhaem.app.data.Occurrence> =
    occurrences(data, date).sortedBy { it.start.toInstant() }

internal fun Job.fullRest(data: Payload, date: LocalDate, zone: ZoneId): Boolean {
    val start = date.atStartOfDay(zone).toInstant()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant()
    if (start >= end) return false
    val area = (dateAt(start).minusDays(2)..dateAt(end.minusNanos(1)).plusDays(2)).days()
    val commute = data.prefs.commute.coerceIn(0, 1440).toLong()
    for (local in area) {
        val localZone = ZoneId.of(on(local).zone)
        val localStart = local.atStartOfDay(localZone).toInstant()
        val localEnd = local.plusDays(1).atStartOfDay(localZone).toInstant()
        if (localStart < end && localEnd > start) {
            when (kind(data, local)?.tone ?: "UNDEFINED") {
                "UNDEFINED" -> return false
                "VACATION" -> if (!data.prefs.vacationFree) return false
                "SICK" -> if (!data.prefs.sickFree) return false
                "RECOVERY" -> {
                    val after = data.prefs.recoveryAfter?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                        ?: return false
                    if (after != LocalTime.MIDNIGHT && local.atTime(after).atZone(localZone).toInstant() > start) return false
                }
            }
        }
        if (workStarts(data, local).any {
                it.start.toInstant().minusSeconds(commute * 60) < end &&
                    it.end.toInstant().plusSeconds(commute * 60) > start
            }) return false
    }
    return true
}

internal fun nearestCommonDay(data: Payload, from: LocalDate, zone: ZoneId, limit: Int = 90): LocalDate? {
    if (data.jobs.map { it.owner }.distinct().size < 2) return null
    return (0L until limit.toLong()).asSequence().map(from::plusDays)
        .firstOrNull { day -> data.jobs.all { it.fullRest(data, day, zone) } }
}

internal fun ClosedRange<LocalDate>.days(): Sequence<LocalDate> =
    generateSequence(start.takeIf { it <= endInclusive }) { it.plusDays(1).takeIf { d -> d <= endInclusive } }

internal data class Due(val key: String, val at: Instant, val title: String, val detail: String)

private fun deliverReminders(context: Context, data: Payload, now: Instant) = synchronized(notificationLock) {
    val prefs = localPrefs(context)
    val manager = context.getSystemService(NotificationManager::class.java)
    val last = prefs.getLong("last-reminder-check", -1)
    val lower = if (last > 0) Instant.ofEpochMilli(last).takeIf { it <= now }
        ?.coerceAtLeast(now.minus(latestAllowedDelay)) ?: now.minus(Duration.ofMinutes(15))
    else now.minus(Duration.ofMinutes(15))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
        !manager.areNotificationsEnabled()
    ) {
        prefs.edit().putLong("last-reminder-check", now.toEpochMilli()).apply()
        return@synchronized
    }
    manager.createNotificationChannel(NotificationChannel(
        CHANNEL_ID, context.getString(R.string.extras_channel), NotificationManager.IMPORTANCE_DEFAULT,
    ).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
    val types = prefs.getStringSet("types", setOf(ReminderType.SHIFT_START.name)).orEmpty()
    val lead = data.prefs.reminderMinutes.coerceIn(0, 10_080).toLong()
    val due = collectReminders(data, lower, now, types, lead,
        prefs.getInt("advance-day", 0), prefs.getInt("payday", 0), ZoneId.systemDefault()) { id, args ->
        context.getString(id, *args)
    }
    val previouslyPosted = prefs.getStringSet("posted-reminders", emptySet()).orEmpty()
    val cutoff = now.minus(Duration.ofDays(14)).toEpochMilli()
    val retained = previouslyPosted.filterTo(mutableSetOf()) { it.substringBefore(':').toLongOrNull()?.let { t -> t >= cutoff } == true }
    val known = retained.mapTo(mutableSetOf()) { it.substringAfter(':') }
    for (item in due.sortedBy { it.at }) {
        if (!known.add(item.key)) continue
        val public = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.extras_ic_reminder)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.extras_private_notification))
            .build()
        val id = item.key.hashCode()
        val message = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.extras_ic_reminder)
            .setContentTitle(item.title)
            .setContentText(item.detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.detail))
            .setContentIntent(openApp(context, id))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setWhen(item.at.toEpochMilli())
            .build()
        try {
            manager.notify(SEEN_PREFIX + item.key, id, message)
            retained.add(now.toEpochMilli().toString() + ":" + item.key)
        } catch (_: SecurityException) {
            break // Android permission may change between checking it and posting.
        }
    }
    prefs.edit().putLong("last-reminder-check", now.toEpochMilli())
        .putStringSet("posted-reminders", retained).commit()
}

private fun clearPosted(context: Context) = synchronized(notificationLock) {
    val manager = context.getSystemService(NotificationManager::class.java)
    for (item in manager.activeNotifications) {
        if (item.tag?.startsWith(SEEN_PREFIX) == true) manager.cancel(item.tag, item.id)
    }
}

internal fun collectReminders(
    data: Payload,
    lower: Instant,
    now: Instant,
    types: Set<String>,
    leadMinutes: Long,
    advanceDay: Int,
    payday: Int,
    zone: ZoneId,
    resources: (Int, Array<out Any>) -> String,
): List<Due> = buildList {
    fun text(id: Int, vararg args: Any) = resources(id, args)
    fun ReminderType.enabled() = name in types
    fun due(key: String, at: Instant, title: String, detail: String) {
        if (at >= lower && at <= now) add(Due(key, at, title, detail))
    }
    val localToday = now.atZone(zone).toLocalDate()
    val lead = Duration.ofMinutes(leadMinutes)
    val localTomorrow = localToday.plusDays(1)
    for (job in data.jobs) {
        val first = job.dateAt(lower).minusDays(2)
        val last = job.dateAt(now.plus(lead)).plusDays(2)
        for (day in (first..last).days()) {
            val kind = job.kind(data, day)
            val work = job.workStarts(data, day)
            val jobZone = ZoneId.of(job.on(day).zone)
            val eve = day.minusDays(1).atTime(18, 0).atZone(jobZone).toInstant()
            for (occurrence in work) {
                val detail = text(R.string.extras_shift_details, job.title,
                    shortTime.format(occurrence.start), shortTime.format(occurrence.end))
                val key = job.id + ":" + day + ":" + occurrence.start.toInstant()
                if (ReminderType.SHIFT_START.enabled()) due("start:" + key, occurrence.start.toInstant().minus(lead),
                    text(R.string.extras_start_title), detail)
                if (ReminderType.SHIFT_END.enabled()) due("end:" + key + ":" + occurrence.end.toInstant(),
                    occurrence.end.toInstant().minus(lead), text(R.string.extras_end_title), detail)
            }
            if (work.isNotEmpty() && ReminderType.DAY_BEFORE_SHIFT.enabled()) {
                due("eve:" + job.id + ":" + day, eve, text(R.string.extras_tomorrow_shift), job.title)
            }
            if (kind?.tone == "OFF" && ReminderType.DAY_BEFORE_OFF.enabled() && job.fullRest(data, day, jobZone)) {
                due("off:" + job.id + ":" + day, eve, text(R.string.extras_tomorrow_off), job.title)
            }
            if (kind?.tone == "VACATION" && ReminderType.VACATION_START.enabled() &&
                job.kind(data, day.minusDays(1))?.tone != "VACATION"
            ) {
                due("vacation:" + job.id + ":" + day, eve,
                    text(R.string.extras_tomorrow_vacation), job.title)
            }
            if (work.isNotEmpty() && ReminderType.CONFIRM_SHIFT.enabled() &&
                data.marker(job.id, day)?.let { it.completed || it.actual != null } != true
            ) {
                due("confirm:" + job.id + ":" + day, work.maxOf { it.end.toInstant() }.plusSeconds(15 * 60),
                    text(R.string.extras_confirm), job.title)
            }
        }
    }

    fun dueAtEve(day: LocalDate) = day.minusDays(1).atTime(18, 0).atZone(zone).toInstant()
    if (ReminderType.COMMON_DAY.enabled() && data.jobs.map { it.owner }.distinct().size >= 2 &&
        dueAtEve(localTomorrow) >= lower && dueAtEve(localTomorrow) <= now &&
        data.jobs.all { it.fullRest(data, localTomorrow, zone) }
    ) {
        due("common:" + localTomorrow, dueAtEve(localTomorrow), text(R.string.extras_tomorrow_common),
            text(R.string.extras_tomorrow_common_body))
    }
    fun monthReminder(type: ReminderType, desiredDay: Int, title: Int, job: Job? = null) {
        if (!type.enabled() || desiredDay !in 1..31) return
        val months = setOf(YearMonth.from(localToday), YearMonth.from(localTomorrow))
        for (month in months) {
            val target = month.atDay(desiredDay.coerceAtMost(month.lengthOfMonth()))
            val detail = job?.let { it.title + " · " + shortDate.format(target) } ?: shortDate.format(target)
            due("pay:" + type.name + ":" + (job?.id ?: "all") + ":" + target, dueAtEve(target), text(title), detail)
        }
    }
    monthReminder(ReminderType.ADVANCE, advanceDay, R.string.extras_advance)
    if (payday in 1..31) monthReminder(ReminderType.PAYDAY, payday, R.string.extras_payday)
    else if (ReminderType.PAYDAY.enabled()) for (pay in data.pay) {
        val job = data.jobs.firstOrNull { it.id == pay.job } ?: continue
        for (day in pay.payDays.distinct()) monthReminder(ReminderType.PAYDAY, day, R.string.extras_payday, job)
    }
    data.events.asSequence().filter { it.reminder }.forEach { event ->
        val day = runCatching { LocalDate.parse(event.date) }.getOrNull() ?: return@forEach
        due("event:" + event.id + ":" + day, day.atTime(8, 0).atZone(zone).toInstant(),
            text(R.string.extras_calendar_reminder), event.title)
    }
}

