package com.zzupocket.app.data.xuexitong

import android.content.Context
import com.zzupocket.app.core.net.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * 学习通仓库：登录态、通知拉取、已读与"新消息"判定，以及给界面用的 StateFlow。
 *
 * 设计要点：
 * - **只读**。拉通知、标记已读（仅本机），不代交作业、不代签到。
 * - 会话用**一个常驻的活 jar**（[XuexitongCookieJar]）：学习通每次响应都可能续期
 *   Cookie，快照式新建 jar 会把续期写丢，用一阵子就掉登录。
 * - 所有网络操作串行（[Mutex]）：多入口（课程页卡片 + 账户页）同时刷新时，
 *   并发登录会被学习通风控。
 */
class XuexitongRepository(
    context: Context,
    private val json: Json,
) {

    private val store = XuexitongStore(context, json)

    /** 整个 App 生命周期共用这一个 jar；每次变更即时落盘 */
    private val jar = XuexitongCookieJar(store.cookies()) { store.saveCookies(it) }

    private val api = XuexitongApi(
        client = HttpClients.chaoxing,
        json = json,
        jar = jar,
    )

    private val mutex = Mutex()

    /** 界面直接观察的聚合状态：未登录时 [XuexitongSnapshot.connected] 为 false 就是"未连接" */
    private val _state = MutableStateFlow(loadSnapshot())
    val state: StateFlow<XuexitongSnapshot> = _state.asStateFlow()

    private fun loadSnapshot(): XuexitongSnapshot {
        val notices = store.notices()
        val read = store.localReadIds()
        return XuexitongSnapshot(
            connected = store.account().isNotBlank() && store.cookies().isNotEmpty(),
            account = store.account(),
            loginAt = store.loginAt(),
            lastFetchAt = store.lastFetchAt(),
            notices = notices,
            unreadCount = notices.count { it.serverUnread && it.id !in read },
            signedIn = store.account().isNotBlank() && store.cookies().isNotEmpty(),
        )
    }

    // -------------------------------------------------------------- 给界面读

    fun connected(): Boolean = store.account().isNotBlank() && store.cookies().isNotEmpty()

    fun account(): String = store.account()

    fun notices(): List<XuexitongNotice> = store.notices()

    fun lastFetchAt(): Long = store.lastFetchAt()

    fun unreadCount(): Int {
        val read = store.localReadIds()
        return store.notices().count { it.serverUnread && it.id !in read }
    }

    /** 待办 = 未读的作业 + 签到（公告只是信息，不进待办） */
    fun todoCount(): Int {
        val read = store.localReadIds()
        return store.notices().count {
            it.serverUnread && it.id !in read &&
                (it.category == NoticeCategory.HOMEWORK || it.category == NoticeCategory.SIGNIN)
        }
    }

    /** 课程页卡片用：按时间倒序的前几条待办 */
    fun topTodos(limit: Int = 3): List<XuexitongNotice> {
        val read = store.localReadIds()
        return store.notices()
            .filter {
                it.id !in read &&
                    (it.serverUnread || it.category == NoticeCategory.HOMEWORK || it.category == NoticeCategory.SIGNIN)
            }
            .sortedByDescending { it.timeMillis }
            .take(limit)
    }

    fun markRead(id: String) {
        store.markRead(listOf(id))
        publish()
    }

    fun markAllRead() {
        store.markRead(store.notices().map { it.id })
        publish()
    }

    // ---------------------------------------------------------------- 登录登出

    suspend fun login(account: String, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val name = account.trim()
                if (name.isEmpty() || password.isEmpty()) {
                    throw IOException("请填写学习通账号和密码")
                }
                val switching = store.account().isNotBlank() && store.account() != name
                val previous = jar.dump()
                if (switching) jar.clear()

                when (val result = api.login(name, password)) {
                    is XuexitongLoginResult.Failure -> {
                        // 换号失败时恢复旧会话：不能因为一次输错把原来好好的登录态清掉
                        if (switching) jar.load(previous)
                        throw IOException(result.message)
                    }
                    XuexitongLoginResult.Success -> Unit
                }
                store.saveLogin(name, password)
                store.saveCookies(jar.dump())
                // 换号后旧缓存属于别人的账号，必须丢
                if (switching) {
                    store.saveNotices(emptyList())
                    store.setBaselineDone()
                }
                publish()
            }
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        mutex.withLock {
            jar.clear()
            store.clear()
            publish()
        }
    }

    // ---------------------------------------------------------------- 刷新

    suspend fun refresh(): XuexitongRefresh = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!connected()) return@withLock XuexitongRefresh.NotConfigured
            try {
                val first = !store.baselineDone()
                val fetched = fetchWithRelogin(if (first) 2 else 1)
                val old = store.notices()
                val read = store.localReadIds()
                val merged = merge(fetched, old, read)
                store.saveNotices(merged)
                store.setLastFetchAt(System.currentTimeMillis())
                if (fetched.isNotEmpty()) store.setBaselineDone()
                publish()
                val fresh = if (first) {
                    emptyList()
                } else {
                    val oldIds = old.mapTo(HashSet()) { it.id }
                    fetched.filter { it.serverUnread && it.id !in oldIds && it.id !in read }
                }
                XuexitongRefresh.Success(
                    notices = merged,
                    unreadCount = store.notices().count { it.serverUnread && it.id !in read },
                    fresh = fresh,
                )
            } catch (e: XuexitongSessionExpired) {
                XuexitongRefresh.NeedLogin(e.message ?: "学习通登录已失效，请重新登录")
            } catch (e: Exception) {
                XuexitongRefresh.Failure(e.message ?: "学习通通知抓取失败")
            }
        }
    }

    /**
     * 拉取通知；会话失效时用记住的密码**静默重登一次**。
     *
     * 只在有密码时重登（用户关掉"记住密码"后就不该偷偷用旧凭据），
     * 重登仍失败才把 [XuexitongSessionExpired] 抛给上层去引导手动登录。
     */
    private fun fetchWithRelogin(pages: Int): List<XuexitongNotice> {
        return try {
            api.fetchNotices(pages)
        } catch (first: XuexitongSessionExpired) {
            val account = store.account()
            val password = store.password() ?: throw first
            if (account.isBlank()) throw first
            when (val result = api.login(account, password)) {
                is XuexitongLoginResult.Failure -> throw XuexitongSessionExpired(result.message)
                XuexitongLoginResult.Success -> Unit
            }
            api.fetchNotices(pages)
        }
    }

    /**
     * 新旧合并：服务端新抓到的优先，本地有而这次没抓到的（翻页之外的旧通知）保留；
     * 按时间倒序，最多留 200 条，避免加密盘无限增长。
     */
    private fun merge(
        fetched: List<XuexitongNotice>,
        old: List<XuexitongNotice>,
        read: Set<String>,
    ): List<XuexitongNotice> {
        val fetchedIds = fetched.mapTo(HashSet()) { it.id }
        return (fetched + old.filter { it.id !in fetchedIds })
            .sortedWith(compareByDescending<XuexitongNotice> { it.timeMillis }.thenBy { it.id })
            .take(MAX_NOTICES)
    }

    private fun publish() {
        _state.value = loadSnapshot()
    }

    private companion object {
        const val MAX_NOTICES = 200
    }
}

/**
 * 学习通在界面上的全部状态。
 *
 * [connected] 决定课程页卡片显示"未连接"还是待办摘要 —— 与学校教务的登录态
 * **完全独立**，两套账号。
 */
data class XuexitongSnapshot(
    val connected: Boolean = false,
    val account: String = "",
    val loginAt: Long = 0L,
    val lastFetchAt: Long = 0L,
    val notices: List<XuexitongNotice> = emptyList(),
    val unreadCount: Int = 0,
    /** 与 [connected] 同义，保留字段名便于阅读登录态 */
    val signedIn: Boolean = false,
)
