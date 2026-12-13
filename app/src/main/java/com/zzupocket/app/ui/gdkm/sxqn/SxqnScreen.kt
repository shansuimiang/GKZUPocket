package com.zzupocket.app.ui.gdkm.sxqn

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.gdkm.sxqn.SxqnActivity
import com.zzupocket.app.data.gdkm.sxqn.SxqnAspect
import com.zzupocket.app.data.gdkm.sxqn.SxqnDynamic
import com.zzupocket.app.data.gdkm.sxqn.SxqnReport
import com.zzupocket.app.data.gdkm.sxqn.SxqnScore
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date

enum class SxqnSection(val label: String) {
    REPORT("成长报告"),
    SCORES("分项排名"),
    DYNAMICS("积分动态"),
    ACTIVITIES("参与活动"),
}

data class SxqnUiState(
    val loggedIn: Boolean = false,
    val busy: Boolean = false,
    val needLogin: Boolean = false,
    val section: SxqnSection = SxqnSection.REPORT,
    val loadedSections: Set<SxqnSection> = emptySet(),
    val errorSection: SxqnSection? = null,
    val error: String? = null,
    val report: SxqnReport? = null,
    val scores: List<SxqnScore>? = null,
    val dynamics: List<SxqnDynamic>? = null,
    val activities: List<SxqnActivity>? = null,
    val updatedAt: String? = null,
)

class SxqnViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val repository = AppGraph.sxqnRepository
    private val _state = MutableStateFlow(
        SxqnUiState(loggedIn = auth.isLoggedIn() || auth.isPortalLoggedIn()),
    )
    val state: StateFlow<SxqnUiState> = _state.asStateFlow()

    fun select(section: SxqnSection) {
        if (_state.value.busy) return
        _state.update { it.copy(section = section, error = null, errorSection = null) }
        load(section)
    }

    fun load(section: SxqnSection = _state.value.section, force: Boolean = false) {
        val current = _state.value
        if (current.busy || (!force && section in current.loadedSections)) return
        _state.update {
            it.copy(
                section = section,
                busy = true,
                error = null,
                errorSection = null,
                needLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                when (section) {
                    SxqnSection.REPORT -> {
                        val report = repository.report()
                        _state.update { it.copy(report = report) }
                    }
                    SxqnSection.SCORES -> {
                        val scores = repository.scores()
                        _state.update { it.copy(scores = scores) }
                    }
                    SxqnSection.DYNAMICS -> {
                        val dynamics = repository.dynamics()
                        _state.update { it.copy(dynamics = dynamics) }
                    }
                    SxqnSection.ACTIVITIES -> {
                        val activities = repository.activities()
                        _state.update { it.copy(activities = activities) }
                    }
                }
                _state.update {
                    it.copy(
                        busy = false,
                        loggedIn = true,
                        loadedSections = it.loadedSections + section,
                        updatedAt = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()),
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        loggedIn = e !is AppError.ReLoginRequired,
                        needLogin = e is AppError.ReLoginRequired,
                        error = e.toUserMessage(),
                        errorSection = section,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SxqnScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: SxqnViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var loginRequested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load(SxqnSection.REPORT) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // 只有用户确实点了“去登录”后返回才重试；旧 Cookie 仍在不能成为无限重登理由。
        if (loginRequested && state.needLogin && !state.busy) {
            loginRequested = false
            vm.load(state.section, force = true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("十项全能") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { vm.load(state.section, force = true) },
                        enabled = !state.busy,
                    ) { Text("刷新") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                DescriptionText("数据来自学校十项全能系统，仅展示本人成长积分、排名、动态和已参与活动。")
            }
            item {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SxqnSection.entries.forEach { section ->
                        FilterChip(
                            selected = state.section == section,
                            onClick = { vm.select(section) },
                            enabled = !state.busy,
                            label = { Text(section.label) },
                        )
                    }
                }
            }

            if (state.needLogin) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("需要重新登录", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "十项全能使用学校 AIC 学生门户单点登录，当前会话已失效。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = {
                                loginRequested = true
                                onOpenLogin()
                            }) { Text("去登录") }
                        }
                    }
                }
                return@LazyColumn
            }

            if (state.busy && state.section !in state.loadedSections) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(32.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator()
                        Text("  正在连接十项全能…", modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }

            if (state.errorSection == state.section && state.error != null) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("暂时无法读取", style = MaterialTheme.typography.titleMedium)
                            Text(state.error!!, style = MaterialTheme.typography.bodyMedium)
                            Button(
                                onClick = { vm.load(state.section, force = true) },
                                enabled = !state.busy,
                            ) { Text("重试") }
                        }
                    }
                }
            }

            if (state.section in state.loadedSections) {
                state.updatedAt?.let { updatedAt ->
                    item {
                        Text(
                            "同步于 $updatedAt · 只读数据",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                when (state.section) {
                    SxqnSection.REPORT -> state.report?.let { report ->
                        item { ReportOverview(report) }
                        item { ReportRankings(report) }
                        itemsIndexed(report.aspects) { _, aspect ->
                            AspectCard(aspect)
                        }
                    }
                    SxqnSection.SCORES -> {
                        val scores = state.scores.orEmpty()
                        if (scores.isEmpty()) {
                            item { EmptyCard("暂无分项排名", "学校尚未发布排名数据。") }
                        } else {
                            itemsIndexed(scores) { _, score -> ScoreCard(score) }
                        }
                    }
                    SxqnSection.DYNAMICS -> {
                        val dynamics = state.dynamics.orEmpty()
                        if (dynamics.isEmpty()) {
                            item { EmptyCard("暂无积分动态", "有新的积分认定后，记录会显示在这里。") }
                        } else {
                            itemsIndexed(dynamics) { _, dynamic -> DynamicCard(dynamic) }
                        }
                    }
                    SxqnSection.ACTIVITIES -> {
                        val activities = state.activities.orEmpty()
                        if (activities.isEmpty()) {
                            item { EmptyCard("暂无参与活动", "学校返回的已参与活动列表目前为空。") }
                        } else {
                            itemsIndexed(activities) { _, activity -> ActivityCard(activity) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportOverview(report: SxqnReport) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("第二课堂成长报告", style = MaterialTheme.typography.titleMedium)
            if (report.stuName.isNotBlank() || report.className.isNotBlank()) {
                Text(
                    listOf(report.stuName, report.className).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    formatScore(report.totalScore),
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Text("成长总分", modifier = Modifier.padding(bottom = 7.dp), style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "基础分 ${formatScore(report.baseScore)} · 五育分明细 ${report.aspects.size} 项",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReportRankings(report: SxqnReport) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("综合排名", style = MaterialTheme.typography.titleMedium)
            RankRow("全校排名", report.schoolSort)
            RankRow("学院排名", report.collegeSort)
            RankRow("年级排名", report.gradeSort)
            RankRow("专业排名", report.majorSort)
            RankRow("班级排名", report.classSort)
        }
    }
}

@Composable
private fun RankRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AspectCard(aspect: SxqnAspect) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(aspect.label, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${formatScore(aspect.score)} 分",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (aspect.warning.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (aspect.passed) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        aspect.warning,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(
                "加分 ${formatScore(aspect.bonus)} · 扣分 ${formatScore(aspect.deduction)} · 分数线 ${formatScore(aspect.scoreLine)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (aspect.items.isNotEmpty()) {
                HorizontalDivider()
                    aspect.items.forEach { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                item.note.ifBlank { item.name }.ifBlank { "积分项目" },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            val meta = listOf(item.kind, item.name).filter { it.isNotBlank() }.joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                "${if (item.score > 0) "+" else ""}${formatScore(item.score)} 分",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (item.score < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
            }
        }
    }
}

@Composable
private fun ScoreCard(score: SxqnScore) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(score.type.ifBlank { "综合" }, style = MaterialTheme.typography.titleMedium)
                Text("${formatScore(score.score)} 分", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            }
            RankRow("全校", rankText(score.schoolRank, score.schoolTotal))
            RankRow("学院", rankText(score.collegeRank, score.collegeTotal))
            RankRow("年级", rankText(score.gradeRank, score.gradeTotal))
            RankRow("专业", rankText(score.majorRank, score.majorTotal))
            RankRow("班级", rankText(score.classRank, score.classTotal))
        }
    }
}

@Composable
private fun DynamicCard(dynamic: SxqnDynamic) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    dynamic.detailName.ifBlank { dynamic.type }.ifBlank { "积分认定" },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "${if (dynamic.score > 0) "+" else ""}${formatScore(dynamic.score)} 分",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (dynamic.score < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            if (dynamic.activityName.isNotBlank()) Text(dynamic.activityName, style = MaterialTheme.typography.bodyMedium)
            val meta = listOf(dynamic.time, dynamic.by, dynamic.type).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (dynamic.note.isNotBlank()) {
                Text(dynamic.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActivityCard(activity: SxqnActivity) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(activity.title.ifBlank { "校园活动" }, style = MaterialTheme.typography.titleMedium)
            val tags = listOf(activity.module, activity.level, activity.status, activity.evaluate)
                .filter { it.isNotBlank() }.joinToString(" · ")
            if (tags.isNotBlank()) Text(tags, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            val meta = listOf(activity.time, activity.venue, activity.dept, activity.teacher)
                .filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (activity.detail.isNotBlank()) Text(activity.detail, style = MaterialTheme.typography.bodyMedium)
            activity.score?.let {
                Text("活动得分 ${formatScore(it)} 分", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun EmptyCard(title: String, message: String) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun rankText(rank: String, total: String): String = when {
    rank.isBlank() && total.isBlank() -> "—"
    total.isBlank() -> rank
    rank.isBlank() -> "/ $total"
    else -> "$rank / $total"
}

private fun formatScore(value: Double): String =
    BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
