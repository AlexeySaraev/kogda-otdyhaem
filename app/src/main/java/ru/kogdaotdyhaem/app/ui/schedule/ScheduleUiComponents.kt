package ru.kogdaotdyhaem.app.ui.schedule

import android.content.res.Configuration
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import ru.kogdaotdyhaem.app.R

internal val ScheduleLocale: Locale = Locale.forLanguageTag("ru-RU")
internal val ScheduleDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", ScheduleLocale)
internal val ScheduleDayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", ScheduleLocale)
internal val ScheduleMonthFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("LLLL yyyy", ScheduleLocale)
private val ScheduleTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", ScheduleLocale)

internal fun LocalDate.shortScheduleDate(): String = format(ScheduleDateFormat)
internal fun LocalDate.longScheduleDate(): String = format(ScheduleDayFormat).replaceFirstChar { it.titlecase(ScheduleLocale) }
internal fun YearMonth.scheduleMonthTitle(): String = format(ScheduleMonthFormat).replaceFirstChar { it.titlecase(ScheduleLocale) }
internal fun LocalTime.scheduleTimeText(): String = format(ScheduleTimeFormat)

private val ScheduleTimePattern = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")
internal fun parseScheduleTime(value: String): LocalTime? =
    ScheduleTimePattern.matchEntire(value.trim())?.destructured?.let { (h, m) -> LocalTime.of(h.toInt(), m.toInt()) }

internal fun shiftPaint(tone: ShiftTone, override: Long? = null): Color =
    override?.let { Color(it) } ?: when (tone) {
        ShiftTone.DAY -> Color(0xFF4263EB)
        ShiftTone.NIGHT -> Color(0xFF805AD5)
        ShiftTone.OFF -> Color(0xFF208361)
        ShiftTone.RECOVERY -> Color(0xFF0D9488)
        ShiftTone.VACATION -> Color(0xFFD97706)
        ShiftTone.SICK -> Color(0xFFDC2626)
        ShiftTone.SIDE_JOB -> Color(0xFFCA8A04)
        ShiftTone.TRIP -> Color(0xFF5653CF)
        ShiftTone.UNDEFINED -> Color(0xFF64748B)
        ShiftTone.CUSTOM -> Color(0xFFB32C71)
    }

@StringRes
internal fun ShiftTone.titleRes(): Int = when (this) {
    ShiftTone.DAY -> R.string.sc_tone_day
    ShiftTone.NIGHT -> R.string.sc_tone_night
    ShiftTone.OFF -> R.string.sc_tone_off
    ShiftTone.RECOVERY -> R.string.sc_tone_recovery
    ShiftTone.VACATION -> R.string.sc_tone_vacation
    ShiftTone.SICK -> R.string.sc_tone_sick
    ShiftTone.SIDE_JOB -> R.string.sc_tone_side
    ShiftTone.TRIP -> R.string.sc_tone_trip
    ShiftTone.UNDEFINED -> R.string.sc_tone_unknown
    ShiftTone.CUSTOM -> R.string.sc_tone_custom
}

@StringRes
internal fun ScheduleTemplate.titleRes(): Int = when (this) {
    ScheduleTemplate.WEEKDAYS -> R.string.sc_template_weekdays
    ScheduleTemplate.SIX_ONE -> R.string.sc_template_6_1
    ScheduleTemplate.TWO_TWO -> R.string.sc_template_2_2
    ScheduleTemplate.THREE_THREE -> R.string.sc_template_3_3
    ScheduleTemplate.FOUR_TWO -> R.string.sc_template_4_2
    ScheduleTemplate.FOUR_FOUR -> R.string.sc_template_4_4
    ScheduleTemplate.ONE_TWO -> R.string.sc_template_1_2
    ScheduleTemplate.ONE_THREE -> R.string.sc_template_1_3
    ScheduleTemplate.DAY_TWO_OFF -> R.string.sc_template_day_2_off
    ScheduleTemplate.DAY_THREE_OFF -> R.string.sc_template_day_3_off
    ScheduleTemplate.DAY_NIGHT_RECOVERY_OFF -> R.string.sc_template_day_night
    ScheduleTemplate.TWO_DAY_TWO_NIGHT_FOUR_OFF -> R.string.sc_template_2day_2night
    ScheduleTemplate.ROTATION_7_7 -> R.string.sc_template_rotation_7_7
    ScheduleTemplate.ROTATION_14_14 -> R.string.sc_template_rotation_14_14
    ScheduleTemplate.ROTATION_15_15 -> R.string.sc_template_rotation_15_15
    ScheduleTemplate.ROTATION_30_30 -> R.string.sc_template_rotation_30_30
    ScheduleTemplate.ROTATION_45_15 -> R.string.sc_template_rotation_45_15
    ScheduleTemplate.CUSTOM -> R.string.sc_template_custom
    ScheduleTemplate.MANUAL -> R.string.sc_template_manual
}

@Composable
internal fun ScColorDot(tone: ShiftTone, color: Long? = null, modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).background(shiftPaint(tone, color), CircleShape))
}

@Composable
internal fun ScShiftMark(text: String, tone: ShiftTone, color: Long? = null, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            ScColorDot(tone, color)
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ScGlyphButton(
    glyph: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.semantics { contentDescription = description }) {
        Text(glyph, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
internal fun <T> ScSelect(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = options.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(value, modifier = Modifier.weight(1f))
                    Text("▾")
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 350.dp)) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(optionLabel(option)) }, onClick = {
                        expanded = false
                        onSelect(option)
                    })
                }
            }
        }
    }
}

/** Override the calendar's language only; do not mutate the device or Activity locale. */
@Composable
private fun ScheduleRussianResources(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val base = LocalConfiguration.current
    if (base.locales[0]?.language == ScheduleLocale.language) {
        content()
    } else {
        val config = remember(base) { Configuration(base).apply { setLocale(ScheduleLocale) } }
        val localized = remember(context, config) { context.createConfigurationContext(config) }
        CompositionLocalProvider(
            LocalConfiguration provides config,
            LocalContext provides localized,
            LocalLayoutDirection provides LayoutDirection.Ltr,
        ) { content() }
    }
}

@Composable
internal fun scheduleQuantity(@PluralsRes id: Int, quantity: Int): String {
    val context = LocalContext.current
    val base = LocalConfiguration.current
    if (base.locales[0]?.language == ScheduleLocale.language) return pluralStringResource(id, quantity, quantity)
    val resources = remember(context, base) {
        context.createConfigurationContext(Configuration(base).apply { setLocale(ScheduleLocale) }).resources
    }
    return resources.getQuantityString(id, quantity, quantity)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScDatePicker(initial: LocalDate, onDismiss: () -> Unit, onSelected: (LocalDate) -> Unit) {
    ScheduleRussianResources {
        val safeInitial = initial.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate)
        val state = rememberDatePickerState(
            initialSelectedDateMillis = safeInitial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = ScheduleCalendarYears,
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        state.selectedDateMillis?.let { onSelected(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                    },
                ) { Text(stringResource(R.string.sc_confirm)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
        ) {
            DatePicker(state = state, title = null, headline = null)
        }
    }
}

@Composable
internal fun scheduleTimeRange(start: LocalTime?, end: LocalTime?, offset: Int = 0): String {
    if (start == null || end == null) return ""
    return if (offset > 0) {
        stringResource(
            R.string.sc_day_time_with_offset,
            start.scheduleTimeText(),
            end.scheduleTimeText(),
            scheduleQuantity(R.plurals.sc_day_days_offset, offset),
        )
    } else {
        stringResource(R.string.sc_day_time_range, start.scheduleTimeText(), end.scheduleTimeText())
    }
}

@Composable
internal fun scheduleHours(minutes: Long): String {
    val safe = minutes.coerceAtLeast(0)
    return when {
        safe == 0L -> stringResource(R.string.sc_calendar_hours_only, 0)
        safe < 60L -> stringResource(R.string.sc_calendar_minutes, safe)
        safe % 60L == 0L -> stringResource(R.string.sc_calendar_hours_only, safe / 60L)
        else -> stringResource(R.string.sc_calendar_hours_minutes, safe / 60L, safe % 60L)
    }
}

