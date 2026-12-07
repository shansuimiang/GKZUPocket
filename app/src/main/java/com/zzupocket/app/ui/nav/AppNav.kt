package com.zzupocket.app.ui.nav

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.gdkm.GdkmPortals
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.ui.about.AboutScreen
import com.zzupocket.app.ui.settings.WidgetSettingsScreen
import com.zzupocket.app.ui.theme.rememberEffectiveDark
import com.zzupocket.app.ui.components.LocalShowDescriptions
import com.zzupocket.app.ui.campus.CampusScreen
import com.zzupocket.app.ui.diag.DiagnosticsScreen
import com.zzupocket.app.ui.focus.FocusScreen
import com.zzupocket.app.ui.focus.FocusStatsScreen
import com.zzupocket.app.ui.login.LoginScreen
import com.zzupocket.app.ui.schedule.BackgroundCropScreen
import com.zzupocket.app.ui.schedule.CourseOverviewScreen
import com.zzupocket.app.ui.schedule.DisplaySettingsScreen
import com.zzupocket.app.ui.schedule.ScheduleScreen
import com.zzupocket.app.ui.settings.AppearanceScreen
import com.zzupocket.app.ui.schedule.WallpaperLayers
import com.zzupocket.app.ui.schedule.rememberScheduleBackground
import com.zzupocket.app.ui.today.TodayScreen
import com.zzupocket.app.ui.gdkm.GradesScreen
import com.zzupocket.app.ui.gdkm.SchoolPortalsScreen
import com.zzupocket.app.ui.gdkm.StudentInfoScreen
import com.zzupocket.app.ui.gdkm.WaterElecScreen
import com.zzupocket.app.ui.web.SchoolWebScreen
import com.zzupocket.app.ui.web.SchoolWebUrls
import com.zzupocket.app.ui.web.WeChatBridgeScreen

enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    /** 未选中态用线性版本（M3 惯例：outlined ↔ filled 区分选中），悬浮胶囊 dock 用 */
    val outlinedIcon: ImageVector,
) {
    TODAY(AppRoutes.TODAY, "首页", Icons.Filled.Today, Icons.Outlined.Today),
    SCHEDULE(AppRoutes.SCHEDULE, "课表", Icons.Filled.CalendarMonth, Icons.Outlined.CalendarMonth),
    FOCUS(AppRoutes.FOCUS, "专注", Icons.Filled.Timer, Icons.Outlined.Timer),
    CAMPUS(AppRoutes.CAMPUS, "更多", Icons.Filled.Apps, Icons.Outlined.Apps),
}

/** 非 tab 的全屏页面：这些路由下不显示底部导航栏 */
private const val ROUTE_LOGIN = "login"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_OVERVIEW = "course_overview"
private const val ROUTE_DISPLAY = "display_settings"
private const val ROUTE_FOCUS_STATS = "focus_stats"
private const val ROUTE_BG_CROP = "background_crop"
private const val ROUTE_GRADES = "grades"
private const val ROUTE_STUDENT_INFO = "student_info"
private const val ROUTE_LIBRARY = "library_web"
private const val ROUTE_PAY = "pay_web"

/** 宿舍水电原生页（完美校园 servlet，openid+学号即可查询） */
private const val ROUTE_WATER_ELEC = "water_elec"

/** 完美校园 H5 原文：充值、账单等网页操作走这条（链接见 UiPrefs.waterElecUrl） */
private const val ROUTE_WATER_ELEC_WEB = "water_elec_h5"

/** 网络报修（xsbx.gdkm.edu.cn，走学校 WebVPN + 统一认证） */
private const val ROUTE_NET_REPAIR = "net_repair_web"

/** 教务 / AIC 门户的网页直达列表（带会话 Cookie 打开学校原版页面） */
private const val ROUTE_PORTALS = "school_portals"

/** 单个网页入口：`web/{key}`，key 取自 [GdkmPortals]，地址由 key 反查而不是塞进路由 */
private const val ROUTE_WEB = "web"
private const val ARG_WEB_KEY = "key"

/**
 * 强制用内置浏览器打开 `web/{key}`。
 *
 * 只给「需要在微信里打开」的入口做兜底：正常路径是 `web/{key}` → [WeChatBridgeScreen]
 * （把链接交给微信），用户坚持要试内置浏览器时才走到这里。
 */
private const val ROUTE_RAW_WEB = "rawweb"

private const val ROUTE_ABOUT = "about"
private const val ROUTE_APPEARANCE = "appearance"
private const val ROUTE_WIDGET_SETTINGS = "widget_settings"

/** 拼装 [ROUTE_WEB] 的实际路径 */
private fun webRoute(key: String): String = "$ROUTE_WEB/${Uri.encode(key)}"

/** 拼装 [ROUTE_RAW_WEB] 的实际路径（跳过微信转场，强制内置浏览器） */
private fun rawWebRoute(key: String): String = "$ROUTE_RAW_WEB/${Uri.encode(key)}"

/** "重新裁剪"时用这个占位值代替相册 URI */
private const val CROP_SOURCE_SAVED = "saved"

@Composable
fun AppNav(initialRoute: String? = null, routeToken: Int = 0) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val context = LocalContext.current
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())
    val dockDestinations = Destination.entries.filter {
        it != Destination.FOCUS || prefs.showFocusInDock
    }
    val showBottomBar = dockDestinations.any { it.route == currentRoute }

    /**
     * 切到某个 tab。
     *
     * ⚠️ **所有"进 tab"的路径都必须走这里**，包括桌面小组件带进来的路由。
     *
     * 曾经小组件是用裸 `navController.navigate("schedule")` 把课表压栈的，
     * 绕过了下面这套 saveState/restoreState 记账；结果"今天"那一格保存的回退栈里
     * 夹着一个课表条目，之后每次点「今天」都会被 `restoreState` 原样恢复成课表 ——
     * 表现出来就是"从组件进来以后点今天没反应"（真机复现：课表页点今天仍在课表页，
     * 从专注页点今天又被弹回课表页）。对照组：正常从今天页点课表再点回来，一切正常。
     */
    fun switchTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // 桌面小组件点进来时带的路由（点课表 → 课表页）。
    //
    // 刻意**不把它当成 NavHost 的 startDestination**：那样返回栈里就只剩目标页一个，
    // 按返回键会直接退出 App。这里是先落到今天页（startDestination），再把目标页压上去 ——
    // 和用户从「更多」点进子页的手感一致，返回键回到今天页。
    //
    // routeToken 每收到一次组件点击就 +1：同一个路由连点两次也得能再跳一次
    // （只拿路由字符串当 key 的话值没变、effect 不重跑，看起来就是"点组件没反应"）。
    LaunchedEffect(initialRoute, routeToken) {
        if (initialRoute == null || initialRoute == Destination.TODAY.route) return@LaunchedEffect
        if (Destination.entries.any { it.route == initialRoute }) {
            // tab 路由：必须和点底栏走同一条路径，否则会污染 tab 的 save/restore 状态（见 switchTab）
            switchTab(initialRoute)
        } else {
            // 非 tab 的整页：就是普通压栈，和 App 内点进去一样
            navController.navigate(initialRoute)
        }
    }

    // 壁纸只认「课表」这一页；切到别的 tab 就不画
    val wallpaperActive = currentRoute == Destination.SCHEDULE.route &&
        prefs.backgroundPath != null
    val wallpaper = rememberScheduleBackground(
        context = context,
        path = prefs.backgroundPath.takeIf { wallpaperActive },
        version = prefs.backgroundVersion,
    )
    val transparentBar = wallpaperActive && wallpaper != null && prefs.wallpaperNavBar
    // dock 胶囊的透明度：壁纸模式尊重"透明导航栏"偏好（更透），其余页面 0.5 ——
    // 半透明 + 细描边 + 无阴影，是所有页面同一套配方：胶囊融进页面底色，
    // 不再出现"一圈不是背景色的色带"（surfaceContainerHighest 实底 + 渐变衬底的教训）。
    val dockAlpha = if (transparentBar) 0.35f else 0.5f
    // dock 同样跟「生效深浅」同口径：深色非壁纸档直接用页面的 surface（保留颜色/
    // 对比度染色后也一致），无手工混合。rc6 又拆掉两处深色暗源：
    // ① 6dp 投影在深底上是一圈"更黑的晕"，深色非壁纸档降到 1dp tonal 微浮起；
    // ② 壁纸透明档是刻意浮在照片上的，保留 6dp 自由浮起。
    val dockDark = rememberEffectiveDark(prefs.darkMode)
    val dockColor = when {
        transparentBar -> MaterialTheme.colorScheme.surface.copy(alpha = dockAlpha)
        dockDark -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.surface.copy(alpha = dockAlpha)
    }
    val dockElevation = when {
        transparentBar -> 6.dp
        dockDark -> 1.dp
        else -> 6.dp
    }

    // 液态玻璃（Kyant0/AndroidLiquidGlass 的 backdrop 库）：
    // 先把"底下那层内容"录进一个 layer，玻璃胶囊再对它做模糊 + 折射 + 边缘高光 ——
    // 所以效果跟着底下真的内容变，不是一张固定的半透明贴图。
    val glassBackdrop = rememberLayerBackdrop()

    // 「显示描述」下发到整棵 Compose 树（含各页面自己的 AlertDialog）：
    // 开关一拨 → prefs 发新值 → 这里重组 → 所有 DescriptionText 立刻随之出现/消失。
    CompositionLocalProvider(LocalShowDescriptions provides prefs.showDescriptions) {
    Box(
        Modifier
            .fillMaxSize()
            // 悬浮胶囊四周露出的 window 底色默认纯白，和动态取色后的页面 surface
            // （带主题色调）对不上——尤其 dock 脚下那条，看着像"另一块白色"。
            // 浅色壁纸模式下这层被壁纸盖住，无感；普通页面统一成主题 surface。
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // ①～③ 壁纸图层：铺满整屏，包括顶部栏和底部导航栏的下面
        if (wallpaperActive && wallpaper != null) {
            WallpaperLayers(image = wallpaper, prefs = prefs)
        }

        // ④ 页面内容。外壳透明；**不再挂 Scaffold.bottomBar** —— 那会把内容区
        // 扣掉 dock 高度，滚动到底就能看出底部"被占用了一块"（用户 10-26 反馈）。
        // dock 改为下面的覆盖层：内容全高铺满，滚动时从胶囊底下穿过，才是真悬浮。
        Scaffold(
            // ⚠️ 把外层内边距全量清零：顶部内边距由各页面自己的 TopAppBar 处理，
            // 底部由覆盖层自己的 navigationBarsPadding 处理。
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                // ⚠️ 只把**页面内容**录进 backdrop，胶囊自己必须留在这层**外面**。
                // 1.3.0 曾把胶囊一起包进来（胶囊在同一个挂了 layerBackdrop 的 Box 里），
                // 结果 layer 把"画自己的那个节点"也录了进去，RenderNode 树里出现自引用，
                // 首帧 prepareTreeImpl 就无限递归 → 栈溢出 SIGSEGV，应用一启动就闪退。
                Box(
                    Modifier
                        .fillMaxSize()
                        .layerBackdrop(glassBackdrop),
                ) {
                NavHost(
                    navController = navController,
                    startDestination = Destination.TODAY.route,
                ) {
                composable(Destination.TODAY.route) {
                    TodayScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                        onOpenSchedule = { switchTab(Destination.SCHEDULE.route) },
                        onOpenGrades = { navController.navigate(ROUTE_GRADES) },
                        onOpenLibrary = { navController.navigate(ROUTE_LIBRARY) },
                        onOpenWaterElec = { navController.navigate(ROUTE_WATER_ELEC) },
                        onOpenNetRepair = { navController.navigate(ROUTE_NET_REPAIR) },
                    )
                }
                composable(Destination.SCHEDULE.route) {
                    ScheduleScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenOverview = { semesterId ->
                            navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                        },
                        onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                    )
                }
                composable(Destination.FOCUS.route) {
                    FocusScreen(onOpenStats = { navController.navigate(ROUTE_FOCUS_STATS) })
                }
                composable(Destination.CAMPUS.route) {
                    CampusScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                        onOpenGrades = { navController.navigate(ROUTE_GRADES) },
                        onOpenStudentInfo = { navController.navigate(ROUTE_STUDENT_INFO) },
                        onOpenPortals = { navController.navigate(ROUTE_PORTALS) },
                        onOpenAic = { navController.navigate(webRoute("aic_home")) },
                        onOpenLibrary = { navController.navigate(ROUTE_LIBRARY) },
                        onOpenPay = { navController.navigate(ROUTE_PAY) },
                        onOpenWaterElec = { navController.navigate(ROUTE_WATER_ELEC) },
                        onOpenNetRepair = { navController.navigate(ROUTE_NET_REPAIR) },
                        onOpenAbout = { navController.navigate(ROUTE_ABOUT) },
                        onOpenAppearance = { navController.navigate(ROUTE_APPEARANCE) },
                        onOpenWidgetSettings = { navController.navigate(ROUTE_WIDGET_SETTINGS) },
                    )
                }
                composable(ROUTE_APPEARANCE) {
                    AppearanceScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_WIDGET_SETTINGS) {
                    WidgetSettingsScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen(onBack = { navController.popBackStack() })
                }
                composable(
                    route = "$ROUTE_OVERVIEW/{semesterId}",
                    arguments = listOf(navArgument("semesterId") { type = NavType.IntType }),
                ) { entry ->
                    val semesterId = entry.arguments?.getInt("semesterId") ?: return@composable
                    CourseOverviewScreen(
                        semesterId = semesterId,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_DISPLAY) {
                    DisplaySettingsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenCrop = { uri ->
                            navController.navigate("$ROUTE_BG_CROP/${Uri.encode(uri.toString())}")
                        },
                        onRecrop = {
                            navController.navigate("$ROUTE_BG_CROP/$CROP_SOURCE_SAVED")
                        },
                        // 「课程总览」从顶栏移到设置页里（顶栏只留一个设置入口）
                        onOpenOverview = { semesterId ->
                            navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                        },
                    )
                }
                composable(
                    route = "$ROUTE_BG_CROP/{source}",
                    arguments = listOf(navArgument("source") { type = NavType.StringType }),
                ) { entry ->
                    val raw = entry.arguments?.getString("source") ?: return@composable
                    BackgroundCropScreen(
                        sourceUri = if (raw == CROP_SOURCE_SAVED) {
                            null
                        } else {
                            Uri.parse(Uri.decode(raw))
                        },
                        useSavedSource = raw == CROP_SOURCE_SAVED,
                        // 裁剪完回设置页，能立刻看到缩略图和三个滑块的效果
                        onSaved = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_FOCUS_STATS) {
                    FocusStatsScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_GRADES) {
                    GradesScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                    )
                }
                composable(ROUTE_STUDENT_INFO) {
                    StudentInfoScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                    )
                }
                composable(ROUTE_PORTALS) {
                    SchoolPortalsScreen(
                        onBack = { navController.popBackStack() },
                        onOpen = { entry -> navController.navigate(webRoute(entry.key)) },
                    )
                }
                composable(
                    route = "$ROUTE_WEB/{$ARG_WEB_KEY}",
                    arguments = listOf(navArgument(ARG_WEB_KEY) { type = NavType.StringType }),
                ) { entry ->
                    val key = entry.arguments?.getString(ARG_WEB_KEY) ?: return@composable
                    val target = GdkmPortals.entryOf(key) ?: return@composable
                    if (target.weChatOnly) {
                        // 微信 OAuth 专用页（AIC 学生中心）：内置浏览器到不了，先把链接交给微信。
                        WeChatBridgeScreen(
                            title = target.title,
                            url = target.url,
                            onBack = { navController.popBackStack() },
                            onOpenInBrowser = { navController.navigate(rawWebRoute(target.key)) },
                        )
                    } else {
                        // 打开前把 App 里已登录的会话灌进 WebView（见 SchoolWebScreen 注释）：
                        // 不灌的话正方 / AIC 都会要求再登录一次，而学校 CAS 对同账号并发会话
                        // 很敏感，二次登录容易把 App 里的会话顶掉。
                        SchoolWebScreen(
                            title = target.title,
                            url = target.url,
                            onBack = { navController.popBackStack() },
                            jwCookie = if (target.withJwSession) {
                                AppGraph.authRepository.currentSessionCookie()
                            } else {
                                null
                            },
                            aicCookie = if (target.withAicSession) {
                                AppGraph.authRepository.currentPortalCookie()
                            } else {
                                null
                            },
                        )
                    }
                }
                composable(
                    route = "$ROUTE_RAW_WEB/{$ARG_WEB_KEY}",
                    arguments = listOf(navArgument(ARG_WEB_KEY) { type = NavType.StringType }),
                ) { entry ->
                    val key = entry.arguments?.getString(ARG_WEB_KEY) ?: return@composable
                    val target = GdkmPortals.entryOf(key) ?: return@composable
                    SchoolWebScreen(
                        title = target.title,
                        url = target.url,
                        onBack = { navController.popBackStack() },
                        jwCookie = if (target.withJwSession) {
                            AppGraph.authRepository.currentSessionCookie()
                        } else {
                            null
                        },
                        aicCookie = if (target.withAicSession) {
                            AppGraph.authRepository.currentPortalCookie()
                        } else {
                            null
                        },
                    )
                }
                composable(ROUTE_WATER_ELEC) {
                    // 宿舍水电：原生页。完美校园的 servlet 只要链接里的 openid+学号就能查，
                    // 不需要微信也不需要 Cookie（充值才要跳网页）。
                    WaterElecScreen(
                        onBack = { navController.popBackStack() },
                        onOpenWeb = { navController.navigate(ROUTE_WATER_ELEC_WEB) },
                    )
                }
                composable(ROUTE_WATER_ELEC_WEB) {
                    // 完美校园 H5 原文（充值、看账单都在这边），链接里带着 openid+token。
                    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
                    SchoolWebScreen(
                        title = "完美校园",
                        url = prefs?.waterElecUrl ?: GdkmPortals.WATER_ELEC_DEFAULT_URL,
                        onBack = { navController.popBackStack() },
                        jwCookie = null,
                        aicCookie = null,
                    )
                }
                composable(ROUTE_NET_REPAIR) {
                    // 网络报修：xsbx → /rump_frontend/login/ → webvpn.gdkm.edu.cn 的统一认证。
                    // 网页里过一次统一认证即可，WebView 的 Cookie 会持久化。
                    SchoolWebScreen(
                        title = "网络报修",
                        url = GdkmPortals.NET_REPAIR_URL,
                        onBack = { navController.popBackStack() },
                        jwCookie = null,
                        aicCookie = null,
                    )
                }
                composable(ROUTE_LIBRARY) {
                    // 学校图书馆原版网页（www.gdkm.edu.cn/kmtsg → 超星移动图书馆）
                    SchoolWebScreen(
                        title = "图书馆",
                        url = SchoolWebUrls.LIBRARY_URL,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_PAY) {
                    // 校园统一支付平台原版网页（缴费在网页里完成，App 不经手支付）
                    SchoolWebScreen(
                        title = "校园统一支付平台",
                        url = SchoolWebUrls.PAY_URL,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_LOGIN) {
                    LoginScreen(
                        onDone = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_DIAGNOSTICS) {
                    DiagnosticsScreen(
                        onBack = { navController.popBackStack() },
                        onLoggedOut = { navController.popBackStack() },
                    )
                }
                }
                }

                // ⑤ 悬浮胶囊 dock —— 覆盖层（对齐内容 Box 的底部）：
                // 所有页面同一配方：半透明面板 + 玻璃边 + 窄软落地影。
                // 之前的深度线索教训仍有效（阴影=tonal 大面积泛光的错，不是阴影本身的错；
                // 窄软方向影 + 上缘受光的 bevel 才是"物体浮在纸上"的读法）。
                // 现在它不再吃掉内容区，滚动内容从胶囊底下穿过 —— 真正的悬浮。
                if (showBottomBar) {
                    // dock 覆盖层化（0.33.0）后内容从胶囊底下穿过：胶囊以外的带子
                    // （左右 20dp、上下 8dp、四个圆角切角）既不绘制也不吃事件，
                    // 点击会穿透到底下的内容（issue #12：更多页滚到底，点胶囊上缘
                    // 留白会把「检测更新」弹窗拉起来）。给外层 Box 吸一层只吞 tap
                    // 的手势——不用 clickable，那会进语义树、被 TalkBack 读成
                    // 一个可点控件；detectTapGestures 也不消费 move，带子上起手
                    // 滑列表仍交给父级 scrollable。fillMaxWidth 是保险带：bounds
                    // 若随内部 Surface 改动缩水，吞 tap 也不漏。
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectTapGestures { /* 消费掉 tap，不下传 */ }
                            },
                    ) {
                        // 液态玻璃胶囊：形状、模糊、折射都由 backdrop 自己画。
                        // 不用 Surface 是因为它是**实底**——底下的内容会被挡掉，
                        // 玻璃就退化成一张半透明贴纸，看不到任何折射。
                        Box(
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                                .fillMaxWidth()
                                .height(56.dp)
                                // 玻璃下面垫一层极淡的白：效果正常时只是让胶囊边界更清楚，
                                // 万一设备/ROM 上 backdrop 画不出来（老 GPU、RenderEffect 被禁），
                                // 退化成"磨砂胶囊"而不是一条完全看不见的透明带。
                                .clip(RoundedCornerShape(28.dp))
                                .background(
                                    Color.White.copy(alpha = if (dockDark) 0.08f else 0.22f),
                                )
                                .drawBackdrop(
                                    backdrop = glassBackdrop,
                                    shape = { RoundedCornerShape(28.dp) },
                                    effects = {
                                        // 模糊把底下的字化成色块，lens 在边缘拉出玻璃的厚度感
                                        blur(18.dp.toPx())
                                        lens(24.dp.toPx(), 24.dp.toPx())
                                    },
                                ),
                        ) {
                            Row(
                                Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                dockDestinations.forEach { destination ->
                                    val selected = currentRoute == destination.route
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable { switchTab(destination.route) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        !selected -> Color.Transparent
                                                        // 深色下选中泡用 primaryContainer：比默认的
                                                        // secondaryContainer（深色调 30）亮一档，且与
                                                        // 「保留颜色」主色底是同一色相家族，更协调；
                                                        // 浅色维持 secondaryContainer 原配方
                                                        dockDark -> MaterialTheme.colorScheme.primaryContainer
                                                        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                if (selected) destination.icon else destination.outlinedIcon,
                                                contentDescription = destination.label,
                                                tint = when {
                                                    !selected -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    dockDark -> MaterialTheme.colorScheme.onPrimaryContainer
                                                    else -> MaterialTheme.colorScheme.primary
                                                },
                                                modifier = Modifier.size(23.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    } // CompositionLocalProvider
}

/**
 * 悬浮 dock 为「滚动内容」预留下的底部余量：胶囊 56 + 上下边距 16 = 72，再加 16 呼吸。
 * dock 是覆盖层后内容全高滚动（从胶囊底下穿过），达各滚动容器把这个值挂到
 * contentPadding 上，**最后一条内容才能完整滚出胶囊、不再永远压在 dock 底下**。
 */
val DOCK_CLEARANCE = 88.dp
