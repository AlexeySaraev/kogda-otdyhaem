package ru.kogdaotdyhaem.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.kogdaotdyhaem.app.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val singleActions = listOf(
    ScheduleDayAction.CHANGE_SHIFT, ScheduleDayAction.SET_COMPLETED, ScheduleDayAction.ADD_WORK_INTERVAL,
    ScheduleDayAction.ADD_SIDE_JOB, ScheduleDayAction.ADD_VACATION, ScheduleDayAction.ADD_SICK, ScheduleDayAction.ADD_OFF,
    ScheduleDayAction.SAVE_NOTE, ScheduleDayAction.CHANGE_ACTUAL_TIME, ScheduleDayAction.REMINDER, ScheduleDayAction.RESET,
)
private val rangeActions = listOf(
    ScheduleDayAction.CHANGE_SHIFT, ScheduleDayAction.ADD_VACATION, ScheduleDayAction.ADD_SICK, ScheduleDayAction.ADD_OFF,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleDayDetails(
    first: LocalDate,
    last: LocalDate,
    forDate: (LocalDate) -> CalendarDayUi,
    schedules: List<CalendarScheduleOption>,
    availableActions: Set<ScheduleDayAction>,
    onDismiss: () -> Unit,
    onDayAction: (ScheduleDayCommand) -> Unit,
    rangeMode: Boolean = false,
    allSchedules: List<CalendarScheduleOption> = schedules,
    forConflictDate: (LocalDate) -> CalendarDayUi = forDate,
) {
    val day = forDate(first)
    val options = schedules.ifEmpty {
        day.entries.distinctBy { it.scheduleId }.map { CalendarScheduleOption(it.scheduleId, it.scheduleName, it.personId, it.zoneId) }
    }
    var selectedOption by rememberSaveable(first.toString()) { mutableStateOf(options.firstOrNull()?.id) }
    val option = options.firstOrNull { it.id == selectedOption } ?: options.firstOrNull()
    val scheduleId = option?.id
    val entriesOnSchedule = day.entries.filter { it.scheduleId == scheduleId }
    val work = entriesOnSchedule.filter { it.isWork && it.isPrimary }
    var selectedEntry by rememberSaveable(scheduleId) { mutableStateOf(work.firstOrNull()?.id) }
    val entry = work.firstOrNull { it.id == selectedEntry } ?: work.firstOrNull()
    val shifts = day.shiftChoices.filter { it.scheduleId == scheduleId }
    val scopes = if (rangeMode) listOf(ScheduleEditScope.THIS_DAY)
        else day.editScopesBySchedule[scheduleId]?.sortedBy { it.ordinal } ?: ScheduleEditScope.values().toList()
    val intervalZone = entry?.zoneId ?: entriesOnSchedule.firstOrNull()?.zoneId ?: option?.zoneId ?: ZoneId.systemDefault()
    val note = day.notesBySchedule[scheduleId] ?: day.note.takeIf { day.notesBySchedule.isEmpty() }
    val modified = scheduleId in day.overriddenScheduleIds || (day.overriddenScheduleIds.isEmpty() && day.isOverride)
    val actions = (if (rangeMode) rangeActions else singleActions).filter { action ->
        option != null && action in availableActions && when (action) {
            ScheduleDayAction.CHANGE_SHIFT -> shifts.isNotEmpty() && scopes.isNotEmpty()
            ScheduleDayAction.SET_COMPLETED, ScheduleDayAction.CHANGE_ACTUAL_TIME -> entry != null
            ScheduleDayAction.RESET -> modified
            else -> true
        }
    }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val requested = pending?.let(ScheduleDayAction::valueOf)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun command(
        action: ScheduleDayAction,
        shiftId: String? = null,
        scope: ScheduleEditScope = ScheduleEditScope.THIS_DAY,
        time: ScheduleDayTimeInput? = null,
        noteText: String? = null,
        done: Boolean? = null,
    ) {
        onDayAction(
            ScheduleDayCommand(
                action = action, date = first, endDate = last, scheduleId = scheduleId,
                entryId = entry?.id.takeIf { action == ScheduleDayAction.SET_COMPLETED || action == ScheduleDayAction.CHANGE_ACTUAL_TIME },
                shiftTypeId = shiftId, scope = scope, time = time, note = noteText, completed = done,
            ),
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().testTag("schedule_day_sheet"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    if (rangeMode) stringResource(R.string.sc_calendar_range_display, first.shortScheduleDate(), last.shortScheduleDate())
                    else first.longScheduleDate(),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (!rangeMode) {
                if (!day.holiday.isNullOrBlank()) {
                    item { Text(day.holiday, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                }
                if (day.entries.isEmpty()) {
                    item { Text(stringResource(R.string.sc_day_no_entries), style = MaterialTheme.typography.bodyMedium) }
                }
                items(day.entries) { active -> DayEntryCard(active) }
                if (day.hasConflict) {
                    item {
                        Text(
                            stringResource(R.string.sc_calendar_conflict), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                if (!note.isNullOrBlank()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.sc_calendar_notes), style = MaterialTheme.typography.labelLarge)
                            Text(note, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (modified) {
                    item { Text(stringResource(R.string.sc_calendar_modified), style = MaterialTheme.typography.labelMedium) }
                }
            }

            if (option != null && options.size > 1) {
                item {
                    ScSelect(
                        label = stringResource(R.string.sc_calendar_schedules), value = option.name, options = options,
                        optionLabel = { it.name },
                        onSelect = { selectedOption = it.id },
                    )
                }
            } else if (option != null && (rangeMode || day.entries.isEmpty())) {
                item { Text(option.name, style = MaterialTheme.typography.titleMedium) }
            }
            if (entry != null && work.size > 1 && !rangeMode) {
                item {
                    val currentLabel = entry.name + " " + scheduleTimeRange(entry.start, entry.end, entry.endOffsetDays)
                    ScSelect(
                        label = stringResource(R.string.sc_day_choose_entry),
                        value = currentLabel.trim(),
                        options = work,
                        optionLabel = { e -> (e.name + " " + scheduleTimeRange(e.start, e.end, e.endOffsetDays)).trim() },
                        onSelect = { selectedEntry = it.id },
                    )
                }
            }
            if (option == null && availableActions.isNotEmpty()) item {
                Text(stringResource(R.string.sc_day_no_target), style = MaterialTheme.typography.bodyMedium)
            }
            items(actions, key = { it.name }) { action ->
                val label = when {
                    action == ScheduleDayAction.SET_COMPLETED && entry?.isCompleted == true -> R.string.sc_day_uncomplete
                    action == ScheduleDayAction.SAVE_NOTE && !note.isNullOrBlank() -> R.string.sc_day_edit_note
                    else -> action.titleRes()
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("day_action_" + action.name.lowercase()),
                    onClick = {
                        when (action) {
                            ScheduleDayAction.SET_COMPLETED -> command(action, done = entry?.isCompleted != true)
                            ScheduleDayAction.ADD_VACATION, ScheduleDayAction.ADD_SICK, ScheduleDayAction.ADD_OFF, ScheduleDayAction.REMINDER -> command(action)
                            else -> pending = action.name
                        }
                    },
                ) { Text(stringResource(label)) }
            }
            item { TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sc_close)) } }
        }
    }

    when (requested) {
        ScheduleDayAction.CHANGE_SHIFT -> {
            key(scheduleId) {
                DayShiftDialog(shifts, entriesOnSchedule.firstOrNull()?.name, scopes, onDismiss = { pending = null }) { shift, scope ->
                    command(requested, shiftId = shift, scope = scope)
                }
            }
        }
        ScheduleDayAction.ADD_WORK_INTERVAL, ScheduleDayAction.ADD_SIDE_JOB, ScheduleDayAction.CHANGE_ACTUAL_TIME -> {
            val actual = requested == ScheduleDayAction.CHANGE_ACTUAL_TIME
            DayTimeDialog(
                titleId = requested.titleRes(),
                initial = entry.takeIf { actual },
                date = first,
                zone = intervalZone,
                onDismiss = { pending = null },
                conflicts = { time ->
                    if (option == null) null else calendarIntervalOverlap(
                        date = first,
                        time = time,
                        option = option.copy(zoneId = intervalZone),
                        allSchedules = allSchedules,
                        forDate = forConflictDate,
                        excludingEntry = entry?.id.takeIf { actual },
                    )
                },
                onSave = { command(requested, time = it) },
            )
        }
        ScheduleDayAction.SAVE_NOTE -> {
            DayNoteDialog(note.orEmpty(), onDismiss = { pending = null }, onSave = { command(requested, noteText = it) })
        }
        ScheduleDayAction.RESET -> {
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.sc_day_reset)) },
                text = { Text(stringResource(R.string.sc_day_reset_question)) },
                confirmButton = { TextButton(onClick = { command(requested) }) { Text(stringResource(R.string.sc_confirm)) } },
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.sc_cancel)) } },
            )
        }
        else -> Unit
    }
}

private fun ScheduleDayAction.titleRes(): Int = when (this) {
    ScheduleDayAction.CHANGE_SHIFT -> R.string.sc_day_change_shift
    ScheduleDayAction.SET_COMPLETED -> R.string.sc_day_complete
    ScheduleDayAction.ADD_WORK_INTERVAL -> R.string.sc_day_add_work
    ScheduleDayAction.ADD_SIDE_JOB -> R.string.sc_day_add_side
    ScheduleDayAction.ADD_VACATION -> R.string.sc_day_add_vacation
    ScheduleDayAction.ADD_SICK -> R.string.sc_day_add_sick
    ScheduleDayAction.ADD_OFF -> R.string.sc_day_add_off
    ScheduleDayAction.SAVE_NOTE -> R.string.sc_day_note
    ScheduleDayAction.CHANGE_ACTUAL_TIME -> R.string.sc_day_actual
    ScheduleDayAction.REMINDER -> R.string.sc_day_reminder
    ScheduleDayAction.RESET -> R.string.sc_day_reset
}

@Composable
private fun DayEntryCard(entry: CalendarEntryUi) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mark = if (entry.icon.isNullOrBlank()) entry.abbreviation else entry.icon + " " + entry.abbreviation
            ScShiftMark(mark, entry.tone, entry.colorArgb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                Text(entry.scheduleName, style = MaterialTheme.typography.bodySmall)
                val range = scheduleTimeRange(entry.start, entry.end, entry.endOffsetDays)
                if (range.isNotEmpty()) Text(range, style = MaterialTheme.typography.bodyMedium)
                if (entry.isCompleted) Text(stringResource(R.string.sc_day_completed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun DayShiftDialog(
    shifts: List<CalendarShiftChoiceUi>,
    currentName: String?,
    scopes: List<ScheduleEditScope>,
    onDismiss: () -> Unit,
    onSave: (String, ScheduleEditScope) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(shifts.firstOrNull { it.name == currentName }?.id ?: shifts.firstOrNull()?.id) }
    var scopeId by rememberSaveable { mutableStateOf(ScheduleEditScope.THIS_DAY.name) }
    val scope = ScheduleEditScope.valueOf(scopeId).takeIf { it in scopes } ?: scopes.firstOrNull() ?: ScheduleEditScope.THIS_DAY
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sc_day_change_shift)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (shifts.isEmpty()) Text(stringResource(R.string.sc_day_shift_choice_empty))
                shifts.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = selected == option.id, role = Role.RadioButton, onClick = { selected = option.id },
                        ),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == option.id, onClick = null)
                        ScColorDot(option.tone, option.colorArgb)
                        Text(option.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (scopes.size > 1) {
                    fun labelFor(value: ScheduleEditScope) = when (value) {
                        ScheduleEditScope.THIS_DAY -> R.string.sc_day_scope_this
                        ScheduleEditScope.FROM_DATE -> R.string.sc_day_scope_future
                        ScheduleEditScope.WHOLE_SCHEDULE -> R.string.sc_day_scope_all
                    }
                    ScSelect(
                        label = stringResource(R.string.sc_day_scope), value = stringResource(labelFor(scope)),
                        options = scopes, optionLabel = { stringResource(labelFor(it)) },
                        onSelect = { scopeId = it.name },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = shifts.any { it.id == selected },
                onClick = { selected?.let { onSave(it, scope) } },
            ) { Text(stringResource(R.string.sc_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}

@Composable
private fun DayTimeDialog(
    titleId: Int,
    initial: CalendarEntryUi?,
    date: LocalDate,
    zone: ZoneId,
    onDismiss: () -> Unit,
    conflicts: (ScheduleDayTimeInput) -> String?,
    onSave: (ScheduleDayTimeInput) -> Unit,
) {
    var startText by rememberSaveable { mutableStateOf(initial?.start?.scheduleTimeText() ?: "08:00") }
    var endText by rememberSaveable { mutableStateOf(initial?.end?.scheduleTimeText() ?: "20:00") }
    var offsetText by rememberSaveable { mutableStateOf((initial?.endOffsetDays ?: 0).coerceIn(0, 7).toString()) }
    var breakText by rememberSaveable { mutableStateOf((initial?.breakMinutes ?: 0).toString()) }
    var breakStartText by rememberSaveable { mutableStateOf(initial?.breakStart?.scheduleTimeText().orEmpty()) }
    var breakDayText by rememberSaveable { mutableStateOf(initial?.breakStart?.let { initial.breakStartOffsetDays.toString() }.orEmpty()) }
    var warning by rememberSaveable { mutableStateOf<String?>(null) }
    val start = parseScheduleTime(startText)
    val end = parseScheduleTime(endText)
    val offset = offsetText.toIntOrNull()?.takeIf { it in 0..7 }
    val shiftMinutes = if (start != null && end != null && offset != null) {
        scheduleDayDurationMinutes(date, start, end, offset, zone)
    } else null
    val pause = if (breakText.isBlank()) 0 else breakText.toIntOrNull()
    val breakAt = parseScheduleTime(breakStartText)
    val explicitBreakDay = breakDayText.toIntOrNull()?.takeIf { it in 0..7 }
    val validBreakFields = breakStartText.isBlank() || (breakAt != null && (breakDayText.isBlank() || explicitBreakDay != null))
    val breakDay = if (breakAt == null) 0 else explicitBreakDay ?: if (start != null && breakAt.isBefore(start)) 1 else 0
    val draft = if (start != null && end != null && offset != null && shiftMinutes != null && pause != null && validBreakFields) {
        ScheduleDayTimeInput(start, end, offset, pause, breakAt, breakDay).takeIf { scheduleDayBreakFits(date, it, zone) }
    } else null

    if (warning == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(titleId)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startText, onValueChange = { startText = it.take(5) },
                        label = { Text(stringResource(R.string.sc_shift_start)) },
                        placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = start == null,
                    )
                    OutlinedTextField(
                        value = endText, onValueChange = { endText = it.take(5) },
                        label = { Text(stringResource(R.string.sc_shift_end)) },
                        placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = end == null,
                    )
                    OutlinedTextField(
                        value = offsetText, onValueChange = { offsetText = it.filter(Char::isDigit).take(1) },
                        label = { Text(stringResource(R.string.sc_shift_end_offset)) },
                        supportingText = { Text(stringResource(R.string.sc_shift_offset_help)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = offset == null,
                    )
                    OutlinedTextField(
                        value = breakText, onValueChange = { breakText = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.sc_shift_break)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                    )
                    if (breakText.toIntOrNull()?.let { it > 0 } == true || breakStartText.isNotBlank()) {
                        OutlinedTextField(
                            value = breakStartText, onValueChange = { breakStartText = it.take(5) },
                            label = { Text(stringResource(R.string.sc_shift_break_start)) },
                            supportingText = { Text(stringResource(R.string.sc_shift_break_start_help)) },
                            placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            isError = breakStartText.isNotBlank() && breakAt == null,
                        )
                        if (breakStartText.isNotBlank()) {
                            OutlinedTextField(
                                value = breakDayText, onValueChange = { breakDayText = it.filter(Char::isDigit).take(1) },
                                label = { Text(stringResource(R.string.sc_shift_break_day)) },
                                supportingText = { Text(stringResource(R.string.sc_shift_break_day_help)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(), singleLine = true,
                                isError = breakDayText.isNotBlank() && explicitBreakDay == null,
                            )
                        }
                    }
                    if (draft == null) {
                        Text(
                            stringResource(if (shiftMinutes != null && shiftMinutes > 0) R.string.sc_break_invalid else R.string.sc_time_invalid),
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Text(
                            scheduleHours(shiftMinutes!! - draft.breakMinutes),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = draft != null, onClick = {
                    draft?.let { value ->
                        val conflict = conflicts(value)
                        if (conflict == null) onSave(value) else warning = conflict
                    }
                }) { Text(stringResource(R.string.sc_save)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
        )
    } else {
        AlertDialog(
            onDismissRequest = { warning = null },
            title = { Text(stringResource(R.string.sc_calendar_conflict_title)) },
            text = { Text(stringResource(R.string.sc_calendar_conflict_confirm, warning.orEmpty())) },
            confirmButton = { TextButton(enabled = draft != null, onClick = { draft?.let(onSave) }) { Text(stringResource(R.string.sc_save)) } },
            dismissButton = { TextButton(onClick = { warning = null }) { Text(stringResource(R.string.sc_back)) } },
        )
    }
}

@Composable
private fun DayNoteDialog(seed: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var note by rememberSaveable { mutableStateOf(seed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (seed.isEmpty()) R.string.sc_day_note else R.string.sc_day_edit_note)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = note, onValueChange = { note = it.take(500) },
                    label = { Text(stringResource(R.string.sc_calendar_notes)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3, maxLines = 7,
                )
                if (seed.isNotEmpty()) {
                    TextButton(onClick = { onSave("") }) { Text(stringResource(R.string.sc_day_delete_note)) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = note.trim() != seed && note.isNotBlank(), onClick = { onSave(note.trim()) }) {
                Text(stringResource(R.string.sc_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}


