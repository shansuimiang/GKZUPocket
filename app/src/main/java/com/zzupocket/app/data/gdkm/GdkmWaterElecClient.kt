package com.zzupocket.app.data.gdkm

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * 宿舍水电（完美校园 17wanxiao 的 `smartWaterAndElectricityService`）。
 *
 * ## 接口怎么来的
 *
 * 用户给的链接是完美校园的 H5 壳页 `…/userwaterelec/index.html#/login?openid=…&outid=…`，
 * 页面本身是个 Vue SPA。真正的数据在它的静态包里：axios 的 `baseURL` 固定为
 * `/smartWaterAndElectricityService/`，所有查询都走同一个 servlet：
 *
 * ```
 * POST https://xqh5.17wanxiao.com/smartWaterAndElectricityService/SWAEServlet
 * Content-Type: application/x-www-form-urlencoded
 *   param=<JSON 字符串>&customercode=<学校代码>&method=<cmd>
 * ```
 *
 * `param` 里必须同时有 `cmd`、`account`、`outid`、`openid`、`name`、`timestamp`（缺一个就
 * 返回 `-20003 参数异常：account不存在` 之类）。`customercode` 是学校代码，GDKM 是 `3126`。
 *
 * 响应是**套了两层**的 JSON：外层 `{code_, sign, result_, body, message_}`，
 * `body` 是一段**字符串**，再解一层才是 `{result, message, …}`。
 *
 * ## 关键字段（实测）
 *
 * - `getstuindexpage` → `modlist[0].odd` = **剩余电量（度）**、`todayuse` = 今日用电、
 *   `weekuselist[]` = 最近几天逐日用量、`modstatus` = 「1路:第一路一般送电」、`status` = 1 在线。
 * - `getbindroom` → `roomfullname` = 「清远校区_学生公寓2栋_5层_2#5050」、
 *   `detaillist[0].sumbuy` = 累计购电量、`detaillist[0].use` = 累计用电。
 *
 * 注意：**没有任何微信依赖**——不带 Cookie、不带 token 也能取到数据（token 只给 H5 页面用），
 * 所以这里做成原生页，比塞 WebView 稳。
 */
class GdkmWaterElecClient(private val client: OkHttpClient) {

    /** 从 H5 链接里解析出来的身份（完美校园按 openid + 学号认人） */
    data class Session(
        val account: String,
        val openid: String,
        val name: String,
        val customerCode: String,
    )

    data class DayUse(
        val date: String,
        val weekday: String,
        val use: Double,
    )

    data class Snapshot(
        val roomName: String,
        /** 剩余电量（度） */
        val balance: Double,
        val todayUse: Double,
        /** 累计购电量（度） */
        val totalBought: Double,
        val deviceStatus: String,
        val online: Boolean,
        val updatedAt: String,
        val week: List<DayUse>,
    )

    /**
     * 从用户粘贴的 H5 链接解析身份。
     *
     * 学校给的链接把参数放在 `#` 后面（`…/index.html#/login?openid=…`），普通链接则在 `#` 前面，
     * 这里按「第一个 `?` 之后、第一个 `#` 之前」取参数，两种都能吃。
     * 解析不出 `openid` 或学号就返回 null（调用方据此回退到网页版）。
     *
     * 刻意不用 `android.net.Uri`：纯 JVM 单测里拿不到它。
     */
    fun sessionOf(url: String): Session? {
        val q = url.indexOf('?')
        if (q < 0) return null
        val raw = url.substring(q + 1).substringBefore('#')
        val params: Map<String, String> = raw.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=', "")
            if (key.isEmpty()) null else key to decode(pair.substringAfter('=', ""))
        }.toMap()
        fun get(vararg names: String): String? =
            names.firstNotNullOfOrNull { n -> params[n]?.takeIf { it.isNotBlank() } }
        val account = get("outid", "account") ?: return null
        val openid = get("openid", "Bopenid") ?: return null
        val name = get("name").orEmpty()
        val customer = get("customerid") ?: DEFAULT_CUSTOMER_CODE
        return Session(account = account, openid = openid, name = name, customerCode = customer)
    }

    private fun decode(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    suspend fun fetch(session: Session): Snapshot {
        val bind = call(session, CMD_BIND_ROOM)
        val index = call(session, CMD_INDEX)
        val rooms = bind["detaillist"]?.jsonArray.orEmpty()
        val first = rooms.firstOrNull()?.jsonObject
        val mod = index["modlist"]?.jsonArray?.firstOrNull()?.jsonObject
        val status = mod?.str("status") ?: "0"
        val week = mod?.get("weekuselist")?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            DayUse(
                date = o.str("date").orEmpty(),
                weekday = o.str("weekday").orEmpty(),
                use = o.num("use") ?: 0.0,
            )
        }
        return Snapshot(
            roomName = bind.str("roomfullname") ?: index.str("roomfullname").orEmpty(),
            balance = mod?.num("odd") ?: 0.0,
            todayUse = mod?.num("todayuse") ?: 0.0,
            totalBought = first?.num("sumbuy") ?: 0.0,
            deviceStatus = mod?.str("modstatus").orEmpty(),
            online = status == "1",
            updatedAt = mod?.str("collecdate").orEmpty(),
            week = week,
        )
    }

    /** 发一次 servlet 调用，返回解开的第二层 JSON */
    private suspend fun call(session: Session, cmd: String): JsonObject {
        val param = buildString {
            append("{\"cmd\":\"").append(cmd).append("\",")
            append("\"account\":\"").append(session.account).append("\",")
            append("\"outid\":\"").append(session.account).append("\",")
            append("\"openid\":\"").append(session.openid).append("\",")
            append("\"name\":\"").append(session.name).append("\",")
            append("\"timestamp\":").append(System.currentTimeMillis() / 1000)
            append("}")
        }
        val body = FormBody.Builder()
            .add("param", param)
            .add("customercode", session.customerCode)
            .add("method", cmd)
            .build()
        val request = Request.Builder()
            .url(SERVLET_URL)
            .header("User-Agent", UA)
            .header("Referer", "https://xqh5.17wanxiao.com/userwaterelec/index.html")
            .header("Accept", "application/json, text/plain, */*")
            .post(body)
            .build()
        val text = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw AppError.Network("宿舍水电接口返回 HTTP ${resp.code}")
                    }
                    resp.body?.string().orEmpty()
                }
            } catch (e: IOException) {
                throw AppError.Network("连不上完美校园（宿舍水电）：${e.message}", e)
            }
        }
        if (text.isBlank()) throw AppError.Parse("宿舍水电接口返回了空内容")
        val outer = runCatching { Json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw AppError.Parse("宿舍水电接口返回的不是 JSON") }
        val innerText = outer.str("body")
            ?: throw AppError.Parse("宿舍水电接口少了 body 字段")
        val inner = runCatching { Json.parseToJsonElement(innerText).jsonObject }
            .getOrElse { throw AppError.Parse("宿舍水电 body 不是 JSON") }
        val result = inner.str("result")
        // result "0" = 成功；其它是业务错误码，把学校给的 message 原样带出去
        if (result != null && result != "0") {
            throw AppError.Parse(inner.str("message") ?: "宿舍水电返回错误码 $result")
        }
        return inner
    }

    companion object {
        const val SERVLET_URL =
            "https://xqh5.17wanxiao.com/smartWaterAndElectricityService/SWAEServlet"
        const val DEFAULT_CUSTOMER_CODE = "3126"
        const val CMD_INDEX = "getstuindexpage"
        const val CMD_BIND_ROOM = "getbindroom"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Mobile Safari/537.36"

        private fun JsonObject.str(key: String): String? =
            runCatching { get(key)?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }

        private fun JsonObject.num(key: String): Double? =
            runCatching { get(key)?.jsonPrimitive?.content?.toDoubleOrNull() }.getOrNull()
    }
}
