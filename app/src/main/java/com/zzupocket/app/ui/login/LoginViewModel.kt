package com.zzupocket.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.LoginInput
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.auth.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 登录页的两个阶段。
 *
 * 广东科贸职业学院版只有两步：填账密 → 拿到教务会话。
 * `aic.gdkm.edu.cn/cas_server` 是普通的 ASP.NET 表单登录，一次 POST 就完成，
 * 没有短信/二次验证阶段。
 */
enum class LoginPhase { Credentials, Done }

data class LoginUiState(
    val account: String = "",
    val password: String = "",
    val phase: LoginPhase = LoginPhase.Credentials,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** 密码的输入体检结果：非 null 时禁止提交，并把原因显示在密码框下面 */
    val inputIssue: LoginInput.Issue? = null,
)

class LoginViewModel : ViewModel() {

    private val auth: AuthRepository = AppGraph.authRepository

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun onAccountChange(v: String) = _state.update { it.copy(account = v.trim(), error = null) }

    fun onPasswordChange(v: String) = _state.update {
        it.copy(password = v, error = null, inputIssue = LoginInput.inspect(v))
    }

    /**
     * 用户确认后把全角字符转成半角。
     *
     * 刻意**不做自动转换**：万一真有人把全角字符设进了密码，自动转换会把正确的密码改坏。
     */
    fun fixFullWidth() {
        val fixed = LoginInput.toHalfWidth(_state.value.password)
        _state.update { it.copy(password = fixed, error = null, inputIssue = LoginInput.inspect(fixed)) }
    }

    fun submitCredentials() {
        val s = _state.value
        if (s.account.isEmpty() || s.password.isEmpty()) {
            _state.update { it.copy(error = "请填写学号和密码") }
            return
        }
        // 输入体检：中文 / 全角 / 过长都在这里拦下来。
        // 不拦的话，用户看到的只是学校登录页回一句含糊的"账号或密码不正确"，
        // 完全无从下手 —— 而原因往往只是输入法还停在中文/全角状态。
        LoginInput.inspect(s.password)?.let { issue ->
            _state.update { it.copy(inputIssue = issue, error = issue.message) }
            return
        }
        LoginInput.inspect(s.account)?.let { issue ->
            _state.update { it.copy(error = "学号里有异常字符：${issue.message}") }
            return
        }

        _state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val step = auth.beginLogin(s.account, s.password)
                finishLogin(step)
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, error = e.toUserMessage()) }
            }
        }
    }

    /**
     * 登录返回后确认会话真的能用。
     *
     * 两种"成功"要分开说清楚，否则用户会以为课表是空的：
     *  - 只有 AIC 门户会话（[AuthRepository.LoginStep.Success.portalOnly]）：门户网页能用，
     *    教务原生接口仍不可用 → 停在登录页并把原因（来自 `note`）显示出来。
     *  - 教务会话也没有（理论上不该发生）：把会话形态（只有 Cookie 名与长度）显示出来，
     *    不再静默闪回主页。
     */
    private fun finishLogin(step: AuthRepository.LoginStep.Success) {
        if (auth.isLoggedIn()) {
            _state.update {
                it.copy(busy = false, phase = LoginPhase.Done, notice = step.note)
            }
            return
        }
        _state.update {
            it.copy(
                busy = false,
                phase = LoginPhase.Credentials,
                error = if (step.portalOnly) {
                    step.note.ifBlank {
                        "只登录了 AIC 门户，教务会话没建立（${auth.sessionShape()}）"
                    }
                } else {
                    "登录成功，但教务会话不可用（${auth.sessionShape()}）。请把这句话反馈给开发者。"
                },
            )
        }
    }
}
