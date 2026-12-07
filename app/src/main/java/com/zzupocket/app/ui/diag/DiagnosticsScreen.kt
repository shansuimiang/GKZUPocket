package com.zzupocket.app.ui.diag

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.BuildConfig
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.auth.GdkmAicClient
import com.zzupocket.app.data.auth.GdkmCasClient
import com.zzupocket.app.data.gdkm.GdkmGradeClient
import com.zzupocket.app.data.gdkm.GdkmScheduleClient
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FULL_FMT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

/**
 * 自检工具是否在 release 包里显示。
 *
 * 以前是 false（只有开发者自己装的 debug 包能看到）；但现在对外发的就是 release 包，
 * 隐藏它等于**换掉功能**，所以改成 true —— 出问题时用户能自己把探测结果发回来。
 * 这里面只有接口探活，没有账号密码。
 */
private const val SHOW_PROBES_IN_RELEASE = true


data class DiagState(
    val status: AuthRepository.TokenStatus? = null,
    /** 教务连通性自检结果（只含 URL / 状态描述，不含 Cookie） */
    val probingJw: Boolean = false,
    val jwReport: String = "",
    val jwError: String = "",
    val probesOpen: Boolean = false,
    // ── 小组件几何（面向所有用户的自适配排障数据）────
    val widgetReport: String = "",
    val widgetOpen: Boolean = false,
)

class DiagnosticsViewModel : ViewModel() {
    private val auth: AuthRepository = AppGraph.authRepository

    private val _state = MutableStateFlow(DiagState())
    val state: StateFlow<DiagState> = _state.asStateFlow()

    init {
        _state.update { it.copy(status = auth.status()) }
    }

    /**
     * 广东科贸职业学院连通性自检：带当前会话把课表 / 成绩 / 学籍三个教务页面各取一次，
     * 有 AIC 门户会话时再探一次门户首页，最后附上最近一次登录的逐跳摘要。
     * 只打印 URL 与结论，不打印 Cookie 与密码。
     */
    fun runJwProbe() {
        if (_state.value.probingJw) return
        val cookie = auth.currentSessionCookie()
        if (cookie == null) {
            _state.update { it.copy(jwError = "尚未登录：先在登录页完成广东科贸职业学院统一身份认证", jwReport = "") }
            return
        }
        _state.update { it.copy(probingJw = true, jwReport = "", jwError = "") }
        viewModelScope.launch {
            val sb = StringBuilder()
            sb.appendLine("会话形态：${auth.sessionShape()}")
            val targets = listOf(
                "课表" to GdkmScheduleClient.TIMETABLE_URL,
                // 成绩在新版教务是 JSON 接口（pageNum/pageSize），这里只探活，
                // 走 GET 拿一眼是否 200；能不能解析由成绩页自己负责。
                "成绩" to GdkmGradeClient.GRADES_API,
                "学籍" to GdkmGradeClient.STUDENT_INFO_URL,
            )
            for ((name, url) in targets) {
                // 用 gdkmData（自动跟跳）：会话失效时正方常先 302 再吐登录页，
                // 跟完拿最终正文才能正确判定"这是登录页"而不是"这是个 302"。
                val r = runCatching {
                    GdkmScheduleClient.fetchJwHtml(
                        com.zzupocket.app.core.net.HttpClients.gdkmData, url, cookie, name,
                    )
                }
                sb.appendLine(
                    if (r.isSuccess) {
                        val body = r.getOrThrow()
                        val shape = if (GdkmScheduleClient.looksLikeTimetable(body)) "（像课表页）" else ""
                        "$name $url → 取到页面（${body.length} 字符）$shape"
                    } else {
                        "$name $url → ${r.exceptionOrNull()?.message}"
                    },
                )
            }

            // 当前周次：教务主框架页右上角「2026-2027-1 第13周」就是学校口径
            val week = runCatching { AppGraph.gdkmScheduleClient.fetchCurrentWeek(cookie) }.getOrNull()
            sb.appendLine(
                if (week == null) {
                    "当前周次 → 主框架页没读到（可能改版）：${GdkmScheduleClient.MAIN_FRAME_URL}"
                } else {
                    "当前周次 → 第 ${week.week} 周${week.term?.let { "（$it）" } ?: ""}"
                },
            )

            // AIC 门户：与教务是两套会话，分开探
            val portalCookie = auth.currentPortalCookie()
            if (portalCookie == null) {
                sb.appendLine("AIC 门户 → 没有门户会话（只走了统一认证通道，属正常）")
            } else {
                val r = runCatching { AppGraph.gdkmAicClient.fetchPage(portalCookie, GdkmAicClient.PORTAL_HOME) }
                sb.appendLine(
                    if (r.isSuccess) "AIC 门户 → 取到首页（${r.getOrThrow().length} 字符）"
                    else "AIC 门户 → ${r.exceptionOrNull()?.message}",
                )
            }

            sb.appendLine("统一认证入口：${GdkmCasClient.LOGIN_URL}")
            sb.appendLine("AIC 门户入口：${GdkmAicClient.LOGIN_PAGE_URL}")
            auth.status().loginTrace?.let { trace ->
                sb.appendLine()
                sb.appendLine("最近一次登录过程：")
                sb.appendLine(trace)
            }
            _state.update { it.copy(probingJw = false, jwReport = sb.toString().trim()) }
        }
    }

    fun toggleProbes() = _state.update { it.copy(probesOpen = !it.probesOpen) }

    fun toggleWidgetCard() = _state.update { it.copy(widgetOpen = !it.widgetOpen) }

    fun refreshWidgets() {
        _state.update {
            it.copy(
                widgetReport = runCatching {
                    AppGraph.appContextOrNull()?.let { ctx ->
                        com.zzupocket.app.ui.widget.WidgetDiagnostics.collect(ctx)
                    } ?: "applicationContext 未初始化"
                }.getOrElse { e -> e.message ?: e.toString() },
            )
        }
    }

    fun logout(onDone: () -> Unit) {
        // 退出就清会话 Cookie；课表缓存保留在本地（重登后刷新会覆盖）
        auth.logout()
        onDone()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onLoggedOut: () -> Unit,
    vm: DiagnosticsViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val status = state.status

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("登录状态") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            StatusRow(
                label = "广东科贸职业学院统一身份认证（aic.gdkm.edu.cn）",
                ok = status?.loggedIn == true,
                detail = when {
                    status == null -> "读取中…"
                    status.loggedIn -> "教务会话获取于 ${FULL_FMT.format(Date(status.sessionAt))}" +
                        (status.account?.let { "，账号 $it" } ?: "") +
                        (status.channel?.let { "，通道 $it" } ?: "")
                    else -> "未登录或会话已失效，需要重新登录"
                },
            )

            // AIC 门户与教务是两套会话：可能"门户已登录、教务不可用"，必须分开显示
            StatusRow(
                label = "AIC 智能校园门户（aic.gdkm.edu.cn/log/eight）",
                ok = status?.portalLoggedIn == true,
                detail = when {
                    status == null -> "读取中…"
                    status.portalLoggedIn -> "门户会话可用（可打开门户内的网页版教务入口）"
                    else -> "没有门户会话；只走统一认证通道时这是正常的"
                },
            )

            // ── 自动登录（记住密码）──────────────────────────────────
            AutoLoginCard(auth = AppGraph.authRepository)

            // ── 小组件几何（排障数据）────────────────────────────────────
            if (BuildConfig.DEBUG || SHOW_PROBES_IN_RELEASE) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { vm.toggleWidgetCard() },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (state.widgetOpen) "小组件几何（收起）" else "小组件几何（排障用，点开）",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            Text(if (state.widgetOpen) "▲" else "▼", style = MaterialTheme.typography.titleSmall)
                        }
                        if (state.widgetOpen) {
                            Text(
                                "桌面小组件显示不正常时，把这整张卡片截图发到反馈里即可（只含尺寸数据，无个人信息）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    onClick = { vm.refreshWidgets() },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("重新采集", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(
                                state.widgetReport.ifBlank { "正在采集…" },
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "本 App 只保存教务的会话 Cookie（加密存储），不保存你的密码。" +
                        "代价是学校那边的会话失效后需要重新登录一次 —— 它没有自动续期。",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }

            // ── 开发用自检：只在 debug 包里出现 ─────────────────────────────
            if (BuildConfig.DEBUG || SHOW_PROBES_IN_RELEASE) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { vm.toggleProbes() }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.probesOpen) "收起自检工具" else "自检工具（排障用，点开）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (state.probesOpen) "▲" else "▼", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }

            if (state.probesOpen && (BuildConfig.DEBUG || SHOW_PROBES_IN_RELEASE)) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("教务连通性自检", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "带着当前会话把课表 / 成绩 / 学籍三个页面各取一次：" +
                                "「取到页面」= 会话有效；「登录已失效」= 被学校踢回统一认证，需要重新登录。" +
                                "结果不含 Cookie，可整段复制发出来。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.runJwProbe() },
                                enabled = !state.probingJw,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (state.probingJw) "自检中…" else "开始教务自检")
                            }
                            if (state.jwReport.isNotEmpty()) {
                                val clipboard = LocalClipboardManager.current
                                OutlinedButton(onClick = {
                                    clipboard.setText(AnnotatedString(state.jwReport))
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.jwError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.jwError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.jwReport.isNotEmpty()) {
                            SelectionContainer {
                                Text(
                                    text = state.jwReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { vm.logout(onLoggedOut) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("退出登录并清除本地令牌")
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 「会话失效自动登录」开关。
 *
 * 密码存在 TokenStore 的 EncryptedSharedPreferences 里（AES256-GCM + Keystore 主密钥），
 * 只有登录成功那一刻才会写；关掉这个开关会立刻把密码从本机抹掉，不留残值。
 */
@Composable
private fun AutoLoginCard(auth: AuthRepository) {
    var enabled by remember { mutableStateOf(auth.autoLoginEnabled()) }
    var saved by remember { mutableStateOf(auth.hasSavedPassword()) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("会话失效时自动登录", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            !enabled -> "已关闭，密码已从本机删除"
                            saved -> "已在本机加密保存密码，教务会话被清掉时自动重登，不用再手输"
                            else -> "登录一次之后才会保存密码（本次升级后还没登录过）"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        enabled = on
                        auth.setAutoLoginEnabled(on)
                        saved = auth.hasSavedPassword()
                    },
                )
            }
            Text(
                "密码只用于自动重登，存在系统加密存储里（不进备份）；关掉开关即删除。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, detail: String) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.size(12.dp))
            Column {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
