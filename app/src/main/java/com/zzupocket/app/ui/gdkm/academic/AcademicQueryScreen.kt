package com.zzupocket.app.ui.gdkm.academic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.gdkm.academic.AcademicFeature
import com.zzupocket.app.data.gdkm.academic.AcademicRecord
import com.zzupocket.app.data.gdkm.academic.AcademicResult
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

data class AcademicQueryUiState(
    val feature: AcademicFeature? = null,
    val loggedIn: Boolean = false,
    val busy: Boolean = false,
    val needLogin: Boolean = false,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    val term: String = fallbackTerm(),
    val result: AcademicResult? = null,
    val updatedAt: String? = null,
)

class AcademicQueryViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val client = AppGraph.gdkmAcademicClient
    private val _state = MutableStateFlow(AcademicQueryUiState(loggedIn = auth.isLoggedIn()))
    val state: StateFlow<AcademicQueryUiState> = _state.asStateFlow()

    fun updateTerm(term: String) {
        _state.update { it.copy(term = term) }
    }

    fun load(feature: AcademicFeature) {
        if (_state.value.busy) return
        val sameFeature = _state.value.feature == feature
        val previous = _state.value
        _state.update {
            it.copy(
                feature = feature,
                loggedIn = auth.isLoggedIn(),
                busy = true,
                error = null,
                needLogin = false,
                term = if (sameFeature) it.term else fallbackTerm(),
                result = if (sameFeature) it.result else null,
                loadedOnce = if (sameFeature) it.loadedOnce else false,
            )
        }
        viewModelScope.launch {
            try {
                val syncedTerm = if (!previous.loadedOnce || !sameFeature) {
                    AppGraph.scheduleRepository.currentSemester()?.nameZh
                        ?.takeIf { Regex("\\d{4}-\\d{4}-\\d+").matches(it) }
                } else {
                    null
                }
                val term = syncedTerm ?: _state.value.term
                if (feature.termRequired && term.isBlank()) {
                    throw AppError.Parse("请先填写学年学期，例如 2026-2027-1")
                }
                val result = auth.withSession { cookie -> client.fetch(cookie, feature, term) }
                _state.update {
                    it.copy(
                        busy = false,
                        loggedIn = true,
                        loadedOnce = true,
                        term = term,
                        result = result,
                        updatedAt = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()),
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        loadedOnce = true,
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
fun AcademicQueryScreen(
    feature: AcademicFeature,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: AcademicQueryViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(feature) { vm.load(feature) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(feature.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { vm.load(feature) }, enabled = !state.busy) { Text("刷新") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    feature.subtitle + " · 数据来自学校教务系统",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (feature.termParameter != null) {
                item {
                    OutlinedTextField(
                        value = state.term,
                        onValueChange = vm::updateTerm,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !state.busy,
                        label = { Text("学年学期") },
                        placeholder = { Text("例如 2026-2027-1") },
                        supportingText = { Text("留空可查询全部学期；教学进程必须填写") },
                    )
                }
            }

            if (state.needLogin || !state.loggedIn) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("需要登录", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (state.needLogin) "教务登录已失效，请重新登录后再查询。"
                                else "登录统一身份认证后即可查询本人数据。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = onOpenLogin) { Text("去登录") }
                        }
                    }
                }
                return@LazyColumn
            }

            if (state.busy && state.result == null) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(32.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator()
                        Text("  正在读取教务数据…", modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }

            state.error?.let { error ->
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("暂时无法读取", style = MaterialTheme.typography.titleMedium)
                            Text(error, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { vm.load(feature) }, enabled = !state.busy) { Text("重试") }
                        }
                    }
                }
            }

            state.result?.let { result ->
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "共 ${result.count} 条",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        state.updatedAt?.let {
                            Text("更新于 $it", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                result.notice?.takeIf { it.isNotBlank() }?.let { notice ->
                    item {
                        Text(
                            notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (result.records.isEmpty() && !state.busy) {
                    item {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("暂无记录", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "学校尚未发布数据，或当前学期没有相关记录。空列表不代表查询失败。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                itemsIndexed(result.records, key = { index, _ -> index }) { _, record ->
                    AcademicRecordCard(record)
                }
            }
        }
    }
}

@Composable
private fun AcademicRecordCard(record: AcademicRecord) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(record.title, style = MaterialTheme.typography.titleMedium)
            record.fields.forEach { (label, value) ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        label,
                        modifier = Modifier.weight(0.34f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(value, modifier = Modifier.weight(0.66f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private fun fallbackTerm(): String {
    val now = LocalDate.now()
    return when (now.monthValue) {
        1 -> "${now.year - 1}-${now.year}-1"
        in 2..7 -> "${now.year - 1}-${now.year}-2"
        else -> "${now.year}-${now.year + 1}-1"
    }
}
