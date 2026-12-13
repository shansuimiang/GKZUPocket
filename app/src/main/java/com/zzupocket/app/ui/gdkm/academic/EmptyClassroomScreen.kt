package com.zzupocket.app.ui.gdkm.academic

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.gdkm.academic.BuildingOption
import com.zzupocket.app.data.gdkm.academic.ClassroomRecord
import com.zzupocket.app.data.gdkm.academic.EmptyClassroomOptions
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

private val campuses = listOf(
    "24590000000001602" to "清远校区",
    "23500000000000001" to "白云校区",
    "23500000000000002" to "天河校区",
)

private val periods = listOf(
    "0102" to "第1大节", "0304" to "第2大节", "0506" to "第3大节",
    "0708" to "第4大节", "0910" to "第5大节", "1112" to "第6大节",
)

data class EmptyClassroomUiState(
    val loggedIn: Boolean = false,
    val preparing: Boolean = false,
    val busy: Boolean = false,
    val needLogin: Boolean = false,
    val error: String? = null,
    val options: EmptyClassroomOptions? = null,
    val term: String = defaultTerm(),
    val campusId: String = campuses.first().first,
    val buildings: List<BuildingOption> = emptyList(),
    val buildingId: String = "",
    val week: String = "1",
    val weekday: Int = LocalDate.now().dayOfWeek.value,
    val period: String = periods.first().first,
    val rooms: List<ClassroomRecord> = emptyList(),
    val occupiedCount: Int = 0,
    val loaded: Boolean = false,
)

class EmptyClassroomViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val client = AppGraph.gdkmAcademicClient
    private val _state = MutableStateFlow(EmptyClassroomUiState(loggedIn = auth.isLoggedIn()))
    val state: StateFlow<EmptyClassroomUiState> = _state.asStateFlow()

    fun prepare(force: Boolean = false) {
        if (_state.value.preparing || (!force && _state.value.options != null)) return
        _state.update { it.copy(preparing = true, error = null, needLogin = false) }
        viewModelScope.launch {
            try {
                val semester = AppGraph.scheduleRepository.currentSemester()
                val loaded = auth.withSession { cookie ->
                    val options = client.emptyClassroomOptions(cookie)
                    val buildings = client.buildings(cookie, _state.value.campusId)
                    options to buildings
                }
                val options = loaded.first
                _state.update {
                    it.copy(
                        preparing = false,
                        loggedIn = true,
                        options = options,
                        term = options.termId.ifBlank { semester?.nameZh ?: defaultTerm() },
                        buildings = loaded.second,
                        week = (semester?.let { s -> AppGraph.scheduleRepository.resolveCurrentWeek(s) } ?: 1)
                            .coerceIn(1, 30).toString(),
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        preparing = false,
                        needLogin = e is AppError.ReLoginRequired,
                        loggedIn = e !is AppError.ReLoginRequired,
                        error = e.toUserMessage(),
                    )
                }
            }
        }
    }

    fun updateTerm(value: String) = _state.update { it.copy(term = value) }
    fun updateWeek(value: String) = _state.update { it.copy(week = value.filter(Char::isDigit).take(2)) }
    fun selectBuilding(value: String) = _state.update { it.copy(buildingId = value) }
    fun selectWeekday(value: Int) = _state.update { it.copy(weekday = value) }
    fun selectPeriod(value: String) = _state.update { it.copy(period = value) }

    fun selectCampus(value: String) {
        if (_state.value.busy || _state.value.preparing) return
        _state.update { it.copy(campusId = value, buildingId = "", preparing = true, error = null) }
        viewModelScope.launch {
            try {
                val buildings = auth.withSession { cookie -> client.buildings(cookie, value) }
                _state.update { it.copy(preparing = false, loggedIn = true, buildings = buildings) }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        preparing = false,
                        needLogin = e is AppError.ReLoginRequired,
                        error = e.toUserMessage(),
                    )
                }
            }
        }
    }

    fun query() {
        val snapshot = _state.value
        val options = snapshot.options ?: return
        val week = snapshot.week.toIntOrNull()
        if (snapshot.term.isBlank()) {
            _state.update { it.copy(error = "请填写学年学期") }
            return
        }
        if (options.periodModeId.isBlank()) {
            _state.update { it.copy(error = "没有读取到教务节次模式，请刷新后重试") }
            return
        }
        if (week == null || week !in 1..30) {
            _state.update { it.copy(error = "教学周请输入 1–30") }
            return
        }
        _state.update { it.copy(busy = true, error = null, needLogin = false) }
        viewModelScope.launch {
            try {
                val result = auth.withSession { cookie ->
                    client.queryEmptyClassrooms(
                        cookie = cookie,
                        options = options.copy(termId = snapshot.term),
                        campusId = snapshot.campusId,
                        buildingId = snapshot.buildingId,
                        week = week,
                        weekday = snapshot.weekday,
                        period = snapshot.period,
                    )
                }
                _state.update {
                    it.copy(
                        busy = false,
                        loggedIn = true,
                        rooms = result.rooms,
                        occupiedCount = result.occupiedCount,
                        loaded = true,
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        loaded = true,
                        needLogin = e is AppError.ReLoginRequired,
                        loggedIn = e !is AppError.ReLoginRequired,
                        error = e.toUserMessage(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmptyClassroomScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: EmptyClassroomViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.prepare() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("空教室查询") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { vm.prepare(force = true) },
                        enabled = !state.preparing && !state.busy,
                    ) { Text("刷新") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    "选择需要自习的时段，查询结果只展示空闲教室。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.needLogin || !state.loggedIn) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("需要登录", style = MaterialTheme.typography.titleMedium)
                            Text("登录统一身份认证后即可查询空教室。")
                            Button(onClick = onOpenLogin) { Text("去登录") }
                        }
                    }
                }
                return@LazyColumn
            }

            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("查询条件", style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(
                            value = state.term,
                            onValueChange = vm::updateTerm,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("学年学期") },
                            singleLine = true,
                        )
                        Text("校区", style = MaterialTheme.typography.labelLarge)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            campuses.forEach { (id, name) ->
                                FilterChip(
                                    selected = state.campusId == id,
                                    onClick = { vm.selectCampus(id) },
                                    label = { Text(name) },
                                )
                            }
                        }
                        BuildingSelector(
                            buildings = state.buildings,
                            selectedId = state.buildingId,
                            loading = state.preparing,
                            onSelect = vm::selectBuilding,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = state.week,
                                onValueChange = vm::updateWeek,
                                modifier = Modifier.weight(1f),
                                label = { Text("教学周") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            OutlinedTextField(
                                value = weekdayFullName(state.weekday),
                                onValueChange = {},
                                modifier = Modifier.weight(1f),
                                readOnly = true,
                                label = { Text("当前选择") },
                            )
                        }
                        Text("星期", style = MaterialTheme.typography.labelLarge)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (1..7).forEach { day ->
                                FilterChip(
                                    selected = state.weekday == day,
                                    onClick = { vm.selectWeekday(day) },
                                    label = { Text(weekdayName(day)) },
                                )
                            }
                        }
                        Text("节次", style = MaterialTheme.typography.labelLarge)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            periods.forEach { (id, name) ->
                                FilterChip(
                                    selected = state.period == id,
                                    onClick = { vm.selectPeriod(id) },
                                    label = { Text(name) },
                                )
                            }
                        }
                        Button(
                            onClick = vm::query,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.busy && !state.preparing && state.options != null,
                        ) {
                            if (state.busy) {
                                CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), strokeWidth = 2.dp)
                            }
                            Text(if (state.busy) "正在查询…" else "查询空教室")
                        }
                    }
                }
            }

            state.error?.let { error ->
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("暂时无法查询", style = MaterialTheme.typography.titleMedium)
                            Text(error, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = vm::query) { Text("重试") }
                        }
                    }
                }
            }

            if (state.loaded && state.error == null) {
                item {
                    Text(
                        "${state.rooms.size} 间空闲 · ${state.occupiedCount} 间已占用",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (state.rooms.isEmpty()) {
                    item {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Text(
                                "这个时段没有查询到空闲教室，可以换一栋教学楼或节次。",
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    }
                }
                itemsIndexed(state.rooms) { _, room -> ClassroomCard(room) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BuildingSelector(
    buildings: List<BuildingOption>,
    selectedId: String,
    loading: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = buildings.firstOrNull { it.id == selectedId }?.name ?: "全部教学楼"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { if (!loading) expanded = !expanded }) {
        OutlinedTextField(
            value = if (loading) "正在读取教学楼…" else selectedName,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.menuAnchor().fillMaxWidth(),
            label = { Text("教学楼") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("全部教学楼") }, onClick = { onSelect(""); expanded = false })
            buildings.forEach { building ->
                DropdownMenuItem(
                    text = { Text(building.name) },
                    onClick = { onSelect(building.id); expanded = false },
                )
            }
        }
    }
}

@Composable
private fun ClassroomCard(room: ClassroomRecord) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(room.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOf(room.seats, room.type).filter(String::isNotBlank).joinToString(" · ")
                        .ifBlank { "教室信息" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Filled.CheckCircle, contentDescription = "空闲", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun weekdayName(day: Int) = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[day - 1]
private fun weekdayFullName(day: Int) = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")[day - 1]

private fun defaultTerm(): String {
    val now = LocalDate.now()
    return when (now.monthValue) {
        1 -> "${now.year - 1}-${now.year}-1"
        in 2..7 -> "${now.year - 1}-${now.year}-2"
        else -> "${now.year}-${now.year + 1}-1"
    }
}
