package com.zzupocket.app.ui.gdkm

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
import com.zzupocket.app.data.gdkm.QzStudentInfoParser
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 学籍信息（广东科贸职业学院教务 `jw.gdkm.edu.cn/jsxsd/xsxj/xjxx_list.do`）。
 *
 * 正方学籍卡片是「字段名 / 值」成对的表格。这里宽松地把所有成对单元格
 * 抽出来展示（姓名 / 院系 / 专业 / 班级 / 学制 / 学籍状态…），不猜死列名，
 * 学校改版加减字段都不至于崩。只读，不做任何修改学籍的操作。
 */
data class StudentInfoUiState(
    val loggedIn: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val needLogin: Boolean = false,
    val fields: List<Pair<String, String>> = emptyList(),
    val loadedOnce: Boolean = false,
)

class StudentInfoViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val client = AppGraph.gdkmGradeClient

    private val _state = MutableStateFlow(StudentInfoUiState(loggedIn = auth.isLoggedIn()))
    val state: StateFlow<StudentInfoUiState> = _state.asStateFlow()

    fun load() {
        val cookie = auth.currentSessionCookie()
        if (cookie == null) {
            _state.update { it.copy(loggedIn = false, needLogin = true, busy = false, loadedOnce = true) }
            return
        }
        _state.update { it.copy(loggedIn = true, busy = true, error = null, needLogin = false) }
        viewModelScope.launch {
            try {
                val html = client.fetchStudentInfoHtml(cookie)
                val fields = parseFields(html)
                _state.update {
                    it.copy(
                        busy = false,
                        loadedOnce = true,
                        fields = fields,
                        error = if (fields.isEmpty()) "没有解析到学籍数据，学校页面可能已改版" else null,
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

    companion object {
        /**
         * 抽「字段名 / 值」对。
         *
         * 2026-11-28 真实账号实测：新版学籍卡片（`/jsxsd/grxx/xsxx`）是
         * `label.layui-form-label` + `input[value]` 结构，老的 `tr/td` 配对
         * 一个字段都抽不到。所以先走 [QzStudentInfoParser]，实在不行再退回表格配对。
         */
        internal fun parseFields(html: String): List<Pair<String, String>> {
            QzStudentInfoParser.parse(html).let { if (it.isNotEmpty()) return it }
            return parseTableFields(html)
        }

        /** 老版表格形态的兜底：2 列一行取一对，4 列一行取两对 */
        internal fun parseTableFields(html: String): List<Pair<String, String>> {
            val out = mutableListOf<Pair<String, String>>()
            val rows = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .findAll(html)
            for (row in rows) {
                val cells = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .findAll(row.groupValues[1]).map { plain(it.groupValues[1]) }.toList()
                var i = 0
                while (i + 1 < cells.size) {
                    val label = cells[i].trimEnd('：', ':', ' ')
                    val value = cells[i + 1]
                    if (label.isNotBlank() && label.length <= 12 && value.isNotBlank() && !label.contains(" ")) {
                        out += label to value
                    }
                    i += 2
                }
            }
            return out.distinctBy { it.first }
        }

        private fun plain(fragment: String): String {
            var s = Regex("<[^>]+>").replace(fragment, "")
            s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            return s.replace('\u00a0', ' ').trim()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudentInfoScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: StudentInfoViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (!state.loadedOnce) vm.load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("学籍信息") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { vm.load() }, enabled = !state.busy) { Text("刷新") }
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
            DescriptionText("数据来自广东科贸职业学院教务系统学籍卡片，只读展示。")

            if (state.needLogin || !state.loggedIn) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("需要登录", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.needLogin && state.loadedOnce) "登录已失效，请重新登录后再查看学籍信息。"
                            else "登录广东科贸职业学院统一身份认证后，即可查看学籍信息。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = onOpenLogin) { Text("去登录") }
                    }
                }
            } else when {
                state.busy -> Row(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { CircularProgressIndicator() }

                state.error != null -> GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.error!!, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.load() }) { Text("重试") }
                    }
                }

                else -> GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.fields.forEach { (label, value) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(0.38f),
                                )
                                Text(
                                    value,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(0.62f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
