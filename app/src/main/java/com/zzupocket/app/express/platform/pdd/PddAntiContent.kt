package com.zzupocket.app.express.platform.pdd

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * PDD anti-content 生成器（pdd.md §3）：App 端无 jsdom，改用**隐藏 WebView** 跑逆向出的
 * fbeZ 模块（assets/pdd/module_fbeZ.js + module_8oxB.js，与 PC Node 实测脚本同源）。
 *
 * 链路：GET api.pinduoduo.com/api/server/_stm 取 server_time → WebView 内
 * `new C({serverTime}).messagePackSync()` → ~330 字符 anti-content（实测服务端不校验完整指纹，
 * 330 字符可通过，pdd.md §3.3）。
 *
 * 线程：WebView 须在主线程创建与 evaluate；结果经 suspendCancellableCoroutine 回调。
 * 由 :app AppModule 提供（传 applicationContext），本模块保持无 Hilt 依赖。
 */
class PddAntiContent(private val context: Context) {

    /** 登录轮询、登录态巡检和快递列表可能同时请求 anti-content，必须串行使用同一 WebView。 */
    private val generateMutex = Mutex()
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val ctx = context.applicationContext
        val shim = ctx.assets.open("pdd/module_8oxB.js").bufferedReader().use { it.readText() }
        val fbeZ = ctx.assets.open("pdd/module_fbeZ.js").bufferedReader().use {
            it.readText().trimStart().removePrefix("fbeZ:")
        }
        // 与 pdd/js/test_live.js 的 webpack 迷你注册表一致；genAntiContent 暴露到 window
        val html = buildString {
            append("<html><body><script>\n")
            append("var registry={};\n")
            append("function req(key){\n")
            append("  if(registry[key]) return registry[key].exports;\n")
            append("  var mod=registry[key]={i:key,l:false,exports:{}};\n")
            append("  if(key==='8oxB'){ new Function('e','t',").append(q(shim)).append(")(mod.exports,mod); }\n")
            append("  else { var make=new Function('return ('+").append(q(fbeZ)).append("+');'); make()(mod,mod.exports,req); }\n")
            append("  mod.l=true; return mod.exports;\n")
            append("}\n")
            append("window.__ac=null; window.__acErr=null;\n")
            append("window.startAnti = function(serverTime){\n")
            append("  window.__ac=null; window.__acErr=null;\n")
            append("  try{ var C=req('fbeZ'); new C({serverTime:String(serverTime)}).messagePackSync()\n")
            append("    .then(function(v){window.__ac=String(v)},\n")
            append("          function(e){window.__acErr=String(e)}); }catch(e){window.__acErr=String(e)}\n")
            append("};\n")
            append("</script></body></html>")
        }
        val wv = WebView(ctx)
        // 先发布实例再加载，任何调用方都不会再看到“已开始初始化但实例为空”。
        webView = wv
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
        return wv
    }

    /** 生成一个 anti-content（~330 字符）。每次调用独立生成，失败抛 IllegalStateException。 */
    suspend fun generate(): String = withTimeout(25_000) {
        generateMutex.withLock {
            try {
                val wv = withContext(Dispatchers.Main) { ensureWebView() }
                val serverTime = fetchServerTime()
                withContext(Dispatchers.Main) {
                    // loadDataWithBaseURL 是异步的：先确认 startAnti 已注册，再开始生成。
                    awaitReady(wv)
                    wv.evaluateJavascript(
                        "window.startAnti(" + JSONObject.quote(serverTime) + ")", null,
                    )
                    val deadline = System.currentTimeMillis() + 15_000
                    while (System.currentTimeMillis() < deadline) {
                        val raw = evaluate(wv, "window.__ac+'|'+(window.__acErr||'')")
                        val parts = decodeJsString(raw).split('|', limit = 2)
                        val ac = parts[0].takeIf { it.isNotEmpty() && it != "null" && it.length > 50 }
                        val err = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                        if (ac != null) return@withContext ac
                        if (!err.isNullOrBlank()) {
                            throw IllegalStateException("anti-content 生成失败: $err")
                        }
                        delay(150)
                    }
                    throw IllegalStateException("anti-content 生成超时，请重试")
                }
            } catch (e: Exception) {
                // 只有持有锁的调用方才清理；等待锁的协程超时不会误毁别人正在用的 WebView。
                withContext(NonCancellable + Dispatchers.Main) {
                    webView?.stopLoading()
                    webView?.destroy()
                    webView = null
                }
                throw e
            }
        }
    }

    private suspend fun awaitReady(wv: WebView) {
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            if (evaluate(wv, "typeof window.startAnti === 'function'") == "true") return
            delay(120)
        }
        throw IllegalStateException("WebView 脚本初始化超时，请检查系统 WebView 后重试")
    }

    private suspend fun evaluate(wv: WebView, script: String): String =
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { value -> cont.resume(value.orEmpty()) }
        }

    /** evaluateJavascript 返回 JSON 字符串，连同转义字符一起还原。 */
    private fun decodeJsString(raw: String): String = try {
        if (raw.isBlank() || raw == "null") "" else JSONObject("{\"value\":$raw}").optString("value")
    } catch (_: Exception) {
        raw.removeSurrounding("\"")
    }

    /** GET api.pinduoduo.com/api/server/_stm → server_time（test_live.js 同款，失败退 Date.now()） */
    private suspend fun fetchServerTime(): String = withContext(Dispatchers.IO) {
        try {
            val conn = java.net.URL("https://api.pinduoduo.com/api/server/_stm")
                .openConnection() as java.net.HttpURLConnection
            try {
                conn.connectTimeout = 5_000
                conn.readTimeout = 5_000
                conn.inputStream.bufferedReader().use {
                    JSONObject(it.readText()).optString("server_time")
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            System.currentTimeMillis().toString()
        }
    }

    private fun q(s: String): String = JSONObject.quote(s)

    private companion object {
        const val BASE_URL = "https://mdkd.pinduoduo.com/weixin/package" // pdd.md §3.3：URL 上下文必须一致
    }
}
