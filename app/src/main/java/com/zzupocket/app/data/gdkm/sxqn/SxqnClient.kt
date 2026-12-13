package com.zzupocket.app.data.gdkm.sxqn

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.auth.GdkmCasClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI

/**
 * 十项全能（SXQN1）只读客户端。
 *
 * AIC 门户会话先经 slogin.aspx 换取一次性 ticket，再手动跟随 Page_Load 的 302，
 * 收集 .AspNetCore.Session。后续查询只带十项全能自己的 Cookie，不与教务 Cookie 混用。
 */
class SxqnClient(private val client: OkHttpClient) {

    fun login(portalCookie: String): SxqnTicket {
        if (portalCookie.isBlank()) throw AppError.ReLoginRequired("请先登录学校门户")
        val entry = get(SLOGIN_URL, portalCookie, PORTAL_HOME)
        if (entry.status in 300..399 || entry.status == 401 || entry.status == 403) {
            throw AppError.ReLoginRequired("AIC 门户会话已失效，请重新登录")
        }
        if (entry.status !in 200..299) {
            throw AppError.Network("十项全能入口返回 HTTP ${entry.status}")
        }
        val ticketUrl = extractTicketUrl(entry.body)
            ?: throw AppError.ReLoginRequired("十项全能入口未返回登录票据，请重新登录后再试")

        var cookie = ""
        var next: String? = ticketUrl
        var hops = 0
        while (next != null && hops < MAX_REDIRECTS) {
            val response = get(next, cookie, SLOGIN_URL)
            cookie = mergeCookies(cookie, response.setCookies)
            val location = response.location
            next = if (response.status in 300..399 && !location.isNullOrBlank()) {
                resolve(next, location)
            } else {
                if (response.status !in 200..299) {
                    throw AppError.Network("十项全能登录返回 HTTP ${response.status}")
                }
                null
            }
            hops++
        }
        if (hops >= MAX_REDIRECTS) throw AppError.Parse("十项全能登录跳转次数过多")
        if (!cookie.contains(".AspNetCore.Session=")) {
            throw AppError.ReLoginRequired("没有取得十项全能会话，请重新登录")
        }
        // 仅出现同名 Cookie 不代表已登录；按接口文档用 getUserMsg 做一次正向校验。
        val ticket = SxqnTicket(cookie)
        return ticket.copy(stuCard = currentUser(ticket))
    }

    private fun currentUser(ticket: SxqnTicket): String {
        val envelope = apiJson(ticket, "Login/getUserMsg", emptyMap())
        val data = envelope["data"] as? JsonObject
            ?: throw AppError.Parse("十项全能当前用户格式异常")
        return (data["cardNum"] as? JsonPrimitive)?.content?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw AppError.ReLoginRequired("十项全能没有返回当前学生，请重新登录")
    }

    fun report(ticket: SxqnTicket, stuCard: String): SxqnReport =
        SxqnParser.report(
            apiJson(ticket, "Intergral/GetStuSchoolReportDetail", mapOf("stuCard" to stuCard)),
            stuCard,
        )

    fun scores(ticket: SxqnTicket): List<SxqnScore> =
        SxqnParser.scores(apiJson(ticket, "Intergral/GetStuScoreScore", PAGE_QUERY))

    fun dynamics(ticket: SxqnTicket): List<SxqnDynamic> =
        SxqnParser.dynamics(apiJson(ticket, "Public/GetIntegralDynamics", LIST_QUERY))

    fun activities(ticket: SxqnTicket): List<SxqnActivity> =
        SxqnParser.activities(apiJson(ticket, "Activity/GetParticipatingActivities", LIST_QUERY))

    internal fun extractTicketUrl(html: String): String? {
        val input = INPUT_TAG.findAll(html).firstOrNull { match ->
            val tag = match.value
            attribute(tag, "id") == "txt_A8" || attribute(tag, "name") == "txt_A8"
        }?.value
        val raw = input?.let { attribute(it, "value") } ?: TICKET_URL.find(html)?.value
        val decoded = raw
            ?.replace("&amp;", "&", ignoreCase = true)
            ?.replace("&#38;", "&")
            ?: return null
        val url = decoded.toHttpUrlOrNull() ?: return null
        return decoded.takeIf {
            url.isHttps && url.host == GdkmCasClient.CAS_HOST &&
                url.encodedPath.equals("/SXQN1/api/login/Page_Load", ignoreCase = true)
        }
    }

    private fun attribute(tag: String, name: String): String? =
        Regex("(?is)\\b${Regex.escape(name)}\\s*=\\s*[\"']([^\"']*)[\"']")
            .find(tag)?.groupValues?.get(1)

    private fun apiJson(
        ticket: SxqnTicket,
        path: String,
        query: Map<String, String>,
    ): JsonObject {
        val url = "$BASE/SXQN1/api/$path".toHttpUrl().newBuilder().apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val response = get(url.toString(), ticket.cookie, STUDENT_INDEX)
        if (response.status in 300..399 || response.status == 401 || response.status == 403) {
            throw AppError.ReLoginRequired("十项全能会话已失效")
        }
        if (response.status !in 200..299) {
            throw AppError.Network("十项全能接口返回 HTTP ${response.status}")
        }
        return SxqnParser.envelope(response.body)
    }

    private data class Resp(
        val status: Int,
        val body: String,
        val location: String?,
        val setCookies: List<String>,
    )

    private fun get(url: String, cookie: String, referer: String): Resp {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", GdkmCasClient.UA)
            .header("Accept", "text/html,application/json,*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", referer)
            .header("Cache-Control", "no-cache")
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .build()
        try {
            client.newCall(request).execute().use { response ->
                return Resp(
                    status = response.code,
                    body = response.body?.string().orEmpty(),
                    location = response.header("Location"),
                    setCookies = response.headers("Set-Cookie"),
                )
            }
        } catch (e: IOException) {
            throw AppError.Network("连不上十项全能系统：${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun resolve(base: String, location: String): String =
        if (location.startsWith("http")) location else URI(base).resolve(location).toString()

    internal fun mergeCookies(old: String, setCookies: List<String>): String {
        val values = linkedMapOf<String, String>()
        old.split(';').forEach { part ->
            val item = part.trim()
            if ('=' in item) values[item.substringBefore('=')] = item.substringAfter('=')
        }
        setCookies.forEach { header ->
            val item = header.substringBefore(';').trim()
            if ('=' in item) values[item.substringBefore('=')] = item.substringAfter('=')
        }
        return values.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    companion object {
        const val BASE = "https://aic.gdkm.edu.cn"
        const val SLOGIN_URL =
            "$BASE/xsgl/xs/index/ilogin/slogin.aspx?AppId=8f1ece2297af42e5b793063f35ee5627"
        const val STUDENT_INDEX = "$BASE/SXQN1/studentSide/index.html"
        const val PORTAL_HOME = "$BASE/xsgl/xs/default/Default.aspx"
        private const val MAX_REDIRECTS = 6
        private val PAGE_QUERY = mapOf("page" to "1", "limit" to "50")
        private val LIST_QUERY = mapOf("page" to "1", "limit" to "100")
        private val INPUT_TAG = Regex("(?is)<input\\b[^>]*>")
        private val TICKET_URL = Regex(
            "(?is)https://aic\\.gdkm\\.edu\\.cn/SXQN1/api/login/Page_Load\\?[^\\s<>\"']+",
        )
    }
}
