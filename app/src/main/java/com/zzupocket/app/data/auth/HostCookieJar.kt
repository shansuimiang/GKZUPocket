package com.zzupocket.app.data.auth

import okhttp3.Response

/**
 * 按**域名作用域**分桶的 Cookie 收集器（登录跳转链专用）。
 *
 * 为什么不直接用 OkHttp 的 `CookieJar`：
 *
 *  1. 学校 CAS 回来的跳转地址是 `http://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx;bzb_jsxsd=…`
 *     —— `bzb_jsxsd` 是**路径参数**，不是 Cookie；按标准 matcher 反而不容易把会话串对齐。
 *  2. 关键 Cookie `bzb_jsxsd` 的 `Path=/jsxsd`。本 App 只跟两个站点说话，显式构造
 *     `Cookie` 头比依赖 Path 匹配可控得多。
 *  3. **`aic.gdkm.edu.cn` 和 `jw.gdkm.edu.cn` 都是 ASP.NET，都会下发 `ASP.NET_SessionId`。**
 *     如果压平成一个 `name=value` 字典，两边同名的 Cookie 会互相覆盖 —— 实测反馈里
 *     "登录成功但课表 401" 有一类就是这么来的。分桶后各站点只带自己的。
 *
 * 作用域规则：`Set-Cookie` 带 `Domain=` 就按它建桶（去掉前导点），否则按请求的 host 建桶。
 * 取头部时把 host 本身与所有父域桶合并（`jw.gdkm.edu.cn` → `jw.gdkm.edu.cn` + `gdkm.edu.cn`）。
 */
internal class HostCookieJar {

    /** key = 小写域名；value = 有序的 name→value（保持服务端下发顺序，日志更好对） */
    private val buckets = LinkedHashMap<String, LinkedHashMap<String, String>>()

    /** 将已保存的 `k=v; k2=v2` 请求头放回指定主机桶，用于 CAS 免密换门户票据。 */
    fun seed(host: String, cookieHeader: String) {
        val bucket = buckets.getOrPut(host.lowercase()) { LinkedHashMap() }
        cookieHeader.split(';').forEach { part ->
            val item = part.trim()
            if ('=' !in item) return@forEach
            val name = item.substringBefore('=').trim()
            val value = item.substringAfter('=').trim()
            if (name.isNotEmpty() && value.isNotEmpty()) bucket[name] = value
        }
    }

    /** 吸收一条响应里的全部 `Set-Cookie` */
    fun absorb(response: Response) {
        val host = response.request.url.host.lowercase()
        val rawCookies = response.headers.values("Set-Cookie")
        if (rawCookies.isEmpty()) return
        for (raw in rawCookies) {
            val first = raw.substringBefore(';')
            val name = first.substringBefore('=', "").trim()
            if (name.isEmpty()) continue
            val value = first.substringAfter('=', "").trim()
            val scope = domainOf(raw) ?: host
            val bucket = buckets.getOrPut(scope) { LinkedHashMap() }
            if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                bucket.remove(name)
                if (bucket.isEmpty()) buckets.remove(scope)
            } else {
                bucket[name] = value
            }
        }
    }

    /** 给 [host] 用的 `Cookie` 头；没有可用 Cookie 返回 null */
    fun header(host: String): String? {
        val h = host.lowercase()
        val out = StringBuilder()
        for ((scope, bucket) in buckets.toList()) {
            if (h != scope && !h.endsWith(".$scope")) continue
            for ((name, value) in bucket) {
                if (out.isNotEmpty()) out.append("; ")
                out.append(name).append('=').append(value)
            }
        }
        return out.toString().ifEmpty { null }
    }

    /** [host] 作用域下有没有这个 Cookie（登录成功与否的关键判据） */
    fun has(host: String, name: String): Boolean {
        val h = host.lowercase()
        return buckets.any { (scope, bucket) ->
            (h == scope || h.endsWith(".$scope")) && bucket.containsKey(name)
        }
    }

    /** [host] 作用域下所有 Cookie 名（诊断用，不含值） */
    fun names(host: String): List<String> {
        val h = host.lowercase()
        return buckets.filterKeys { h == it || h.endsWith(".$it") }
            .values
            .flatMap { it.keys }
            .distinct()
    }

    fun isEmpty(): Boolean = buckets.values.all { it.isEmpty() }

    private fun domainOf(rawCookie: String): String? = rawCookie
        .split(';')
        .asSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("Domain=", ignoreCase = true) }
        ?.substringAfter('=')
        ?.trim()
        ?.trimStart('.')
        ?.lowercase()
        ?.ifEmpty { null }
}
