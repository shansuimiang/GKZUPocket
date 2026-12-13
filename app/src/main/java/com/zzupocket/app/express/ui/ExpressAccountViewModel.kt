package com.zzupocket.app.express.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.express.ExpressContainer
import com.zzupocket.app.express.core.model.Credential
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.core.model.PlatformLoginState
import com.zzupocket.app.express.platform.api.AppLog
import com.zzupocket.app.express.platform.api.CapturedRequest
import com.zzupocket.app.express.platform.api.PlatformAdapter
import com.zzupocket.app.express.platform.jd.JdAdapter
import com.zzupocket.app.express.platform.pdd.PddQrClient
import com.zzupocket.app.express.platform.sf.SfAdapter
import com.zzupocket.app.express.platform.taobao.TaobaoAdapter
import com.zzupocket.app.express.platform.taobao.TbAccountOption
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import org.json.JSONObject

/** 账号页 UI 状态（原 MineUiState 的登录部分，字段一一对应） */
data class ExpressAccountUiState(
    val loginStates: Map<Platform, PlatformLoginState> = emptyMap(),
    /** 当前已有凭据的平台（repo.credentials 的投影，供卡片即时刷新） */
    val loggedPlatforms: Set<Platform> = emptySet(),
    /** 顺丰长期身份段已加密落盘，短期 Cookie 失效后身份码仍可本地生成。 */
    val sfDurableIdentity: Boolean = false,
    val message: String? = null,
    val busy: Boolean = false,
    // 淘宝
    val smsSent: Boolean = false,
    // 京东（prepare → 滑块 WebView 截 vt → sendSms → verify）
    val jdCaptchaUrl: String? = null,
    val jdSmsSent: Boolean = false,
    // 顺丰（极验四件套 → 发码 → 验证码登录）
    val sfSmsSent: Boolean = false,
    val sfGeetestOpen: Boolean = false,
    // 拼多多扫码
    val pddQrOpen: Boolean = false,
    val pddQrContent: String? = null,
    val pddQrHint: String? = null,
    val pddSmsVerifySent: Boolean = false,
    val pddVerifyUrl: String? = null,
    val pddQuiz: PddQrClient.QuizQuestion? = null,
    val pddQuizOrder: Int = 1,
    val pddQuizMsg: String? = null,
    // 淘宝多账号 / iv 风控
    val tbAccounts: List<TbAccountOption> = emptyList(),
    val tbRiskUrl: String? = null,
    val tbWebviewCookies: List<Pair<String, String>> = emptyList(),
)

/**
 * 账号页 ViewModel（原 MaShangQu `MineViewModel` 登录部分的等价实现，去掉 Hilt）。
 *
 * 四平台登录链路与上游一致：
 * - 淘宝：短信协议登录 → 多账号选择 → iv 风控 WebView 兜底；
 * - 京东：prepareSmsLogin → WebView 截 vt → sendSmsWithVt → verifySmsCode，兜底粘贴 pt_key/pin；
 * - 顺丰：极验 v4 四件套 → sendSmsCode(gt) → loginWithSmsCode，兜底粘贴 YJY-Auth；
 * - 拼多多：扫码（genQr → checkQr → authTicket），54002 二次验证短信码 / 知识题 / 官方验证页；
 * - 如意邻里（图形码 → 短信码）已按需求整体移除。
 */
class ExpressAccountViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ExpressContainer.repository(app)
    private val adapters: Map<Platform, PlatformAdapter> = repo.platforms.adapters
    private val pddQrClient = repo.platforms.pddQrClient

    private val _state = MutableStateFlow(ExpressAccountUiState())
    val state: StateFlow<ExpressAccountUiState> = _state.asStateFlow()

    private var smsPhone = ""
    private var sfPhone = ""

    // 拼多多扫码中间态
    private var pddQrJob: Job? = null
    private var pddSecretKey = ""
    private var pddTicket = ""
    private var pddVat = ""
    private var pddSalt = ""

    // 淘宝选账号中间态
    private var lastTbUniqId = ""

    init {
        viewModelScope.launch {
            repo.loginStates.collect { states ->
                if (states.isNotEmpty()) {
                    _state.value = _state.value.copy(loginStates = states)
                }
            }
        }
        viewModelScope.launch {
            repo.credentials.collect { creds ->
                _state.value = _state.value.copy(
                    loggedPlatforms = creds.keys,
                    sfDurableIdentity = !creds[Platform.SF]?.extra?.get("staticSeg").isNullOrBlank(),
                )
            }
        }
        refreshLoginStates()
    }

    fun refreshLoginStates(force: Boolean = false) {
        repo.verifyAll(force = force)
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun postCredential(cred: Credential, successMessage: String) {
        repo.upsert(cred)
        _state.value = _state.value.copy(busy = false, message = successMessage)
        refreshLoginStates()
    }

    // ============ 拼多多：扫码登录 ============

    fun pddLoginUrl(): String = adapters.getValue(Platform.PDD).loginUrl()

    fun pddDetectLogin(cookies: Map<String, String>): Credential? =
        adapters.getValue(Platform.PDD)
            .detectLoginSuccess(CapturedRequest("", "GET", emptyMap()), cookies)

    fun saveWebViewCredential(cred: Credential) {
        viewModelScope.launch {
            repo.upsert(cred)
            _state.value = _state.value.copy(message = "${cred.platform.label}登录成功（WebView）")
            refreshLoginStates()
        }
    }

    fun startPddQrLogin() {
        pddQrJob?.cancel()
        _state.value = _state.value.copy(
            pddQrOpen = true,
            pddQrContent = null,
            pddQrHint = "正在生成二维码…",
            pddSmsVerifySent = false,
            pddVerifyUrl = null,
            pddQuiz = null,
        )
        pddQrJob = viewModelScope.launch {
            try {
                genLoop@ while (coroutineContext.isActive) {
                    val qr = pddQrClient.genQr()
                    pddSecretKey = qr.secretKey
                    _state.value = _state.value.copy(
                        pddQrContent = qr.qrContent,
                        pddQrHint = "打开拼多多 App 扫一扫 → 相册，选择本二维码并确认登录",
                    )
                    val ticket = pollPddQr(qr.secretKey) ?: return@launch
                    if (ticket.isEmpty()) {
                        _state.value = _state.value.copy(pddQrHint = "二维码已过期，正在刷新…")
                        continue@genLoop
                    }
                    pddTicket = ticket
                    _state.value = _state.value.copy(pddQrHint = "已确认，正在换取登录态…")
                    when (val auth = pddQrClient.authTicket(pddTicket, qr.secretKey)) {
                        is PddQrClient.AuthResult.Ok -> {
                            onPddQrSuccess(auth.credential)
                            return@launch
                        }
                        is PddQrClient.AuthResult.NeedVerify -> {
                            handlePddVerify(auth.verifyAuthToken)
                            return@launch
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("Express", "pdd qr login failed", e)
                _state.value = _state.value.copy(pddQrOpen = false, message = "扫码登录失败：${e.message}")
            }
        }
    }

    private suspend fun pollPddQr(secretKey: String): String? {
        while (coroutineContext.isActive) {
            if (!_state.value.pddQrOpen) return null
            when (val r = pddQrClient.checkQr(secretKey)) {
                is PddQrClient.CheckResult.Ticket -> return r.ticket
                is PddQrClient.CheckResult.Expired -> return ""
                is PddQrClient.CheckResult.Waiting -> delay(3000)
            }
        }
        return null
    }

    private suspend fun handlePddVerify(vat: String) {
        pddVat = vat
        var type = -1
        try {
            val pre = pddQrClient.vcPreCk(vat)
            pddSalt = pre.salt
            type = pddQrClient.obtainCaptcha(vat, pre.salt)
        } catch (e: Exception) {
            AppLog.e("Express", "pdd vc preCheck/obtain failed", e)
        }
        if (type in 1..3) {
            _state.value = _state.value.copy(
                pddSmsVerifySent = true,
                pddQrHint = "安全验证：验证码已发送到绑定手机号，请输入短信验证码",
            )
            return
        }
        // type=101 知识验证题：challengeCaptcha → 原生弹窗作答
        val quiz = try {
            pddQrClient.challengeCaptcha(vat, pddSalt)
        } catch (e: Exception) {
            AppLog.e("Express", "pdd challengeCaptcha failed", e)
            null
        }
        if (quiz != null) {
            _state.value = _state.value.copy(
                pddQrHint = "安全验证：请在弹窗中选择正确答案",
                pddQuiz = quiz,
                pddQuizOrder = 1,
                pddQuizMsg = null,
            )
            return
        }
        // 兜底：换全新 vat 走官方 WebView 验证页
        pddVat = try {
            when (val again = pddQrClient.authTicket(pddTicket, pddSecretKey)) {
                is PddQrClient.AuthResult.NeedVerify -> again.verifyAuthToken
                is PddQrClient.AuthResult.Ok -> {
                    onPddQrSuccess(again.credential)
                    return
                }
            }
        } catch (e: Exception) {
            AppLog.e("Express", "pdd refresh vat failed", e)
            vat
        }
        _state.value = _state.value.copy(
            pddQrOpen = false,
            pddVerifyUrl = pddVerifyPageUrl(),
            pddQrHint = null,
        )
    }

    fun pddAnswerQuiz(optionKeys: List<String>) {
        val q = _state.value.pddQuiz ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, pddQuizMsg = null)
            try {
                val code = pddQrClient.challengeVerify(
                    vat = pddVat,
                    salt = pddSalt,
                    questionId = q.questionId,
                    optionKeys = optionKeys,
                    questionOrderNumber = _state.value.pddQuizOrder,
                )
                when (code) {
                    0 -> when (val auth = pddQrClient.authTicket(pddTicket, pddSecretKey, pddVat, 1)) {
                        is PddQrClient.AuthResult.Ok -> onPddQrSuccess(auth.credential)
                        is PddQrClient.AuthResult.NeedVerify -> _state.value = _state.value.copy(
                            busy = false,
                            pddQuiz = null,
                            message = "验证通过但服务端仍要求验证，请重新扫码",
                        )
                    }

                    3002 -> {
                        val next = pddQrClient.challengeCaptcha(pddVat, pddSalt)
                        _state.value = if (next != null) {
                            _state.value.copy(
                                busy = false,
                                pddQuiz = next,
                                pddQuizOrder = _state.value.pddQuizOrder + 1,
                                pddQuizMsg = "答案不正确，请再试一次",
                            )
                        } else {
                            _state.value.copy(busy = false, pddQuiz = null, message = "验证异常，请关闭后重新扫码")
                        }
                    }

                    else -> _state.value = _state.value.copy(
                        busy = false,
                        pddQuizMsg = "提交失败（code=$code），请重试",
                    )
                }
            } catch (e: Exception) {
                AppLog.e("Express", "pdd answer quiz failed", e)
                _state.value = _state.value.copy(busy = false, pddQuizMsg = "提交失败：${e.message}")
            }
        }
    }

    private fun pddVerifyPageUrl(): String {
        fun q(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        return "https://mobile.yangkeduo.com/psnl_verification.html" +
            "?VerifyAuthToken=${q(pddVat)}&secret_key=${q(pddSecretKey)}" +
            "&ticket=${q(pddTicket)}&from=qr_code_login"
    }

    fun pddVerifySms(code: String) {
        if (code.isBlank()) {
            _state.value = _state.value.copy(message = "请输入短信验证码")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                if (!pddQrClient.userVerify(pddVat, pddSalt, code)) {
                    _state.value = _state.value.copy(busy = false, message = "验证码校验未通过，请重试")
                    return@launch
                }
                when (val auth = pddQrClient.authTicket(pddTicket, pddSecretKey, pddVat, 1)) {
                    is PddQrClient.AuthResult.Ok -> onPddQrSuccess(auth.credential)
                    is PddQrClient.AuthResult.NeedVerify -> _state.value = _state.value.copy(
                        busy = false,
                        pddQrOpen = false,
                        pddVerifyUrl = pddVerifyPageUrl(),
                    )
                }
            } catch (e: Exception) {
                AppLog.e("Express", "pdd verifySms failed", e)
                _state.value = _state.value.copy(busy = false, message = "验证失败：${e.message}")
            }
        }
    }

    fun onPddWebViewCredential(cred: Credential) {
        viewModelScope.launch {
            repo.upsert(cred)
            _state.value = _state.value.copy(pddVerifyUrl = null, message = "拼多多登录成功")
            refreshLoginStates()
        }
    }

    fun pddManualFinishVerify() {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                when (val auth = pddQrClient.authTicket(pddTicket, pddSecretKey, pddVat, 1)) {
                    is PddQrClient.AuthResult.Ok -> onPddQrSuccess(auth.credential)
                    is PddQrClient.AuthResult.NeedVerify -> _state.value = _state.value.copy(
                        busy = false,
                        message = "服务端仍要求验证（可能已过期），请关闭后重新扫码",
                    )
                }
            } catch (e: Exception) {
                AppLog.e("Express", "pdd manual finish failed", e)
                _state.value = _state.value.copy(busy = false, message = "收尾失败：${e.message}")
            }
        }
    }

    fun pddDismissVerifyUrl() {
        _state.value = _state.value.copy(pddVerifyUrl = null, message = "已取消验证，可重新扫码")
    }

    private suspend fun onPddQrSuccess(cred: Credential) {
        repo.upsert(cred)
        _state.value = _state.value.copy(
            busy = false,
            pddQrOpen = false,
            pddQrContent = null,
            pddQrHint = null,
            pddSmsVerifySent = false,
            pddQuiz = null,
            message = "拼多多登录成功",
        )
        refreshLoginStates()
    }

    fun dismissPddQr() {
        pddQrJob?.cancel()
        pddQrJob = null
        _state.value = _state.value.copy(
            busy = false,
            pddQrOpen = false,
            pddQrContent = null,
            pddQrHint = null,
            pddSmsVerifySent = false,
            pddQuiz = null,
        )
    }

    // ============ 淘宝 ============

    fun sendTaobaoSms(phone: String) {
        if (phone.length != 11) {
            _state.value = _state.value.copy(message = "请输入 11 位手机号")
            return
        }
        smsPhone = phone
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                adapters.getValue(Platform.TAOBAO).sendSmsCode(phone)
                _state.value = _state.value.copy(busy = false, smsSent = true, message = "验证码已发送")
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false, message = "发送失败：${e.message}")
            }
        }
    }

    fun loginTaobao(smsCode: String) {
        if (smsPhone.isEmpty()) {
            _state.value = _state.value.copy(message = "请先获取验证码")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val adapter = adapters.getValue(Platform.TAOBAO) as TaobaoAdapter
                when (val r = adapter.smsLogin(smsPhone, smsCode)) {
                    is TaobaoAdapter.SmsLoginResult.Done -> {
                        repo.upsert(r.cred)
                        _state.value = _state.value.copy(busy = false, message = "淘宝登录成功")
                        refreshLoginStates()
                    }

                    is TaobaoAdapter.SmsLoginResult.NeedSelect ->
                        _state.value = _state.value.copy(busy = false, tbAccounts = r.accounts)

                    is TaobaoAdapter.SmsLoginResult.RiskCheck -> enterTbRiskCheck(r.url)
                }
            } catch (e: Exception) {
                AppLog.e("Express", "taobao login failed", e)
                _state.value = _state.value.copy(busy = false, message = "登录失败：${e.message}")
            }
        }
    }

    fun tbSelectAccount(uniqId: String) {
        lastTbUniqId = uniqId
        attemptSelectAccount()
    }

    private fun attemptSelectAccount() {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val adapter = adapters.getValue(Platform.TAOBAO) as TaobaoAdapter
                when (val r = adapter.selectAccount(lastTbUniqId)) {
                    is TaobaoAdapter.SelectResult.Done -> {
                        repo.upsert(r.cred)
                        _state.value = _state.value.copy(
                            busy = false,
                            tbAccounts = emptyList(),
                            tbRiskUrl = null,
                            tbWebviewCookies = emptyList(),
                            message = "淘宝登录成功",
                        )
                        refreshLoginStates()
                    }

                    is TaobaoAdapter.SelectResult.RiskCheck -> enterTbRiskCheck(r.url)
                }
            } catch (e: Exception) {
                AppLog.e("Express", "taobao selectAccount failed", e)
                _state.value = _state.value.copy(
                    busy = false,
                    tbAccounts = emptyList(),
                    tbRiskUrl = null,
                    message = "账号登录失败：${e.message}（可重新发送验证码）",
                )
            }
        }
    }

    private fun enterTbRiskCheck(url: String) {
        val adapter = adapters.getValue(Platform.TAOBAO) as TaobaoAdapter
        val header = adapter.loginCookieHeader
        val cookies = header.split("; ").filter { it.contains("=") }
            .map { "https://www.taobao.com/" to "$it; Domain=.taobao.com; Path=/" }
        _state.value = _state.value.copy(
            busy = false,
            tbAccounts = emptyList(),
            tbRiskUrl = url,
            tbWebviewCookies = cookies,
        )
    }

    fun tbRiskCheckPassed(webviewCookieHeader: String) {
        if (_state.value.tbRiskUrl.isNullOrEmpty()) return
        _state.value = _state.value.copy(tbRiskUrl = null)
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val adapter = adapters.getValue(Platform.TAOBAO) as TaobaoAdapter
                val cred = adapter.completeRiskCheck(webviewCookieHeader)
                repo.upsert(cred)
                _state.value = _state.value.copy(
                    busy = false,
                    tbRiskUrl = null,
                    tbWebviewCookies = emptyList(),
                    message = "淘宝登录成功",
                )
                refreshLoginStates()
            } catch (e: Exception) {
                AppLog.e("Express", "taobao risk check complete failed", e)
                _state.value = _state.value.copy(
                    busy = false,
                    tbRiskUrl = null,
                    tbWebviewCookies = emptyList(),
                    message = "淘宝登录失败：${e.message}（可重新发送验证码）",
                )
            }
        }
    }

    fun tbDismissRiskCheck() {
        _state.value = _state.value.copy(
            tbRiskUrl = null,
            tbWebviewCookies = emptyList(),
            message = "已取消，可重新发送验证码",
        )
    }

    fun tbDismissAccountSelect() {
        _state.value = _state.value.copy(tbAccounts = emptyList(), message = "已取消，可重新发送验证码")
    }

    // ============ 京东 ============

    fun jdPrepareSms(phone: String) {
        if (phone.length != 11) {
            _state.value = _state.value.copy(message = "请输入 11 位手机号")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null, jdSmsSent = false)
            try {
                val adapter = adapters.getValue(Platform.JD) as JdAdapter
                val url = adapter.prepareSmsLogin(phone)
                _state.value = _state.value.copy(busy = false, jdCaptchaUrl = url)
            } catch (e: Exception) {
                AppLog.e("Express", "jd prepareSms failed", e)
                _state.value = _state.value.copy(busy = false, message = "准备失败：${e.message}")
            }
        }
    }

    fun jdOnCaptchaResult(dataJson: String) {
        viewModelScope.launch {
            try {
                val root = JSONObject(dataJson)
                val vt = root.optString("vt").ifEmpty {
                    root.optJSONObject("data")?.optString("vt").orEmpty()
                }.ifEmpty {
                    root.optJSONObject("data")?.optJSONObject("data")?.optString("vt").orEmpty()
                }
                if (vt.isEmpty()) {
                    _state.value = _state.value.copy(jdCaptchaUrl = null, message = "验证未通过，请重试")
                    return@launch
                }
                _state.value = _state.value.copy(busy = true)
                (adapters.getValue(Platform.JD) as JdAdapter).sendSmsWithVt(vt)
                _state.value = _state.value.copy(
                    busy = false,
                    jdCaptchaUrl = null,
                    jdSmsSent = true,
                    message = "验证码已发送",
                )
            } catch (e: Exception) {
                AppLog.e("Express", "jd sendSms failed", e)
                _state.value = _state.value.copy(
                    busy = false,
                    jdCaptchaUrl = null,
                    message = "发送验证码失败：${e.message}",
                )
            }
        }
    }

    fun jdDismissCaptcha() {
        _state.value = _state.value.copy(jdCaptchaUrl = null)
    }

    fun jdVerifySms(smsCode: String) {
        if (smsCode.isBlank()) {
            _state.value = _state.value.copy(message = "请输入短信验证码")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val cred = (adapters.getValue(Platform.JD) as JdAdapter).verifySmsCode(smsCode)
                repo.upsert(cred)
                _state.value = _state.value.copy(busy = false, jdSmsSent = false, message = "京东登录成功")
                refreshLoginStates()
            } catch (e: Exception) {
                AppLog.e("Express", "jd verifySms failed", e)
                _state.value = _state.value.copy(busy = false, message = "登录失败：${e.message}")
            }
        }
    }

    fun loginJd(ptKey: String, pin: String) {
        if (ptKey.isBlank() || pin.isBlank()) {
            _state.value = _state.value.copy(message = "pt_key 与 pin 均必填")
            return
        }
        viewModelScope.launch {
            try {
                val cred = (adapters.getValue(Platform.JD) as JdAdapter)
                    .loginWithCookie(ptKey.trim(), pin.trim())
                repo.upsert(cred)
                _state.value = _state.value.copy(message = "京东凭据已保存")
                refreshLoginStates()
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = "保存失败：${e.message}")
            }
        }
    }

    // ============ 顺丰 ============

    fun sfStartCaptcha(phone: String) {
        if (phone.length != 11) {
            _state.value = _state.value.copy(message = "请输入 11 位手机号")
            return
        }
        sfPhone = phone
        _state.value = _state.value.copy(message = null, sfSmsSent = false, sfGeetestOpen = true)
    }

    fun sfOnCaptchaResult(dataJson: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                val r = JSONObject(dataJson)
                val gt = mapOf(
                    "lot_number" to r.optString("lot_number"),
                    "captcha_output" to r.optString("captcha_output"),
                    "pass_token" to r.optString("pass_token"),
                    "gen_time" to r.optString("gen_time"),
                )
                if (gt.values.any { it.isEmpty() }) {
                    _state.value = _state.value.copy(busy = false, sfGeetestOpen = false, message = "验证未通过，请重试")
                    return@launch
                }
                (adapters.getValue(Platform.SF) as SfAdapter).sendSmsCode(sfPhone, gt)
                _state.value = _state.value.copy(
                    busy = false,
                    sfGeetestOpen = false,
                    sfSmsSent = true,
                    message = "验证码已发送",
                )
            } catch (e: Exception) {
                AppLog.e("Express", "sf sendSms failed", e)
                _state.value = _state.value.copy(
                    busy = false,
                    sfGeetestOpen = false,
                    message = "发送失败：${e.message}",
                )
            }
        }
    }

    fun sfDismissCaptcha() {
        _state.value = _state.value.copy(sfGeetestOpen = false)
    }

    fun loginSfSms(smsCode: String) {
        if (sfPhone.isEmpty()) {
            _state.value = _state.value.copy(message = "请先获取验证码")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val cred = adapters.getValue(Platform.SF).loginWithSmsCode(sfPhone, smsCode)
                repo.upsert(cred)
                _state.value = _state.value.copy(
                    busy = false,
                    sfSmsSent = false,
                    message = if (cred.extra.containsKey("staticSeg")) {
                        "顺丰登录成功（身份码已永久本地生成）"
                    } else {
                        "顺丰登录成功（静态段未取到，稍后自动重试）"
                    },
                )
                refreshLoginStates()
            } catch (e: Exception) {
                AppLog.e("Express", "sf login failed", e)
                _state.value = _state.value.copy(busy = false, message = "登录失败：${e.message}")
            }
        }
    }

    fun loginSf(token: String) {
        val t = token.trim()
        if (t.isEmpty()) {
            _state.value = _state.value.copy(message = "请粘贴 YJY-Auth token")
            return
        }
        viewModelScope.launch {
            try {
                val exp = decodeJwtExp(t)
                val cred = Credential(
                    platform = Platform.SF,
                    token = t,
                    extra = if (exp != null) mapOf("exp" to exp.toString()) else emptyMap(),
                    capturedAt = System.currentTimeMillis(),
                )
                try {
                    val staticSeg = (adapters.getValue(Platform.SF) as SfAdapter).fetchStaticSeg(cred)
                    repo.upsert(cred.copy(extra = cred.extra + ("staticSeg" to staticSeg)))
                } catch (e: Exception) {
                    repo.upsert(cred)
                }
                _state.value = _state.value.copy(message = "顺丰凭据已保存")
                refreshLoginStates()
            } catch (e: Exception) {
                _state.value = _state.value.copy(message = "保存失败：${e.message}")
            }
        }
    }

    fun logout(platform: Platform) {
        repo.clear(platform)
        refreshLoginStates()
    }

    /** 调试日志（复制到剪贴板，不申请存储权限、不改 Manifest） */
    fun debugLogText(): String = AppLog.dump()

    private fun decodeJwtExp(token: String): Long? = try {
        val payload = token.split(".").getOrNull(1) ?: return null
        val json = String(android.util.Base64.decode(padBase64(payload), android.util.Base64.URL_SAFE))
        JSONObject(json).optLong("exp").takeIf { it > 0 }
    } catch (e: Exception) {
        null
    }

    private fun padBase64(s: String): String {
        val r = s.length % 4
        return if (r == 0) s else s + "=".repeat(4 - r)
    }
}
