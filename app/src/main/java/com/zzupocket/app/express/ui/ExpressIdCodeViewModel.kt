package com.zzupocket.app.express.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.express.ExpressContainer
import com.zzupocket.app.express.core.model.IdentityCode
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.core.model.PlatformError
import com.zzupocket.app.express.platform.api.AppLog
import com.zzupocket.app.express.platform.api.PlatformAdapter
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ExpressIdCodeUiState(
    val codes: Map<Platform, IdentityCode> = emptyMap(),
    /** 该平台的身份码是真实拉取（true）还是未登录 / 拉取失败（false） */
    val isReal: Map<Platform, Boolean> = emptyMap(),
    val selected: Platform = Platform.SF,
    val loading: Boolean = false,
    /** 淘宝账号在菜鸟侧无档案（waybill-5026）→ 弹「激活菜鸟驿站」引导 */
    val needCainiaoActivate: Boolean = false,
)

/**
 * 身份码页 ViewModel（原 MaShangQu `MainViewModel` 的身份码部分，去掉 Hilt）。
 *
 * 行为与上游一致：
 * - 四平台**并行**拉取身份码，各平台独立容错；
 * - 静默刷新按平台合并，拉取失败的平台保留旧码；
 * - 每秒 tick 更新倒计时，到期自动重取当前平台；
 * - 淘宝 waybill-5026 → 菜鸟激活引导（可「不再展示」）。
 */
class ExpressIdCodeViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ExpressContainer.repository(app)
    private val adapters: Map<Platform, PlatformAdapter> = repo.platforms.adapters
    private val prefs = app.getSharedPreferences("express_idcode_prefs", android.content.Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(ExpressIdCodeUiState())
    val state: StateFlow<ExpressIdCodeUiState> = _state.asStateFlow()

    /** 当前平台码的剩余秒数：独立流，秒跳只重组徽章 */
    private val _countdown = MutableStateFlow<Long?>(null)
    val countdown: StateFlow<Long?> = _countdown.asStateFlow()

    /** ON_RESUME 自动刷新：30 秒节流 */
    private var lastRefreshAt = 0L

    init {
        refreshAll(force = true)
        viewModelScope.launch {
            while (true) {
                delay(1000)
                tick()
            }
        }
    }

    fun refreshAll(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAt < 30_000) return
        lastRefreshAt = now
        val silent = !force && _state.value.codes.isNotEmpty()
        viewModelScope.launch {
            if (!silent) _state.value = _state.value.copy(loading = true)
            val fetched = mutableMapOf<Platform, IdentityCode>()
            val real = mutableMapOf<Platform, Boolean>()
            val creds = repo.credentials.value
            coroutineScope {
                for ((p, adapter) in adapters) {
                    launch {
                        val cred = creds[p]
                        if (cred == null) {
                            real[p] = false // 未登录：不拉码
                            return@launch
                        }
                        try {
                            val code = adapter.fetchIdentityCode(cred)
                            repo.saveSfStaticSegment(cred, code)
                            fetched[p] = code
                            real[p] = true
                        } catch (e: PlatformError.NeedRelogin) {
                            real[p] = false
                        } catch (e: PlatformError.NeedActivate) {
                            real[p] = false
                            AppLog.w("IdCode", "${p.label} fetchIdentityCode: ${e.detail}")
                            onNeedActivate(p)
                        } catch (e: Exception) {
                            real[p] = false
                            AppLog.e("IdCode", "${p.label} fetchIdentityCode 失败", e)
                        }
                    }
                }
            }
            _state.value = if (silent) {
                _state.value.copy(codes = _state.value.codes + fetched, isReal = real)
            } else {
                _state.value.copy(codes = fetched, isReal = real, loading = false)
            }
        }
    }

    fun select(platform: Platform) {
        _state.value = _state.value.copy(selected = platform)
    }

    fun dismissCainiaoActivate() {
        _state.value = _state.value.copy(needCainiaoActivate = false)
    }

    fun neverShowCainiaoActivate() {
        prefs.edit().putBoolean(KEY_CAINIAO_HIDDEN, true).apply()
        _state.value = _state.value.copy(needCainiaoActivate = false)
    }

    private fun onNeedActivate(platform: Platform) {
        if (platform == Platform.TAOBAO && !prefs.getBoolean(KEY_CAINIAO_HIDDEN, false)) {
            _state.value = _state.value.copy(needCainiaoActivate = true)
        }
    }

    private fun tick() {
        val s = _state.value
        val code = s.codes[s.selected]
        if (code == null) {
            _countdown.value = null
            return
        }
        val remain = code.expireAt?.let { (it - System.currentTimeMillis()) / 1000 }
        _countdown.value = remain?.coerceAtLeast(0)
        if (remain != null && remain <= 0) refreshOne(s.selected)
    }

    private fun refreshOne(platform: Platform) {
        viewModelScope.launch {
            val cred = repo.credentials.value[platform] ?: return@launch
            try {
                val code = adapters.getValue(platform).fetchIdentityCode(cred)
                repo.saveSfStaticSegment(cred, code)
                _state.value = _state.value.copy(
                    codes = _state.value.codes + (platform to code),
                    isReal = _state.value.isReal + (platform to true),
                )
            } catch (e: PlatformError.NeedActivate) {
                AppLog.w("IdCode", "${platform.label} fetchIdentityCode: ${e.detail}")
                onNeedActivate(platform)
            } catch (e: Exception) {
                AppLog.e("IdCode", "${platform.label} 刷新身份码失败", e)
            }
        }
    }

    private companion object {
        const val KEY_CAINIAO_HIDDEN = "cainiao_never_show"
    }
}
