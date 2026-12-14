package ru.kogdaotdyhaem.app.ui.schedule

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.kogdaotdyhaem.app.R
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit

private enum class CalendarViewMode(val label: Int) {
    MONTH(R.string.sc_calendar_month_view), WEEK(R.string.sc_calendar_week_view),
    LIST(R.string.sc_calendar_list_view), YEAR(R.string.sc_calendar_year_view),
}

@Composable
fun ScheduleCalendarScreen(
    today: LocalDate,
    forDate: (LocalDate) -> CalendarDayUi,
    onDayAction: (ScheduleDayCommand) -> Unit,
    modifier: Modifier = Modifier,
    initialDate: LocalDate = today,
    monthSummary: ((YearMonth) -> CalendarMonthSummary)? = null,
    schedules: List<CalendarScheduleOption> = emptyList(),
    selectedScheduleIds: Set<String> = emptySet(),
    onSchedulesSelected: ((Set<String>) -> Unit)? = null,
    availableActions: Set<ScheduleDayAction> = ScheduleDayAction.values().toSet(),
    weekStart: DayOfWeek = DayOfWeek.MONDAY,
    onCreateSchedule: (() -> Unit)? = null,
    initialDayDetails: LocalDate? = null,
) {
    var positionIso by rememberSaveable(initialDate) { mutableStateOf(initialDate.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate).toString()) }
    var modeKey by rememberSaveable { mutableStateOf(CalendarViewMode.MONTH.name) }
    val mode = CalendarViewMode.valueOf(modeKey)
    val current = LocalDate.parse(positionIso)
    val month = YearMonth.from(current)
    var selectedDayIso by rememberSaveable { mutableStateOf(initialDayDetails?.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate)?.toString()) }
    LaunchedEffect(initialDayDetails) {
        if (initialDayDetails != null) {
            val available = initialDayDetails.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate).toString()
            positionIso = available
            selectedDayIso = available
        }
    }
    var selectMonth by rememberSaveable { mutableStateOf(false) }
    var showSchedules by rememberSaveable { mutableStateOf(false) }
    var pickingRange by rememberSaveable { mutableStateOf(false) }
    var rangeFirstIso by rememberSaveable { mutableStateOf<String?>(null) }
    var rangeLastIso by rememberSaveable { mutableStateOf<String?>(null) }
    var rangeInput by rememberSaveable { mutableStateOf(false) }
    var rangeTooLong by rememberSaveable { mutableStateOf(false) }
    var showRangeActions by rememberSaveable { mutableStateOf(false) }
    val first = rangeFirstIso?.let(LocalDate::parse)
    val last = rangeLastIso?.let(LocalDate::parse)
    val range = if (first != null && last != null) calendarBookingRange(first, last) else null
    val selectedAndPresent = schedules.filter { it.id in selectedScheduleIds }
    val hasFilter = selectedAndPresent.isNotEmpty()
    val visibleSchedules = if (hasFilter) selectedAndPresent else schedules
    val filterIds = visibleSchedules.mapTo(HashSet()) { it.id }
    val getDay: (LocalDate) -> CalendarDayUi = { date ->
        val data = forDate(date)
        if (!hasFilter) data else data.copy(
            entries = data.entries.filter { it.scheduleId in filterIds },
            shiftChoices = data.shiftChoices.filter { it.scheduleId in filterIds },
            notesBySchedule = data.notesBySchedule.filterKeys { it in filterIds },
            overriddenScheduleIds = data.overriddenScheduleIds.filterTo(HashSet()) { it in filterIds },
            isOverride = if (data.overriddenScheduleIds.isEmpty()) data.isOverride else data.overriddenScheduleIds.any { it in filterIds },
            note = if (data.notesBySchedule.isEmpty()) data.note else data.notesBySchedule.entries.firstOrNull { it.key in filterIds }?.value,
            editScopesBySchedule = data.editScopesBySchedule.filterKeys { it in filterIds },
        )
    }

    fun moveWithinBounds(delta: Long): LocalDate = when (mode) {
        CalendarViewMode.MONTH, CalendarViewMode.LIST -> current.plusMonths(delta)
        CalendarViewMode.WEEK -> current.plusWeeks(delta)
        CalendarViewMode.YEAR -> current.plusYears(delta)
    }.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate)

    fun periodId(date: LocalDate): String = when (mode) {
        CalendarViewMode.MONTH, CalendarViewMode.LIST -> YearMonth.from(date).toString()
        CalendarViewMode.WEEK -> date.scheduleWeekStart(weekStart).toString()
        CalendarViewMode.YEAR -> date.year.toString()
    }

    fun canMove(delta: Long): Boolean = periodId(current) != periodId(moveWithinBounds(delta))
    fun move(delta: Long) { if (canMove(delta)) positionIso = moveWithinBounds(delta).toString() }

    fun clearRange() {
        pickingRange = false
        rangeFirstIso = null
        rangeLastIso = null
        rangeTooLong = false
    }

    fun selectDate(date: LocalDate) {
        if (!pickingRange) {
            selectedDayIso = date.toString()
        } else if (first == null || last != null) {
            rangeFirstIso = date.toString()
            rangeLastIso = null
            rangeTooLong = false
        } else if (calendarBookingRange(first, date) == null) {
            rangeTooLong = true
        } else {
            rangeLastIso = date.toString()
            rangeTooLong = false
        }
    }

    fun rangeFrom(date: LocalDate) {
        pickingRange = true
        rangeFirstIso = date.toString()
        rangeLastIso = null
        rangeTooLong = false
    }

    val rangeAvailable = visibleSchedules.isNotEmpty() &&
        listOf(ScheduleDayAction.CHANGE_SHIFT, ScheduleDayAction.ADD_VACATION, ScheduleDayAction.ADD_SICK, ScheduleDayAction.ADD_OFF).any { it in availableActions }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.sc_calendar_title),
                modifier = Modifier.weight(1f).semantics { heading() }.padding(start = 4.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
            TextButton(onClick = { positionIso = today.coerceIn(ScheduleCalendarMinDate, ScheduleCalendarMaxDate).toString() }, modifier = Modifier.testTag("calendar_today")) {
                Text(stringResource(R.string.sc_calendar_today))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            CalendarViewMode.values().forEach { v ->
                FilterChip(
                    selected = v == mode,
                    onClick = { modeKey = v.name },
                    modifier = Modifier.testTag("calendar_view_" + v.name.lowercase()),
                    label = { Text(stringResource(v.label)) },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ScGlyphButton(
                stringResource(R.string.sc_calendar_prev_char), stringResource(R.string.sc_calendar_prev), { move(-1) },
                modifier = Modifier.testTag("calendar_previous"), enabled = canMove(-1),
            )
            val periodLabel = when (mode) {
                CalendarViewMode.WEEK -> {
                    val start = current.scheduleWeekStart(weekStart)
                    stringResource(R.string.sc_calendar_range_display, start.shortScheduleDate(), start.plusDays(6).shortScheduleDate())
                }
                CalendarViewMode.YEAR -> current.year.toString()
                CalendarViewMode.LIST -> {
                    val window = calendarListWindow(month, today)
                    stringResource(R.string.sc_calendar_range_display, window.start.shortScheduleDate(), window.endInclusive.shortScheduleDate())
                }
                CalendarViewMode.MONTH -> month.scheduleMonthTitle()
            }
            TextButton(
                onClick = { selectMonth = true },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("calendar_choose_period"),
            ) { Text(periodLabel, style = MaterialTheme.typography.titleMedium) }
            ScGlyphButton(
                stringResource(R.string.sc_calendar_next_char), stringResource(R.string.sc_calendar_next), { move(1) },
                modifier = Modifier.testTag("calendar_next"), enabled = canMove(1),
            )
        }

        if (rangeAvailable || (schedules.isNotEmpty() && onSchedulesSelected != null)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (schedules.isNotEmpty() && onSchedulesSelected != null) {
                    AssistChip(
                        onClick = { showSchedules = true },
                        label = { Text(stringResource(R.string.sc_calendar_schedules_count, visibleSchedules.size)) },
                    )
                }
                if (rangeAvailable) {
                    FilterChip(
                        selected = pickingRange,
                        onClick = { if (pickingRange) clearRange() else pickingRange = true },
                        label = { Text(stringResource(R.string.sc_calendar_attempt_range)) },
                    )
                }
            }
        }
        if (pickingRange) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(
                        when {
                            rangeTooLong -> stringResource(R.string.sc_calendar_range_too_long, ScheduleCalendarMaxRangeDays)
                            range != null -> stringResource(R.string.sc_calendar_range_display, range.start.shortScheduleDate(), range.endInclusive.shortScheduleDate())
                            first != null -> stringResource(R.string.sc_calendar_range_end)
                            else -> stringResource(R.string.sc_calendar_range_start)
                        },
                        color = if (rangeTooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        TextButton(onClick = { rangeInput = true }) { Text(stringResource(R.string.sc_calendar_range_pick_dates)) }
                        if (range != null) {
                            TextButton(onClick = { showRangeActions = true }) { Text(stringResource(R.string.sc_calendar_range_apply)) }
                        }
                    }
                }
            }
        }

        Crossfade(
            targetState = current to mode,
            modifier = Modifier.weight(1f).pointerInput(current, mode) {
                var drag = 0f
                val threshold = 64.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = {
                        if (drag >= threshold) move(-1)
                        if (drag <= -threshold) move(1)
                    },
                ) { change, amount ->
                    change.consume()
                    drag += amount
                }
            },
            animationSpec = tween(180),
            label = "calendar_period",
        ) { (period, view) ->
            val displayedMonth = YearMonth.from(period)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (schedules.isEmpty() && onCreateSchedule != null) {
                    item {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(stringResource(R.string.sc_calendar_no_schedules), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = onCreateSchedule) { Text(stringResource(R.string.sc_create_schedule)) }
                            }
                        }
                    }
                }
                when (view) {
                    CalendarViewMode.MONTH -> {
                        item {
                            val days = monthCalendarDates(displayedMonth, weekStart)
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                CalendarWeekHeader(weekStart)
                                days.chunked(7).forEach { week ->
                                    CalendarCells(week, displayedMonth, today, getDay, range, first, ::selectDate, ::rangeFrom, rangeAvailable)
                                }
                            }
                        }
                        item {
                            CalendarSummary(
                                monthSummary?.invoke(displayedMonth) ?: summarizeCalendarMonth(displayedMonth, getDay),
                            )
                        }
                    }
                    CalendarViewMode.WEEK -> {
                        val beginning = period.scheduleWeekStart(weekStart)
                        val days = (0..6).map { beginning.plusDays(it.toLong()) }
                        item {
                            CalendarWeekHeader(weekStart)
                            CalendarCells(days, null, today, getDay, range, first, ::selectDate, ::rangeFrom, rangeAvailable)
                        }
                        items(days.filter { it in ScheduleCalendarMinDate..ScheduleCalendarMaxDate }, key = { it.toEpochDay() }) { date ->
                            CalendarListDay(getDay(date), today, onClick = { selectDate(date) })
                        }
                    }
                    CalendarViewMode.LIST -> {
                        val window = calendarListWindow(displayedMonth, today)
                        val days = (0L..ChronoUnit.DAYS.between(window.start, window.endInclusive)).map { window.start.plusDays(it) }
                            .map(getDay).filter { d -> d.entries.any { it.isWork } }
                        if (days.isEmpty()) item {
                            Text(stringResource(R.string.sc_calendar_no_entries), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                        items(days, key = { it.date.toEpochDay() }) { day -> CalendarListDay(day, today, onClick = { selectDate(day.date) }) }
                    }
                    CalendarViewMode.YEAR -> {
                        val year = period.year
                        val months = (1..12).map { YearMonth.of(year, it) }.chunked(3)
                        items(months, key = { it.first().monthValue }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { periodMonth ->
                                    YearOverviewMonth(
                                        periodMonth, weekStart, YearMonth.from(today) == periodMonth, getDay, Modifier.weight(1f),
                                        onClick = {
                                            positionIso = periodMonth.atDay(1).toString()
                                            modeKey = CalendarViewMode.MONTH.name
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectMonth) {
        CalendarPeriodDialog(month, onDismiss = { selectMonth = false }, onSelect = {
            positionIso = it.atDay(1).toString()
            selectMonth = false
        })
    }

    if (showSchedules && onSchedulesSelected != null) {
        CalendarSchedulesDialog(schedules, filterIds, onDismiss = { showSchedules = false }, onSelect = {
            onSchedulesSelected(it)
            showSchedules = false
        })
    }

    if (rangeInput) {
        CalendarRangeDateDialog(first ?: current, last ?: first ?: current, onDismiss = { rangeInput = false }, onSelect = { a, b ->
            rangeFirstIso = a.toString()
            rangeLastIso = b.toString()
            positionIso = a.toString()
            pickingRange = true
            rangeInput = false
            rangeTooLong = false
        })
    }

    selectedDayIso?.let(LocalDate::parse)?.let { selected ->
        ScheduleDayDetails(
            first = selected,
            last = selected,
            forDate = getDay,
            schedules = visibleSchedules,
            allSchedules = schedules,
            forConflictDate = forDate,
            availableActions = availableActions,
            onDismiss = { selectedDayIso = null },
            onDayAction = { command ->
                selectedDayIso = null
                onDayAction(command)
            },
        )
    }

    if (showRangeActions && range != null) {
        ScheduleDayDetails(
            first = range.start,
            last = range.endInclusive,
            forDate = getDay,
            schedules = visibleSchedules,
            allSchedules = schedules,
            forConflictDate = forDate,
            availableActions = availableActions,
            onDismiss = { showRangeActions = false },
            onDayAction = { command ->
                showRangeActions = false
                clearRange()
                onDayAction(command)
            },
            rangeMode = true,
        )
    }
}

@Composable
private fun CalendarWeekHeader(start: DayOfWeek) {
    Row(Modifier.fillMaxWidth()) {
        repeat(7) { index ->
            val day = start.plus(index.toLong())
            Box(Modifier.weight(1f).padding(vertical = 5.dp), contentAlignment = Alignment.Center) {
                Text(
                    day.getDisplayName(TextStyle.SHORT, ScheduleLocale).replaceFirstChar { it.titlecase(ScheduleLocale) },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CalendarCells(
    dates: List<LocalDate>,
    month: YearMonth?,
    today: LocalDate,
    day: (LocalDate) -> CalendarDayUi,
    range: ClosedRange<LocalDate>?,
    rangeStart: LocalDate?,
    onSelect: (LocalDate) -> Unit,
    onRangeStart: (LocalDate) -> Unit,
    allowRange: Boolean,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        dates.forEach { date ->
            if (date !in ScheduleCalendarMinDate..ScheduleCalendarMaxDate) {
                Box(Modifier.weight(1f).heightIn(min = 72.dp))
                return@forEach
            }
            CalendarCell(
                day = day(date),
                inMonth = month == null || YearMonth.from(date) == month,
                isToday = date == today,
                isInRange = (range != null && date in range) || date == rangeStart,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(date) },
                onLongClick = if (allowRange) { { onRangeStart(date) } } else null,
            )
        }
    }
}

@Composable
private fun CalendarCell(
    day: CalendarDayUi,
    inMonth: Boolean,
    isToday: Boolean,
    isInRange: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val note = !day.note.isNullOrBlank() || day.notesBySchedule.isNotEmpty()
    val content = buildList {
        add(day.date.longScheduleDate())
        if (isToday) add(stringResource(R.string.sc_calendar_today))
        day.entries.forEach { entry ->
            add(entry.scheduleName)
            add(entry.name)
        }
        if (note) add(stringResource(R.string.sc_calendar_notes))
        if (day.isOverride) add(stringResource(R.string.sc_calendar_modified))
        if (day.hasConflict) add(stringResource(R.string.sc_calendar_conflict))
        if (isInRange) add(stringResource(R.string.sc_calendar_in_range))
        day.holiday?.let(::add)
    }.joinToString(", ")
    val border = if (isToday) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
    val shade = when {
        isInRange -> MaterialTheme.colorScheme.tertiaryContainer
        isToday -> MaterialTheme.colorScheme.primaryContainer
        !inMonth -> MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.surface
    }
    val rangeLabel = stringResource(R.string.sc_calendar_range)
    val marks = stringResource(R.string.sc_calendar_note_short)
    val changed = stringResource(R.string.sc_calendar_modified_short)
    val conflict = stringResource(R.string.sc_calendar_conflict_short)
    val holiday = stringResource(R.string.sc_calendar_holiday_short)
    Surface(
        modifier = modifier
            .testTag("calendar_date_" + day.date)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClickLabel = rangeLabel, onLongClick = onLongClick)
            .clearAndSetSemantics {
                contentDescription = content
                selected = isInRange
                role = Role.Button
                this.onClick { onClick(); true }
                if (onLongClick != null) this.onLongClick(label = rangeLabel) { onLongClick(); true }
            },
        shape = RoundedCornerShape(8.dp),
        color = shade,
        border = border,
    ) {
        Column(
            Modifier.heightIn(min = 72.dp).padding(horizontal = 2.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                day.date.dayOfMonth.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = if (inMonth || isToday || isInRange) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            )
            val entries = day.entries.take(2)
            entries.forEach { entry ->
                ScShiftMark(entry.abbreviation, entry.tone, entry.colorArgb)
            }
            if (day.entries.size > entries.size) {
                Text("+" + (day.entries.size - entries.size), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            val flags = listOfNotNull(
                conflict.takeIf { day.hasConflict },
                marks.takeIf { note },
                changed.takeIf { day.isOverride },
                holiday.takeIf { day.holiday != null },
            )
            if (flags.isNotEmpty()) {
                Text(
                    flags.joinToString("·"), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (day.hasConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CalendarSummary(summary: CalendarMonthSummary) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(summary.shifts.toString(), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.sc_calendar_shift_count), style = MaterialTheme.typography.bodyMedium)
            }
            Column(Modifier.weight(1f)) {
                Text(scheduleHours(summary.plannedMinutes), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.sc_calendar_hours), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun CalendarListDay(day: CalendarDayUi, today: LocalDate, onClick: () -> Unit) {
    Surface(
        onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        color = if (day.date == today) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(day.date.longScheduleDate(), style = MaterialTheme.typography.titleMedium)
            day.holiday?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            if (day.entries.isEmpty()) Text(stringResource(R.string.sc_day_no_entries), style = MaterialTheme.typography.bodyMedium)
            day.entries.forEach { entry ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    ScColorDot(entry.tone, entry.colorArgb, Modifier.padding(top = 5.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                        val time = scheduleTimeRange(entry.start, entry.end, entry.endOffsetDays)
                        if (time.isNotBlank()) Text(time, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (day.hasConflict) Text(stringResource(R.string.sc_calendar_conflict), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            val note = day.note ?: day.notesBySchedule.values.firstOrNull()
            if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun YearOverviewMonth(
    month: YearMonth, start: DayOfWeek, isCurrent: Boolean,
    forDate: (LocalDate) -> CalendarDayUi, modifier: Modifier, onClick: () -> Unit,
) {
    val inMonth = (1..month.lengthOfMonth()).associateWith { forDate(month.atDay(it)) }
    val shifts = inMonth.values.sumOf { day -> day.entries.count { it.isWork } }
    val caption = scheduleQuantity(R.plurals.sc_calendar_shift_label, shifts)
    Surface(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
        color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                month.month.getDisplayName(TextStyle.FULL_STANDALONE, ScheduleLocale).replaceFirstChar { it.titlecase(ScheduleLocale) },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val cells = monthCalendarDates(month, start)
            repeat(6) { index ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(7) { item ->
                        val date = cells.getOrNull(index * 7 + item)
                        val entry = date?.takeIf { YearMonth.from(it) == month }
                            ?.let { inMonth[it.dayOfMonth]?.entries?.firstOrNull { shift -> shift.isWork }
                                ?: inMonth[it.dayOfMonth]?.entries?.firstOrNull() }
                        val color = when {
                            date == null || YearMonth.from(date) != month -> Color.Transparent
                            entry != null -> shiftPaint(entry.tone, entry.colorArgb)
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        Box(Modifier.weight(1f).heightIn(min = 4.dp).background(color, RoundedCornerShape(2.dp)))
                    }
                }
            }
            Text(caption, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CalendarPeriodDialog(month: YearMonth, onDismiss: () -> Unit, onSelect: (YearMonth) -> Unit) {
    var year by rememberSaveable { mutableStateOf(month.year.toString()) }
    var option by rememberSaveable { mutableStateOf(month.monthValue) }
    val yearValue = year.toIntOrNull()?.takeIf { it in ScheduleCalendarYears }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sc_calendar_period)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = year, onValueChange = { year = it.filter(Char::isDigit).take(4) },
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sc_calendar_year)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = yearValue == null, singleLine = true,
                )
                (1..12).chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { monthValue ->
                            FilterChip(
                                selected = option == monthValue, onClick = { option = monthValue }, modifier = Modifier.weight(1f),
                                label = { Text(YearMonth.of(2000, monthValue).month.getDisplayName(TextStyle.FULL_STANDALONE, ScheduleLocale)) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = yearValue != null, onClick = { yearValue?.let { onSelect(YearMonth.of(it, option)) } }) {
                Text(stringResource(R.string.sc_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}

@Composable
private fun CalendarSchedulesDialog(
    schedules: List<CalendarScheduleOption>,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onSelect: (Set<String>) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(ArrayList(selected)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sc_calendar_schedules)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(schedules, key = { it.id }) { option ->
                    val checked = option.id in draft
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = {
                            draft = if (it) ArrayList(draft + option.id) else ArrayList(draft - option.id)
                        }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(option.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = draft.isNotEmpty(), onClick = { onSelect(draft.toSet()) }) { Text(stringResource(R.string.sc_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}

@Composable
private fun CalendarRangeDateDialog(start: LocalDate, end: LocalDate, onDismiss: () -> Unit, onSelect: (LocalDate, LocalDate) -> Unit) {
    var startIso by rememberSaveable { mutableStateOf(start.toString()) }
    var endIso by rememberSaveable { mutableStateOf(end.toString()) }
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    val from = LocalDate.parse(startIso)
    val to = LocalDate.parse(endIso)
    val validRange = calendarBookingRange(from, to)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sc_calendar_range)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sc_calendar_range_first), style = MaterialTheme.typography.labelLarge)
                OutlinedButton(onClick = { picking = 0 }, modifier = Modifier.fillMaxWidth()) { Text(from.shortScheduleDate()) }
                Text(stringResource(R.string.sc_calendar_range_last), style = MaterialTheme.typography.labelLarge)
                OutlinedButton(onClick = { picking = 1 }, modifier = Modifier.fillMaxWidth()) { Text(to.shortScheduleDate()) }
                if (validRange == null) Text(stringResource(R.string.sc_calendar_range_too_long, ScheduleCalendarMaxRangeDays), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = validRange != null, onClick = {
                validRange?.let { onSelect(it.start, it.endInclusive) }
            }) { Text(stringResource(R.string.sc_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
    picking?.let { field ->
        ScDatePicker(if (field == 0) from else to, onDismiss = { picking = null }, onSelected = {
            if (field == 0) startIso = it.toString() else endIso = it.toString()
            picking = null
        })
    }
}

