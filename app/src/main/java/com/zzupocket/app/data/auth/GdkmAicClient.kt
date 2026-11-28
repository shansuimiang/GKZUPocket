package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 广东科贸职业学院 **AIC 智能校园**（`aic.gdkm.edu.cn`）的门户登录客户端。
 *
 * 教务（jw.gdkm.edu.cn/jsxsd）与 AIC 门户是两套入口，登录方式完全不同：
 *
 * | 入口 | 端点 | 协议 |
 * |---|---|---|
 * | 统一身份认证（拿教务会话） | `/cas_server/login` | ASP.NET WebForms 表单 + ticket 跳转 |
 * | AIC 门户（拿门户会话） | `/log/xinLogin.ashx?action=xinLogin` | jQuery `$.ajax`，返回**纯文本返回码** |
 *
 * ## xinLogin 的返回码（实测 + 页面 JS 源码双向确认）
 *
 * 依据 `https://aic.gdkm.edu.cn/log/eight/js/eight/login.js`（3527 字节，含 BOM）里
 * `xinLogin()` 的实现：`$.ajax({ url:'../xinLogin.ashx?action=xinLogin', type:'post',
 * data:{ _userName, _password } })`，然后对返回值分派：
 *
 * ```
 * "0" → 账号或密码错误           （公网实测：错误账密确实返回 "0"，1 字节）
 * "1" → 正在使用初始密码，强制跳 /manage/passWordMod.aspx 改密
 * "2" → 登录成功，跳 /log/eight/index.aspx
 * "3" → 密码错误次数达上限，锁定 30 分钟
 * 其它 → 数据库连接错误
 * ```
 *
 * ## 微信扫码登录（同一登录页的另一条通道）
 *
 * ```
 * GET /wxscan/getparams.ashx        → {"checktime":1,"qrcodetimeout":10,"outqrcode":0}
 * GET /wxscan/GetQrCode.ashx        → {"uuid":"…","img":"…"}
 * GET /wxscan/wait.ashx?uuid=<uuid> → 每 checktime 秒轮询一次，code==200 时 msg 是落地地址
 * ```
 *
 * 二维码内容指向 `https://aic.gdkmxy.cn/wxscan/scan.ashx?str=<uuid>`（`aic.gdkmxy.cn`
 * 是同一套门户的扫码落地域名，页面与 `aic.gdkm.edu.cn` 完全一致）。
 * `getparams` 的 `outqrcode != 0` 表示服务端不生成图片，需要本地用 QRCode.js 渲染同一个 URL ——
 * 那种情况下本客户端 [fetchQrCode] 的 `img` 为空，由界面退化提示用户改用账密登录。
 */
class GdkmAicClient(private val client: OkHttpClient) {

    /** AIC 门户登录结果 */
    data class PortalSession(
        /** aic.gdkm.edu.cn 作用域下的 Cookie 串；可能为空（门户用 URL 参数传会话时就不会有） */
        val cookie: String?,
        val landingUrl: String?,
        /** 是否确认已进入门户（index.aspx 没被踢回登录页） */
        val established: Boolean,
        val steps: List<String>,
    )

    /** 登录时服务端明确的拒绝原因 */
    sealed interface Rejection {
        /** "0"：账号或密码错误 */
        data object WrongCredentials : Rejection

        /** "1"：仍在使用初始密码，必须先改密 */
        data object InitialPassword : Rejection

        /** "3"：错误次数达上限，锁定 30 分钟 */
        data object Locked : Rejection
    }

    class RejectedException(val rejection: Rejection, override val message: String) : Exception(message)

    /** 扫码登录二维码 */
    data class QrCode(
        val uuid: String,
        /** 图片地址或 `data:image/png;base64,…`；服务端不生成图片时为空串 */
        val image: String,
        /** 轮询间隔（秒） */
        val checkSeconds: Int,
    )

    /** 扫码轮询结果 */
    sealed interface QrStatus {
        /** 还没扫 / 还没确认，继续轮询 */
        data object Pending : QrStatus

        /** 二维码过期，需要换一张 */
        data object Expired : QrStatus

        /** 扫码确认成功，[redirect] 是门户给的落地地址 */
        data class Scanned(val redirect: String?) : QrStatus
    }

    /**
     * 走账密登录 AIC 门户。
     *
     * @throws RejectedException 服务端明确拒绝（账密错 / 初始密码 / 锁定）
     * @throws AppError.Network 网络或 HTTP 异常
     */
    suspend fun login(account: String, password: String): PortalSession = withContext(Dispatchers.IO) {
        val acc = account.trim()
        if (acc.isEmpty() || password.isEmpty()) throw AppError.BadCredentials("请填写学号和密码")

        val jar = HostCookieJar()
        val steps = mutableListOf<String>()

        // 先打开登录页：既拿 ASP.NET_SessionId（xinLogin 依赖会话），也让 Referer 自然
        val loginPage = fetch(LOGIN_PAGE_URL, jar, referer = null)
        steps += "① AIC 登录页 HTTP ${loginPage.code}（${loginPage.body.length} 字节）"

        val form = FormBody.Builder()
            .add("_userName", acc)
            .add("_password", password)
            .build()
        val post = fetch(
            url = XIN_LOGIN_URL,
            jar = jar,
            form = form,
            referer = LOGIN_PAGE_URL,
            extraHeaders = mapOf(
                "X-Requested-With" to "XMLHttpRequest",
                "Accept" to "text/plain, */*; q=0.01",
            ),
        )
        val code = post.body.trim().trimStart('\uFEFF').trim().take(8)
        steps += "② xinLogin HTTP ${post.code}，返回码「${code.ifEmpty { "空" }}」"

        when (code) {
            "2" -> Unit
            "0" -> throw RejectedException(Rejection.WrongCredentials, "账号或密码错误")
            "1" -> throw RejectedException(
                Rejection.InitialPassword,
                "这个账号还在用初始密码，学校要求先在 AIC 门户里改密（电脑上登录 aic.gdkm.edu.cn → 修改密码）后再回来",
            )
            "3" -> throw RejectedException(
                Rejection.Locked,
                "密码错误次数已达上限，账号被锁定 30 分钟，请稍后再试（或先在网页端找回密码）",
            )
            else -> {
                if (post.code !in 200..299) {
                    throw AppError.Network("AIC 门户登录接口返回 HTTP ${post.code}")
                }
                // 空返回或 "Error" 之类：服务端出错，不是账密问题
                throw AppError.Network(
                    "AIC 门户登录接口返回了无法识别的结果（${code.ifEmpty { "空" }}），学校服务器可能正在维护",
                )
            }
        }

        // ── 落地：跟到 index.aspx，确认门户会话真的建立 ────────────────
        var landingUrl: String = PORTAL_HOME
        val home = fetch(PORTAL_HOME, jar, referer = LOGIN_PAGE_URL)
        landingUrl = home.url
        val kickedToLogin = home.code in 300..399 || isLoginPage(home.body)
        steps += "③ 门户首页 HTTP ${home.code}（${home.body.length} 字节）${if (kickedToLogin) "→ 被踢回登录页" else "→ 已进入"}"

        PortalSession(
            cookie = jar.header(GdkmCasClient.CAS_HOST),
            landingUrl = landingUrl,
            established = !kickedToLogin,
            steps = steps,
        )
    }

    /** 取扫码登录用的二维码 */
    suspend fun fetchQrCode(): QrCode = withContext(Dispatchers.IO) {
        val jar = HostCookieJar()
        val params = runCatching {
            json.parseToJsonElement(fetch(QR_PARAMS_URL, jar, referer = LOGIN_PAGE_URL).body).asObject()
        }.getOrNull()
        val checkSeconds = params.intOr("checktime", 2).coerceIn(1, 10)
        val outQrCode = params.intOr("outqrcode", 0)

        val raw = fetch(QR_CODE_URL, jar, referer = LOGIN_PAGE_URL).body
        val obj = runCatching { json.parseToJsonElement(raw).asObject() }.getOrNull()
            ?: throw AppError.Parse("AIC 扫码接口返回的不是 JSON，学校可能改了门户登录页")
        val uuid = obj.str("uuid").orEmpty()
        if (uuid.isEmpty()) throw AppError.Parse("AIC 扫码接口没返回 uuid")
        val image = if (outQrCode != 0) "" else obj.str("img").orEmpty()
        QrCode(uuid = uuid, image = image, checkSeconds = checkSeconds)
    }

    /** 轮询一次扫码状态（调用方按 [QrCode.checkSeconds] 自己节流） */
    suspend fun pollQr(uuid: String): QrStatus = withContext(Dispatchers.IO) {
        val jar = HostCookieJar()
        val raw = fetch("$QR_WAIT_URL?uuid=$uuid", jar, referer = LOGIN_PAGE_URL).body
        val obj = runCatching { json.parseToJsonElement(raw).asObject() }.getOrNull()
            ?: return@withContext QrStatus.Pending
        when (obj.intOr("code", 0)) {
            200 -> QrStatus.Scanned(obj.str("msg"))
            // 实测/源码里的过期码；不同版本用过 201 / timeout 字段，这里一并当过期处理
            201, 408 -> QrStatus.Expired
            else -> {
                val msg = obj.str("msg").orEmpty()
                if (msg.contains("超时") || msg.contains("过期") || msg.contains("失效")) {
                    QrStatus.Expired
                } else {
                    QrStatus.Pending
                }
            }
        }
    }

    /**
     * 带门户会话取一个 AIC 页面（诊断 / 二次确认用）。
     *
     * 返回正文；被踢回登录页时抛 [AppError.ReLoginRequired]，方便上层统一提示。
     */
    suspend fun fetchPage(cookie: String?, url: String): String = withContext(Dispatchers.IO) {
        val jar = HostCookieJar()
        val response = fetch(url, jar, referer = PORTAL_HOME, cookieOverride = cookie)
        if (response.code !in 200..299) {
            throw AppError.Network("AIC 页面返回 HTTP ${response.code}")
        }
        if (isLoginPage(response.body)) throw AppError.ReLoginRequired("AIC 门户会话已失效，请重新登录")
        response.body
    }

    // ── HTTP ────────────────────────────────────────────────────────────

    private class Page(val url: String, val code: Int, val body: String, val location: String?)

    private fun fetch(
        url: String,
        jar: HostCookieJar,
        form: okhttp3.RequestBody? = null,
        referer: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        cookieOverride: String? = null,
    ): Page {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", GdkmCasClient.UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Cache-Control", "no-cache")
        (cookieOverride ?: jar.header(GdkmCasClient.CAS_HOST))?.let { builder.header("Cookie", it) }
        if (referer != null) builder.header("Referer", referer)
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        if (form != null) builder.post(form) else builder.get()

        val response: Response = try {
            client.newCall(builder.build()).execute()
        } catch (e: java.io.IOException) {
            throw AppError.Network("连不上 AIC 门户（aic.gdkm.edu.cn）：${e.message ?: e.javaClass.simpleName}", e)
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

    // ── 小工具 ──────────────────────────────────────────────────────────

    private fun isLoginPage(html: String): Boolean =
        html.contains("signupInputPassword") ||
            html.contains("xinLogin") ||
            html.contains("login.html") ||
            html.contains("passWordMod")

    private fun kotlinx.serialization.json.JsonElement.asObject(): JsonObject? = this as? JsonObject

    private fun JsonObject?.str(key: String): String? = try {
        this?.get(key)?.jsonPrimitive?.content
    } catch (_: Throwable) {
        null
    }

    private fun JsonObject?.intOr(key: String, fallback: Int): Int = try {
        this?.get(key)?.jsonPrimitive?.content?.trim()?.toIntOrNull() ?: fallback
    } catch (_: Throwable) {
        fallback
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        /** AIC 门户的独立登录页（`https://aic.gdkm.edu.cn/` 会 302 到这里） */
        const val LOGIN_PAGE_URL = "https://aic.gdkm.edu.cn/log/eight/login.html"

        /** 账密登录接口（返回纯文本返回码，见类注释） */
        const val XIN_LOGIN_URL = "https://aic.gdkm.edu.cn/log/xinLogin.ashx?action=xinLogin"

        /** 门户首页（登录成功后学校自己跳这里） */
        const val PORTAL_HOME = "https://aic.gdkm.edu.cn/log/eight/index.aspx"

        /** 强制改密页（返回码 "1" 时学校会跳这里） */
        const val PASSWORD_MOD_URL = "https://aic.gdkm.edu.cn/manage/passWordMod.aspx"

        /** 扫码参数：轮询间隔、超时、是否服务端出图 */
        const val QR_PARAMS_URL = "https://aic.gdkm.edu.cn/wxscan/getparams.ashx"

        /** 取二维码（uuid + img） */
        const val QR_CODE_URL = "https://aic.gdkm.edu.cn/wxscan/GetQrCode.ashx"

        /** 轮询扫码状态 */
        const val QR_WAIT_URL = "https://aic.gdkm.edu.cn/wxscan/wait.ashx"

        /** 扫码落地域名（与主域同一套门户） */
        const val QR_LANDING_HOST = "https://aic.gdkmxy.cn"

        /** 统一认证登出 */
        const val LOGOUT_URL = GdkmCasClient.LOGOUT_URL
    }
}
