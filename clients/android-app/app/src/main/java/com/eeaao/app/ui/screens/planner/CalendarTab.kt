package com.eeaao.app.ui.screens.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.*
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.util.Formatters
import com.eeaao.app.ui.components.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

enum class CalViewMode(val label: String) {
    Month("Bulan"),
    Week("Minggu"),
    Day("Hari"),
    Stream("Agenda"),
}

private enum class CalFilter(val label: String) {
    All("Semua"),
    Schedule("Jadwal"),
    Alarm("Alarm"),
    Task("Tugas"),
    Holiday("Libur"),
}

data class TimelineBlock(
    val id: String,
    val title: String,
    val subtitle: String,
    val startMin: Int,
    val durationMin: Int,
    val bg: Color,
    val accent: Color,
    val kind: String,
)

@Composable
fun CalendarTabContent(
    uiState: WorkspaceUiState,
    selectedDate: LocalDate,
    visibleMonth: YearMonth,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
    onOpenDatePicker: () -> Unit,
    onSync: (String) -> Unit,
    onQuickCreateAtHour: (Int) -> Unit,
    onAddHolidayClick: () -> Unit,
    onDeleteHoliday: (String) -> Unit,
    onEditSchedule: (ScheduleItem) -> Unit,
    onDeleteSchedule: (String) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onToggleTask: (TaskItem) -> Unit,
    onEditAlarm: (AlarmItem) -> Unit,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onSelectBlock: (TimelineBlock) -> Unit,
) {
    val p = EeaaoColors.current
    var viewMode by remember { mutableStateOf(CalViewMode.Month) }
    var filter by remember { mutableStateOf(CalFilter.All) }
    var search by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showSyncMenu by remember { mutableStateOf(false) }

    val q = search.trim()
    val matchQuery: (String) -> Boolean = { txt -> q.isEmpty() || txt.contains(q, ignoreCase = true) }

    val showSch = filter == CalFilter.All || filter == CalFilter.Schedule
    val showAlm = filter == CalFilter.All || filter == CalFilter.Alarm
    val showTsk = filter == CalFilter.All || filter == CalFilter.Task
    val showHol = filter == CalFilter.All || filter == CalFilter.Holiday

    val daySchedules = remember(selectedDate, uiState.schedules, q, showSch) {
        if (!showSch) emptyList()
        else uiState.schedules.filter {
            Formatters.matchesRruleOnDate(it.startAt, it.rrule, selectedDate) &&
                matchQuery("${it.title} ${it.description}")
        }
    }
    val dayAlarms = remember(selectedDate, uiState.alarms, q, showAlm) {
        if (!showAlm) emptyList()
        else uiState.alarms.filter {
            Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, selectedDate) && matchQuery(it.title)
        }
    }
    val dayTasks = remember(selectedDate, uiState.tasks, q, showTsk) {
        if (!showTsk) emptyList()
        else uiState.tasks.filter {
            Formatters.localDateOf(it.dueAt) == selectedDate && matchQuery("${it.title} ${it.tags}")
        }
    }
    val dayHolidays = remember(selectedDate, uiState.holidays, q, showHol) {
        if (!showHol) emptyList()
        else uiState.holidays.filter { Formatters.localDateOf(it.date) == selectedDate && matchQuery(it.name) }
    }

    val dayBlocks = remember(daySchedules, dayAlarms, dayTasks, p) {
        buildList {
            daySchedules.forEach { s ->
                val hm = Formatters.hourMinuteOf(s.startAt) ?: (9 to 0)
                val endHm = Formatters.hourMinuteOf(s.endAt)
                val startMin = hm.first * 60 + hm.second
                val dur = if (endHm != null) (endHm.first * 60 + endHm.second - startMin).coerceAtLeast(35) else 60
                add(TimelineBlock(s.id, s.title, "${Formatters.shortTime(s.startAt)} · ${Formatters.rruleLabelId(s.rrule)}", startMin, dur, p.infoSoft, p.info, "schedule"))
            }
            dayAlarms.forEach { a ->
                val hm = Formatters.hourMinuteOf(a.triggerAt) ?: (8 to 0)
                add(TimelineBlock(a.id, "Alarm · ${a.title}", "${Formatters.shortTime(a.triggerAt)} · ${Formatters.rruleLabelId(a.rrule)}", hm.first * 60 + hm.second, 40, p.warnSoft, p.warn, "alarm"))
            }
            dayTasks.forEach { t ->
                val hm = Formatters.hourMinuteOf(t.dueAt) ?: (15 to 0)
                val bg = if (t.priority == "high") p.errSoft else p.okSoft
                val ac = if (t.priority == "high") p.err else p.ok
                add(TimelineBlock(t.id, t.title, "${t.priority} · ${t.status}", hm.first * 60 + hm.second, 50, bg, ac, "task"))
            }
        }.sortedBy { it.startMin }
    }

    Column(Modifier.fillMaxSize()) {
        // Rich Top Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpenDatePicker).padding(end = 4.dp)
            ) {
                Text(Formatters.monthLabelId(visibleMonth.atDay(1)), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.textPrimary)
                Icon(Icons.Outlined.ArrowDropDown, "Pilih tanggal", tint = p.textMuted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = { showSearch = !showSearch }, modifier = Modifier.size(34.dp)) {
                    Icon(if (showSearch) Icons.Outlined.Close else Icons.Outlined.Search, "Cari kalender", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surface,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.clickable { onSelectDate(LocalDate.now()) }
                ) {
                    Text("Hari Ini", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                }
                Box {
                    IconButton(onClick = { showSyncMenu = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Sync, "Sinkronisasi", tint = p.textPrimary, modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(expanded = showSyncMenu, onDismissRequest = { showSyncMenu = false }) {
                        DropdownMenuItem(text = { Text("Sync Libur Nasional") }, onClick = { showSyncMenu = false; onSync("Libur Nasional") })
                        DropdownMenuItem(text = { Text("Sync Google Calendar") }, onClick = { showSyncMenu = false; onSync("Google Calendar") })
                        DropdownMenuItem(text = { Text("Sync Notion") }, onClick = { showSyncMenu = false; onSync("Notion") })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("+ Tambah Hari Libur") }, onClick = { showSyncMenu = false; onAddHolidayClick() })
                    }
                }
            }
        }

        if (showSearch) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                OutlinedSoftField(search, { search = it }, "Cari jadwal, alarm, tugas, atau libur...")
            }
        }

        // View Mode Switcher: Bulan | Minggu | Hari | Agenda
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(CalViewMode.entries) { m ->
                FilterChip(
                    selected = viewMode == m,
                    onClick = { viewMode = m },
                    label = { Text(m.label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                )
            }
            item { Box(Modifier.width(4.dp)) }
            items(CalFilter.entries) { f ->
                AssistChip(
                    onClick = { filter = f },
                    label = { Text(f.label, fontSize = 11.sp, color = if (filter == f) p.accent else p.textMuted) },
                    colors = AssistChipDefaults.assistChipColors(containerColor = if (filter == f) p.accentSoft else p.surface),
                    border = BorderStroke(1.dp, if (filter == f) p.accent.copy(alpha = 0.4f) else p.border)
                )
            }
        }

        when (viewMode) {
            CalViewMode.Month -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SoftCard(padding = 12.dp) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                IconButton(onClick = { onChangeMonth(visibleMonth.minusMonths(1)) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.ChevronLeft, "Bulan sebelumnya")
                                }
                                Text(Formatters.monthLabelId(visibleMonth.atDay(1)), fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                IconButton(onClick = { onChangeMonth(visibleMonth.plusMonths(1)) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.ChevronRight, "Bulan berikutnya")
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min").forEachIndexed { idx, d ->
                                    Text(d, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (idx == 6) p.err else p.textMuted, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                                }
                            }
                            MonthGridBody(visibleMonth, selectedDate, uiState, showSch, showAlm, showTsk, showHol, onSelectDate)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CalLegendDot(p.info, "Jadwal")
                                CalLegendDot(p.warn, "Alarm")
                                CalLegendDot(p.ok, "Tugas")
                                CalLegendDot(p.err, "Libur")
                            }
                        }
                    }
                    item {
                        DayDetailsCard(
                            selectedDate = selectedDate,
                            dayHolidays = dayHolidays,
                            daySchedules = daySchedules,
                            dayAlarms = dayAlarms,
                            dayTasks = dayTasks,
                            onDeleteHoliday = onDeleteHoliday,
                            onEditSchedule = onEditSchedule,
                            onDeleteSchedule = onDeleteSchedule,
                            onEditAlarm = onEditAlarm,
                            onToggleAlarm = onToggleAlarm,
                            onEditTask = onEditTask,
                            onToggleTask = onToggleTask,
                        )
                    }
                }
            }

            CalViewMode.Week -> {
                val weekDays = remember(selectedDate) {
                    val mon = selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
                    (0..6).map { mon.plusDays(it.toLong()) }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            IconButton(onClick = { onSelectDate(selectedDate.minusWeeks(1)) }) { Icon(Icons.Outlined.ChevronLeft, null) }
                            Text("${weekDays.first().dayOfMonth}–${weekDays.last().dayOfMonth} ${Formatters.monthLabelId(weekDays.last())}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            IconButton(onClick = { onSelectDate(selectedDate.plusWeeks(1)) }) { Icon(Icons.Outlined.ChevronRight, null) }
                        }
                    }
                    items(weekDays) { d ->
                        val wSch = if (showSch) uiState.schedules.filter { Formatters.matchesRruleOnDate(it.startAt, it.rrule, d) && matchQuery(it.title) } else emptyList()
                        val wAlm = if (showAlm) uiState.alarms.filter { Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, d) && matchQuery(it.title) } else emptyList()
                        val wTsk = if (showTsk) uiState.tasks.filter { Formatters.localDateOf(it.dueAt) == d && matchQuery(it.title) } else emptyList()
                        val wHol = if (showHol) uiState.holidays.filter { Formatters.localDateOf(it.date) == d } else emptyList()
                        val isToday = d == LocalDate.now()
                        val isSel = d == selectedDate
                        SoftCard(
                            padding = 12.dp,
                            modifier = Modifier
                                .border(if (isSel) 1.5.dp else 0.dp, if (isSel) p.accent else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { onSelectDate(d) }
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        Modifier.size(32.dp).clip(CircleShape).background(if (isToday) p.accent else p.subtle),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("${d.dayOfMonth}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (isToday) p.onAccent else p.textPrimary)
                                    }
                                    Column {
                                        Text("${Formatters.dayShortId(d)}, ${d.dayOfMonth} ${Formatters.monthLabelId(d).substringBefore(" ")}", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                        if (wHol.isNotEmpty()) Text(wHol.joinToString { it.name }, fontSize = 11.sp, color = p.err)
                                    }
                                }
                                StatusPill("${wSch.size + wAlm.size + wTsk.size} item", if (wSch.isNotEmpty() || wTsk.isNotEmpty()) PillTone.Accent else PillTone.Neutral)
                            }
                            if (wSch.isNotEmpty() || wAlm.isNotEmpty() || wTsk.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                wSch.forEach { s ->
                                    Text("• ${Formatters.shortTime(s.startAt)}  ${s.title}", fontSize = 12.5.sp, color = p.info, modifier = Modifier.clickable { onEditSchedule(s) }.padding(vertical = 2.dp))
                                }
                                wAlm.forEach { a ->
                                    Text("• ${Formatters.shortTime(a.triggerAt)}  Alarm: ${a.title}", fontSize = 12.5.sp, color = p.warn, modifier = Modifier.clickable { onEditAlarm(a) }.padding(vertical = 2.dp))
                                }
                                wTsk.forEach { t ->
                                    Text("• ${t.title} (${t.priority})", fontSize = 12.5.sp, color = p.ok, modifier = Modifier.clickable { onEditTask(t) }.padding(vertical = 2.dp))
                                }
                            }
                        }
                    }
                }
            }

            CalViewMode.Day -> {
                val weekDays = remember(selectedDate) {
                    val mon = selectedDate.minusDays((selectedDate.dayOfWeek.value - 1).toLong())
                    (0..6).map { mon.plusDays(it.toLong()) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onSelectDate(selectedDate.minusWeeks(1)) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.ChevronLeft, null, tint = p.textMuted) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                        weekDays.forEach { d ->
                            val isSel = d == selectedDate
                            val isToday = d == LocalDate.now()
                            Column(
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onSelectDate(d) }.padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(Formatters.dayShortId(d), fontSize = 10.sp, color = if (isSel || isToday) p.accent else p.textMuted)
                                Spacer(Modifier.height(2.dp))
                                Box(Modifier.size(28.dp).clip(CircleShape).background(when { isSel -> p.accent; isToday -> p.accentSoft; else -> Color.Transparent }), contentAlignment = Alignment.Center) {
                                    Text("${d.dayOfMonth}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = when { isSel -> p.onAccent; isToday -> p.accent; else -> p.textPrimary })
                                }
                            }
                        }
                    }
                    IconButton(onClick = { onSelectDate(selectedDate.plusWeeks(1)) }, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.ChevronRight, null, tint = p.textMuted) }
                }
                HairlineDivider()
                Full24HourTimeline(
                    blocks = dayBlocks,
                    showNowLine = selectedDate == LocalDate.now(),
                    onSelectBlock = onSelectBlock,
                    onTapEmptyHour = onQuickCreateAtHour,
                    modifier = Modifier.weight(1f)
                )
            }

            CalViewMode.Stream -> {
                val upcomingDates = remember(selectedDate) { (0..30).map { selectedDate.plusDays(it.toLong()) } }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val populated = upcomingDates.mapNotNull { d ->
                        val s = if (showSch) uiState.schedules.filter { Formatters.matchesRruleOnDate(it.startAt, it.rrule, d) && matchQuery(it.title) } else emptyList()
                        val a = if (showAlm) uiState.alarms.filter { Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, d) && matchQuery(it.title) } else emptyList()
                        val t = if (showTsk) uiState.tasks.filter { Formatters.localDateOf(it.dueAt) == d && matchQuery(it.title) } else emptyList()
                        val h = if (showHol) uiState.holidays.filter { Formatters.localDateOf(it.date) == d && matchQuery(it.name) } else emptyList()
                        if (s.isEmpty() && a.isEmpty() && t.isEmpty() && h.isEmpty()) null else Triple(d, Triple(s, a, t), h)
                    }
                    if (populated.isEmpty()) {
                        item { SoftCard { EmptyState("Tidak ada agenda 30 hari ke depan.") } }
                    } else {
                        items(populated, key = { it.first.toString() }) { (date, sat, hols) ->
                            DayDetailsCard(
                                selectedDate = date,
                                dayHolidays = hols,
                                daySchedules = sat.first,
                                dayAlarms = sat.second,
                                dayTasks = sat.third,
                                onDeleteHoliday = onDeleteHoliday,
                                onEditSchedule = onEditSchedule,
                                onDeleteSchedule = onDeleteSchedule,
                                onEditAlarm = onEditAlarm,
                                onToggleAlarm = onToggleAlarm,
                                onEditTask = onEditTask,
                                onToggleTask = onToggleTask,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthGridBody(
    visibleMonth: YearMonth,
    selectedDate: LocalDate,
    uiState: WorkspaceUiState,
    showSch: Boolean,
    showAlm: Boolean,
    showTsk: Boolean,
    showHol: Boolean,
    onSelectDate: (LocalDate) -> Unit,
) {
    val p = EeaaoColors.current
    val first = visibleMonth.atDay(1)
    val leading = first.dayOfWeek.value - 1
    val days = visibleMonth.lengthOfMonth()
    val cells = ((leading + days + 6) / 7) * 7
    val today = LocalDate.now()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (rowStart in 0 until cells step 7) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0..6) {
                    val num = rowStart + col - leading + 1
                    if (num < 1 || num > days) {
                        Spacer(Modifier.weight(1f).height(48.dp))
                    } else {
                        val date = visibleMonth.atDay(num)
                        val isSel = date == selectedDate
                        val isToday = date == today
                        val cSch = if (showSch) uiState.schedules.count { Formatters.matchesRruleOnDate(it.startAt, it.rrule, date) } else 0
                        val cAlm = if (showAlm) uiState.alarms.count { Formatters.matchesRruleOnDate(it.triggerAt, it.rrule, date) } else 0
                        val cTsk = if (showTsk) uiState.tasks.count { Formatters.localDateOf(it.dueAt) == date } else 0
                        val hasHol = showHol && uiState.holidays.any { Formatters.localDateOf(it.date) == date }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(when { isSel -> p.accent; isToday -> p.accentSoft; else -> Color.Transparent })
                                .clickable { onSelectDate(date) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                "$num",
                                fontSize = 13.sp,
                                fontWeight = if (isSel || isToday) FontWeight.Bold else FontWeight.Medium,
                                color = when {
                                    isSel -> p.onAccent
                                    isToday -> p.accent
                                    col == 6 || hasHol -> p.err
                                    else -> p.textPrimary
                                }
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (cSch > 0) Box(Modifier.size(4.5.dp).clip(CircleShape).background(if (isSel) Color.White else p.info))
                                if (cAlm > 0) Box(Modifier.size(4.5.dp).clip(CircleShape).background(if (isSel) Color(0xFFFFE08A) else p.warn))
                                if (cTsk > 0) Box(Modifier.size(4.5.dp).clip(CircleShape).background(if (isSel) Color(0xFFA8F5C8) else p.ok))
                                if (hasHol) Box(Modifier.size(4.5.dp).clip(CircleShape).background(if (isSel) Color(0xFFFFB4B4) else p.err))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayDetailsCard(
    selectedDate: LocalDate,
    dayHolidays: List<HolidayItem>,
    daySchedules: List<ScheduleItem>,
    dayAlarms: List<AlarmItem>,
    dayTasks: List<TaskItem>,
    onDeleteHoliday: (String) -> Unit,
    onEditSchedule: (ScheduleItem) -> Unit,
    onDeleteSchedule: (String) -> Unit,
    onEditAlarm: (AlarmItem) -> Unit,
    onToggleAlarm: (AlarmItem, Boolean) -> Unit,
    onEditTask: (TaskItem) -> Unit,
    onToggleTask: (TaskItem) -> Unit,
) {
    val p = EeaaoColors.current
    SoftCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${Formatters.dayShortId(selectedDate)}, ${selectedDate.dayOfMonth} ${Formatters.monthLabelId(selectedDate)}", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            Text("${daySchedules.size + dayAlarms.size + dayTasks.size + dayHolidays.size} item", fontSize = 11.5.sp, color = p.textMuted)
        }
        if (dayHolidays.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            dayHolidays.forEach { h ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    StatusPill("Libur · ${h.name}", PillTone.Error, showDot = true)
                    if (h.source == "manual") {
                        IconButton(onClick = { onDeleteHoliday(h.id) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Outlined.Close, "Hapus libur", tint = p.err, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (daySchedules.isEmpty() && dayAlarms.isEmpty() && dayTasks.isEmpty() && dayHolidays.isEmpty()) {
            EmptyState("Kosong · ketuk + untuk menambah jadwal atau tugas.")
        } else {
            daySchedules.forEach { s ->
                Row(Modifier.fillMaxWidth().clickable { onEditSchedule(s) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(4.dp).height(38.dp).clip(RoundedCornerShape(4.dp)).background(p.info))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        Text("${Formatters.shortTime(s.startAt)}–${Formatters.shortTime(s.endAt)} · ${Formatters.rruleLabelId(s.rrule)}", fontSize = 11.5.sp, color = p.textMuted)
                        if (s.description.isNotBlank()) Text(s.description, fontSize = 11.5.sp, color = p.textSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onDeleteSchedule(s.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, "Hapus", tint = p.textSoft, modifier = Modifier.size(17.dp))
                    }
                }
            }
            dayAlarms.forEach { a ->
                Row(Modifier.fillMaxWidth().clickable { onEditAlarm(a) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.width(4.dp).height(34.dp).clip(RoundedCornerShape(4.dp)).background(p.warn))
                    Column(Modifier.weight(1f)) {
                        Text("Alarm · ${a.title}", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        Text("${Formatters.shortTime(a.triggerAt)} · ${Formatters.rruleLabelId(a.rrule)}", fontSize = 11.5.sp, color = p.textMuted)
                    }
                    Switch(checked = a.enabled, onCheckedChange = { onToggleAlarm(a, it) })
                }
            }
            dayTasks.forEach { t ->
                val done = t.status == "done"
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        null, tint = if (done) p.ok else p.accent,
                        modifier = Modifier.size(21.dp).clickable { onToggleTask(t) }
                    )
                    Column(Modifier.weight(1f).clickable { onEditTask(t) }) {
                        Text(t.title, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) p.textMuted else p.textPrimary, fontWeight = FontWeight.Medium)
                        Text("Tugas · ${t.priority} · ${Formatters.shortTime(t.dueAt)}", fontSize = 11.5.sp, color = p.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Full24HourTimeline(
    blocks: List<TimelineBlock>,
    showNowLine: Boolean,
    onSelectBlock: (TimelineBlock) -> Unit,
    onTapEmptyHour: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = EeaaoColors.current
    val hourH = 60.dp
    val totalH = hourH * 24
    val scroll = rememberScrollState(initial = ((LocalTime.now().hour - 2).coerceAtLeast(0)) * 120)
    val nowMin = LocalTime.now().hour * 60 + LocalTime.now().minute

    Box(modifier = modifier.verticalScroll(scroll)) {
        Box(Modifier.fillMaxWidth().height(totalH).padding(end = 16.dp, bottom = 92.dp)) {
            for (h in 0..23) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(hourH)
                        .offset(y = hourH * h)
                        .clickable { onTapEmptyHour(h) },
                    verticalAlignment = Alignment.Top
                ) {
                    Text("%02d:00".format(h), fontSize = 10.5.sp, color = p.textSoft, modifier = Modifier.width(52.dp).padding(start = 10.dp))
                    HairlineDivider(Modifier.weight(1f).padding(top = 6.dp))
                }
            }
            blocks.forEach { b ->
                val topY = hourH * (b.startMin / 60f)
                val blkH = (hourH * (b.durationMin / 60f)).coerceAtLeast(38.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 58.dp)
                        .offset(y = topY)
                        .height(blkH)
                        .clip(RoundedCornerShape(10.dp))
                        .background(b.bg)
                        .clickable { onSelectBlock(b) }
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(b.accent))
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(b.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = b.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(b.subtitle, fontSize = 10.5.sp, color = b.accent.copy(alpha = 0.8f), maxLines = 1)
                    }
                }
            }
            if (showNowLine) {
                val nowY = hourH * (nowMin / 60f)
                Row(Modifier.fillMaxWidth().offset(y = nowY - 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(48.dp))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(p.err))
                    Box(Modifier.weight(1f).height(2.dp).background(p.err))
                }
            }
        }
    }
}

@Composable
private fun CalLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 10.5.sp, color = EeaaoColors.current.textMuted)
    }
}
