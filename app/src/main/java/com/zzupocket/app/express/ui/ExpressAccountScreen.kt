package com.zzupocket.app.express.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.zzupocket.app.express.core.model.Credential
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.platform.api.AppLog
import com.zzupocket.app.express.platform.pdd.PddQrClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * 账号页：4 个快递平台（拼多多 / 淘宝 / 京东 / 顺丰）的登录 / 退出 / 登录态总览。
 *
 * 与原 MaShangQu「我的」页相比，只收敛了入口位置（原为底部 Tab，现为快递页右上角），
 * 登录链路本身（短信、扫码、极验、多账号、风控页）逐条保留；
 * 「我的」里的如意邻里入口与图形码登录已按需求删除。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpressAccountScreen(
    onBack: () -> Unit,
    viewModel: ExpressAccountViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsState()
    var loginFor by remember { mutableStateOf<Platform?>(null) }
    var logOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var smsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val smsPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> smsGranted = granted }

    LaunchedEffect(state.message) {
        // 提示消费掉，避免重组时重复弹
        if (state.message != null) {
            kotlinx.coroutines.delay(2200)
            viewModel.consumeMessage()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text("快递账号", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "登录状态加密保存在本机，不上传服务器",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        state.message?.let { msg ->
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Platform.entries.forEach { platform ->
                AccountPlatformCard(
                    platform = platform,
                    loggedIn = platform in state.loggedPlatforms,
                    needRelogin = state.loginStates[platform]?.needRelogin == true,
                    durableIdentity = platform == Platform.SF && state.sfDurableIdentity,
                    onLogin = { loginFor = platform },
                    onLogout = { viewModel.logout(platform) },
                )
            }

            // 短信取件码是可选能力：给一个明确的授权入口，否则用户永远看不到那一块
            Card(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("短信取件码（可选）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (smsGranted) {
                                "已授权：只读近 3 天本机短信，在本机匹配取件码，不联网"
                            } else {
                                "允许读取短信后，可直接从驿站短信里提取取件码"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!smsGranted) {
                        OutlinedButton(
                            onClick = { smsPermission.launch(Manifest.permission.READ_SMS) },
                        ) { Text("去授权") }
                    } else {
                        Text(
                            "已开启",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.refreshLoginStates(force = true) }) {
                    Text("刷新登录状态")
                }
                OutlinedButton(onClick = { logOpen = true }) { Text("查看日志") }
            }
            Text(
                "提示：这些平台没有公开的取件码接口，登录与查询走的是 App 自身协议。" +
                    "若平台改版，可能出现登录失败或查不到码，可在「查看日志」里复制日志排查。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 10.dp),
            )
            Spacer(Modifier.height(20.dp))
        }
    }

    loginFor?.let { platform ->
        val loggedIn = platform in state.loggedPlatforms
        LaunchedEffect(platform, loggedIn) {
            if (loggedIn) {
                // 凭据落库后自动收起登录表单，回到四平台账号列表；成功提示仍保留。
                loginFor = null
            }
        }
        PlatformLoginSheet(
            platform = platform,
            state = state,
            vm = viewModel,
            onDismiss = { loginFor = null },
        )
    }

    // 拼多多扫码 + 二次验证
    if (state.pddQrOpen) {
        PddQrLoginDialog(
            qrContent = state.pddQrContent,
            hint = state.pddQrHint,
            smsVerifySent = state.pddSmsVerifySent,
            quiz = state.pddQuiz,
            quizMsg = state.pddQuizMsg,
            busy = state.busy,
            onSubmitSms = viewModel::pddVerifySms,
            onAnswerQuiz = viewModel::pddAnswerQuiz,
            onDismiss = viewModel::dismissPddQr,
        )
    }

    // 拼多多官方二次验证页
    state.pddVerifyUrl?.let { url ->
        ExpressWebViewDialog(
            title = "拼多多安全验证",
            url = url,
            tip = "在页面内完成验证，出现登录态后自动保存",
            onClose = viewModel::pddDismissVerifyUrl,
            actionLabel = "我已验证完成",
            onAction = viewModel::pddManualFinishVerify,
            onCookieHeader = { header ->
                val cookies = header.split("; ").filter { it.contains("=") }
                    .associate { it.substringBefore("=") to it.substringAfter("=") }
                viewModel.pddDetectLogin(cookies)?.let(viewModel::onPddWebViewCredential)
            },
        )
    }

    // 京东滑块
    state.jdCaptchaUrl?.let { url ->
        ExpressJdCaptchaDialog(
            url = url,
            onCaptcha = viewModel::jdOnCaptchaResult,
            onDismiss = viewModel::jdDismissCaptcha,
        )
    }

    // 顺丰极验
    if (state.sfGeetestOpen) {
        ExpressSfGeetestDialog(
            onCaptcha = viewModel::sfOnCaptchaResult,
            onDismiss = viewModel::sfDismissCaptcha,
        )
    }

    // 淘宝多账号选择
    if (state.tbAccounts.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = viewModel::tbDismissAccountSelect,
            title = { Text("选择要登录的淘宝账号") },
            text = {
                Column {
                    state.tbAccounts.forEach { acc ->
                        TextButton(
                            onClick = { viewModel.tbSelectAccount(acc.uniqId) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                acc.nick + if (acc.mostFrequent) "（常用）" else "",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = viewModel::tbDismissAccountSelect) { Text("取消") }
            },
        )
    }

    // 淘宝 iv 风控页
    state.tbRiskUrl?.let { url ->
        ExpressWebViewDialog(
            title = "淘宝身份验证",
            url = url,
            tip = "在页面内完成验证，出现登录态后自动收尾",
            presetCookies = state.tbWebviewCookies,
            onClose = viewModel::tbDismissRiskCheck,
            onCookieHeader = { header ->
                if (header.contains("cookie2=") && header.contains("unb=")) {
                    viewModel.tbRiskCheckPassed(header)
                }
            },
        )
    }

    if (logOpen) {
        AlertDialog(
            onDismissRequest = { logOpen = false },
            title = { Text("运行日志") },
            text = {
                Text(
                    viewModel.debugLogText().takeLast(4000).ifBlank { "暂无日志" },
                    style = MaterialTheme.typography.labelSmall,
                )
            },
            confirmButton = {
                TextButton(onClick = { logOpen = false }) { Text("关闭") }
            },
        )
    }
}

@Composable
private fun AccountPlatformCard(
    platform: Platform,
    loggedIn: Boolean,
    needRelogin: Boolean,
    durableIdentity: Boolean,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(platform.label, style = MaterialTheme.typography.titleMedium)
                    if (loggedIn) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    when {
                        needRelogin -> "登录态已失效，需重新登录"
                        loggedIn && durableIdentity -> "已登录 · 身份码可长期使用"
                        loggedIn -> "已登录"
                        else -> "未登录"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (needRelogin) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loggedIn) {
                OutlinedButton(onClick = onLogout) { Text("退出") }
            } else {
                Button(onClick = onLogin) { Text("登录") }
            }
        }
    }
}

/** 平台登录表单（底部弹层） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlatformLoginSheet(
    platform: Platform,
    state: ExpressAccountUiState,
    vm: ExpressAccountViewModel,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var phone by remember { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var ptKey by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var sfToken by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text("登录${platform.label}", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                when (platform) {
                    Platform.TAOBAO -> "手机号 + 短信验证码，协议直连（无需打开网页）"
                    Platform.JD -> "手机号 + 滑块验证 + 短信验证码；也可粘贴 pt_key / pin 兜底"
                    Platform.SF -> "手机号 + 极验滑块 + 短信验证码；也可粘贴 YJY-Auth 兜底"
                    Platform.PDD -> "拼多多 App 扫码登录（不踢掉手机端登录）"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            when (platform) {
                Platform.PDD -> {
                    Button(onClick = { vm.startPddQrLogin(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                        Text("生成登录二维码")
                    }
                }

                Platform.TAOBAO -> {
                    PhoneField(phone, { phone = it.take(11) })
                    OutlinedButton(
                        onClick = { vm.sendTaobaoSms(phone) },
                        enabled = !state.busy && phone.length == 11 && !state.smsSent,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.smsSent) "验证码已发送" else "发送验证码") }
                    CodeField(smsCode, { smsCode = it.take(6) })
                    Button(
                        onClick = { vm.loginTaobao(smsCode) },
                        enabled = !state.busy && smsCode.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("登录") }
                }

                Platform.JD -> {
                    PhoneField(phone, { phone = it.take(11) })
                    OutlinedButton(
                        onClick = { vm.jdPrepareSms(phone) },
                        enabled = !state.busy && phone.length == 11 && !state.jdSmsSent,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.jdSmsSent) "验证码已发送" else "发送验证码（先过滑块）") }
                    CodeField(smsCode, { smsCode = it.take(6) })
                    Button(
                        onClick = { vm.jdVerifySms(smsCode) },
                        enabled = !state.busy && smsCode.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("登录") }

                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("兜底：粘贴京东 Cookie", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = ptKey,
                        onValueChange = { ptKey = it },
                        label = { Text("pt_key") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("pin") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedButton(
                        onClick = { vm.loginJd(ptKey, pin) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("保存 Cookie") }
                }

                Platform.SF -> {
                    PhoneField(phone, { phone = it.take(11) })
                    OutlinedButton(
                        onClick = { vm.sfStartCaptcha(phone) },
                        enabled = !state.busy && phone.length == 11 && !state.sfSmsSent,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (state.sfSmsSent) "验证码已发送" else "发送验证码（先过滑块）") }
                    CodeField(smsCode, { smsCode = it.take(6) })
                    Button(
                        onClick = { vm.loginSfSms(smsCode) },
                        enabled = !state.busy && smsCode.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("登录") }

                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("兜底：粘贴 YJY-Auth token", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = sfToken,
                        onValueChange = { sfToken = it },
                        label = { Text("YJY-Auth") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { vm.loginSf(sfToken) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("保存 token") }
                }

            }

            if (!state.message.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    state.message!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun PhoneField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("手机号") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CodeField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("短信验证码") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 拼多多扫码弹窗（二维码 + 轮询提示 + 短信码/知识题二次验证） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PddQrLoginDialog(
    qrContent: String?,
    hint: String?,
    smsVerifySent: Boolean,
    quiz: PddQrClient.QuizQuestion?,
    quizMsg: String?,
    busy: Boolean,
    onSubmitSms: (String) -> Unit,
    onAnswerQuiz: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sms by remember { mutableStateOf("") }
    var selected by remember(quiz?.questionId) { mutableStateOf(setOf<String>()) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("拼多多扫码登录", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))
            if (qrContent != null) {
                Box(
                    Modifier
                        .size(220.dp)
                        .background(androidx.compose.ui.graphics.Color.White),
                ) {
                    ExpressQrImage(
                        content = qrContent,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp),
                    )
                }
            } else {
                CircularProgressIndicator()
            }
            Spacer(Modifier.height(8.dp))
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            if (smsVerifySent) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = sms,
                    onValueChange = { sms = it.take(6) },
                    label = { Text("短信验证码") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Button(onClick = { onSubmitSms(sms) }, enabled = !busy && sms.isNotBlank()) {
                    Text("提交验证")
                }
            }

            if (quiz != null) {
                Spacer(Modifier.height(10.dp))
                val multi = quiz.correctAnswerCnt > 1
                Text(
                    quiz.desc.ifBlank { "请选择正确答案" } +
                        if (multi) "（需选 ${quiz.correctAnswerCnt} 项）" else "（单选）",
                    style = MaterialTheme.typography.titleSmall,
                )
                quizMsg?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(8.dp))

                fun toggle(key: String) {
                    val isSelected = key in selected
                    selected = when {
                        !multi -> setOf(key)
                        isSelected -> selected - key
                        selected.size < quiz.correctAnswerCnt -> selected + key
                        else -> selected
                    }
                }

                val allImages = quiz.options.values.all { it.startsWith("http") }
                if (allImages) {
                    // 九宫格图片选项（上游同款）：整格点击，右上角打勾
                    for (row in quiz.options.entries.chunked(3)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (entry in row) {
                                val checked = entry.key in selected
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            width = if (checked) 2.dp else 1.dp,
                                            color = if (checked) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                        .clickable { toggle(entry.key) },
                                ) {
                                    AsyncImage(
                                        model = entry.value,
                                        contentDescription = "选项图片",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f),
                                        contentScale = ContentScale.Crop,
                                    )
                                    if (checked) {
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(20.dp)
                                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "✓",
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                } else {
                    for ((key, text) in quiz.options) {
                        val checked = key in selected
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { toggle(key) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                        ) {
                            if (multi) {
                                Checkbox(checked = checked, onCheckedChange = null)
                            } else {
                                RadioButton(selected = checked, onClick = null)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (text.startsWith("http")) {
                                AsyncImage(
                                    model = text,
                                    contentDescription = "选项图片",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(96.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            } else {
                                Text(text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                Button(
                    onClick = { onAnswerQuiz(selected.toList()) },
                    enabled = !busy && selected.isNotEmpty() &&
                        (!multi || selected.size == quiz.correctAnswerCnt),
                ) {
                    Text(
                        if (busy) "提交中…"
                        else if (multi) "提交答案（${selected.size}/${quiz.correctAnswerCnt}）"
                        else "提交答案",
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onDismiss) { Text("关闭") }
        }
    }
}

/**
 * 通用 WebView 验证弹窗。
 *
 * 与上游一致：WebView 独占 Dialog 窗口（不能嵌在 BottomSheet 里，否则合成白屏），
 * 去掉 UA 的 "; wv" 标记避免被风控识别，软件层渲染兜底，CookieManager 轮询检测登录态。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ExpressWebViewDialog(
    title: String,
    url: String,
    tip: String,
    onClose: () -> Unit,
    presetCookies: List<Pair<String, String>> = emptyList(),
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onCookieHeader: (String) -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                actionLabel?.let {
                    TextButton(onClick = { onAction?.invoke() }) { Text(it) }
                }
                TextButton(onClick = onClose) { Text("关闭") }
            }
            Text(
                tip,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    presetCookies.forEach { (u, c) -> CookieManager.getInstance().setCookie(u, c) }
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        settings.mediaPlaybackRequiresUserGesture = false
                        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, u: String) {
                                super.onPageFinished(view, u)
                                AppLog.d("ExpressWeb", "page finished: $u")
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
        }

        // Cookie 轮询：HttpOnly Cookie 也能读到，命中即回调
        LaunchedEffect(url) {
            while (coroutineContext.isActive) {
                delay(900)
                val header = runCatching {
                    CookieManager.getInstance().getCookie(url)
                }.getOrNull()
                if (!header.isNullOrBlank()) {
                    onCookieHeader(header)
                }
            }
        }
    }
}

/** 京东滑块：注入 wx shim，页面验证成功时把 vt 回传给 [onCaptcha] */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ExpressJdCaptchaDialog(
    url: String,
    onCaptcha: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("安全验证", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
            Text("完成验证后将自动向该手机号发送短信验证码", style = MaterialTheme.typography.bodySmall)
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(520.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        settings.mediaPlaybackRequiresUserGesture = false
                        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onCaptcha(dataJson: String) {
                                    android.os.Handler(ctx.mainLooper).post { onCaptcha(dataJson) }
                                }
                            },
                            "AndroidCaptcha",
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, u: String) {
                                view.evaluateJavascript(JD_INJECT_JS, null)
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
        }
    }
}

/** 顺丰极验 v4：加载 assets/sf_geetest.html（需要 androidx.webkit 的 WebViewAssetLoader 提供 https origin） */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ExpressSfGeetestDialog(
    onCaptcha: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("安全验证", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
            Text("完成滑块验证后将自动发送短信验证码", style = MaterialTheme.typography.bodySmall)
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onCaptcha(dataJson: String) {
                                    android.os.Handler(ctx.mainLooper).post { onCaptcha(dataJson) }
                                }
                            },
                            "AndroidCaptcha",
                        )
                        val assetLoader = androidx.webkit.WebViewAssetLoader.Builder()
                            .addPathHandler(
                                "/assets/",
                                androidx.webkit.WebViewAssetLoader.AssetsPathHandler(ctx),
                            )
                            .build()
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: android.webkit.WebResourceRequest,
                            ): android.webkit.WebResourceResponse? {
                                assetLoader.shouldInterceptRequest(request.url)?.let { return it }
                                // 极验 JSONP 脚本在 WebView 内会被 ORB 拦截 → 原生代发后回灌
                                val host = request.url.host ?: return null
                                if (request.method == "GET" &&
                                    (host.endsWith("gcaptcha4.geetest.com") ||
                                        host.endsWith("gstatic.geetest.com"))
                                ) {
                                    return try {
                                        val conn = java.net.URL(request.url.toString())
                                            .openConnection() as java.net.HttpURLConnection
                                        conn.connectTimeout = 8000
                                        conn.readTimeout = 8000
                                        val code = conn.responseCode
                                        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                                            ?.readBytes() ?: return null
                                        android.webkit.WebResourceResponse(
                                            conn.contentType?.substringBefore(';') ?: "text/javascript",
                                            "utf-8",
                                            java.io.ByteArrayInputStream(body),
                                        )
                                    } catch (e: Exception) {
                                        AppLog.w("SfGeetest", "proxy fail: $e")
                                        null
                                    }
                                }
                                return null
                            }
                        }
                        loadUrl(
                            "https://appassets.androidplatform.net/assets/sf_geetest.html?v=" +
                                System.currentTimeMillis(),
                        )
                    }
                },
            )
        }
    }
}

/** 京东 jcap 只在验证成功时检查 wx 对象，注入假 wx.miniProgram.postMessage 即可截获 vt */
private const val JD_INJECT_JS =
    "try{window.__CAP_VT=null;" +
        "window.wx={miniProgram:{postMessage:function(m){" +
        "try{window.__CAP_MSG=m;" +
        "if(m&&m.data&&m.data.data&&m.data.data.vt)window.__CAP_VT=m.data.data.vt;" +
        "window.AndroidCaptcha&&window.AndroidCaptcha.onCaptcha(JSON.stringify(m&&m.data))" +
        "}catch(e){}}," +
        "navigateBack:function(){}}};}catch(e){}"
