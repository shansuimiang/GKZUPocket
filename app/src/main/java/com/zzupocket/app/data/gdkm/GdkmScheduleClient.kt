package com.zzupocket.app.data.gdkm

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.auth.GdkmCasClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 广东科贸职业学院教务（jw.gdkm.edu.cn/jsxsd，正方系统）的课表客户端。
 *
 * 带会话把课表页 HTML 取回来，解析交给 [XskbParser]。
 *
 * ## 抓包实证（2026-11-24）
 * ```
 * GET /jsxsd/xskb/xskb_list.do?viweType=0 HTTP/1.1
 * Host: jw.gdkm.edu.cn
 * Cookie: bzb_jsxsd=4220BC…; SERVERID_jsxsd=njxc115
 * → 200 OK   Content-Type: text/html;charset=UTF-8
 * ```
 * 参数名就是拼错的 `viweType`（正方原样），不是 `viewType`。纯 Cookie 即可，不需要 ticket。
 *
 * ## 为什么要有端点回退
 * 未登录时 `jw.gdkm.edu.cn` 下**任何**路径都返回同一个 CAS JS 跳转页（实测连
 * `/jsxsd/zzz_not_exist_xyz_123` 都一样，142~168 字节），所以公网探测无法区分
 * "路径不存在"和"路径存在但要登录"。学校这套正方版本里课表入口在两个地方都出现过：
 *
 *  - `/jsxsd/xskb/xskb_list.do?viweType=0`（经典版；抓包实证走的就是这条）
 *  - `/jsxsd/kbcx/xskbcx_cxXsKb.html`（3.x 版）
 *
 * 与其赌一条，不如按顺序都试一次，**用页面里有没有课表格子**来判断哪条真取到了数据。
 * 一次登录只多花一两个请求，换来的是学校改版时不至于整页空白。
 */
class GdkmScheduleClient(private val client: OkHttpClient) {

    /** 教务说的「现在是第几周」（来自主框架页右上角那个「2026-2027-1 第13周」） */
    data class CurrentWeek(val week: Int, val term: String?)

    /**
     * 取教务**当前教学周**。
     *
     * 抓包实证（2026-11-28）：正方主框架页 `/jsxsd/framework/xsMainV.htmlx` 右上角有
     *
     * ```html
     * <span id="headerShowTime">2026-2027-1 第13周</span>
     * ```
     *
     * 这是学校自己的口径，比本地按开学日期推算靠谱得多 —— 课表页和 AIC 都是拿它当周的。
     * 取不到（会话失效/页面改版）返回 null，调用方退回原来的推算逻辑。
     */
    suspend fun fetchCurrentWeek(cookie: String): CurrentWeek? = withContext(Dispatchers.IO) {
        val html = try {
            fetchJwHtml(client, MAIN_FRAME_URL, cookie, "教务首页")
        } catch (e: Throwable) {
            return@withContext null
        }
        parseCurrentWeek(html)
    }

    /**
     * 取课表页 HTML。
     *
     * 会依次尝试 [ENDPOINTS]，返回**第一个看起来真的是课表**的正文；都不像就返回
     * 第一个成功（2xx）的正文，交给 [XskbParser] 去报它自己的解析错误 —— 这样
     * "页面变了"和"根本没取到页面"两种情况在报错上仍然可区分。
     *
     * 会话失效（任何一跳落到登录页）直接抛 [AppError.ReLoginRequired]，不再试别的端点。
     */
    suspend fun fetchTimetableHtml(cookie: String): String = withContext(Dispatchers.IO) {
        var firstOkBody: String? = null
        var lastError: Throwable? = null
        for (url in ENDPOINTS) {
            try {
                val body = fetchJwHtml(client, url, cookie, "课表")
                if (firstOkBody == null) firstOkBody = body
                if (looksLikeTimetable(body)) return@withContext body
            } catch (e: AppError.ReLoginRequired) {
                throw e
            } catch (e: Throwable) {
                lastError = e
            }
        }
        firstOkBody ?: throw (lastError ?: AppError.Network("教务课表接口没有返回内容"))
    }

    companion object {
        /**
         * 课表页候选端点，按命中概率排序。
         * ⚠️ `viweType` 就是学校页面里的拼写错误，改了反而取不到数据（默认视图）。
         */
        val ENDPOINTS = listOf(
            "${GdkmCasClient.JW_BASE}/jsxsd/xskb/xskb_list.do?viweType=0",
            "${GdkmCasClient.JW_BASE}/jsxsd/xskb/xskb_list.do",
            "${GdkmCasClient.JW_BASE}/jsxsd/kbcx/xskbcx_cxXsKb.html",
        )

        /** 兼容旧调用点与诊断页：主端点 */
        const val TIMETABLE_URL = "https://jw.gdkm.edu.cn/jsxsd/xskb/xskb_list.do?viweType=0"

        /**
         * 正方主框架页：右上角「2026-2027-1 第13周」就在这页，
         * 是学校自己的当前周次口径（课表页本身只有 1..30 周的下拉，没有"现在第几周"）。
         */
        const val MAIN_FRAME_URL = "${GdkmCasClient.JW_BASE}/jsxsd/framework/xsMainV.htmlx"

        private val WEEK_OF_TERM = Regex("""(\d{4}-\d{4}-\d)\s*第\s*(\d{1,2})\s*周""")
        private val WEEK_ONLY = Regex("""第\s*(\d{1,2})\s*周""")

        /**
         * 从主框架页抠当前周次。
         *
         * 只认 `第 N 周` 这种写法（页面里 30 周的下拉不在这页）；优先匹配带学期的
         * 「2026-2027-1 第13周」，避免误抓日历弹层里的其它周次。
         */
        fun parseCurrentWeek(html: String): CurrentWeek? {
            WEEK_OF_TERM.find(html)?.let { m ->
                val week = m.groupValues[2].toIntOrNull() ?: return null
                if (week in 1..60) return CurrentWeek(week = week, term = m.groupValues[1])
            }
            val m = WEEK_ONLY.find(html) ?: return null
            val week = m.groupValues[1].toIntOrNull() ?: return null
            if (week !in 1..60) return null
            return CurrentWeek(week = week, term = null)
        }

        /**
         * 页面里像不像"排了课的课表"。
         *
         * 正方各版本课表页的稳定标记：`kbcontent`（每个格子的内容容器）、
         * `id="kbtable"`（课表主表）、`xskb_list`（页面自身表单名）。
         * 只有表头没有格子的空课表也算"像"——那说明会话有效只是这周没课。
         */
        fun looksLikeTimetable(html: String): Boolean =
            html.contains("qz-weeklyTable", ignoreCase = true) ||
                html.contains("kbcontent", ignoreCase = true) ||
                html.contains("kbtable", ignoreCase = true) ||
                html.contains("xskb_list", ignoreCase = true) ||
                html.contains("xsKb", ignoreCase = true)

        /**
         * 带会话取一个 /jsxsd/ 页面的 HTML，统一处理会话失效。
         * 供课表 / 成绩 / 学籍 / 考试 / 培养方案等所有教务只读客户端共用。
         *
         * @param what 错误文案里的模块名（如「课表」）
         */
        suspend fun fetchJwHtml(
            client: OkHttpClient,
            url: String,
            cookie: String,
            what: String,
        ): String = fetchJwBody(
            client = client,
            url = url,
            cookie = cookie,
            what = what,
            accept = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            ajax = false,
        )

        /**
         * 取正方新版（`assets_newL`）的 **JSON 接口**，例如成绩列表
         * `/jsxsd/kscj/cjcx_list?…&pageNum=1&pageSize=50`。
         *
         * 与 [fetchJwHtml] 的差别只有两处头：`Accept: application/json` 和
         * `X-Requested-With: XMLHttpRequest`（layui table 的 ajax 就是这两个）。
         * 实测少了 Accept 也能拿到 JSON，但带上更贴近浏览器，减少被风控挑出来的概率。
         */
        suspend fun fetchJwJson(
            client: OkHttpClient,
            url: String,
            cookie: String,
            what: String,
        ): String = fetchJwBody(
            client = client,
            url = url,
            cookie = cookie,
            what = what,
            accept = "application/json, text/javascript, */*; q=0.01",
            ajax = true,
        )

        private suspend fun fetchJwBody(
            client: OkHttpClient,
            url: String,
            cookie: String,
            what: String,
            accept: String,
            ajax: Boolean,
        ): String = withContext(Dispatchers.IO) {
            if (cookie.isBlank()) throw AppError.ReLoginRequired("还没有登录教务")

            fun build(): Request {
                val b = Request.Builder()
                    .url(url)
                    .header("User-Agent", GdkmCasClient.UA)
                    .header("Cookie", cookie)
                    .header("Accept", accept)
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .header("Referer", "${GdkmCasClient.JW_BASE}/jsxsd/framework/xsMainV.htmlx")
                if (ajax) b.header("X-Requested-With", "XMLHttpRequest")
                else b.header("Upgrade-Insecure-Requests", "1")
                return b.get().build()
            }

            // 校园网出口抖动很常见（尤其上课高峰），GET 幂等，重试一次比让用户看报错划算
            var response = try {
                client.newCall(build()).execute()
            } catch (e: java.io.IOException) {
                try {
                    client.newCall(build()).execute()
                } catch (e2: java.io.IOException) {
                    throw AppError.Network(
                        "连不上教务（jw.gdkm.edu.cn）：${e2.message ?: e2.javaClass.simpleName}",
                        e2,
                    )
                }
            }

            response.use { r ->
                if (r.code in 300..399) {
                    throw AppError.ReLoginRequired("教务会话已失效，请重新登录")
                }
                if (r.code == 401 || r.code == 403) {
                    throw AppError.ReLoginRequired("教务拒绝了这个会话，请重新登录")
                }
                if (r.code == 404) {
                    throw AppError.Network("教务没有这个页面（HTTP 404）：$url —— 学校可能改版了，请反馈")
                }
                if (r.code !in 200..299) {
                    throw AppError.Network("教务${what}接口返回 HTTP ${r.code}")
                }
                val body = r.body?.string().orEmpty()
                // 实测：成绩接口（layui table）在少数情况下回 200 + 0 字节（参数不对时），
                // 这跟"没登录"不是一回事，所以空体和登录页分开报。
                if (body.isBlank()) {
                    throw AppError.Parse(if (ajax) "教务${what}接口返回了空内容（参数可能不被接受）" else "教务${what}页是空的")
                }
                if (isLoginPage(body)) {
                    throw AppError.ReLoginRequired("教务会话已失效，请重新登录")
                }
                body
            }
        }

        /**
         * 拿到的其实是登录页。三种实测形态都要认：
         *  1. 统一认证的 ASP.NET 登录表单（`signupInputPassword` / `btn_login`）；
         *  2. 2026-11 公网实测：200 + `window.location.href='https://aic.gdkm.edu.cn/cas_server/?service=…'`
         *     的 JS 跳转（教务未认会话时不发 302）；
         *  3. AIC 门户登录页（`log/eight/login.html` / `xinLogin`）。
         */
        fun isLoginPage(html: String): Boolean =
            html.contains("signupInputPassword") ||
                html.contains("name=\"btn_login\"") ||
                html.contains("name='btn_login'") ||
                html.contains("xinLogin") ||
                GdkmCasClient.loginRedirectTarget(html) != null
    }
}
