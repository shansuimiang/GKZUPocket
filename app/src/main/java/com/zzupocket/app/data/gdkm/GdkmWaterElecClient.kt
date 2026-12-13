package com.zzupocket.app.data.gdkm

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.floor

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
 * `param` 只需要 `cmd` 和当前登录 `account`，明细查询再加房间编码、业务类型和月份。
 * `customercode` 是学校代码，GDKM 是 `3126`；URL 中的 openid / token 不参与接口调用。
 *
 * 响应是**套了两层**的 JSON：外层 `{code_, sign, result_, body, message_}`，
 * `body` 是一段**字符串**，再解一层才是 `{result, message, …}`。
 *
 * ## 关键字段（实测）
 *
 * - `getusedetail` → `dayuselist[]` = 当月逐日用量、`opdtdate` = 数据截止日。
 * - `getbindroom` → `roomfullname` = 「清远校区_学生公寓2栋_5层_2#5050」、
 *   `detaillist[businesstype=0].odd` = 剩余电量、`sumbuy` = 累计购电量。
 * - `getstuindexpage` 只读取 `modlist[].collecdate` 数据采集时刻，不用于余额或用量。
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
        /** 最近一条每日用量，不是实时“今日用电” */
        val todayUse: Double?,
        val latestUseDate: String,
        /** 累计购电量（度） */
        val totalBought: Double,
        val deviceStatus: String,
        val online: Boolean,
        val updatedAt: String,
        /** 按日期升序排列的最后 7 条用电记录 */
        val week: List<DayUse>,
        val dailyAverage: Double?,
        val estimatedDays: Int?,
    )

    data class Estimate(
        val week: List<DayUse>,
        val dailyAverage: Double?,
        val estimatedDays: Int?,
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

    /** 旧链接入口保留给未登录用户；接口本身只使用其中的学号。 */
    suspend fun fetch(session: Session): Snapshot =
        fetch(session.account, session.customerCode)

    /**
     * 只查询传入的当前学号，不提供任意账号输入框。
     *
     * 余额取 `getbindroom.detaillist[businesstype=0].odd`，每日用量取
     * `getusedetail.dayuselist`。`getstuindexpage` 只用于补充准确的数据采集时刻，
     * 失败时降级到用电明细的 `opdtdate`，不影响主要数据展示。
     */
    suspend fun fetch(account: String, customerCode: String = DEFAULT_CUSTOMER_CODE): Snapshot {
        val normalizedAccount = account.trim()
        if (normalizedAccount.isEmpty()) throw AppError.Parse("学号为空，请先登录")

        val bind = call(normalizedAccount, customerCode, CMD_BIND_ROOM)
        val existFlag = bind.str("existflag")
        if (existFlag != null && existFlag != "1") {
            throw AppError.Parse("当前学号尚未绑定宿舍，请先在完美校园完成宿舍绑定")
        }
        val roomVerify = bind.str("roomverify")
            ?: throw AppError.Parse("已绑定宿舍缺少房间编码，暂时无法查询用电明细")
        val electric = bind.array("detaillist")
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.str("businesstype") == BUSINESS_TYPE_ELECTRIC }
            ?: throw AppError.Parse("绑定宿舍中未找到电表记录")
        val balance = electric.num("odd")
            ?: throw AppError.Parse("剩余电量字段无法解析")

        val yearMonth = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM"))
        val usage = call(
            normalizedAccount,
            customerCode,
            CMD_USE_DETAIL,
            mapOf(
                "roomverify" to roomVerify,
                "businesstype" to BUSINESS_TYPE_ELECTRIC,
                "yearmonth" to yearMonth,
            ),
        )
        val days = usage.array("dayuselist").mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val date = item.str("date") ?: return@mapNotNull null
            val use = item.num("dayuse") ?: item.num("use") ?: return@mapNotNull null
            DayUse(date = date, weekday = item.str("weekday").orEmpty(), use = use)
        }.sortedBy { it.date }
        val estimate = estimate(balance, days)
        val latest = days.lastOrNull()

        val index = runCatching { call(normalizedAccount, customerCode, CMD_INDEX) }.getOrNull()
        val mod = index?.array("modlist")?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it.str("collecdate") != null }
        val meterStatus = electric.str("status").orEmpty()
        return Snapshot(
            roomName = bind.str("roomfullname").orEmpty(),
            balance = balance,
            todayUse = latest?.use,
            latestUseDate = latest?.date.orEmpty(),
            totalBought = electric.num("sumbuy") ?: 0.0,
            deviceStatus = when (meterStatus) {
                "1" -> "正常送电"
                "" -> ""
                else -> "供电状态异常"
            },
            online = meterStatus == "1",
            updatedAt = mod?.str("collecdate")
                ?: index?.str("collecdate")
                ?: usage.str("opdtdate").orEmpty(),
            week = estimate.week,
            dailyAverage = estimate.dailyAverage,
            estimatedDays = estimate.estimatedDays,
        )
    }

    /** 发一次 servlet 调用，返回解开的第二层 JSON */
    private suspend fun call(
        account: String,
        customerCode: String,
        cmd: String,
        extra: Map<String, String> = emptyMap(),
    ): JsonObject {
        val param = buildJsonObject {
            put("cmd", cmd)
            put("account", account)
            extra.forEach { (key, value) -> put(key, value) }
        }
        val body = FormBody.Builder()
            .add("param", param.toString())
            .add("customercode", customerCode)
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
                throw AppError.Network("连不上完美校园（宿舍水电），请检查网络后重试", e)
            }
        }
        if (text.isBlank()) throw AppError.Parse("宿舍水电接口返回了空内容")
        val outer = runCatching { Json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw AppError.Parse("宿舍水电接口返回的不是 JSON") }
        if (outer.str("result_")?.equals("true", ignoreCase = true) != true) {
            // 上游 message_ / exception_ 可能夹带个人信息，不原样展示或写日志。
            throw AppError.Parse("宿舍水电接口请求失败，请稍后重试")
        }
        val bodyElement = outer["body"]
            ?: throw AppError.Parse("宿舍水电接口少了 body 字段")
        val inner = when (bodyElement) {
            is JsonObject -> bodyElement
            is JsonPrimitive -> runCatching {
                Json.parseToJsonElement(bodyElement.content).jsonObject
            }.getOrElse { throw AppError.Parse("宿舍水电 body 不是 JSON") }
            else -> throw AppError.Parse("宿舍水电 body 格式异常")
        }
        if (inner.str("result") != "0") {
            // body.message 同样可能包含姓名、宿舍等信息，只返回固定提示。
            throw AppError.Parse("电费业务查询失败，请确认当前学号已在完美校园绑定宿舍")
        }
        return inner
    }

    companion object {
        const val SERVLET_URL =
            "https://xqh5.17wanxiao.com/smartWaterAndElectricityService/SWAEServlet"
        const val DEFAULT_CUSTOMER_CODE = "3126"
        const val CMD_INDEX = "getstuindexpage"
        const val CMD_BIND_ROOM = "getbindroom"
        const val CMD_USE_DETAIL = "getusedetail"
        const val BUSINESS_TYPE_ELECTRIC = "0"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Mobile Safari/537.36"

        /** 最后 7 条记录求日均；无记录或日均为 0 时不编造预计天数。 */
        internal fun estimate(balance: Double, days: List<DayUse>): Estimate {
            val week = days.sortedBy { it.date }.takeLast(7)
            if (week.isEmpty()) return Estimate(week, dailyAverage = null, estimatedDays = null)
            val average = week.sumOf { it.use } / week.size
            val estimatedDays = if (average > 0) {
                floor(balance / average).toInt().coerceAtLeast(0)
            } else {
                null
            }
            return Estimate(week, dailyAverage = average, estimatedDays = estimatedDays)
        }

        private fun JsonObject.str(key: String): String? =
            runCatching { get(key)?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }

        private fun JsonObject.num(key: String): Double? =
            runCatching { get(key)?.jsonPrimitive?.content?.toDoubleOrNull() }.getOrNull()

        private fun JsonObject.array(key: String) =
            runCatching { get(key)?.jsonArray.orEmpty() }.getOrDefault(emptyList())
    }
}
