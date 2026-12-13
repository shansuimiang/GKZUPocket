package com.zzupocket.app.ui.campus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.LocalShowDescriptions
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import kotlinx.coroutines.launch

/**
 * 「更多」= 分组入口页（广东科贸职业学院版）。
 *
 * 原生功能：账号（统一身份认证登录）、成绩、学籍信息。
 * 学校网页功能：图书馆、校园统一支付平台（App 内 WebView 打开学校原版页面）。
 * 只放用户功能入口；登录状态/会话诊断收在「账号」页里。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenGrades: () -> Unit = {},
    onOpenStudentInfo: () -> Unit = {},
    onOpenPortals: () -> Unit = {},
    onOpenAic: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenPay: () -> Unit = {},
    onOpenWaterElec: () -> Unit = {},
    onOpenNetRepair: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenWidgetSettings: () -> Unit = {},
    onOpenXuexitongAccount: () -> Unit = {},
) {
    var loggedIn by remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    // 从登录页返回时重新读一次：这一页没有自己的 ViewModel，否则会一直显示"登录 / 切换账号"
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn = AppGraph.authRepository.isLoggedIn()
    }

    val scope = rememberCoroutineScope()
    // 学习通是另一套账号：这里直接观察仓库状态，不需要再建一个 ViewModel
    val xt by AppGraph.xuexitongRepository.state.collectAsStateWithLifecycle()
    // 「显示描述」是全局偏好：改一下 AppNav 根部的 CompositionLocal 就会全树重组
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    Scaffold(
        topBar = { TopAppBar(title = { Text("更多") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：垫出尾部余量，末尾条目能完整滚出胶囊
                .padding(bottom = DOCK_CLEARANCE),
        ) {
            GroupTitle("账号")
            EntryCard {
                // 登录态直接写进副标题，一个入口两种状态。
                // 已登录时别把用户丢到登录表单上。
                Entry(
                    Icons.Filled.Person,
                    "账号",
                    if (loggedIn) "已登录" else "未登录 · 点这里登录",
                    if (loggedIn) onOpenDiagnostics else onOpenLogin,
                    // 登录态是状态，不是描述：关掉「显示描述」也必须留着
                    alwaysShowSubtitle = true,
                )
                Entry(Icons.Filled.Info, "关于", "数据来源与隐私", onOpenAbout)
            }

            GroupTitle("教务")
            EntryCard {
                Entry(Icons.Filled.Grade, "成绩查询", "广东科贸职业学院教务 · 各学期成绩", onOpenGrades)
                Entry(Icons.Filled.School, "学籍信息", "教务学籍卡片（姓名 / 院系 / 专业 / 班级）", onOpenStudentInfo)
                // 正方有二十多个功能（考试 / 评教 / 选课 / 培养方案 / 空教室…），
                // 全部写原生解析器不现实：学校改版一次就得全改。这些走"带会话的网页直达"。
                Entry(
                    Icons.Filled.MenuBook,
                    "教务系统（完整版）",
                    "考试安排 / 培养方案 / 评教 / 选课 / 空教室 · 学校原版页面",
                    onOpenPortals,
                )
                Entry(
                    Icons.Filled.AccountCircle,
                    "AIC 智能校园",
                    "微信里打开的学生中心 · 成绩 / 课表 / 一卡通",
                    onOpenAic,
                )
            }

            GroupTitle("学习")
            EntryCard {
                // 学习通是独立账号（超星自己的通行证），不跟学校统一身份认证共用。
                // 副标题直接写状态：接没接上、还有几条没看，一眼就知道。
                Entry(
                    Icons.Filled.MenuBook,
                    "学习通",
                    when {
                        !xt.connected -> "未连接 · 作业 / 签到 / 课程通知聚合"
                        xt.unreadCount > 0 -> "已连接 · ${xt.unreadCount} 条未读"
                        else -> "已连接 · 暂无未读"
                    },
                    onOpenXuexitongAccount,
                    alwaysShowSubtitle = true,
                    badge = xt.connected && xt.unreadCount > 0,
                )
            }

            GroupTitle("学校服务（网页）")
            EntryCard {
                Entry(Icons.Filled.EventSeat, "图书馆", "学校图书馆原版网页（检索 / 我的图书馆）", onOpenLibrary)
                Entry(Icons.Filled.Payments, "校园统一支付平台", "缴费原版网页（pay.gdkm.edu.cn）", onOpenPay)
                Entry(
                    Icons.Filled.WaterDrop,
                    "宿舍水电",
                    "剩余电量 / 用电明细（完美校园）",
                    onOpenWaterElec,
                )
                Entry(
                    Icons.Filled.Router,
                    "网络报修",
                    "宿舍网络故障报修（xsbx.gdkm.edu.cn）",
                    onOpenNetRepair,
                )
            }

            GroupTitle("外观")
            EntryCard {
                Entry(Icons.Filled.Palette, "配色与深色模式", "配色与深浅色", onOpenAppearance)
            }

            GroupTitle("界面")
            EntryCard {
                ListItem(
                    headlineContent = { Text("显示描述") },
                    // 开关自己这行说明也受控：关掉后整行只留标题 + 开关，不占副标题高度
                    supportingContent = if (prefs.showDescriptions) {
                        { DescriptionText("开启时显示原理、例外与错误原因") }
                    } else {
                        null
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.showDescriptions,
                            onCheckedChange = {
                                scope.launch { AppGraph.uiPrefsStore.setShowDescriptions(it) }
                            },
                        )
                    },
                )
                ListItem(
                    headlineContent = { Text("底栏显示「专注」") },
                    // 专注页只有底栏这一个入口：关掉之后就真的进不去了。说明必须写出来，
                    // 否则用户会以为是"藏起来了"，找不到别的地方进。
                    supportingContent = if (prefs.showDescriptions) {
                        { DescriptionText("关闭后底栏不再显示「专注」，专注页也没有别的入口") }
                    } else {
                        null
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.showFocusInDock,
                            onCheckedChange = {
                                scope.launch { AppGraph.uiPrefsStore.setShowFocusInDock(it) }
                            },
                        )
                    },
                )
            }

            GroupTitle("小组件")
            EntryCard {
                Entry(
                    Icons.Filled.SettingsInputAntenna,
                    "小组件设置",
                    "时间 / 地点 / 行样式 · 各桌面组件",
                    onOpenWidgetSettings,
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    // 与卡片的屏幕边距（16dp）对齐；今天/课表页的页边距也是 16dp，全局一个节奏
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(content = { content() })
    }
}

@Composable
private fun Entry(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    /** 登录态这类状态文案：即使关掉「显示描述」也要常显 */
    alwaysShowSubtitle: Boolean = false,
    /** 「有新东西」角标：图标右上角一枚小圆点 */
    badge: Boolean = false,
) {
    val enabled = onClick != null
    // 描述性副标题受开关控制；关掉时整个 supportingContent 为 null，
    // ListItem 收成单行高度，不是留一块空白。
    val shownSubtitle = subtitle.takeIf { alwaysShowSubtitle || LocalShowDescriptions.current }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (shownSubtitle != null) {
            {
                Text(
                    shownSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Box {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
                if (badge) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                }
            }
        },
        trailingContent = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        },
        modifier = if (enabled) Modifier.clickable(onClick = onClick!!) else Modifier,
    )
}
