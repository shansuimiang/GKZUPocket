package com.zzupocket.app.ui.today

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.gdkm.GdkmPortals
import com.zzupocket.app.data.gdkm.GdkmWaterElecClient
import com.zzupocket.app.express.ui.ExpressHomeCard
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import kotlinx.coroutines.launch

/**
 * 「首页」页（广东科贸职业学院版）。
 *
 * 结构：**今天的时间轴**（上课 / 已完成的专注）+ 快递取件码 + 今天的日程 +
 * 快速入口（成绩、图书馆网页、宿舍水电、网络报修）。
 * 时间轴只做"我这一天长什么样"，不做成就/打卡那套通用番茄钟的东西，
 * 也不画课间空档、不提示"够不够一个番茄"—— 那些是替用户做安排，属于噪音。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenExpress: () -> Unit = {},
    onOpenGrades: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenWaterElec: () -> Unit = {},
    onOpenNetRepair: () -> Unit = {},
    timelineVm: TodayTimelineViewModel = viewModel(),
) {
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val loggedIn = remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    var waterAccount by remember { mutableStateOf(AppGraph.authRepository.currentAccount()) }

    // 首页模块自定义：顺序 + 隐藏，从 UiPrefs 读
    val scope = rememberCoroutineScope()
    val uiPrefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val moduleLayout = remember(uiPrefs) {
        TodayModules.resolved(uiPrefs?.todayModuleOrder.orEmpty(), uiPrefs?.todayModulesHidden.orEmpty())
    }
    var showModuleEditor by remember { mutableStateOf(false) }
    // 宿舍水电链接编辑（token 会过期，长按卡片换链接）
    var showWaterLinkDialog by remember { mutableStateOf(false) }

    // 登录后固定查当前学号；只有未登录时才使用旧链接。失败不会在两个账号之间串联查询。
    var waterSnapshot by remember { mutableStateOf<GdkmWaterElecClient.Snapshot?>(null) }
    LaunchedEffect(waterAccount, uiPrefs?.waterElecUrl) {
        waterSnapshot = null
        waterSnapshot = runCatching {
            val account = waterAccount?.trim().orEmpty()
            if (account.isNotEmpty()) {
                AppGraph.gdkmWaterElecClient.fetch(account)
            } else {
                val url = uiPrefs?.waterElecUrl ?: GdkmPortals.WATER_ELEC_DEFAULT_URL
                val session = AppGraph.gdkmWaterElecClient.sessionOf(url) ?: return@LaunchedEffect
                AppGraph.gdkmWaterElecClient.fetch(session)
            }
        }.getOrNull()
    }

    // 从登录页返回、或从后台切回来时重新确认登录态并补一次刷新。
    // 少了这一步，登录成功回到「首页」仍会显示"未登录"——因为 ViewModel 不会重建。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn.value = AppGraph.authRepository.isLoggedIn()
        waterAccount = AppGraph.authRepository.currentAccount()
        timelineVm.reload()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("首页") },
                actions = {
                    IconButton(onClick = { showModuleEditor = true }) {
                        Icon(Icons.Filled.Tune, contentDescription = "自定义首页模块")
                    }
                    IconButton(onClick = onOpenDiagnostics) {
                        Icon(Icons.Filled.MoreHoriz, contentDescription = "登录状态")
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
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：内容从胶囊底下穿过，这里垫出尾部余量（见 DOCK_CLEARANCE）。
                .padding(bottom = DOCK_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            if (!loggedIn.value) {
                LoginPromptCard(onOpenLogin)
            }

            // 模块按用户自定义的顺序渲染；隐藏的模块直接不出现。
            moduleLayout.forEach { (moduleId, visible) ->
                if (!visible) return@forEach
                when (moduleId) {
                    TodayModules.TODAY_MODULE_TIMELINE ->
                        // ① 今天的时间轴：上课 / 已完成的专注（课间空档不画，见 TodayTimelineCard 的注释）
                        TodayTimelineCard(state = timeline, onOpenSchedule = onOpenSchedule)

                    TodayModules.TODAY_MODULE_EXPRESS ->
                        // ①.5 快递：四平台取件码聚合入口（卡片本身不联网，角标读快递页上次刷新的缓存）
                        ExpressHomeCard(onOpen = onOpenExpress)

                    TodayModules.TODAY_MODULE_SCHEDULE ->
                        // ② 今天的日程：自己在课表里加的（没有就不显示这张卡）
                        TodayCustomScheduleCard(
                            entries = timeline.customEntries,
                            onOpenSchedule = onOpenSchedule,
                        )

                    TodayModules.TODAY_MODULE_GRADES ->
                        QuickEntryCard(
                            icon = Icons.Filled.Grade,
                            title = "成绩查询",
                            subtitle = "教务各学期成绩",
                            onOpen = onOpenGrades,
                        )

                    TodayModules.TODAY_MODULE_WATER_ELEC ->
                        QuickEntryCard(
                            icon = Icons.Filled.WaterDrop,
                            title = "宿舍水电",
                            subtitle = waterSnapshot?.let { snapshot ->
                                buildString {
                                    append("剩余 ${formatKwh(snapshot.balance)} 度")
                                    snapshot.estimatedDays?.let { append(" · 约可用 $it 天") }
                                }
                            } ?: if (waterAccount.isNullOrBlank()) {
                                "登录后查询 · 长按配置链接"
                            } else {
                                "查看绑定宿舍与近 7 天用电"
                            },
                            onOpen = onOpenWaterElec,
                            onLongClick = { showWaterLinkDialog = true },
                        )

                    TodayModules.TODAY_MODULE_NET_REPAIR ->
                        QuickEntryCard(
                            icon = Icons.Filled.Router,
                            title = "网络报修",
                            subtitle = "宿舍网络故障报修",
                            onOpen = onOpenNetRepair,
                        )

                    TodayModules.TODAY_MODULE_LIBRARY ->
                        QuickEntryCard(
                            icon = Icons.Filled.LocalLibrary,
                            title = "图书馆",
                            subtitle = "学校原版网页",
                            onOpen = onOpenLibrary,
                        )
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }

    if (showModuleEditor) {
        TodayModuleEditorSheet(
            layout = moduleLayout,
            onDismiss = { showModuleEditor = false },
            onSave = { order, hidden ->
                showModuleEditor = false
                scope.launch {
                    AppGraph.uiPrefsStore.setTodayModules(order, hidden)
                }
            },
        )
    }

    if (showWaterLinkDialog) {
        WaterElecLinkDialog(
            current = uiPrefs?.waterElecUrl,
            onDismiss = { showWaterLinkDialog = false },
            onSave = { url ->
                showWaterLinkDialog = false
                scope.launch { AppGraph.uiPrefsStore.setWaterElecUrl(url) }
            },
        )
    }
}

/**
 * 宿舍水电链接编辑框。
 *
 * 登录后的原生查询只使用当前学号，不读取这里链接中的身份。此设置保留给未登录兼容查询
 * 以及打开完美校园 H5；留空 = 回到内置的学校入口。
 */
@Composable
private fun WaterElecLinkDialog(
    current: String?,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("宿舍水电链接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "未登录时可用完美校园水电页链接兼容查询；登录后会自动改用 App 当前学号。" +
                        "此链接也用于打开完美校园网页版进行充值。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("https://xqh5.17wanxiao.com/…") },
                    singleLine = false,
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("保存") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(null) }) { Text("恢复默认") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/**
 * 首页模块自定义编辑器：每行一个模块——可见开关 + 上/下移按钮。
 * 时间轴固定可见（首页的核心），只能调序。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodayModuleEditorSheet(
    layout: List<Pair<String, Boolean>>,
    onDismiss: () -> Unit,
    onSave: (order: List<String>, hidden: Set<String>) -> Unit,
) {
    // 本地编辑态：确认时才落盘
    val items = remember(layout) { mutableStateListOf<Pair<String, Boolean>>().apply { addAll(layout) } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("自定义首页模块", style = MaterialTheme.typography.titleLarge)
            Text(
                "「今天的时间轴」是首页核心，始终显示；其余模块可隐藏、可调序。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            items.forEachIndexed { index, (id, visible) ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 可见开关（时间轴没有）
                    if (id in TodayModules.HIDEABLE) {
                        Checkbox(
                            checked = visible,
                            onCheckedChange = { v ->
                                items[index] = id to v
                            },
                        )
                    } else {
                        Spacer(Modifier.width(48.dp))
                    }
                    Text(
                        TodayModules.LABELS[id].orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (visible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    // 上移/下移（时间轴恒在第一，不给它按钮）
                    if (index > 1) {
                        IconButton(onClick = {
                            if (index > 1) items.move(index, index - 1)
                        }) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "上移")
                        }
                    } else {
                        Spacer(Modifier.width(48.dp))
                    }
                    if (index > 0 && index < items.size - 1) {
                        IconButton(onClick = { items.move(index, index + 1) }) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "下移")
                        }
                    }
                }
            }
            Button(
                onClick = { onSave(items.map { it.first }, items.filter { !it.second }.map { it.first }.toSet()) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("保存") }
        }
    }
}

/** Compose 的 StateList 没有现成的 move：摘出再插回去 */
private fun SnapshotStateList<Pair<String, Boolean>>.move(from: Int, to: Int) {
    if (from == to || from !in indices || to !in indices) return
    val item = removeAt(from)
    add(to, item)
}

@Composable
private fun LoginPromptCard(onOpenLogin: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("未登录", style = MaterialTheme.typography.titleMedium)
            Text("登录广东科贸职业学院统一身份认证后，可以同步课表、查询成绩与学籍信息。", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpenLogin) {
                Icon(Icons.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("登录")
            }
        }
    }
}

/**
 * 快速入口卡（首页）：一行紧凑卡，「更多」页 Entry 的首页变体。不做多余装饰。
 *
 * [onLongClick] 只有宿舍水电用：那个页面的 token 会过期，长按可以粘贴新链接。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickEntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val modifier = if (onLongClick == null) {
        Modifier.fillMaxWidth().clickable(onClick = onOpen)
    } else {
        Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onLongClick)
    }
    GlassCard(modifier = modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

/** 37.0 → "37"、36.5 → "36.5"：电量的整数不显示多余的 .0 */
private fun formatKwh(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format("%.1f", v)
