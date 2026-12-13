package com.zzupocket.app.data.xuexitong

import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 一条可持久化的 Cookie。
 *
 * 为什么不直接存 OkHttp 的 [Cookie]：它不可序列化，构造又要求一个 [HttpUrl]；
 * 存成名字/值/域/路径这种"结构化字段"，恢复时就能按原语义重建（包括 hostOnly 与
 * Secure 这类会改变匹配行为的标志）。
 */
@Serializable
data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    /** 0 = 会话 Cookie（关进程即失效）；与服务端给的 Expires 一致 */
    val expiresAt: Long = 0L,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    /** 服务端没下发 Domain 属性 —— 只对当前主机生效，不能带到子域去 */
    val hostOnly: Boolean = true,
) {

    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        expiresAt in 1 until now

    /** 按 Cookie 的作用域规则判断该不该发给 [url] */
    fun matches(url: HttpUrl): Boolean {
        if (isExpired()) return false
        if (secure && !url.isHttps) return false
        val host = url.host
        val domainOk = if (hostOnly) {
            host.equals(domain, ignoreCase = true)
        } else {
            host.equals(domain, ignoreCase = true) ||
                host.endsWith("." + domain.trimStart('.'), ignoreCase = true)
        }
        if (!domainOk) return false
        val requestPath = url.encodedPath.ifEmpty { "/" }
        val scope = if (path.endsWith("/")) path else "$path/"
        return requestPath == path || requestPath.startsWith(scope) || path == "/"
    }

    fun toCookie(): Cookie? = runCatching {
        Cookie.Builder()
            .name(name)
            .value(value)
            .path(path)
            .apply { if (hostOnly) hostOnlyDomain(domain) else domain(domain) }
            .expiresAt(expiresAt)
            .apply { if (secure) secure() }
            .apply { if (httpOnly) httpOnly() }
            .build()
    }.getOrNull()

    companion object {
        fun of(cookie: Cookie): StoredCookie = StoredCookie(
            name = cookie.name,
            value = cookie.value,
            domain = cookie.domain,
            path = cookie.path,
            expiresAt = cookie.expiresAt,
            secure = cookie.secure,
            httpOnly = cookie.httpOnly,
            hostOnly = cookie.hostOnly,
        )
    }
}

/**
 * 学习通的 Cookie 托管。
 *
 * 与学校教务那边"Cookie 串塞进请求头"不同，学习通的会话**跨四个子域**
 * （`passport2` 签发、`notice` 用、`mooc1` / `mooc2-ans` 跳作业），
 * 手拼请求头必然漏域，所以用 OkHttp 原生 [CookieJar]。
 *
 * ⚠️ **必须复用同一个活 jar**：服务端每次响应都可能下发 `Set-Cookie` 续期，
 * 只在启动时读一次快照、每次请求再新建一个 jar，续期就写进临时对象随后丢掉 ——
 * 表现是"登录成功了，但过一阵子所有请求都跳登录页"。参考实现踩过这个坑。
 */
class XuexitongCookieJar(
    initial: List<StoredCookie> = emptyList(),
    /** 每次变更回调一次，调用方在这里落盘（EncryptedSharedPreferences） */
    private val onChange: (List<StoredCookie>) -> Unit = {},
) : CookieJar {

    private val lock = Any()
    private val items: MutableList<StoredCookie> = initial.toMutableList()

    fun dump(): List<StoredCookie> = synchronized(lock) { items.toList() }

    fun load(saved: List<StoredCookie>) = synchronized(lock) {
        items.clear()
        items += saved
        onChange(items.toList())
    }

    fun clear() = synchronized(lock) {
        items.clear()
        onChange(emptyList())
    }

    /** 拼成 `k=v; k2=v2`，给 WebView / 原生请求头这类需要整串的地方用 */
    fun cookieHeader(url: HttpUrl): String =
        loadForRequest(url).joinToString("; ") { "${it.name}=${it.value}" }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(lock) {
            for (cookie in cookies) {
                // 同 (name, domain, path) 视为同一个 Cookie：新值覆盖旧值，避免无限堆积
                items.removeAll {
                    it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                }
                if (cookie.expiresAt in 1 until System.currentTimeMillis()) continue // 已被删
                items += StoredCookie.of(cookie)
            }
            onChange(items.toList())
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(lock) {
        items.asSequence().filter { it.matches(url) }.mapNotNull { it.toCookie() }.toList()
    }
}
