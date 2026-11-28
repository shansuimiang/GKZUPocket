package com.zzupocket.app.ui.gdkm

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.zzupocket.app.data.gdkm.CjcxParser
import com.zzupocket.app.data.gdkm.QzGradeParser
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 成绩查询（广东科贸职业学院教务 `jw.gdkm.edu.cn/jsxsd/xscj/cjcx_list`）。
 *
 * 只读：只把学校成绩页取回来解析展示，不做任何写操作。
 * 未登录 / 会话失效 → 引导去登录页；解析不出 → 提示学校页面可能改版。
 */
data class GradesUiState(
    val loggedIn: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val needLogin: Boolean = false,
    val grades: List<CjcxParser.Grade> = emptyList(),
    val terms: List<String> = emptyList(),
    val selectedTerm: String? = null,
    val loadedOnce: Boolean = false,
)

class GradesViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val client = AppGraph.gdkmGradeClient

    private val _state = MutableStateFlow(GradesUiState(loggedIn = auth.isLoggedIn()))
    val state: StateFlow<GradesUiState> = _state.asStateFlow()

    fun load(termId: String? = null) {
        val cookie = auth.currentSessionCookie()
        if (cookie == null) {
            _state.update { it.copy(loggedIn = false, needLogin = true, busy = false, loadedOnce = true) }
            return
        }
        _state.update { it.copy(loggedIn = true, busy = true, error = null, needLogin = false) }
        viewModelScope.launch {
            try {
                // 2026-11-28 实测：新版教务的成绩是 layui table 的 JSON 接口
                // /jsxsd/kscj/cjcx_list?…&pageNum=1&pageSize=200，老的 xscj/cjcx_list
                // 已被学校下线（返回「系统功能暂未开放」）。所以优先走 JSON。
                val body = client.fetchGradesJson(cookie, termId)
                val outcome = QzGradeParser.parse(body, termId)
                val r = outcome.result
                _state.update {
                    it.copy(
                        busy = false,
                        loadedOnce = true,
                        grades = r.grades,
                        terms = if (r.terms.isNotEmpty()) r.terms else it.terms,
                        selectedTerm = termId ?: it.selectedTerm,
                        // 空列表 ≠ 出错：新生第一学期还没录成绩时接口就是 count=0。
                        // 只有"连 JSON 都不是"才当异常报给用户。
                        error = when {
                            !QzGradeParser.looksLikeJson(body) ->
                                "成绩接口返回的不是预期数据，学校页面可能已改版"
                            outcome.code != 0 ->
                                outcome.hint ?: "成绩接口返回错误码 ${outcome.code}"
                            else -> null
                        },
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
fun GradesScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: GradesViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (!state.loadedOnce) vm.load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("成绩查询") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { vm.load(state.selectedTerm) }, enabled = !state.busy) { Text("刷新") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DescriptionText("数据来自广东科贸职业学院教务系统，只读查询，与学校网页一致。")

            if (state.needLogin || !state.loggedIn) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("需要登录", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.needLogin && state.loadedOnce) "登录已失效，请重新登录后再查询成绩。"
                            else "登录广东科贸职业学院统一身份认证后，即可查询各学期成绩。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = onOpenLogin) { Text("去登录") }
                    }
                }
            } else {
                if (state.terms.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.terms.forEach { term ->
                            FilterChip(
                                selected = term == state.selectedTerm,
                                onClick = { if (!state.busy) vm.load(term) },
                                label = { Text(term) },
                            )
                        }
                    }
                }
                when {
                    state.busy -> Row(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) { CircularProgressIndicator() }

                    state.error != null -> GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(state.error!!, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { vm.load(state.selectedTerm) }) { Text("重试") }
                        }
                    }

                    state.grades.isEmpty() && state.loadedOnce -> GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (state.selectedTerm.isNullOrBlank()) "还没有成绩记录。" else "${state.selectedTerm} 还没有成绩记录。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "教务的成绩一般要等课程考核结束、老师录入之后才查得到；刚开学或成绩还没录完时这里就是空的。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    else -> state.grades.forEach { g -> GradeCard(g) }
                }
            }
        }
    }
}

@Composable
private fun GradeCard(g: CjcxParser.Grade) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(g.courseName, style = MaterialTheme.typography.titleSmall)
                val meta = listOfNotNull(g.term, g.courseType, g.examType, g.credit?.let { "学分 $it" }, g.point?.let { "绩点 $it" })
                    .joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                g.score.ifBlank { "—" },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
