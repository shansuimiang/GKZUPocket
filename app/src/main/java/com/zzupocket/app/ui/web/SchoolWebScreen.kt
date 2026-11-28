package com.zzupocket.app.ui.web

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.zzupocket.app.data.auth.GdkmCasClient

/**
 * 广东科贸职业学院原版网页的内嵌容器（图书馆 / 校园统一支付平台 / 教务网页版）。
 *
 * 这些系统学校只提供网页，没有可用的原生接口（实测：pay.gdkm.edu.cn 是
 * ASP.NET 页面 + 验证码；图书馆检索指向超星移动图书馆 gdkmxy.mh.chaoxing.com）。
 * 所以这里只做"打开学校原版网页"，登录、检索、缴费全部在学校页面里完成，
 * App 不抓它们的接口、不经手任何支付动作。
 *
 * [jwCookie] / [aicCookie] 用来把 App 里已经拿到的会话**灌进 WebView**：正方 jsxsd 和
 * AIC 门户都只认 Cookie，不灌的话用户会在内嵌浏览器里被要求再登录一次（而学校 CAS
 * 对同一账号的并发会话很敏感，二次登录容易把 App 里的会话顶掉）。
 *
 * 复用 [WebViewVhFix]：学校页面（CAS / 超星）用 `vh` 定高，在本 App 的 WebView
 * 里会塌成 0，需要在每页加载完后注入修复脚本。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SchoolWebScreen(
    title: String,
    url: String,
    onBack: () -> Unit,
    jwCookie: String? = null,
    aicCookie: String? = null,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }

    // 系统返回键：网页里有历史就先退网页，退到头再退出本页
    BackHandler(enabled = canGoBack) { webView?.goBack() }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let { wv ->
                wv.stopLoading()
                wv.destroy()
            }
            webView = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { webView?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.userAgentString = GdkmCasClient.UA
                            // 学校站点全 https；只允许 https 明文例外一律不开
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val u = request?.url ?: return false
                                    // http(s) 留在 WebView 里；其它 scheme（tel/weixin 等）不处理
                                    return u.scheme != "https" && u.scheme != "http"
                                }

                                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    WebViewVhFix.install(view)
                                }
                            }
                            webView = this
                            // 先把 App 里的会话灌进 CookieManager，再 loadUrl：
                            // 顺序反了会先被 CAS 拦一次，多一次无用跳转。
                            // 两边分开灌、各灌到自己的域，因为都是 ASP.NET、都有
                            // 叫 ASP.NET_SessionId 的 Cookie，混灌会互相覆盖。
                            injectCookies(jwCookie, JW_COOKIE_SCOPE)
                            injectCookies(aicCookie, AIC_COOKIE_SCOPE)
                            loadUrl(url)
                        }
                    },
                )
            }
        }
    }
}

/** 学校站点地址（顶栏、更多页、导航共用一份，避免各处写字面量写歪） */
object SchoolWebUrls {
    /** 学校图书馆入口（www.gdkm.edu.cn/kmtsg，检索会跳到超星移动图书馆） */
    const val LIBRARY_URL = "https://www.gdkm.edu.cn/kmtsg/"

    /** 校园统一支付平台（缴费在学校页面内完成） */
    const val PAY_URL = "https://pay.gdkm.edu.cn/"
}

/** 教务会话 Cookie 的写入域（正方 jsxsd） */
private const val JW_COOKIE_SCOPE = "https://jw.gdkm.edu.cn"

/** AIC 门户会话 Cookie 的写入域 */
private const val AIC_COOKIE_SCOPE = "https://aic.gdkm.edu.cn"

/**
 * 把 `k=v; k2=v2` 形式的会话串灌进 [CookieManager]。
 *
 * `path=/` 是必须的：正方会把会话用在 `/jsxsd` 下的所有深层页面，默认路径
 * （当前目录）会让这些请求带不上 Cookie，表现成"首页正常、点进课表就跳登录"。
 */
private fun injectCookies(cookie: String?, scope: String) {
    if (cookie.isNullOrBlank()) return
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cookie.split(';').forEach { part ->
        val kv = part.trim()
        if (kv.isEmpty() || !kv.contains('=')) return@forEach
        cm.setCookie(scope, "$kv; path=/")
    }
    // 不 flush 的话 CookieManager 可能吞掉刚写的值（异步落盘）
    cm.flush()
}
