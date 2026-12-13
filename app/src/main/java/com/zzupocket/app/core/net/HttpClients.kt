package com.zzupocket.app.core.net

import com.zzupocket.app.BuildConfig
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * OkHttp 客户端工厂（广东科贸职业学院）。
 *
 * 关键点：**统一认证（aic.gdkm.edu.cn）与教务（jw.gdkm.edu.cn/jsxsd）共用 [gdkm]**，
 * 但会话 Cookie 由调用方显式放进 `Cookie` 头，client 本身不持有 CookieJar，
 * 避免登录跳转链之外的请求互相污染会话。
 *
 * `followRedirects = false`：统一身份认证登录成功后是 302 → 302 → 200 的跳转链，
 * 每一跳都要读 `Set-Cookie`，必须由 [com.zzupocket.app.data.auth.GdkmCasClient]
 * 手动跟跳并把 Cookie 收进会话串。
 */
object HttpClients {

    private const val UA_DEFAULT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /** 请求头复刻：学校服务对 UA / Accept 敏感，缺了可能被拒或被当成爬虫 */
    private class HeaderInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val builder = request.newBuilder()
            // 只补默认值，不覆盖调用方显式设置的 UA
            if (request.header("User-Agent") == null) {
                builder.header("User-Agent", UA_DEFAULT)
            }
            if (request.header("Accept") == null) {
                builder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            }
            if (request.header("Accept-Language") == null) {
                builder.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            }
            return chain.proceed(builder.build())
        }
    }

    /**
     * 每主机最小请求间隔。
     *
     * 有实证支撑：旧项目高频轮询 15 分钟，16 条读数完全相同 —— 高频轮询既无意义
     * 又增加被风控识别的风险。这里从架构上兜住下限。
     */
    private class RateLimitInterceptor(private val minIntervalMs: Long) : Interceptor {
        private val lastCallAt = ConcurrentHashMap<String, Long>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val host = chain.request().url.host
            synchronized(lastCallAt) {
                val now = System.currentTimeMillis()
                val last = lastCallAt[host] ?: 0L
                val wait = minIntervalMs - (now - last)
                if (wait > 0) Thread.sleep(wait)
                lastCallAt[host] = System.currentTimeMillis()
            }
            return chain.proceed(chain.request())
        }
    }

    /** 只打印方法 + URL（**不含请求头与响应体**，避免把会话写进日志） */
    private class SafeLogInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val response = try {
                chain.proceed(request)
            } catch (e: Exception) {
                android.util.Log.w("GDKMPocket", "${request.method} ${request.url.encodedPath} 失败: ${e.javaClass.simpleName}")
                throw e
            }
            android.util.Log.d(
                "GDKMPocket",
                "${request.method} ${request.url.encodedPath} → ${response.code} (${response.body?.contentLength() ?: -1}B)",
            )
            return response
        }
    }

    private fun builder(minIntervalMs: Long) = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(HeaderInterceptor())
        .addInterceptor(RateLimitInterceptor(minIntervalMs))
        .apply { if (BuildConfig.DEBUG) addInterceptor(SafeLogInterceptor()) }

    /**
     * 广东科贸职业学院**登录链**用的客户端：统一身份认证（aic.gdkm.edu.cn/cas_server /
     * log/xinLogin.ashx）与随后的 ticket 跳转。
     *
     * **必须** `followRedirects(false)`：登录跳转链是 302 → 302 → 200，每一跳都要读
     * `Set-Cookie`，必须由 [com.zzupocket.app.data.auth.GdkmCasClient] /
     * [com.zzupocket.app.data.auth.GdkmAicClient] 手动跟跳并逐跳收 Cookie。
     */
    val gdkm: OkHttpClient by lazy {
        builder(minIntervalMs = 300).followRedirects(false).build()
    }

    /**
     * 广东科贸职业学院**业务页**用的客户端（课表 / 成绩 / 学籍 / 考试 / 培养方案…）。
     *
     * 与 [gdkm] 的区别是 `followRedirects(true)`：正方 jsxsd 在会话中途失效时经常先
     * 302 到 `framework/xsMainV.htmlx` 再吐登录页，让 OkHttp 自动跟完、直接拿到最终
     * 正文，比手动判每一跳更省事；最终正文是不是登录页由
     * [com.zzupocket.app.data.gdkm.GdkmScheduleClient.isLoginPage] 判定。
     *
     * 关掉 `followSslRedirects` 之外没有别的魔法：明文 HTTP 被
     * `res/xml/network_security_config.xml`（`cleartextTrafficPermitted="false"`）全局禁止，
     * 而学校 CAS 回来的 Location 恰恰是 `http://jw.gdkm.edu.cn/...`，所以登录链里
     * 必须把 gdkm 系的 http URL 改写成 https（见 `GdkmCasClient.normalizeScheme`）。
     */
    val gdkmData: OkHttpClient by lazy {
        builder(minIntervalMs = 300).followRedirects(true).build()
    }

    /**
     * 学习通（超星）用的客户端。
     *
     * 与 gdkm 系**完全隔离**：另一套账号体系（超星手机号/学号，不经过学校统一认证），
     * 会话 Cookie 跨 `passport2` / `notice` / `mooc1` / `mooc2-ans` 多个子域。
     * 因此这里**不挂 CookieJar**（同 gdkm 的约定），由
     * [com.zzupocket.app.data.xuexitong.XuexitongApi] 在自己的 `newBuilder()` 里挂上
     * 可持久化的 jar —— 那张 jar 需要落盘，生命周期比这个单例更长。
     *
     * 限频放宽到 600ms：学习通对短时高频请求的风控比学校教务更激进，
     * 而通知列表本来也不需要秒级新鲜度。
     */
    val chaoxing: OkHttpClient by lazy {
        builder(minIntervalMs = 600).followRedirects(true).build()
    }
}
