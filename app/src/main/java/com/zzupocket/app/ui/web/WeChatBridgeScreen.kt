package com.zzupocket.app.ui.web

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE

/**
 * 「这个页面要在微信里打开」的转场页。
 *
 * ## 为什么需要这一页
 *
 * 学校的 AIC 学生中心（`/wxaic/...`）用**微信 OAuth** 认人，实测跳转链：
 * `Default.aspx` → 302 `/WxAIC/Student/StuCenter/Login.aspx` → 301
 * `https://open.weixin.qq.com/connect/oauth2/authorize?appid=wx0a7312adaaa1df00…`。
 * 到了 `open.weixin.qq.com` 这一步，非微信浏览器只会看到「请在微信客户端打开链接」，
 * 内置 WebView 无论怎么设 UA 都过不去（OAuth 要靠微信 JS-SDK 回传 code）。
 *
 * 所以这里只做一件事：把链接**交给微信**——分享到微信（自己在微信里点开），
 * 或者复制链接。既不是"打不开"，也不是偷偷降级成网页版。
 *
 * ## 为什么用 ACTION_SEND 而不是 `weixin://` scheme
 *
 * 微信的 `weixin://` 只认自家业务路径，不接受任意 URL 参数；能带任意文本进微信的
 * 唯一公开入口就是系统分享面板。用户选一个会话（比如「文件传输助手」）发过去，
 * 在微信里点一下就是微信内置浏览器打开，OAuth 才成立。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeChatBridgeScreen(
    title: String,
    url: String,
    onBack: () -> Unit,
    onOpenInBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val weChatInstalled = remember { isWeChatInstalled(context) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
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
                .verticalScroll(rememberScrollState())
                .padding(bottom = DOCK_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("这个页面要在微信里打开", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "学校的学生中心用微信授权登录。在普通浏览器里只会停在" +
                            "「请在微信客户端打开链接」，所以要把链接交给微信。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = url,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Button(
                onClick = { shareToWeChat(context, url) },
                enabled = weChatInstalled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("发送到微信")
            }

            OutlinedButton(
                onClick = { copyLink(context, url) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("复制链接")
            }

            OutlinedButton(
                onClick = onOpenInBrowser,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("仍用内置浏览器打开")
            }

            Text(
                text = if (weChatInstalled) {
                    "步骤：点「发送到微信」→ 选一个会话（比如文件传输助手）发送 → " +
                        "在微信里点那条链接。之后在微信里就是已登录状态，不用再输密码。"
                } else {
                    "这台设备上没检测到微信。可以先复制链接，到装了微信的设备上打开。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 微信包名（国际版是 com.tencent.mm，国内版也是它；WeChat 前身 com.tencent.mm 唯一） */
private const val WECHAT_PACKAGE = "com.tencent.mm"

private fun isWeChatInstalled(context: Context): Boolean = runCatching {
    context.packageManager.getPackageInfo(WECHAT_PACKAGE, 0)
    true
}.getOrDefault(false)

/**
 * 通过系统分享把链接交给微信。
 *
 * 指定 `setPackage(WECHAT_PACKAGE)`：直接进微信的分享目标，不弹一屏的其他 App。
 * 微信没装或系统拦了分享目标时，退回通用分享面板，再不行就复制到剪贴板并提示。
 */
private fun shareToWeChat(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        putExtra(Intent.EXTRA_SUBJECT, "AIC 智能校园")
    }
    val direct = Intent(send).apply { setPackage(WECHAT_PACKAGE) }
    try {
        context.startActivity(direct)
        return
    } catch (_: ActivityNotFoundException) {
        // 微信没装，或没有可分享的会话 —— 走下面的兜底
    }
    try {
        context.startActivity(Intent.createChooser(send, "发送到微信"))
    } catch (_: ActivityNotFoundException) {
        copyLink(context, url)
    }
}

private fun copyLink(context: Context, url: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("AIC 智能校园", url))
    Toast.makeText(context, "链接已复制，去微信里粘贴打开", Toast.LENGTH_SHORT).show()
}

/** 供「更多」页做副标题判断用：微信是否可用 */
fun weChatAvailable(context: Context): Boolean = isWeChatInstalled(context)
