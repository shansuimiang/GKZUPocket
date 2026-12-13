package com.zzupocket.app.ui.gdkm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.R
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.gdkm.GdkmPortals
import com.zzupocket.app.data.gdkm.GdkmWaterElecClient
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 宿舍水电（完美校园）。
 *
 * 登录后使用 App 当前学号查询本人已绑定宿舍；原 H5 链接仅作为未登录时的兼容入口。
 * 页面展示剩余电量、最近一日用电、近 7 天日均和按日均估算的可用天数。
 */
data class WaterElecUiState(
    val busy: Boolean = false,
    val error: String? = null,
    val needLogin: Boolean = false,
    val needLink: Boolean = false,
    val usingLink: Boolean = false,
    val snapshot: GdkmWaterElecClient.Snapshot? = null,
    val loadedOnce: Boolean = false,
)

class WaterElecViewModel : ViewModel() {
    private val client = AppGraph.gdkmWaterElecClient
    private val prefs = AppGraph.uiPrefsStore
    private val auth = AppGraph.authRepository

    private val _state = MutableStateFlow(WaterElecUiState())
    val state: StateFlow<WaterElecUiState> = _state.asStateFlow()

    fun load() {
        _state.update { it.copy(busy = true, error = null, needLogin = false, needLink = false) }
        viewModelScope.launch {
            val account = auth.currentAccount()?.trim().orEmpty()
            var usedLink = account.isEmpty()
            try {
                if (account.isNotEmpty()) {
                    val snapshot = client.fetch(account)
                    _state.update {
                        it.copy(
                            busy = false,
                            loadedOnce = true,
                            needLogin = false,
                            needLink = false,
                            usingLink = false,
                            snapshot = snapshot,
                        )
                    }
                    return@launch
                }

                val url = prefs.flow.first().waterElecUrl ?: GdkmPortals.WATER_ELEC_DEFAULT_URL
                val session = client.sessionOf(url)
                if (session == null) {
                    _state.update {
                        it.copy(
                            busy = false,
                            loadedOnce = true,
                            needLogin = true,
                            needLink = true,
                            usingLink = true,
                            snapshot = null,
                            error = "请登录后使用当前学号查询，或长按首页「宿舍水电」卡片配置完美校园链接。",
                        )
                    }
                    return@launch
                }
                val snapshot = client.fetch(session)
                _state.update {
                    it.copy(
                        busy = false,
                        loadedOnce = true,
                        needLogin = true,
                        needLink = false,
                        usingLink = true,
                        snapshot = snapshot,
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        loadedOnce = true,
                        needLogin = auth.currentAccount().isNullOrBlank(),
                        usingLink = usedLink,
                        error = e.toUserMessage(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaterElecScreen(
    onBack: () -> Unit,
    onOpenWeb: () -> Unit,
    onOpenLogin: () -> Unit,
    vm: WaterElecViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (!state.loadedOnce) vm.load() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // 从登录页返回时 ViewModel 仍在，但账号已经从空变为当前学号，需要主动重查。
        if (state.loadedOnce && state.needLogin && !AppGraph.authRepository.currentAccount().isNullOrBlank()) {
            vm.load()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("宿舍水电") },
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
            DescriptionText("登录后仅使用当前学号查询本人已绑定宿舍。数据来自完美校园，只读查询。")

            if (state.needLogin) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("使用当前学号查询", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "登录后即可自动显示已绑定宿舍，无需复制水电链接。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = onOpenLogin) { Text("去登录") }
                    }
                }
            }

            when {
                state.busy && state.snapshot == null -> Row(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) { CircularProgressIndicator() }

                state.error != null -> GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.error!!, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.load() }) { Text("重试") }
                            TextButton(onClick = onOpenWeb) { Text("打开网页版") }
                        }
                    }
                }

                state.snapshot != null -> {
                    val s = state.snapshot!!
                    BalanceCard(s)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniStat(
                            "最近一日用电",
                            s.todayUse?.let { "${trim(it)} 度" } ?: "—",
                            Modifier.weight(1f),
                        )
                        MiniStat("累计购电", "${trim(s.totalBought)} 度", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniStat(
                            "近 7 天日均",
                            s.dailyAverage?.let { "${trim(it)} 度/天" } ?: "—",
                            Modifier.weight(1f),
                        )
                        MiniStat(
                            "预计还能用",
                            s.estimatedDays?.let { "$it 天" } ?: "—",
                            Modifier.weight(1f),
                        )
                    }
                    Text(
                        if (s.week.isEmpty()) {
                            "暂无每日用电记录，无法计算日均和预计可用天数。"
                        } else {
                            "按最近 ${s.week.size} 天记录估算，仅供参考；日均为 0 时不估算可用天数。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s.week.isNotEmpty()) WeekCard(s.week)
                    if (s.deviceStatus.isNotBlank()) {
                        Text(
                            "设备状态：${s.deviceStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.updatedAt.isNotBlank()) {
                        Text(
                            "数据截至 ${s.updatedAt} · 电表数据约有一天延迟",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.usingLink && (state.error != null || state.needLink)) TutorialCard()

            Text(
                if (state.usingLink) {
                    "当前使用完美校园链接查询；登录后会自动改用当前登录学号。"
                } else {
                    "预计天数按剩余电量 ÷ 近 7 天日均用电向下取整，实际使用时间会随用电变化。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BalanceCard(s: GdkmWaterElecClient.Snapshot) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.roomName.isNotBlank()) {
                Text(
                    s.roomName.replace('_', ' '),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Icon(
                    Icons.Filled.WaterDrop,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    trim(s.balance),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp),
                )
                Text(
                    " 度",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Text(
                if (s.online) "剩余电量" else "剩余电量 · 设备离线，数据可能不是最新",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun WeekCard(week: List<GdkmWaterElecClient.DayUse>) {
    val max = week.maxOf { it.use }.coerceAtLeast(1.0)
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("最近 ${week.size} 天用电", style = MaterialTheme.typography.titleSmall)
            week.forEach { day ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            listOf(day.date, day.weekday).filter { it.isNotBlank() }.joinToString(" "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("${trim(day.use)} 度", style = MaterialTheme.typography.labelSmall)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth((day.use / max).toFloat().coerceIn(0.02f, 1f))
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}

/** 完美校园的图文教程（公众号文章）。 */
private const val TUTORIAL_ARTICLE_URL = "https://mp.weixin.qq.com/s/gU3L9SKR2Nt6ao_Gmiirxg"

private const val TUTORIAL_STEP_ONE = "第一步：饭卡服务"
private const val TUTORIAL_STEP_TWO = "第二步：物联网水电控"

/**
 * 拿链接的图文说明。
 *
 * 两张步骤图并排、等比缩放（[ContentScale.Fit] 不裁切），点开可以全屏放大看细节；
 * 上面的按钮直接跳公众号文章，微信里排版更清楚。
 */
@Composable
private fun TutorialCard() {
    val context = LocalContext.current
    var zoom by remember { mutableStateOf(0) }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("怎么拿到自己的链接", style = MaterialTheme.typography.titleSmall)
            }

            // 直接把网址摊开放在这里：点一下复制，然后去微信右上角的搜索里粘贴打开。
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .clickable { copyTutorialUrl(context) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        TUTORIAL_ARTICLE_URL,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "复制",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }

            Text(
                "复制链接后，在微信右上角点「搜索」，把网址粘进去访问网页。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StepImage(
                    res = R.drawable.gdkm_waterelec_step1,
                    caption = TUTORIAL_STEP_ONE,
                    modifier = Modifier.weight(1f),
                    onOpen = { zoom = 1 },
                )
                StepImage(
                    res = R.drawable.gdkm_waterelec_step2,
                    caption = TUTORIAL_STEP_TWO,
                    modifier = Modifier.weight(1f),
                    onOpen = { zoom = 2 },
                )
            }

            Text(
                "点图片可以放大看。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                "按图点进去：登录完美校园 → 点进「饭卡服务」，找到「物联网水电控」并点进去 → " +
                    "选择自己的宿舍，等页面出现用电信息 → 点右上角的三个点，找到「复制链接」→ " +
                    "回到首页长按「宿舍水电」卡片，把链接填进去保存。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (zoom != 0) {
        ZoomImageDialog(
            res = if (zoom == 1) R.drawable.gdkm_waterelec_step1 else R.drawable.gdkm_waterelec_step2,
            caption = if (zoom == 1) TUTORIAL_STEP_ONE else TUTORIAL_STEP_TWO,
            onDismiss = { zoom = 0 },
        )
    }
}

@Composable
private fun StepImage(res: Int, caption: String, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Image(
            painter = painterResource(res),
            contentDescription = caption,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .clickable(onClick = onOpen),
        )
        Text(
            caption,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ZoomImageDialog(res: Int, caption: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.94f))
                .clickable(onClick = onDismiss)
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Image(
                    painter = painterResource(res),
                    contentDescription = caption,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(0.92f),
                )
                Text(
                    "$caption · 点任意处关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.surface,
                )
            }
        }
    }
}

/**
 * 复制教程网址。
 *
 * 公众号文章在微信里才排版正常，而微信的「打开链接」入口藏在右上角搜索里，
 * 所以这里不硬跳微信，只把网址放进剪贴板，附带一句提示。
 */
private fun copyTutorialUrl(context: Context) {
    runCatching {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("教程链接", TUTORIAL_ARTICLE_URL))
        Toast.makeText(context, "网址已复制，去微信右上角搜索里粘贴打开", Toast.LENGTH_LONG).show()
    }
}

private fun trim(v: Double): String =
    if (v == v.toLong().toDouble()) {
        v.toLong().toString()
    } else {
        String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
    }
