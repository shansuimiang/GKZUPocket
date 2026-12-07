package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.gdkm.GdkmScheduleClient

/**
 * 认证中枢（广东科贸职业学院）：管理**会话 Cookie** 的生命周期。
 *
 * ## 两条通道
 *
 * | 通道 | 作用 | 拿到的 Cookie |
 * |---|---|---|
 * | [Channel.Cas] | `aic.gdkm.edu.cn/cas_server` 表单登录 → ticket → 教务 | `bzb_jsxsd` 等（**能取课表**） |
 * | [Channel.Aic] | `aic.gdkm.edu.cn/log/xinLogin.ashx` 门户登录 | AIC 门户会话（**门户网页可用，不保证教务**） |
 *
 * 教务（jw.gdkm.edu.cn/jsxsd，正方）只认网页会话 Cookie，没有 JWT。所以"登录状态"
 * 就是那串 Cookie。会话没有本地可解的过期时间：服务端失效时表现是跳回统一认证
 * 登录页（302 或正文里的 JS 跳转），由调用方翻译成 [AppError.ReLoginRequired]。
 *
 * ## 为什么登录后要立刻拉一次课表
 *
 * 光看"POST 是不是 302"不够：票据被认了、Cookie 也落下来了，但教务照样可能不认
 * （实测过 `bzb_jsxsd` 到手、`xskb` 仍返回登录页的情形）。**只有课表页真的取回来，
 * 才叫登录成功**。这一步多花一个请求，换来的是"登录成功却空白课表"这种最难查的现象
 * 在登录当场就暴露，并带上逐跳过程（[TokenStore.loginTrace]）方便反馈。
 *
 * ⚠️ **密码可选持久化**：见 [setAutoLoginEnabled]。开启后会话失效会自动用记住的密码
 * 重登一次（[autoRelogin]），关闭时立刻抹掉密码。
 */
class AuthRepository(
    private val store: TokenStore,
    private val cas: GdkmCasClient,
    private val aic: GdkmAicClient,
    private val schedule: GdkmScheduleClient,
) {

    /** 登录走的是哪条通道 */
    enum class Channel(val label: String) {
        /** 统一身份认证 → 教务（能取课表） */
        Cas("统一认证"),

        /** AIC 门户（只有门户会话） */
        Aic("AIC 门户"),
    }

    sealed interface LoginStep {
        /**
         * 登录结果。
         *
         * @param portalOnly true = 只拿到 AIC 门户会话，教务会话没建立（课表仍取不到）
         * @param note 给用户看的一句话（成功时说明验证方式，部分成功时说明原因）
         */
        data class Success(
            val account: String,
            val channel: Channel,
            val portalOnly: Boolean = false,
            val note: String = "",
        ) : LoginStep
    }

    data class TokenStatus(
        /** 教务会话是否可用（= 能不能取课表） */
        val loggedIn: Boolean,
        /** AIC 门户会话是否可用 */
        val portalLoggedIn: Boolean,
        /** 教务会话获取时间（毫秒；0 = 从没登录过） */
        val sessionAt: Long,
        val lastLoginAt: Long,
        val account: String?,
        val channel: String?,
        /** 最近一次登录的逐跳摘要（不含 Cookie / 密码） */
        val loginTrace: String?,
    )

    // ── 会话读取 ─────────────────────────────────────────────────────

    /** 可用的**教务**会话 Cookie 串；没有就返回 null */
    fun currentSessionCookie(): String? = store.gdkmCookie?.takeIf { it.isNotBlank() }

    /** 可用的 **AIC 门户**会话 Cookie 串；没有就返回 null */
    fun currentPortalCookie(): String? = store.gdkmAicCookie?.takeIf { it.isNotBlank() }

    fun isLoggedIn(): Boolean = currentSessionCookie() != null

    fun isPortalLoggedIn(): Boolean = currentPortalCookie() != null

    fun sessionAt(): Long = store.gdkmCookieAt

    fun currentAccount(): String? = store.account

    /**
     * 诊断用：只描述会话形态（几个 Cookie、叫什么名字、多长），**不返回 Cookie 的值**。
     */
    fun sessionShape(): String {
        val parts = mutableListOf<String>()
        currentSessionCookie()?.let { cookie ->
            val names = cookie.split(';').mapNotNull { it.substringBefore('=').trim().ifEmpty { null } }
            parts += "教务 ${names.size} 个（${names.joinToString(",")}）/ ${cookie.length} 字符"
        }
        currentPortalCookie()?.let { cookie ->
            val names = cookie.split(';').mapNotNull { it.substringBefore('=').trim().ifEmpty { null } }
            parts += "AIC ${names.size} 个（${names.joinToString(",")}）/ ${cookie.length} 字符"
        }
        return if (parts.isEmpty()) "无会话" else parts.joinToString("；")
    }

    /** 取教务会话 Cookie 串（教务请求直接放进 `Cookie` 头） */
    fun requireSessionCookie(): String =
        currentSessionCookie() ?: throw AppError.ReLoginRequired()

    // ── 登录 ─────────────────────────────────────────────────────────

    /**
     * 账密登录。
     *
     * 顺序：先走统一认证（能拿课表的那条），失败且**不是账密错误**时再试 AIC 门户。
     *
     * 刻意不在"账密错误"之后再打一次 AIC：学校对连续失败有锁定策略（AIC 返回码 `3`
     * = 锁 30 分钟），一次点击打两次失败会白白加快锁定。账密错就只报一次。
     */
    suspend fun beginLogin(account: String, password: String): LoginStep.Success {
        val acc = account.trim()

        // ── 通道 1：统一身份认证 → 教务 ────────────────────────────────
        var casFailure: Throwable? = null
        try {
            val session = cas.login(acc, password)
            val cookie = session.jwCookie
            if (cookie.isNullOrBlank()) {
                casFailure = AppError.Parse(
                    "统一认证通过了，但没拿到教务会话 Cookie。学校可能改了登录流程，请把诊断页的自检结果反馈给开发者",
                )
                saveTrace(traceOf(session.steps))
            } else {
                // **登录成不成功以课表为准**
                try {
                    val html = schedule.fetchTimetableHtml(cookie)
                    if (GdkmScheduleClient.looksLikeTimetable(html)) {
                        persistCas(session, acc, html.length, password)
                        traceOf(session.steps, "⑤ 课表校验通过（${html.length} 字符）")
                            .let(::saveTrace)
                        return LoginStep.Success(
                            account = acc,
                            channel = Channel.Cas,
                            note = "教务会话已校验：课表可取（${html.length} 字符）",
                        )
                    }
                    casFailure = AppError.Parse(
                        "登录成功、但教务返回的页面不像课表（${html.length} 字符）。学校可能改版了，请把诊断页结果反馈给开发者",
                    )
                    traceOf(session.steps, "⑤ 课表校验失败：页面不像课表（${html.length} 字符）")
                        .let(::saveTrace)
                } catch (e: Throwable) {
                    casFailure = translateVerifyFailure(e)
                    traceOf(session.steps, "⑤ 课表校验失败：${e.message}").let(::saveTrace)
                }
            }
        } catch (e: Throwable) {
            casFailure = e
        }

        // 上面两条分支要么已经 return，要么一定写了 casFailure；这里兜一个不可能的空
        val failure: Throwable = casFailure
            ?: AppError.Parse("统一认证没有建立教务会话（原因未知）")

        // 账密错误：直接报，不再打第二个接口（避免加速锁定）
        if (failure is AppError.BadCredentials) {
            saveTrace("统一认证拒绝：${failure.message}")
            throw failure
        }

        // ── 通道 2：AIC 门户 ──────────────────────────────────────────
        try {
            val portal = aic.login(acc, password)
            persistPortal(portal, acc, password)
            saveTrace(
                buildString {
                    appendLine("统一认证通道失败：${failure.message}")
                    appendLine("—— 改用 AIC 门户通道 ——")
                    portal.steps.forEach { appendLine(it) }
                    portal.cookie?.let { appendLine("门户 Cookie：${it.length} 字符") }
                }.trim(),
            )
            return LoginStep.Success(
                account = acc,
                channel = Channel.Aic,
                portalOnly = true,
                note = if (portal.established) {
                    "AIC 门户已登录（能看门户里的教务入口网页），但教务原生接口仍不可用：${failure.message}"
                } else {
                    "AIC 门户登录了，但门户首页又把我踢回登录页：${failure.message}"
                },
            )
        } catch (e: GdkmAicClient.RejectedException) {
            // 门户明确拒绝：它的原因是三条通道里最具体的（初始密码 / 锁定），优先用它
            saveTrace("统一认证：${failure.message}\nAIC 门户：${e.message}")
            throw AppError.BadCredentials(e.message ?: "学号或密码错误")
        } catch (e: Throwable) {
            saveTrace("统一认证：${failure.message}\nAIC 门户：${e.message}")
            throw failure
        }
    }

    /** 用当前教务会话重新校验一次（诊断页 / 主页下拉刷新前调用） */
    suspend fun verifyCurrentSession(): Result<Int> {
        val cookie = currentSessionCookie()
            ?: return Result.failure(AppError.ReLoginRequired("还没有登录教务"))
        return runCatching {
            val html = schedule.fetchTimetableHtml(cookie)
            if (!GdkmScheduleClient.looksLikeTimetable(html)) {
                throw AppError.Parse("教务返回的页面不像课表（${html.length} 字符）")
            }
            html.length
        }
    }

    // ── 自动重登 ─────────────────────────────────────────────────────

    /** 是否开着「Cookie 失效自动重登」 */
    fun autoLoginEnabled(): Boolean = store.autoLoginEnabled

    /** 本地有没有存着的密码（诊断页展示用，**不返回密码本身**） */
    fun hasSavedPassword(): Boolean = !store.gdkmPassword.isNullOrBlank()

    /**
     * 开关自动重登。
     *
     * 关掉的同时**立刻删掉已存的密码**：用户关这个开关就是不想让密码留在设备上，
     * 留着等下次再开再复用属于"开关不生效"。
     */
    fun setAutoLoginEnabled(enabled: Boolean) {
        store.autoLoginEnabled = enabled
        if (!enabled) store.clearPassword()
    }

    /**
     * 用记住的密码自动登录一次。
     *
     * @return true = 教务会话重新建立成功（课表可取）
     *
     * 刻意做成「整个流程失败就返回 false」而不是抛异常：调用点都是后台兜底
     * （后台刷新、打开页面时的静默重登），失败时该显示的还是原来那句"请重新登录"。
     */
    suspend fun autoRelogin(): Boolean {
        if (!store.autoLoginEnabled) return false
        val account = store.account?.takeIf { it.isNotBlank() } ?: return false
        val password = store.gdkmPassword?.takeIf { it.isNotBlank() } ?: return false
        // 密码错了就别再存着错密码反复打学校接口（30 分钟锁定就是这么来的）
        return try {
            val step = beginLogin(account, password)
            step.portalOnly.not() && isLoggedIn()
        } catch (e: AppError.BadCredentials) {
            store.clearPassword()
            false
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * 取一个**能用的**教务会话 Cookie：没有就自动重登，仍没有就抛 [AppError.ReLoginRequired]。
     */
    suspend fun sessionCookieOrRelogin(): String {
        currentSessionCookie()?.let { return it }
        if (autoRelogin()) currentSessionCookie()?.let { return it }
        throw AppError.ReLoginRequired()
    }

    /**
     * 带会话执行一次教务请求，**会话中途失效时自动重登并重试一次**。
     *
     * 为什么要包一层：`bzb_jsxsd` 这种 Cookie 没有本地可解的过期时间，
     * 只有真去请求才知道它死了（返回登录页 → [AppError.ReLoginRequired]）。
     * 各调用点自己写重试会漏，统一收在这里。
     */
    suspend fun <T> withSession(block: suspend (String) -> T): T {
        val cookie = sessionCookieOrRelogin()
        return try {
            block(cookie)
        } catch (e: AppError.ReLoginRequired) {
            if (!autoRelogin()) throw e
            block(sessionCookieOrRelogin())
        }
    }

    private fun translateVerifyFailure(e: Throwable): Throwable = when {
        e is AppError.ReLoginRequired -> AppError.BadCredentials(
            "统一认证登录成功了，但教务不认这个会话（取课表时又跳回登录页）。" +
                "通常是认证系统与教务尚未同步，等一分钟重试一次；仍不行请把诊断页结果反馈给开发者",
        )
        else -> e
    }

    // ── 持久化 ───────────────────────────────────────────────────────

    private fun persistCas(
        session: GdkmCasClient.Session,
        account: String,
        timetableChars: Int,
        password: String,
    ) {
        val now = System.currentTimeMillis()
        store.gdkmCookie = session.jwCookie
        store.gdkmCookieAt = now
        store.lastLoginAt = now
        store.account = account
        store.loginChannel = Channel.Cas.name.lowercase()
        if (!session.aicCookie.isNullOrBlank()) {
            store.gdkmAicCookie = session.aicCookie
            store.gdkmAicCookieAt = now
        }
        // 只有这时才知道密码是对的（课表都验过了），所以只在这里记
        if (store.autoLoginEnabled) store.gdkmPassword = password
        // 课表字符数留着不写进 trace 也行，但写进 trace 方便对"是不是空课表"
        store.loginTrace = (session.steps + "⑤ 课表校验通过（$timetableChars 字符）").joinToString("\n")
    }

    private fun persistPortal(session: GdkmAicClient.PortalSession, account: String, password: String) {
        val now = System.currentTimeMillis()
        store.gdkmAicCookie = session.cookie
        store.gdkmAicCookieAt = now
        store.lastLoginAt = now
        store.account = account
        store.loginChannel = Channel.Aic.name.lowercase()
        // 门户也登成功了 → 密码是对的，同样记下来（下次优先走统一认证）
        if (store.autoLoginEnabled) store.gdkmPassword = password
    }

    private fun saveTrace(trace: String) {
        store.loginTrace = trace
    }

    /** 把登录过程的分步记录拼成一段可读文本（多行，诊断页直接展示） */
    private fun traceOf(steps: List<String>, last: String? = null): String =
        (if (last == null) steps else steps + last).joinToString("\n")

    fun logout() {
        store.clearAll()
    }

    fun status(account: String? = store.account): TokenStatus = TokenStatus(
        loggedIn = isLoggedIn(),
        portalLoggedIn = isPortalLoggedIn(),
        sessionAt = sessionAt(),
        lastLoginAt = store.lastLoginAt,
        account = account,
        channel = store.loginChannel,
        loginTrace = store.loginTrace,
    )
}
