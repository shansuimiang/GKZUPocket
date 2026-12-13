package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * 广东科贸职业学院（GDKM）统一身份认证 → 教务（正方 jsxsd）的会话获取。
 *
 * ## 实测协议（2026-11-28 公网复测）
 *
 * ```
 * ① GET  https://aic.gdkm.edu.cn/cas_server/login?service=https%3a%2f%2fjw.gdkm.edu.cn%2fjsxsd
 *    → 200，13896 字节，ASP.NET WebForms 登录页
 *      隐藏域 __VIEWSTATE / __VIEWSTATEGENERATOR / __EVENTVALIDATION
 *      输入框 signupInputUserName / signupInputPassword
 *      提交按钮 btn_login（value 是「登　录」，中间是 U+3000 全角空格）
 * ② POST <form action>（相对路径 ./login?service=…，必须解析成绝对地址）
 *    → 成功 302，Location: https://jw.gdkm.edu.cn/jsxsd?ticket=ST-…
 *    → 失败 200，正文开头 <script>alert('账号或密码错误！');</script>，且**不落任何 Cookie**
 * ③ 手动跟跳：GET Location → 302 → Location: http://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx;bzb_jsxsd=…
 *    响应的 Set-Cookie 里才有 bzb_jsxsd / SERVERID_jsxsd。
 * ```
 *
 * ## 三个必须踩准的坑
 *
 * 1. **`btn_login` 的取值无所谓**：实测用「登　录」(U+3000)、「登 录」(U+0020)、空值、
 *    `x` 各提交一次，服务端返回完全一致。所以这里从页面里读原值，读不到再退化。
 * 2. **第 ③ 步的 Location 是明文 `http://`**，而本 App 的
 *    `res/xml/network_security_config.xml` 是 `cleartextTrafficPermitted="false"`（全平台禁明文）。
 *    直接跟这一跳会被 OkHttp 抛 `CLEARTEXT communication to jw.gdkm.edu.cn not permitted`。
 *    所以 gdkm 系的 URL 一律把 scheme 改写成 https（[normalizeScheme]）——
 *    这正是改造前"账密明明对、登录却永远失败"的根因。
 * 3. **不能写死 `bzb_jsxsd` 这个名字**。学校换过 Cookie 名，而且 AIC 门户与教务都跑
 *    ASP.NET、都会下发 `ASP.NET_SessionId`。这里按域名分桶收 Cookie（[HostCookieJar]），
 *    登录是否真成功由 [com.zzupocket.app.data.repo.ScheduleRepository] 拉一次课表来验证，
 *    不再靠"有没有拿到某个名字的 Cookie"下结论。
 *
 * 密码始终直接交给学校页面的表单 POST，不落盘、不参与任何本地用途。
 */
class GdkmCasClient(private val client: OkHttpClient) {

    /**
     * 登录结果。
     *
     * @param jwCookie 教务（jw.gdkm.edu.cn）作用域下的 Cookie 串，`k=v; k2=v2`，可直接当 `Cookie` 头
     * @param aicCookie 统一认证 / AIC 门户（aic.gdkm.edu.cn）作用域下的 Cookie 串（可能为空）
     * @param landingUrl 最终落到的地址（诊断用）
     * @param steps 逐跳过程（诊断用，只含 URL 与状态码，不含 Cookie 与密码）
     */
    data class Session(
        val jwCookie: String?,
        val aicCookie: String?,
        val landingUrl: String?,
        val steps: List<String>,
    )

    suspend fun login(account: String, password: String): Session = withContext(Dispatchers.IO) {
        loginInternal(account, password, LOGIN_URL, SERVICE_ENCODED, targetName = "教务")
    }

    /**
     * CAS → AicLogin → `/xsgl/xs/` 融合门户。
     *
     * 十项全能只认这条链下发的 `ASP.NET_SessionId`；旧 `/log/xinLogin.ashx` 属于另一套
     * 智能校园页面，不能拿它的会话代替这里的融合门户会话。
     */
    suspend fun loginPortal(account: String, password: String): GdkmAicClient.PortalSession =
        withContext(Dispatchers.IO) {
            val session = loginInternal(
                account = account,
                password = password,
                loginUrl = PORTAL_LOGIN_URL,
                serviceEncoded = PORTAL_SERVICE_ENCODED,
                targetName = "融合门户",
            )
            requirePortalSession(session)
        }

    /** 用教务登录时已经取得的 CAS_SessionId 免密换融合门户票据，不再次提交密码。 */
    suspend fun portalFromCas(cookieHeader: String): GdkmAicClient.PortalSession =
        withContext(Dispatchers.IO) {
            if (cookieHeader.isBlank()) throw AppError.ReLoginRequired("没有可复用的 CAS 会话")
            val jar = HostCookieJar().apply { seed(CAS_HOST, cookieHeader) }
            val steps = mutableListOf<String>()
            val page = fetch(PORTAL_LOGIN_URL, jar)
            steps += "① 复用 CAS 会话请求门户票据：HTTP ${page.code}"
            if (page.code in 200..299) {
                if (page.body.contains("signupInputUserName")) {
                    throw AppError.ReLoginRequired("CAS 会话已失效，需要重新登录")
                }
                throw AppError.Parse("CAS 没有按预期返回门户票据")
            }
            if (page.code !in 300..399 || page.location.isNullOrBlank()) {
                throw AppError.Network("门户票据请求返回 HTTP ${page.code}")
            }
            val landing = followRedirects(
                initialLocation = page.location,
                initialUrl = page.url,
                jar = jar,
                steps = steps,
                targetName = "融合门户",
                sessionRefresh = true,
            )
            requirePortalSession(
                Session(
                    jwCookie = null,
                    aicCookie = jar.header(CAS_HOST),
                    landingUrl = landing,
                    steps = steps,
                ),
            )
        }

    private fun requirePortalSession(session: Session): GdkmAicClient.PortalSession {
        val cookie = session.aicCookie
        val landingPath = session.landingUrl?.toHttpUrlOrNull()?.encodedPath.orEmpty()
        val established = hasCookie(cookie, "ASP.NET_SessionId") &&
            landingPath.equals(PORTAL_HOME_PATH, ignoreCase = true)
        if (!established) {
            throw AppError.ReLoginRequired(
                "统一认证后未进入融合门户首页，或没有取得 ASP.NET_SessionId",
            )
        }
        return GdkmAicClient.PortalSession(
            cookie = cookie,
            landingUrl = session.landingUrl,
            established = true,
            steps = session.steps + "⑤ 已进入融合门户默认首页，ASP.NET_SessionId 已取得",
        )
    }

    private fun hasCookie(cookieHeader: String?, name: String): Boolean =
        cookieHeader?.split(';')?.any { it.trim().substringBefore('=') == name } == true

    private fun loginInternal(
        account: String,
        password: String,
        loginUrl: String,
        serviceEncoded: String,
        targetName: String,
    ): Session {
        val acc = account.trim()
        if (acc.isEmpty() || password.isEmpty()) throw AppError.BadCredentials("请填写学号和密码")

        val jar = HostCookieJar()
        val steps = mutableListOf<String>()

        // ── ① 打开登录页，拿一次性隐藏字段 ─────────────────────────────
        val page = fetch(loginUrl, jar)
        steps += "① 登录页 HTTP ${page.code}（${page.body.length} 字节）"
        if (page.code !in 200..299) {
            throw AppError.Network("打不开学校统一认证登录页（HTTP ${page.code}）")
        }
        val viewState = hiddenValue(page.body, "__VIEWSTATE")
            ?: throw AppError.Parse("登录页结构变了：找不到 __VIEWSTATE（学校可能换了认证系统，请反馈）")
        val viewStateGen = hiddenValue(page.body, "__VIEWSTATEGENERATOR").orEmpty()
        val eventValidation = hiddenValue(page.body, "__EVENTVALIDATION").orEmpty()
        // 提交按钮的 value 从页面读，读不到再用实测值兜底
        val buttonValue = buttonText(page.body).orEmpty()

        // 表单 action 是相对路径（./login?service=…），按当前地址解析成绝对地址
        val postUrl = resolve(page.url, formAction(page.body) ?: "./login?service=$serviceEncoded")

        // ── ② 提交账号密码 ────────────────────────────────────────────
        val form = FormBody.Builder()
            .add("__VIEWSTATE", viewState)
            .add("__VIEWSTATEGENERATOR", viewStateGen)
            .add("__EVENTVALIDATION", eventValidation)
            .add("signupInputUserName", acc)
            .add("signupInputPassword", password)
            .add("btn_login", buttonValue)
            .build()
        val post = fetch(postUrl, jar, form = form, referer = page.url)
        steps += "② 提交账密 HTTP ${post.code}（${post.body.length} 字节）"

        when {
            post.code in 300..399 -> Unit
            post.code in 200..299 -> {
                // 200 = 又回到登录页：账密不对，或表单字段被服务端换了
                throw AppError.BadCredentials(
                    loginErrorText(post.body) ?: fallbackRejectReason(post.body),
                )
            }
            post.code in 400..499 -> throw AppError.Network(
                "学校统一认证拒绝了这次提交（HTTP ${post.code}），可能是登录页已过期，请重试",
            )
            else -> throw AppError.Network("学校统一认证返回 HTTP ${post.code}")
        }

        val landingUrl = followRedirects(
            initialLocation = post.location,
            initialUrl = postUrl,
            jar = jar,
            steps = steps,
            targetName = targetName,
            sessionRefresh = false,
        )

        // 正方有时把会话塞在 URL 的路径参数里（…/xsMainV.htmlx;bzb_jsxsd=xxx），
        // 同时也会 Set-Cookie。两条都收，缺一条就会表现成"页面能开、点进去就掉登录"。
        val cookieFromUrl = pathCookies(landingUrl)
        val jwCookie = mergeCookies(jar.header(JW_HOST), cookieFromUrl)
        val aicCookie = jar.header(CAS_HOST)
        if (jwCookie == null && aicCookie == null) {
            throw AppError.Parse(
                "登录跳转完成了，但一个会话 Cookie 都没拿到 —— 学校可能改了登录流程，请把诊断页的自检结果反馈给开发者",
            )
        }
        steps += "④ Cookie：教务 ${jar.names(JW_HOST).size} 个，统一认证 ${jar.names(CAS_HOST).size} 个"

        return Session(
            jwCookie = jwCookie,
            aicCookie = aicCookie,
            landingUrl = landingUrl,
            steps = steps,
        )
    }

    private fun followRedirects(
        initialLocation: String?,
        initialUrl: String,
        jar: HostCookieJar,
        steps: MutableList<String>,
        targetName: String,
        sessionRefresh: Boolean,
    ): String {
        var next: String? = initialLocation
        var landingUrl: String = initialUrl
        var hops = 0
        while (!next.isNullOrBlank() && hops < MAX_HOPS) {
            val target = normalizeScheme(resolve(landingUrl, next))
            if (isPortalErrorUrl(target)) {
                throw AppError.ReLoginRequired("融合门户会话已失效或被拒绝")
            }
            val hop = fetch(target, jar, referer = landingUrl)
            landingUrl = hop.url
            hops++
            steps += "③-${hops} 跟跳 HTTP ${hop.code}（${hop.body.length} 字节）"

            if (hop.code in 300..399 && !hop.location.isNullOrBlank()) {
                next = hop.location
                continue
            }
            if (hop.code !in 200..299) {
                throw AppError.Network("登录后跳转$targetName 失败（HTTP ${hop.code}）")
            }
            // 实测：教务未认会话时不是 302，而是 200 + 正文里的
            // window.location.href='https://aic.gdkm.edu.cn/cas_server/?service=…' JS 跳转。
            // 若最终页面又回到统一认证，说明票据没被认，继续跟跳没有意义。
            if (loginRedirectTarget(hop.body) != null) {
                if (sessionRefresh) throw AppError.ReLoginRequired("CAS 会话已失效")
                throw AppError.BadCredentials("统一认证过了，但$targetName 没认这张票据（会话没建立）")
            }
            // 另一种"没认票据"：200 又把登录表单吐回来（ASP.NET 直接把表单渲染回来）
            if (hop.body.contains("signupInputPassword") && hop.body.contains("btn_login")) {
                if (sessionRefresh) throw AppError.ReLoginRequired("CAS 会话已失效")
                throw AppError.BadCredentials("统一认证过了，但$targetName 又要求登录（会话没建立）")
            }
            next = null
        }
        if (hops >= MAX_HOPS) throw AppError.Parse("$targetName 登录跳转次数过多")
        return landingUrl
    }

    private fun isPortalErrorUrl(url: String): Boolean {
        val path = url.toHttpUrlOrNull()?.encodedPath.orEmpty()
        return path.equals("/xsgl/xs/error.aspx", ignoreCase = true) ||
            path.startsWith("/log/", ignoreCase = true)
    }

    // ── HTTP ────────────────────────────────────────────────────────────

    private class Page(
        val url: String,
        val code: Int,
        val body: String,
        val location: String?,
    )

    /** 单次请求；把 `Set-Cookie` 吸进 [jar]，读完响应体（页面都很小，直接 string） */
    private fun fetch(
        url: String,
        jar: HostCookieJar,
        form: RequestBody? = null,
        referer: String? = null,
    ): Page {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Cache-Control", "no-cache")
        jar.header(url.toHttpUrlOrNull()?.host ?: CAS_HOST)?.let { builder.header("Cookie", it) }
        if (referer != null) builder.header("Referer", referer)
        if (form != null) builder.post(form) else builder.get()

        val response: Response = try {
            client.newCall(builder.build()).execute()
        } catch (e: java.io.IOException) {
            throw AppError.Network("连不上学校服务器：${e.message ?: e.javaClass.simpleName}", e)
        }
        response.use { r ->
            jar.absorb(r)
            val body = try {
                r.body?.string().orEmpty()
            } catch (_: Throwable) {
                ""
            }
            return Page(
                url = r.request.url.toString(),
                code = r.code,
                body = body,
                location = r.header("Location"),
            )
        }
    }

    // ── HTML 小工具（登录页是固定结构的 ASP.NET 表单，不需要通用解析器）────

    private fun hiddenValue(html: String, name: String): String? {
        val tag = Regex(
            "<input[^>]*name=[\"']" + Regex.escape(name) + "[\"'][^>]*>",
            RegexOption.IGNORE_CASE,
        ).find(html)?.value ?: return null
        return Regex("value=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)
            ?.replace("&amp;", "&")
    }

    /** 提交按钮的显示文本（`btn_login` 的 value）。实测服务端不看这个值，但仍照页面原样发。 */
    private fun buttonText(html: String): String? {
        val tag = Regex(
            "<input[^>]*name=[\"']btn_login[\"'][^>]*>",
            RegexOption.IGNORE_CASE,
        ).find(html)?.value ?: return null
        return Regex("value=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)
    }

    private fun formAction(html: String): String? =
        Regex("<form[^>]*action=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?.replace("&amp;", "&")

    /** 登录失败页上的一句话（找不到就返回 null，交给调用方兜底文案） */
    private fun loginErrorText(html: String): String? {
        val patterns = listOf(
            Regex("alert\\(\\s*[\"']([^\"']{2,120})[\"']\\s*\\)"),
            Regex("<p[^>]*color:\\s*red[^>]*>([^<]{2,120})</p>", RegexOption.IGNORE_CASE),
            Regex("<div[^>]*class=[\"'][^\"']*alert[^\"']*[\"'][^>]*>([^<]{2,120})</div>", RegexOption.IGNORE_CASE),
        )
        for (p in patterns) {
            val found = p.find(html)?.groupValues?.get(1)?.trim()
            if (!found.isNullOrEmpty()) return found
        }
        return null
    }

    /**
     * POST 回来 200 但既没有 alert 也看不出原因时的兜底判断。
     *
     * 主要区分两种：表单被原样吐回来（ViewState 过期/字段改名）与其它未知页面。
     */
    private fun fallbackRejectReason(html: String): String {
        val formBack = hiddenValue(html, "__VIEWSTATE") != null && html.contains("signupInputPassword")
        return if (formBack) {
            "登录页把表单原样退回来了（一次性校验字段可能已过期），请再试一次"
        } else {
            "学号或密码不正确"
        }
    }

    private fun resolve(base: String, target: String): String =
        base.toHttpUrlOrNull()?.resolve(target)?.toString() ?: target

    /**
     * 从落地地址的**路径参数**里抠会话：正方会用
     * `…/xsMainV.htmlx;bzb_jsxsd=ABC123` 这种写法把会话带回来。
     *
     * 只认名字里带 `jsxsd` 的参数，避免把无关的路径参数当 Cookie 发出去。
     */
    private fun pathCookies(url: String?): String? {
        val parsed = url?.toHttpUrlOrNull() ?: return null
        val pairs = buildList {
            parsed.pathSegments.forEach { segment ->
                segment.split(';').drop(1).forEach { kv ->
                    val name = kv.substringBefore('=').trim()
                    val value = kv.substringAfter('=', "")
                    if (name.contains("jsxsd", ignoreCase = true) && value.isNotBlank()) {
                        add("$name=$value")
                    }
                }
            }
        }
        return pairs.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    /** 合并两份 `k=v; k2=v2` 串（同名以 [primary] 为准） */
    private fun mergeCookies(primary: String?, extra: String?): String? {
        val seen = LinkedHashMap<String, String>()
        listOf(primary, extra).forEach { raw ->
            raw?.split(';')?.forEach { part ->
                val kv = part.trim()
                if (!kv.contains('=')) return@forEach
                seen[kv.substringBefore('=').trim()] = kv
            }
        }
        return seen.values.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    companion object {
        /** 统一认证站点 host（Cookie 分桶用） */
        const val CAS_HOST = "aic.gdkm.edu.cn"

        /** 教务站点 host（Cookie 分桶用） */
        const val JW_HOST = "jw.gdkm.edu.cn"

        /** 教务首页的 service 参数，URL 编码形态（学校自己用的就是这串） */
        private const val SERVICE_ENCODED = "https%3a%2f%2fjw.gdkm.edu.cn%2fjsxsd"

        /** 登录入口：认证站点 + service（登录成功后票据会带回教务） */
        const val LOGIN_URL = "https://aic.gdkm.edu.cn/cas_server/login?service=$SERVICE_ENCODED"

        /** 融合门户注册的 CAS 回调，必须与学校白名单完全一致。 */
        const val PORTAL_SERVICE = "https://aic.gdkm.edu.cn/cas_server/AicLogin"
        private const val PORTAL_SERVICE_ENCODED =
            "https%3A%2F%2Faic.gdkm.edu.cn%2Fcas_server%2FAicLogin"
        const val PORTAL_LOGIN_URL =
            "https://aic.gdkm.edu.cn/cas_server/login?service=$PORTAL_SERVICE_ENCODED"
        const val PORTAL_HOME_PATH = "/xsgl/xs/default/Default.aspx"

        /** 教务站点根（课表、成绩、学籍都在 /jsxsd/ 下） */
        const val JW_BASE = "https://jw.gdkm.edu.cn"

        /** 退出登录（学校统一认证的登出端点，实测存在） */
        const val LOGOUT_URL = "https://aic.gdkm.edu.cn/cas_server/logout"

        /** 手动跟跳最多几跳（实测 3 跳：CAS→jsxsd?ticket→xsMainV→首页） */
        private const val MAX_HOPS = 8

        /** 用抓包里同一个浏览器 UA，避免被当成爬虫 */
        const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"

        /**
         * 把 gdkm 系站点的 `http://` 改写成 `https://`。
         *
         * **这不是洁癖，是必须**：CAS 第 ③ 步回来的 Location 实测就是
         * `http://jw.gdkm.edu.cn/jsxsd/framework/xsMainV.htmlx;bzb_jsxsd=…`，
         * 而 App 的网络安全配置全局禁明文（`cleartextTrafficPermitted="false"`），
         * 原样跟跳必然报 `CLEARTEXT communication … not permitted`。
         * 学校这两个站点 https 端口都是通的（公网实测 200），改写后语义等价。
         */
        fun normalizeScheme(url: String): String {
            val parsed = url.toHttpUrlOrNull() ?: return url
            if (parsed.scheme == "https") return url
            val host = parsed.host.lowercase()
            if (host != "gdkm.edu.cn" && !host.endsWith(".gdkm.edu.cn")) return url
            return parsed.newBuilder().scheme("https").build().toString()
        }

        /**
         * 教务未认会话时的实测形态（2026-11 公网探测）：HTTP 200，正文是一段
         * `window.location.href='https://aic.gdkm.edu.cn/cas_server/?service=…'`。
         * 返回跳转目标；不是这种页面返回 null。供本类与 [com.zzupocket.app.data.gdkm]
         * 的客户端共用，避免把登录页当业务页解析。
         */
        fun loginRedirectTarget(html: String): String? {
            if (!html.contains("cas_server", ignoreCase = true)) return null
            return Regex(
                "(?:window\\.)?location(?:\\.href)?\\s*=\\s*[\"']([^\"']*cas_server[^\"']*)[\"']",
                RegexOption.IGNORE_CASE,
            ).find(html)?.groupValues?.get(1)
                ?: Regex(
                    "<meta[^>]*http-equiv=[\"']?refresh[\"']?[^>]*url=([^\"'>\\s]*cas_server[^\"'>\\s]*)",
                    RegexOption.IGNORE_CASE,
                ).find(html)?.groupValues?.get(1)
        }
    }
}
