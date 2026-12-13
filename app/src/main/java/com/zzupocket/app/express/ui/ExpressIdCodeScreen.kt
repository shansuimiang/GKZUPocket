package com.zzupocket.app.express.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.express.core.model.Platform

/** 从 Compose 的 Context 找到宿主 Activity（全屏亮码时改窗口亮度用） */
private fun android.content.Context.findHostActivity(): android.app.Activity? {
    var ctx = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is android.app.Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** 四平台标识色（只用于圆点/强调，不引入品牌图片资源） */
private fun Platform.accent(): Color = when (this) {
    Platform.PDD -> Color(0xFFE02E24)
    Platform.TAOBAO -> Color(0xFFFF5000)
    Platform.JD -> Color(0xFFE1251B)
    Platform.SF -> Color(0xFF1B1B1B)
}

/**
 * 身份码页（原 MaShangQu `IdCodeScreen` 的四平台版本）。
 *
 * 保留的上游行为：
 * - 平台切换 + 大号 CODE128 身份码 + 码号明文；
 * - 单击刷新 / 双击全屏；「全屏亮码」自动拉满屏幕亮度、条码旋转 90° 铺满长边；
 * - 「全部平台码」一屏四码；服务端到期倒计时与自动重取；
 * - 淘宝菜鸟档案未激活（waybill-5026）引导弹窗。
 *
 * 与原版差异：只有四个平台（无如意邻里）；未登录时引导去本 App 的「快递账号」页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpressIdCodeScreen(
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    viewModel: ExpressIdCodeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsState()
    val platforms = Platform.entries.toList()

    var fullscreen by remember { mutableStateOf(false) }
    var showAllCodes by remember { mutableStateOf(false) }

    if (state.needCainiaoActivate) {
        CainiaoActivateDialog(
            onDismiss = viewModel::dismissCainiaoActivate,
            onNeverShow = viewModel::neverShowCainiaoActivate,
        )
    }

    // 回到本页自动刷新（30s 节流；身份码带有效期，切出去再回来要拿新的）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        PullToRefreshBox(
            isRefreshing = state.loading,
            onRefresh = { viewModel.refreshAll(force = true) },
            modifier = Modifier
                .padding(pad)
                .fillMaxSize(),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                IdCodeHeader(
                    state = state,
                    platforms = platforms,
                    onBack = onBack,
                    onRefresh = { viewModel.refreshAll(force = true) },
                    onSelect = viewModel::select,
                )

                val code = state.codes[state.selected]
                if (code == null) {
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "暂无身份码",
                                    textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "下拉刷新，或先去账号页登录${state.selected.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(10.dp))
                                TextButton(onClick = onOpenAccount) { Text("去账号页") }
                            }
                        }
                    }
                } else {
                    Column(Modifier.padding(20.dp)) {
                        IdCodeCard(
                            platform = state.selected,
                            content = code.content,
                            countdown = viewModel,
                            onTapRefresh = { viewModel.refreshAll(force = true) },
                            onDoubleTap = { fullscreen = true },
                        )

                        if (state.isReal[state.selected] == false) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "⚠ 该平台未登录或登录态已失效，请到「快递账号」页登录后刷新。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { fullscreen = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Outlined.Fullscreen, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("全屏亮码")
                            }
                            Button(
                                onClick = { showAllCodes = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary,
                                ),
                            ) {
                                Icon(Icons.Filled.GridView, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("全部平台码")
                            }
                        }
                    }
                }
            }
        }
    }

    // 全部平台码：四码均分屏高，免滚动一次看全
    if (showAllCodes) {
        Dialog(
            onDismissRequest = { showAllCodes = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures(onTap = { showAllCodes = false }) }
                    .padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.padding(12.dp), color = Color.White)
                }
                platforms.forEach { p ->
                    val c = state.codes[p]
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(p.label, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        if (c != null) {
                            ExpressBarcodeImage(
                                content = c.content,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp),
                                contentDescription = "${p.label}身份码条形码",
                            )
                            Text(
                                c.content,
                                fontSize = 13.sp,
                                letterSpacing = 2.sp,
                                color = Color.White,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                        } else {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Text("暂无身份码（未登录或拉取失败）", fontSize = 13.sp, color = Color.Gray)
                            }
                        }
                    }
                }
                Text("单击屏幕退出", fontSize = 13.sp, color = Color.Gray)
            }
        }
    }

    // 单平台全屏：亮度拉满 + 条码旋转 90° 吃满长边（与原版一致）
    if (fullscreen) {
        val code = state.codes[state.selected]
        val context = LocalContext.current
        val activity = remember(context) { context.findHostActivity() }
        DisposableEffect(activity) {
            val window = activity?.window
            if (window != null) {
                val prev = window.attributes.screenBrightness
                val lp = window.attributes
                lp.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                window.attributes = lp
                onDispose {
                    val restore = window.attributes
                    restore.screenBrightness = prev
                    window.attributes = restore
                }
            } else {
                onDispose { }
            }
        }
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .pointerInput(Unit) { detectTapGestures(onTap = { fullscreen = false }) },
                contentAlignment = Alignment.Center,
            ) {
                if (code != null) {
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .size(width = maxHeight, height = maxWidth)
                                .rotate(90f),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                ExpressBarcodeImage(
                                    content = code.content,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.Center),
                                    width = 3000,
                                    height = 1100,
                                    contentDescription = "身份码条形码（全屏）",
                                    contentScale = ContentScale.FillWidth,
                                )
                                Text(
                                    code.content,
                                    fontSize = 13.sp,
                                    letterSpacing = 1.sp,
                                    color = Color(0xFF1A1B23),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdCodeHeader(
    state: ExpressIdCodeUiState,
    platforms: List<Platform>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelect: (Platform) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text("身份码", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "亮码取件 · ${platforms.size} 个平台",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRefresh) {
                if (state.loading) {
                    CircularProgressIndicator(
                        Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.5.dp,
                    )
                } else {
                    Icon(
                        Icons.Filled.Refresh,
                        "刷新",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (p in platforms) {
                val selected = p == state.selected
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable { onSelect(p) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        p.label,
                        fontSize = 13.sp,
                        maxLines = 1,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun IdCodeCard(
    platform: Platform,
    content: String,
    countdown: ExpressIdCodeViewModel,
    onTapRefresh: () -> Unit,
    onDoubleTap: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .pointerInput(content) {
                detectTapGestures(
                    onTap = { onTapRefresh() },
                    onDoubleTap = { onDoubleTap() },
                )
            },
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(platform.accent(), CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    platform.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1A1B23),
                )
            }
            Spacer(Modifier.height(16.dp))

            ExpressBarcodeImage(
                content = content,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(10f / 3f),
                contentDescription = "身份码条形码",
            )

            Spacer(Modifier.height(16.dp))
            Text(
                content,
                fontSize = 20.sp,
                letterSpacing = 3.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1A1B23),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IdCodeCountdownBadge(countdown)
                Box(
                    Modifier
                        .background(Color(0xFFF1F0F8), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text("单击刷新 · 双击全屏", fontSize = 12.sp, color = Color(0xFF46464F))
                }
            }
        }
    }
}

/** 倒计时徽章：只 collect 倒计时这一条流，秒跳不会带着整页（含条码）重组 */
@Composable
private fun IdCodeCountdownBadge(vm: ExpressIdCodeViewModel) {
    val sec by vm.countdown.collectAsState()
    sec?.let {
        Box(
            Modifier
                .background(Color(0xFFF1F0F8), RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(
                "服务端对齐刷新 ${it / 60}:${(it % 60).toString().padStart(2, '0')}",
                fontSize = 12.sp,
                color = Color(0xFF46464F),
            )
        }
    }
}

/**
 * 淘宝身份码被拒（waybill-5026 手淘用户不存在）引导：
 * 账号在菜鸟侧还没有档案，点链接去淘宝打开一次菜鸟驿站激活后再回来刷新。
 */
@Composable
private fun CainiaoActivateDialog(onDismiss: () -> Unit, onNeverShow: () -> Unit) {
    val context = LocalContext.current
    val links = listOf(
        "菜鸟驿站·身份码" to
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code",
        "菜鸟驿站·学堂" to
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/school",
    )
    fun open(url: String) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("需要激活菜鸟驿站") },
        text = {
            Column {
                Text(
                    "淘宝账号在菜鸟驿站暂无档案，暂无法获取身份码。" +
                        "点击下方链接跳转淘宝，打开一次菜鸟驿站完成激活后，回到本页刷新即可。",
                )
                Spacer(Modifier.height(12.dp))
                for ((label, url) in links) {
                    Text(
                        label,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { open(url) }
                            .padding(vertical = 6.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("我知道了") } },
        dismissButton = {
            TextButton(onClick = onNeverShow) {
                Text("不再展示", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}
