package com.zzupocket.app.ui.xuexitong

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.xuexitong.XuexitongFormat
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.launch

/**
 * 学习通账户页（「我的 / 更多」页的入口）。
 *
 * 两种状态：
 * - **未连接**：账号 + 密码登录表单（超星自己的账号体系，不是学校统一身份认证）；
 * - **已连接**：账号、登录时间、最后刷新时间、通知条数，以及退出登录。
 *
 * 凭据存在独立的加密文件 `secure_xuexitong` 里：退出学校教务不会连带清掉学习通，
 * 反之亦然 —— 两套完全不同的账号。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XuexitongAccountScreen(
    onBack: () -> Unit,
    onOpenCenter: () -> Unit = {},
) {
    val repo = AppGraph.xuexitongRepository
    val snapshot by repo.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var account by remember(snapshot.account) { mutableStateOf(snapshot.account) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("学习通账号", fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            if (snapshot.connected) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Text(
                            text = "已连接",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = snapshot.account.ifBlank { "学习通账号" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(12.dp))
                        InfoRow(
                            "登录时间",
                            if (snapshot.loginAt > 0) {
                                XuexitongFormat.shortTime(snapshot.loginAt)
                            } else {
                                "—"
                            },
                        )
                        InfoRow(
                            "上次刷新",
                            if (snapshot.lastFetchAt > 0) {
                                XuexitongFormat.shortTime(snapshot.lastFetchAt)
                            } else {
                                "还没有拉取过"
                            },
                        )
                        InfoRow(
                            "待处理",
                            "${snapshot.unreadCount} 条未读 · 本地缓存 ${snapshot.notices.size} 条",
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onOpenCenter,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开学习通中心") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { confirmLogout = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                ) { Text("退出学习通账号") }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "退出只会清掉本机保存的学习通 Cookie 与缓存，不影响你在学习通 App / 网页端的登录。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Text(
                            text = "登录学习通",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "用超星学习通的手机号 / 学号登录。课程页顶部会自动聚合作业、签到与课程通知。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(
                            value = account,
                            onValueChange = { account = it; message = null },
                            label = { Text("学习通账号 / 手机号") },
                            singleLine = true,
                            enabled = !busy,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Next,
                                keyboardType = KeyboardType.Phone,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; message = null },
                            label = { Text("密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Done,
                                keyboardType = KeyboardType.Password,
                            ),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        if (passwordVisible) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        },
                                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                busy = true
                                message = null
                                scope.launch {
                                    val result = repo.login(account, password)
                                    busy = false
                                    result.fold(
                                        onSuccess = {
                                            password = ""
                                            message = "登录成功"
                                        },
                                        onFailure = { message = it.message ?: "登录失败" },
                                    )
                                }
                            },
                            enabled = !busy && account.isNotBlank() && password.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.height(18.dp).width(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在登录…")
                            } else {
                                Text("登录")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "密码只保存在本机的加密存储（AES-GCM，且已排除系统备份）里；登录后每次刷新会静默续期会话。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            message?.let { msg ->
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出学习通账号？") },
            text = { Text("会清掉本机保存的登录态与通知缓存，下次需要重新登录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLogout = false
                        busy = true
                        scope.launch {
                            repo.logout()
                            busy = false
                            message = "已退出学习通账号"
                        }
                    },
                ) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(text = value, style = MaterialTheme.typography.bodySmall)
    }
}
