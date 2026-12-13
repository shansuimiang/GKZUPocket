package com.zzupocket.app.express

import android.content.Context
import com.zzupocket.app.express.core.model.Credential
import com.zzupocket.app.express.core.model.IdentityCode
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.core.model.PlatformError
import com.zzupocket.app.express.core.model.PlatformLoginState
import com.zzupocket.app.express.core.storage.CredentialStore
import com.zzupocket.app.express.core.storage.SavedCredential
import com.zzupocket.app.express.platform.api.AppLog
import com.zzupocket.app.express.platform.api.PlatformAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 登录会话仓库（原 MaShangQu `SessionRepository` 的等价实现，去掉 Hilt 注解）。
 *
 * 语义与上游逐条对齐：
 * - 内存 StateFlow（credentials / loginStates）+ EncryptedSharedPreferences 加密落盘；
 * - 构造即 restore()，保证快递页首帧就能拿到凭据（不依赖某个页面先创建 ViewModel）；
 * - verifyAll 串行探测 + 200ms 错峰 + 10 分钟节流，避免多平台并发触发风控；
 * - upsert / clear 后强制下一次 verifyAll 真实探测（lastVerifyAt = 0）。
 */
class ExpressRepository(
    context: Context,
    val platforms: ExpressPlatforms,
) {

    private val appContext = context.applicationContext
    private val store = CredentialStore(appContext)
    private val adapters: Map<Platform, PlatformAdapter> = platforms.adapters

    private val _credentials = MutableStateFlow<Map<Platform, Credential>>(emptyMap())
    val credentials: StateFlow<Map<Platform, Credential>> = _credentials.asStateFlow()

    private val _loginStates = MutableStateFlow<Map<Platform, PlatformLoginState>>(emptyMap())
    val loginStates: StateFlow<Map<Platform, PlatformLoginState>> = _loginStates.asStateFlow()

    private val verifyMutex = Mutex()
    private val sfIdentityMutex = Mutex()
    private val sfCookieLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 上次全量探测时间（10 分钟内不重复探测） */
    @Volatile
    private var lastVerifyAt = 0L

    init {
        // 注意：必须写在所有 StateFlow 属性之后（Kotlin 按声明顺序初始化）
        restore()
        platforms.sf.onMimpCookiesChanged = ::onSfMimpCookiesChanged
        installFileLogSink()
    }

    /** 从加密存储恢复全部平台凭据 */
    fun restore() {
        val restored = mutableMapOf<Platform, Credential>()
        for (p in Platform.entries) {
            store.load(p.name)?.let { s ->
                restored[p] = Credential(p, s.token, s.extra, s.capturedAt)
            }
        }
        _credentials.value = restored
    }

    /**
     * 全平台登录态存活探测。
     * @param force true = 手动刷新，忽略 10 分钟节流；false = 启动/进页面自动探测。
     * @param adaptersOverride 允许调用方传入自定义适配器集合（默认用注册表全部）。
     */
    fun verifyAll(force: Boolean = false, adaptersOverride: Map<Platform, PlatformAdapter>? = null) {
        val now = System.currentTimeMillis()
        if (!force && now - lastVerifyAt < 10 * 60_000) return
        lastVerifyAt = now
        val adapterMap = adaptersOverride ?: adapters
        scope.launch {
            verifyMutex.withLock {
                // 先按「有无凭据」占位，让 UI 立刻知道哪些平台未登录
                val creds = _credentials.value
                val states = Platform.entries.associateWith { p ->
                    _loginStates.value[p]
                        ?: PlatformLoginState(p, loggedIn = false)
                }
                _loginStates.value = states
                for (p in Platform.entries) {
                    val cred = creds[p] ?: continue // 无凭据：不探测
                    val adapter = adapterMap[p] ?: continue
                    val alive = try {
                        if (p == Platform.SF && cred.extra["mimp"] == "1" &&
                            cred.extra["staticSeg"].isNullOrBlank()
                        ) {
                            ensureSfDurableCredential(cred)
                            true
                        } else {
                            adapter.checkAlive(cred)
                        }
                    } catch (e: PlatformError.NeedRelogin) {
                        false
                    } catch (e: Exception) {
                        AppLog.w("Session", "${p.label} checkAlive: ${e.message}")
                        false
                    }
                    _loginStates.value = _loginStates.value + (
                        p to PlatformLoginState(
                            p,
                            loggedIn = alive,
                            needRelogin = !alive,
                            lastCheckAt = System.currentTimeMillis(),
                        )
                        )
                    delay(200) // 错峰：降低多平台并发探测的风控/限频压力
                }
            }
        }
    }

    /** 凭据变更后使单个平台登录态失效，下次 verifyAll 重新探测 */
    fun invalidateLoginState(platform: Platform) {
        _loginStates.value = _loginStates.value - platform
    }

    fun upsert(cred: Credential) {
        _credentials.value = _credentials.value + (cred.platform to cred)
        store.save(SavedCredential(cred.platform.name, cred.token, cred.extra, cred.capturedAt))
        invalidateLoginState(cred.platform)
        lastVerifyAt = 0L // 新凭据落库后，紧随其后的 verifyAll 必须真实探测
        AppLog.i("Session", "${cred.platform.label} 凭据已保存")
    }

    fun clear(platform: Platform) {
        _credentials.value = _credentials.value - platform
        store.clear(platform.name)
        invalidateLoginState(platform)
        lastVerifyAt = 0L
        AppLog.i("Session", "${platform.label} 已退出登录")
    }

    /**
     * 在顺丰会话仍有效时取得长期身份段。快递首页、账号页和身份码页共用此入口，
     * 避免只有打开身份码页才会保存，导致四小时后整个顺丰功能看起来都已退出。
     */
    suspend fun ensureSfDurableCredential(cred: Credential): Credential {
        if (cred.platform != Platform.SF || !cred.extra["staticSeg"].isNullOrBlank() ||
            cred.token.isBlank()
        ) {
            return cred
        }
        return sfIdentityMutex.withLock {
            val current = _credentials.value[Platform.SF] ?: return@withLock cred
            if (!sameSfLogin(cred, current)) return@withLock current
            if (!current.extra["staticSeg"].isNullOrBlank()) return@withLock current
            val code = platforms.sf.fetchIdentityCode(current)
            saveSfStaticSegment(current, code)
        }
    }

    /** 出码成功后保存长期身份段；保留请求期间服务端续发的新 Cookie。 */
    fun saveSfStaticSegment(cred: Credential, code: IdentityCode): Credential {
        if (cred.platform != Platform.SF || code.platform != Platform.SF) return cred
        val current = _credentials.value[Platform.SF] ?: return cred
        if (!sameSfLogin(cred, current) || !current.extra["staticSeg"].isNullOrBlank()) return current
        val staticSeg = com.zzupocket.app.express.platform.sf.SfAdapter.staticSegmentOf(code.content)
            ?: return current
        val updated = current.copy(extra = current.extra + ("staticSeg" to staticSeg))
        upsert(updated)
        AppLog.i("Session", "顺丰长期身份码参数已补写并加密保存")
        return updated
    }

    private fun sameSfLogin(first: Credential, second: Credential): Boolean =
        first.capturedAt == second.capturedAt && first.extra["mobile"] == second.extra["mobile"]

    /** 只更新同一个登录会话的 Cookie，不重置 capturedAt，也不触发重复巡检。 */
    private fun onSfMimpCookiesChanged(previous: String, updated: String) {
        synchronized(sfCookieLock) {
            val current = _credentials.value[Platform.SF] ?: return
            if (current.extra["mimp"] != "1" || current.token != previous) return
            val next = current.copy(token = updated)
            _credentials.value = _credentials.value + (Platform.SF to next)
            store.save(SavedCredential(next.platform.name, next.token, next.extra, next.capturedAt))
        }
        AppLog.i("Session", "顺丰续发会话 Cookie 已加密保存")
    }

    fun adapterOf(platform: Platform): PlatformAdapter? = adapters[platform]

    /**
     * 日志落盘（原 AggApp.fileSink）：filesDir/express.log，超过 2MB 轮转为 .1。
     * 便于用户出问题时导出排查，不参与任何业务逻辑。
     */
    private fun installFileLogSink() {
        runCatching {
            val file = File(appContext.filesDir, "express.log")
            AppLog.fileSink = { line ->
                runCatching {
                    if (file.length() > 2 * 1024 * 1024) {
                        val bak = File(appContext.filesDir, "express.log.1")
                        if (bak.exists()) bak.delete()
                        file.renameTo(bak)
                    }
                    file.appendText(line + "\n")
                }
            }
        }
    }
}

/**
 * 手动依赖容器（原 Hilt SingletonComponent 的等价物）。
 *
 * 整个 App 进程内只创建一次 [ExpressPlatforms] / [ExpressRepository]，
 * 快递页与登录页共享同一份登录态与适配器实例（适配器内部有登录中间态，绝不能重复 new）。
 */
object ExpressContainer {

    @Volatile
    private var repository: ExpressRepository? = null

    fun repository(context: Context): ExpressRepository {
        repository?.let { return it }
        synchronized(this) {
            repository?.let { return it }
            val app = context.applicationContext
            val platforms = ExpressPlatforms(app)
            return ExpressRepository(app, platforms).also { repository = it }
        }
    }
}
