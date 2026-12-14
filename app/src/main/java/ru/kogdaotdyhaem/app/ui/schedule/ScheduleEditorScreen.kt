package ru.kogdaotdyhaem.app.ui.schedule

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import ru.kogdaotdyhaem.app.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.UUID

private const val MaxCycleDays = 730
private const val MaxTypes = 100

private data class StartDayData(
    val date: LocalDate,
    val indexText: String,
    val zoneText: String,
)

@Composable
fun ScheduleEditorScreen(
    profiles: List<ScheduleProfileOption>,
    onSave: (ScheduleEditorInput) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onCreateProfile: ((String) -> Unit)? = null,
    initial: ScheduleEditorInput? = null,
    error: String? = null,
    busy: Boolean = false,
) {
    val defaults = defaultShiftTypes()
    var name by rememberSaveable(initial?.name) { mutableStateOf(initial?.name.orEmpty()) }
    var personId by rememberSaveable(initial?.personId) { mutableStateOf(initial?.personId ?: profiles.firstOrNull()?.id.orEmpty()) }
    var pendingProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var existingProfileIds by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var templateKey by rememberSaveable(initial?.template?.name) { mutableStateOf((initial?.template ?: ScheduleTemplate.TWO_TWO).name) }
    val template = ScheduleTemplate.valueOf(templateKey)
    var customCycle by rememberSaveable {
        mutableStateOf(ArrayList(initial?.cycle?.takeIf { initial.template == ScheduleTemplate.CUSTOM } ?: ScheduleTemplate.CUSTOM.cycle))
    }
    val cycle = when {
        template == ScheduleTemplate.CUSTOM -> customCycle
        template == initial?.template -> initial.cycle
        else -> template.cycle
    }
    var dateIso by rememberSaveable(initial?.anchorDate?.toString()) { mutableStateOf((initial?.anchorDate ?: LocalDate.now()).toString()) }
    val date = LocalDate.parse(dateIso)
    var indexText by rememberSaveable(initial?.anchorIndex) { mutableStateOf(((initial?.anchorIndex ?: 0) + 1).toString()) }
    var zoneText by rememberSaveable(initial?.zoneId?.id) { mutableStateOf((initial?.zoneId ?: ZoneId.systemDefault()).id) }
    val zone = remember(zoneText) { runCatching { ZoneId.of(zoneText.trim()) }.getOrNull() }
    val index = if (template == ScheduleTemplate.WEEKDAYS || template == ScheduleTemplate.MANUAL) 0 else indexText.toIntOrNull()?.minus(1)
    var typesJson by rememberSaveable { mutableStateOf(encodeTypes(initial?.shifts.orEmpty())) }
    val customTypes = remember(typesJson) { decodeTypes(typesJson) }
    val shifts = (customTypes + defaults).distinctBy { it.id }
    val shiftById = shifts.associateBy { it.id }
    var step by rememberSaveable { mutableIntStateOf(0) }
    var addingProfile by rememberSaveable { mutableStateOf(false) }
    var editingTypeId by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingCycleIndex by rememberSaveable { mutableIntStateOf(Int.MIN_VALUE) }
    var pickDate by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(profiles, pendingProfile) {
        val newProfile = pendingProfile?.let { label -> newlyCreatedScheduleProfile(profiles, label, existingProfileIds) }
        if (newProfile != null) {
            personId = newProfile.id
            pendingProfile = null
            existingProfileIds = arrayListOf()
        } else if (profiles.none { it.id == personId }) {
            personId = profiles.firstOrNull()?.id.orEmpty()
        }
    }

    val steps = if (template == ScheduleTemplate.CUSTOM) listOf(0, 1, 2, 3, 4) else listOf(0, 1, 3, 4)
    val pageIndex = steps.indexOf(step).coerceAtLeast(0)
    val validDate = zone != null && if (template == ScheduleTemplate.WEEKDAYS || template == ScheduleTemplate.MANUAL) {
        true
    } else {
        index != null && index in cycle.indices
    }
    val customTypesCount = shifts.count { it.id.startsWith("custom-") }
    val typesUsed = if (template == ScheduleTemplate.WEEKDAYS) {
        (initial?.workWeek?.takeIf { initial.template == template }?.values.orEmpty() + template.cycle).toSet()
    } else cycle.toSet()

    fun input(): ScheduleEditorInput? {
        if (name.isBlank() || personId.isBlank() || !validDate || index == null) return null
        if (template != ScheduleTemplate.MANUAL && cycle.isEmpty()) return null
        if (!cycle.all(shiftById::containsKey)) return null
        val base = ScheduleEditorInput(name.trim(), personId, template, date, index, zone, cycle, shifts)
        return if (template == ScheduleTemplate.WEEKDAYS && initial?.template == template && initial.workWeek.isNotEmpty()) {
            base.copy(workWeek = initial.workWeek)
        } else base
    }
    val draft = input()

    fun goBack() {
        if (pageIndex == 0) onBack() else step = steps[pageIndex - 1]
    }
    BackHandler(enabled = pageIndex > 0) { goBack() }

    Column(
        modifier = modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ScGlyphButton(stringResource(R.string.sc_calendar_prev_char), stringResource(R.string.sc_back), ::goBack)
            Text(
                stringResource(if (initial == null) R.string.sc_create_schedule else R.string.sc_edit_schedule),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Text(stringResource(R.string.sc_editor_step, pageIndex + 1, steps.size), style = MaterialTheme.typography.labelLarge)
        LinearProgressIndicator(progress = { (pageIndex + 1f) / steps.size }, modifier = Modifier.fillMaxWidth())
        key(step) {
            LazyColumn(
                modifier = Modifier.weight(1f).testTag("schedule_editor_step_" + step),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (step) {
                    0 -> {
                        item { EditorHeading(R.string.sc_editor_profile, R.string.sc_editor_profile_help) }
                        item {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(100) },
                                modifier = Modifier.fillMaxWidth().testTag("schedule_name"),
                                label = { Text(stringResource(R.string.sc_name_label)) },
                                placeholder = { Text(stringResource(R.string.sc_name_hint)) },
                                singleLine = true,
                            )
                        }
                        item {
                            ScSelect(
                                label = stringResource(R.string.sc_profile_label),
                                value = profiles.firstOrNull { it.id == personId }?.name ?: stringResource(R.string.sc_profile_empty),
                                options = profiles,
                                optionLabel = { it.name },
                                onSelect = { personId = it.id },
                            )
                        }
                        if (onCreateProfile != null) {
                            item { TextButton(onClick = { addingProfile = true }) { Text(stringResource(R.string.sc_profile_create)) } }
                        }
                    }
                    1 -> {
                        item { EditorHeading(R.string.sc_template_title, R.string.sc_template_help) }
                        itemsIndexed(ScheduleTemplate.values().toList(), key = { _, value -> value.name }) { _, choice ->
                            TemplateRow(choice, choice == template, shiftById) {
                                if (template != choice) {
                                    templateKey = choice.name
                                    indexText = "1"
                                }
                            }
                        }
                    }
                    2 -> {
                        item { EditorHeading(R.string.sc_cycle_title, R.string.sc_cycle_help) }
                        item {
                            Text(stringResource(R.string.sc_cycle_length, customCycle.size), style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(onClick = { choosingCycleIndex = -1 }, enabled = customCycle.size < MaxCycleDays) {
                                    Text(stringResource(R.string.sc_cycle_add))
                                }
                                TextButton(
                                    onClick = { customCycle = ArrayList(customCycle + customCycle) },
                                    enabled = customCycle.isNotEmpty() && customCycle.size * 2 <= MaxCycleDays,
                                ) { Text(stringResource(R.string.sc_cycle_repeat)) }
                            }
                            if (customTypesCount < MaxTypes) {
                                TextButton(onClick = { editingTypeId = "" }) { Text(stringResource(R.string.sc_add_type)) }
                            }
                            if (customCycle.isEmpty()) {
                                Text(stringResource(R.string.sc_cycle_empty), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        itemsIndexed(customCycle) { idx, id ->
                            val current = shiftById[id]
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { choosingCycleIndex = idx }.padding(vertical = 8.dp)) {
                                    Text((idx + 1).toString(), style = MaterialTheme.typography.labelSmall)
                                    Text(current?.name ?: stringResource(R.string.sc_tone_unknown), style = MaterialTheme.typography.bodyMedium)
                                }
                                ScGlyphButton(
                                    stringResource(R.string.sc_calendar_up_char), stringResource(R.string.sc_cycle_up, idx + 1),
                                    onClick = { customCycle = customCycle.reordered(idx, idx - 1) }, enabled = idx > 0,
                                )
                                ScGlyphButton(
                                    stringResource(R.string.sc_calendar_down_char), stringResource(R.string.sc_cycle_down, idx + 1),
                                    onClick = { customCycle = customCycle.reordered(idx, idx + 1) }, enabled = idx < customCycle.lastIndex,
                                )
                                ScGlyphButton(
                                    stringResource(R.string.sc_calendar_remove_char), stringResource(R.string.sc_cycle_remove, idx + 1),
                                    onClick = { customCycle = ArrayList(customCycle).apply { removeAt(idx) } },
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                    3 -> {
                        item { EditorHeading(R.string.sc_anchor_title, R.string.sc_anchor_help) }
                        item {
                            Column {
                                Text(stringResource(R.string.sc_anchor_date), style = MaterialTheme.typography.labelLarge)
                                OutlinedButton(
                                    onClick = { pickDate = true },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("schedule_anchor_date"),
                                ) { Text(date.shortScheduleDate()) }
                            }
                        }
                        if (template !in listOf(ScheduleTemplate.WEEKDAYS, ScheduleTemplate.MANUAL)) {
                            item {
                                OutlinedTextField(
                                    value = indexText,
                                    onValueChange = { indexText = it.filter(Char::isDigit).take(4) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.sc_anchor_position)) },
                                    supportingText = {
                                        val active = index?.let { cycle.getOrNull(it) }?.let(shiftById::get)
                                        Text(
                                            if (active == null) stringResource(R.string.sc_anchor_position_help, cycle.size)
                                            else stringResource(R.string.sc_anchor_position_value, active.name)
                                        )
                                    },
                                    isError = index == null || index !in cycle.indices,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                )
                            }
                        }
                        if (template == ScheduleTemplate.WEEKDAYS || template == ScheduleTemplate.MANUAL) {
                            item {
                                Text(
                                    stringResource(
                                        if (template == ScheduleTemplate.WEEKDAYS) R.string.sc_weekdays_description else R.string.sc_manual_description,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        item {
                            EditorZoneField(
                                state = StartDayData(date, indexText, zoneText),
                                zoneValid = zone != null,
                                onZone = { zoneText = it },
                            )
                        }
                        if (draft != null) {
                            item { TwoWeekPreview(draft, shiftById) }
                        }
                    }
                    4 -> {
                        item { EditorHeading(R.string.sc_shift_setup, R.string.sc_shift_setup_help) }
                        val sorted = shifts.sortedByDescending { it.id in typesUsed }
                        itemsIndexed(sorted, key = { _, value -> value.id }) { _, shift ->
                            ShiftTypeRow(shift) { editingTypeId = shift.id }
                        }
                        if (customTypesCount < MaxTypes) {
                            item { TextButton(onClick = { editingTypeId = "" }) { Text(stringResource(R.string.sc_add_shift_type)) } }
                        }
                        if (draft != null) {
                            item { TwoWeekPreview(draft, shiftById) }
                        }
                        if (draft == null) {
                            item {
                                Text(
                                    stringResource(if (personId.isBlank()) R.string.sc_editor_unavailable else R.string.sc_type_missing),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!error.isNullOrBlank()) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        val allowed = when (step) {
            0 -> name.isNotBlank() && personId.isNotBlank()
            2 -> customCycle.isNotEmpty()
            3 -> validDate
            4 -> draft != null
            else -> true
        }
        Button(
            enabled = allowed && !busy,
            onClick = {
                if (step == 4) draft?.let(onSave)
                else {
                    val destination = steps.getOrNull(pageIndex + 1)
                    if (destination != null) step = destination
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("schedule_editor_next"),
        ) {
            Text(stringResource(if (step == 4) R.string.sc_save_schedule else R.string.sc_next))
        }
    }

    if (addingProfile && onCreateProfile != null) {
        var profileName by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingProfile = false },
            title = { Text(stringResource(R.string.sc_profile_create)) },
            text = {
                OutlinedTextField(
                    value = profileName, onValueChange = { profileName = it.take(60) },
                    label = { Text(stringResource(R.string.sc_profile_name)) }, singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = profileName.isNotBlank(), onClick = {
                    existingProfileIds = ArrayList(profiles.map { it.id })
                    pendingProfile = profileName.trim()
                    onCreateProfile(profileName.trim())
                    addingProfile = false
                }) { Text(stringResource(R.string.sc_add)) }
            },
            dismissButton = { TextButton(onClick = { addingProfile = false }) { Text(stringResource(R.string.sc_cancel)) } },
        )
    }

    if (pickDate) {
        ScDatePicker(date, onDismiss = { pickDate = false }, onSelected = {
            dateIso = it.toString()
            pickDate = false
        })
    }

    if (choosingCycleIndex != Int.MIN_VALUE) {
        CycleChooseDialog(shifts, onDismiss = { choosingCycleIndex = Int.MIN_VALUE }, onSelect = { selected ->
            customCycle = ArrayList(customCycle).apply {
                when {
                    choosingCycleIndex < 0 && size < MaxCycleDays -> add(selected)
                    choosingCycleIndex in indices -> this[choosingCycleIndex] = selected
                }
            }
            choosingCycleIndex = Int.MIN_VALUE
        })
    }

    editingTypeId?.let { id ->
        key(id) {
            ShiftTypeDialog(
                current = shiftById[id],
                onDismiss = { editingTypeId = null },
                onSave = { updated ->
                    typesJson = encodeTypes(customTypes.filterNot { it.id == updated.id } + updated)
                    if (id.isEmpty() && step == 2 && customCycle.size < MaxCycleDays) customCycle = ArrayList(customCycle + updated.id)
                    editingTypeId = null
                },
            )
        }
    }
}

private fun List<String>.reordered(from: Int, to: Int): ArrayList<String> = ArrayList(this).apply {
    if (from in indices && to in indices) add(to, removeAt(from))
}

@Composable
private fun EditorHeading(titleId: Int, descId: Int) {
    Column(Modifier.padding(top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(titleId), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(stringResource(descId), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TemplateRow(choice: ScheduleTemplate, selected: Boolean, shifts: Map<String, ShiftEditorItem>, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(choice.titleRes()), style = MaterialTheme.typography.titleSmall)
                if (choice == ScheduleTemplate.MANUAL) {
                    Text(stringResource(R.string.sc_manual_description), style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        val cycle = choice.cycle
                        val display = if (cycle.size > 9) cycle.take(4) + cycle.takeLast(4) else cycle
                        display.forEachIndexed { index, id ->
                            if (cycle.size > 9 && index == 4) Text("…", style = MaterialTheme.typography.labelSmall)
                            val shift = shifts[id]
                            if (shift != null) ScShiftMark(shift.abbreviation, shift.tone, shift.colorArgb)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShiftTypeRow(shift: ShiftEditorItem, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScShiftMark(shift.abbreviation, shift.tone, shift.colorArgb)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(shift.name, style = MaterialTheme.typography.titleSmall)
                val hours = scheduleTimeRange(shift.start, shift.end, shift.endOffsetDays)
                if (hours.isNotEmpty()) Text(hours, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.sc_calendar_next_char), style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun CycleChooseDialog(shifts: List<ShiftEditorItem>, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sc_cycle_add)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 370.dp)) {
                itemsIndexed(shifts, key = { _, shift -> shift.id }) { _, shift ->
                    ShiftTypeRow(shift) { onSelect(shift.id) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}

@Composable
private fun EditorZoneField(state: StartDayData, zoneValid: Boolean, onZone: (String) -> Unit) {
    val recommended = remember {
        listOf(
            ZoneId.systemDefault().id, "Europe/Moscow", "Europe/Kaliningrad", "Europe/Samara", "Asia/Yekaterinburg",
            "Asia/Omsk", "Asia/Novosibirsk", "Asia/Krasnoyarsk", "Asia/Irkutsk", "Asia/Yakutsk", "Asia/Vladivostok", "Asia/Magadan",
            "Asia/Kamchatka",
        ).distinct()
    }
    OutlinedTextField(
        value = state.zoneText,
        onValueChange = { onZone(it.take(80)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.sc_timezone)) },
        placeholder = { Text(stringResource(R.string.sc_timezone_hint)) },
        singleLine = true,
        isError = !zoneValid,
        supportingText = if (zoneValid) null else ({ Text(stringResource(R.string.sc_timezone_error)) }),
    )
    val matches = if (zoneValid || state.zoneText.isBlank()) {
        recommended
    } else {
        remember(state.zoneText) {
            ZoneId.getAvailableZoneIds().asSequence().filter { it.contains(state.zoneText, ignoreCase = true) }.sorted().take(12).toList()
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        matches.forEach { option ->
            FilterChip(selected = state.zoneText == option, onClick = { onZone(option) }, label = { Text(option) })
        }
    }
}

@Composable
private fun TwoWeekPreview(input: ScheduleEditorInput, byId: Map<String, ShiftEditorItem>) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sc_preview_from_date), style = MaterialTheme.typography.titleSmall)
            repeat(2) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(7) { col ->
                        val date = input.anchorDate.plusDays((row * 7 + col).toLong())
                        val type = byId[input.previewShiftId(date)]
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, ScheduleLocale), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            Text(date.dayOfMonth.toString(), fontWeight = FontWeight.SemiBold)
                            if (type != null) ScShiftMark(type.abbreviation, type.tone, type.colorArgb)
                            else Text("·", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShiftTypeDialog(current: ShiftEditorItem?, onDismiss: () -> Unit, onSave: (ShiftEditorItem) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current?.name.orEmpty()) }
    var abbrev by rememberSaveable { mutableStateOf(current?.abbreviation.orEmpty()) }
    var toneKey by rememberSaveable { mutableStateOf((current?.tone ?: ShiftTone.CUSTOM).name) }
    val tone = ShiftTone.valueOf(toneKey)
    var startText by rememberSaveable { mutableStateOf(current?.start?.scheduleTimeText() ?: "08:00") }
    var endText by rememberSaveable { mutableStateOf(current?.end?.scheduleTimeText() ?: "20:00") }
    var offsetText by rememberSaveable { mutableStateOf((current?.endOffsetDays ?: 0).toString()) }
    var breakText by rememberSaveable { mutableStateOf((current?.breakMinutes ?: 0).toString()) }
    var breakStartText by rememberSaveable { mutableStateOf(current?.breakStart?.scheduleTimeText().orEmpty()) }
    var breakDayText by rememberSaveable { mutableStateOf(current?.breakStartOffsetDays?.toString().orEmpty()) }
    var rateText by rememberSaveable { mutableStateOf(current?.rateRubles?.toPlainString()?.replace('.', ',').orEmpty()) }
    var colorArgb by rememberSaveable { mutableStateOf(current?.colorArgb) }
    var icon by rememberSaveable { mutableStateOf(current?.icon) }

    val start = parseScheduleTime(startText)
    val end = parseScheduleTime(endText)
    val offset = offsetText.toIntOrNull()?.takeIf { it in 0..7 }
    val pause = if (breakText.isBlank()) 0 else breakText.toIntOrNull()
    val breakAt = parseScheduleTime(breakStartText)
    val rate = rateText.trim().replace(',', '.').takeUnless { it.isBlank() }?.toBigDecimalOrNull()
    val validRate = rateText.isBlank() || (rate != null && rate.signum() >= 0 && rate.scale() <= 2 && rate.precision() <= 12)
    val length = if (start != null && end != null && offset != null) (end.toSecondOfDay() - start.toSecondOfDay()) / 60 + offset * 1_440 else null
    val explicitBreakDay = breakDayText.toIntOrNull()?.takeIf { it in 0..7 }
    val pauseStartsAt = if (breakAt != null && start != null) {
        val relativeSeconds = breakAt.toSecondOfDay() - start.toSecondOfDay()
        if (explicitBreakDay != null) relativeSeconds / 60 + explicitBreakDay * 1_440
        else Math.floorMod(relativeSeconds, 86_400) / 60
    } else null
    val validBreak = pause != null && pause >= 0 && length != null && pause < length &&
        (breakStartText.isBlank() || ((breakDayText.isBlank() || explicitBreakDay != null) &&
            pauseStartsAt != null && pauseStartsAt >= 0 && pause > 0 && pauseStartsAt + pause <= length))
    val valid = name.isNotBlank() && abbrev.isNotBlank() && (!tone.isWork || (length != null && length > 0 && validBreak && validRate))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (current == null) R.string.sc_add_shift_type else R.string.sc_editor_edit_type)) },
        text = {
            Column(
                Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(60) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.sc_shift_name)) }, singleLine = true,
                )
                OutlinedTextField(
                    value = abbrev, onValueChange = { abbrev = it.take(4) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.sc_shift_abbreviation)) }, singleLine = true,
                    supportingText = { Text(stringResource(R.string.sc_shift_abbreviation_help)) },
                )
                ScSelect(
                    label = stringResource(R.string.sc_shift_tone), value = stringResource(tone.titleRes()),
                    options = ShiftTone.values().toList(), optionLabel = { stringResource(it.titleRes()) },
                    onSelect = { toneKey = it.name },
                )
                if (tone.isWork) {
                    OutlinedTextField(
                        value = startText, onValueChange = { startText = it.take(5) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_start)) }, placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                        singleLine = true, isError = start == null,
                    )
                    OutlinedTextField(
                        value = endText, onValueChange = { endText = it.take(5) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_end)) }, placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                        singleLine = true, isError = end == null,
                    )
                    OutlinedTextField(
                        value = offsetText, onValueChange = { offsetText = it.filter(Char::isDigit).take(1) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_end_offset)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = { Text(stringResource(R.string.sc_shift_offset_help)) },
                        singleLine = true, isError = offset == null,
                    )
                    if (length == null || length <= 0) Text(stringResource(R.string.sc_time_invalid), color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(
                        value = breakText, onValueChange = { breakText = it.filter(Char::isDigit).take(5) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_break)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, isError = length != null && length > 0 && !validBreak,
                    )
                    OutlinedTextField(
                        value = breakStartText, onValueChange = { breakStartText = it.take(5) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_break_start)) },
                        supportingText = { Text(stringResource(R.string.sc_shift_break_start_help)) },
                        placeholder = { Text(stringResource(R.string.sc_shift_time_hint)) },
                        singleLine = true, isError = breakStartText.isNotBlank() && !validBreak,
                    )
                    if (breakStartText.isNotBlank()) {
                        OutlinedTextField(
                            value = breakDayText, onValueChange = { breakDayText = it.filter(Char::isDigit).take(1) },
                            modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sc_shift_break_day)) },
                            supportingText = { Text(stringResource(R.string.sc_shift_break_day_help)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                            isError = breakDayText.isNotBlank() && explicitBreakDay == null,
                        )
                    }
                    if (length != null && length > 0 && !validBreak) Text(stringResource(R.string.sc_break_invalid), color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(
                        value = rateText, onValueChange = { rateText = it.take(14) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.sc_shift_rate)) },
                        supportingText = { Text(stringResource(if (validRate) R.string.sc_shift_placeholder_optional else R.string.sc_rate_invalid)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, isError = !validRate,
                    )
                }
                Text(stringResource(R.string.sc_shift_color), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FilterChip(
                        selected = colorArgb == null, onClick = { colorArgb = null },
                        label = { Text(stringResource(R.string.sc_shift_color_default)) },
                    )
                    palette.forEach { (category, color) ->
                        FilterChip(
                            selected = colorArgb == color, onClick = { colorArgb = color },
                            leadingIcon = { ScColorDot(category, color) },
                            label = { Text(stringResource(category.titleRes())) },
                        )
                    }
                }
                val iconLabels = mapOf(
                    "●" to R.string.sc_shift_icon_circle, "◆" to R.string.sc_shift_icon_diamond,
                    "★" to R.string.sc_shift_icon_star, "☾" to R.string.sc_shift_icon_moon, "☀" to R.string.sc_shift_icon_sun,
                )
                val selected = icon?.let(iconLabels::get)
                ScSelect(
                    label = stringResource(R.string.sc_shift_icon),
                    value = if (selected == null) stringResource(R.string.sc_shift_icon_none) else stringResource(selected),
                    options = listOf(null) + iconLabels.keys,
                    optionLabel = { opt -> if (opt == null) stringResource(R.string.sc_shift_icon_none) else opt + " " + stringResource(iconLabels.getValue(opt)) },
                    onSelect = { icon = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        ShiftEditorItem(
                            id = current?.id ?: "custom-" + UUID.randomUUID().toString(),
                            name = name.trim(),
                            abbreviation = abbrev.trim(),
                            tone = tone,
                            start = start.takeIf { tone.isWork },
                            end = end.takeIf { tone.isWork },
                            endOffsetDays = offset?.takeIf { tone.isWork } ?: 0,
                            breakMinutes = pause?.takeIf { tone.isWork } ?: 0,
                            breakStart = breakAt.takeIf { tone.isWork },
                            rateRubles = rate.takeIf { tone.isWork },
                            colorArgb = colorArgb,
                            icon = icon,
                            segments = if (tone.isWork) current?.segments.orEmpty() else emptyList(),
                            breakStartOffsetDays = explicitBreakDay.takeIf { tone.isWork && breakAt != null },
                        )
                    )
                },
            ) { Text(stringResource(R.string.sc_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sc_cancel)) } },
    )
}

private val palette = listOf(
    ShiftTone.DAY to 0xFF4263EB,
    ShiftTone.NIGHT to 0xFF805AD5,
    ShiftTone.OFF to 0xFF208361,
    ShiftTone.RECOVERY to 0xFF0D9488,
    ShiftTone.VACATION to 0xFFD97706,
    ShiftTone.SICK to 0xFFDC2626,
    ShiftTone.SIDE_JOB to 0xFFCA8A04,
    ShiftTone.TRIP to 0xFF5653CF,
    ShiftTone.UNDEFINED to 0xFF64748B,
    ShiftTone.CUSTOM to 0xFFB32C71,
)

@Composable
private fun defaultShiftTypes(): List<ShiftEditorItem> {
    fun time(hour: Int) = LocalTime.of(hour, 0)
    return listOf(
        ShiftEditorItem(EditorShiftIds.DAY, stringResource(R.string.sc_tone_day), stringResource(R.string.sc_abbr_day), ShiftTone.DAY, time(8), time(20)),
        ShiftEditorItem(EditorShiftIds.NIGHT, stringResource(R.string.sc_tone_night), stringResource(R.string.sc_abbr_night), ShiftTone.NIGHT, time(20), time(8), 1),
        ShiftEditorItem(EditorShiftIds.OFF, stringResource(R.string.sc_tone_off), stringResource(R.string.sc_abbr_off), ShiftTone.OFF),
        ShiftEditorItem(EditorShiftIds.RECOVERY, stringResource(R.string.sc_tone_recovery), stringResource(R.string.sc_abbr_recovery), ShiftTone.RECOVERY),
        ShiftEditorItem(EditorShiftIds.DAY_24_HOURS, stringResource(R.string.sc_shift_24h), stringResource(R.string.sc_abbr_24h), ShiftTone.DAY, time(8), time(8), 1),
        ShiftEditorItem(EditorShiftIds.VACATION, stringResource(R.string.sc_tone_vacation), stringResource(R.string.sc_abbr_vacation), ShiftTone.VACATION),
        ShiftEditorItem(EditorShiftIds.SICK, stringResource(R.string.sc_tone_sick), stringResource(R.string.sc_abbr_sick), ShiftTone.SICK),
        ShiftEditorItem(EditorShiftIds.SIDE_JOB, stringResource(R.string.sc_tone_side), stringResource(R.string.sc_abbr_side), ShiftTone.SIDE_JOB, time(8), time(12)),
        ShiftEditorItem(EditorShiftIds.TRIP, stringResource(R.string.sc_tone_trip), stringResource(R.string.sc_abbr_trip), ShiftTone.TRIP, time(9), time(18)),
    )
}

private fun encodeTypes(shifts: List<ShiftEditorItem>): String = JSONArray().apply {
    shifts.forEach { shift ->
        put(JSONObject().apply {
            put("id", shift.id)
            put("name", shift.name)
            put("abbr", shift.abbreviation)
            put("tone", shift.tone.name)
            put("start", shift.start?.toString())
            put("end", shift.end?.toString())
            put("offset", shift.endOffsetDays)
            put("break", shift.breakMinutes)
            put("breakStart", shift.breakStart?.toString())
            put("rate", shift.rateRubles?.toPlainString())
            put("color", shift.colorArgb)
            put("icon", shift.icon)
            put("breakDay", shift.breakStartOffsetDays)
            put("segments", JSONArray().apply {
                shift.segments.forEach { span ->
                    put(JSONObject().apply {
                        put("start", span.start.toString())
                        put("end", span.end.toString())
                        put("offset", span.endOffsetDays)
                        put("break", span.breakMinutes)
                        put("breakStart", span.breakStart?.toString())
                        put("breakDay", span.breakStartOffsetDays)
                    })
                }
            })
        })
    }
}.toString()

private fun decodeTypes(json: String): List<ShiftEditorItem> = runCatching {
    val array = JSONArray(json)
    List(array.length()) { index ->
        val item = array.getJSONObject(index)
        fun optional(key: String) = if (item.isNull(key)) null else item.getString(key)
        ShiftEditorItem(
            id = item.getString("id"), name = item.getString("name"), abbreviation = item.getString("abbr"),
            tone = ShiftTone.valueOf(item.getString("tone")), start = optional("start")?.let(LocalTime::parse),
            end = optional("end")?.let(LocalTime::parse), endOffsetDays = item.optInt("offset"),
            breakMinutes = item.optInt("break"), breakStart = optional("breakStart")?.let(LocalTime::parse),
            rateRubles = optional("rate")?.toBigDecimalOrNull(), colorArgb = optional("color")?.toLongOrNull(),
            icon = optional("icon"),
            segments = item.optJSONArray("segments")?.let { segments ->
                List(segments.length()) { index ->
                    val entry = segments.getJSONObject(index)
                    ScheduleDayTimeInput(
                        start = LocalTime.parse(entry.getString("start")), end = LocalTime.parse(entry.getString("end")),
                        endOffsetDays = entry.optInt("offset"), breakMinutes = entry.optInt("break"),
                        breakStart = if (entry.isNull("breakStart")) null else LocalTime.parse(entry.getString("breakStart")),
                        breakStartOffsetDays = entry.optInt("breakDay"),
                    )
                }
            }.orEmpty(),
            breakStartOffsetDays = optional("breakDay")?.toIntOrNull(),
        )
    }
}.getOrDefault(emptyList())

