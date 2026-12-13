package com.zzupocket.app.ui.xuexitong

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.xuexitong.NoticeCategory
import com.zzupocket.app.data.xuexitong.XuexitongNotice
import com.zzupocket.app.data.xuexitong.XuexitongRefresh
import com.zzupocket.app.data.xuexitong.XuexitongRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 学习通中心的页面状态。
 *
 * 刻意与学校教务的 `ScheduleViewModel` 解耦：两套账号，一个登录过期不该影响另一个。
 */
data class XuexitongUiState(
    val connected: Boolean = false,
    val account: String = "",
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    /** 一次性提示（成功/失败都用它，失败不染红：学习通挂了不是用户的错） */
    val notice: String? = null,
    val needLogin: Boolean = false,
    val notices: List<XuexitongNotice> = emptyList(),
    val unreadCount: Int = 0,
    val lastFetchAt: Long = 0L,
    /** 分类筛选；null = 全部 */
    val filter: NoticeCategory? = null,
    val loadedOnce: Boolean = false,
) {
    val visible: List<XuexitongNotice>
        get() = if (filter == null) notices else notices.filter { it.category == filter }

    /** 待办条数：未读的作业 + 签到 */
    val todoCount: Int
        get() = notices.count {
            it.serverUnread && (it.category == NoticeCategory.HOMEWORK || it.category == NoticeCategory.SIGNIN)
        }

    /**
     * 课程页卡片要展示的待办摘要（最多 3 条）。
     *
     * 只取「未读的作业/签到」，公告不算待办 —— 否则卡片标题会被一条无关公告顶掉。
     * 全空时退回最近一条通知，至少让卡片显示点真实内容而不是永远一句引导语。
     */
    val topTodos: List<XuexitongNotice>
        get() {
            val todo = notices.filter {
                it.serverUnread &&
                    (it.category == NoticeCategory.HOMEWORK || it.category == NoticeCategory.SIGNIN)
            }
            return (if (todo.isNotEmpty()) todo else notices).take(3)
        }

    val hasAnyTodo: Boolean get() = todoCount > 0
}

class XuexitongViewModel : ViewModel() {

    // 不用构造器注入：`viewModel()` 走反射 newInstance()，无参构造最稳
    private val repo: XuexitongRepository = AppGraph.xuexitongRepository

    private val _state = MutableStateFlow(XuexitongUiState())
    val state: StateFlow<XuexitongUiState> = _state.asStateFlow()

    init {
        // 仓库的 StateFlow 是唯一真相源：登录/退出/刷新后界面自动跟上，
        // 不再各处手动同步（课程页卡片与中心页共用同一份）。
        viewModelScope.launch {
            repo.state.collect { snapshot ->
                _state.update {
                    it.copy(
                        connected = snapshot.connected,
                        account = snapshot.account,
                        notices = snapshot.notices,
                        unreadCount = snapshot.unreadCount,
                        lastFetchAt = snapshot.lastFetchAt,
                    )
                }
            }
        }
        load()
    }

    /** 首次进入 / 回到前台：有会话才自动拉一次，没有就保持"未连接"的静态引导 */
    fun load(force: Boolean = false) {
        if (!repo.connected()) {
            _state.update { it.copy(loading = false, loadedOnce = true) }
            return
        }
        if (_state.value.refreshing) return
        // 节流：课程页每次进入都会创建这个 VM，无条件刷新等于每切一次 tab 打一次
        // 学习通接口（多入口并发还容易触发风控）。10 分钟内的数据直接用缓存。
        if (!force && repo.lastFetchAt() > 0 &&
            System.currentTimeMillis() - repo.lastFetchAt() < THROTTLE_MS
        ) {
            _state.update { it.copy(loading = false, loadedOnce = true) }
            return
        }
        _state.update { it.copy(loading = !it.loadedOnce, refreshing = true) }
        viewModelScope.launch {
            val result = repo.refresh()
            applyResult(result)
        }
    }

    fun refresh() {
        if (!repo.connected()) {
            _state.update { it.copy(needLogin = true, notice = "请先登录学习通账号") }
            return
        }
        load(force = true)
    }

    private fun applyResult(result: XuexitongRefresh) {
        when (result) {
            is XuexitongRefresh.Success -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    loadedOnce = true,
                    needLogin = false,
                    unreadCount = result.unreadCount,
                    notice = if (result.fresh.isEmpty()) null else "有 ${result.fresh.size} 条新消息",
                )
            }

            is XuexitongRefresh.NeedLogin -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    loadedOnce = true,
                    needLogin = true,
                    notice = result.message,
                )
            }

            is XuexitongRefresh.Failure -> _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    loadedOnce = true,
                    // 网络挂了就说数据截至什么时候，别报错吓人
                    notice = result.message,
                )
            }

            XuexitongRefresh.NotConfigured -> _state.update {
                it.copy(loading = false, refreshing = false, loadedOnce = true, needLogin = true)
            }
        }
    }

    fun setFilter(category: NoticeCategory?) = _state.update { it.copy(filter = category) }

    fun markRead(notice: XuexitongNotice) {
        repo.markRead(notice.id)
        _state.update { s -> s.copy(notices = s.notices, unreadCount = s.unreadCount) }
    }

    fun markAllRead() {
        repo.markAllRead()
        _state.update { it.copy(notice = "已全部标为已读（仅本机）") }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
}

/** 课程页卡片自动刷新节流（10 分钟）。手动下拉 / 点刷新不受限制。 */
private const val THROTTLE_MS = 10 * 60 * 1000L
