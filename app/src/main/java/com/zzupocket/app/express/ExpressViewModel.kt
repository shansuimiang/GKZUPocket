package com.zzupocket.app.express

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.express.core.model.Credential
import com.zzupocket.app.express.core.model.ExpressDetail
import com.zzupocket.app.express.core.model.ExpressItem
import com.zzupocket.app.express.core.model.ExpressStatus
import com.zzupocket.app.express.core.model.PickupCode
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.core.model.PlatformError
import com.zzupocket.app.express.platform.api.AppLog
import com.zzupocket.app.express.platform.api.PlatformAdapter
import com.zzupocket.app.express.platform.sf.SfAdapter
import com.zzupocket.app.express.sms.SmsCodeExtractor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 快递页分段（与上游 v1.0.10 三分区一致） */
enum class ExpressTab(val label: String) {
    WAIT("待取件"),
    TRANSIT("运输中"),
    PICKED("已签收"),
}

/** 驿站分组 */
data class StationGroup(
    val stationName: String,
    val items: List<ExpressItem>,
)

/** 快递页 UI 状态 */
data class ExpressUiState(
    val loading: Boolean = false,
    val loggedInPlatforms: Set<Platform> = emptySet(),
    val stations: List<StationGroup> = emptyList(),      // 待取件（按驿站分组）
    val inTransit: List<StationGroup> = emptyList(),     // 运输中（IN_TRANSIT/UNKNOWN）
    val picked: List<StationGroup> = emptyList(),        // 已签收（PICKED/TIMEOUT + 手动标记）
    val tab: ExpressTab = ExpressTab.WAIT,
    val error: String? = null,
    /** 平台筛选（空集 = 全部平台）；纯 UI 过滤，不影响数据 */
    val platformFilter: Set<Platform> = emptySet(),
    // 详情弹窗（点击卡片懒加载）
    val detailFor: ExpressItem? = null,
    val detail: ExpressDetail? = null,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
    // 运单号查询
    val searching: Boolean = false,
    val searchNotice: String? = null,
    val searchResult: PickupCode? = null,
    val needSuffixFor: String? = null,
    // 短信取件码（本地提取，非平台数据）
    val smsPickups: List<SmsCodeExtractor.SmsPickup> = emptyList(),
    val smsPickedIds: Set<String> = emptySet(),
) {
    /** 当前分段的分组（已应用平台筛选） */
    val currentGroups: List<StationGroup>
        get() {
            val src = when (tab) {
                ExpressTab.WAIT -> stations
                ExpressTab.TRANSIT -> inTransit
                ExpressTab.PICKED -> picked
            }
            if (platformFilter.isEmpty()) return src
            return src.mapNotNull { g ->
                val filtered = g.items.filter { it.platform in platformFilter }
                if (filtered.isEmpty()) null else StationGroup(g.stationName, filtered)
            }
        }

    fun countOf(tab: ExpressTab): Int = when (tab) {
        ExpressTab.WAIT -> stations
        ExpressTab.TRANSIT -> inTransit
        ExpressTab.PICKED -> picked
    }.sumOf { it.items.size }
}

/**
 * 快递页 ViewModel（原 MaShangQu `ExpressViewModel` 的等价实现，去掉 Hilt）。
 *
 * 保留的行为：
 * - 四平台（顺丰/淘宝/拼多多/京东）并行拉取，单平台完成即流式上屏，各自独立容错；
 * - 收尾阶段：跨平台运单号去重 → 无码待取件跨平台互补补码 → 跟踪单号补查 → 三分区上屏；
 * - 跟踪单号持久化（查不到自动移除，签收保留进已签收）；
 * - 手动标记「已取出」（picked_overrides，LRU 200）；
 * - 详情懒加载 + 分级缓存（运输中 60s / 终态 24h）；
 * - 运单号查询（顺丰 / 圆通走拼多多→淘宝 / 其他单号淘宝→拼多多）+ 手机尾号 4 位验证；
 * - 短信取件码本地提取（需 READ_SMS 权限，无权限静默跳过）。
 */
class ExpressViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ExpressContainer.repository(app)
    private val adapters: Map<Platform, PlatformAdapter> = repo.platforms.adapters
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(ExpressUiState())
    val ui: StateFlow<ExpressUiState> = _ui.asStateFlow()

    /** 各平台登录态（登录页/横幅共享） */
    val loginStates = repo.loginStates

    private var lastRefreshAt = 0L

    /** 本轮已完成平台的原始列表：流式上屏 + 收尾全量流程共用 */
    private val rawItems = mutableMapOf<Platform, List<ExpressItem>>()

    /** 跟踪单最近一次的卡片形态：部分上屏期间占位，避免已跟踪单闪烁消失 */
    private val trackedCache = mutableMapOf<String, ExpressItem>()

    /** 刷新防重入 */
    private var inFlight = false

    /** 详情缓存：单号 → (时间戳, detail) */
    private val detailCache = mutableMapOf<String, Pair<Long, ExpressDetail>>()

    private val tracked = MutableStateFlow(loadTracked())

    init {
        // 共享登录态：方便页面顶部提示「哪些平台还没登录」
        viewModelScope.launch {
            repo.credentials.collect { creds ->
                _ui.value = _ui.value.copy(
                    loggedInPlatforms = creds.keys.toSet(),
                )
            }
        }
        refresh(force = true)
    }

    // ============ 列表 ============

    /**
     * 拉取各平台包裹列表 + 跟踪单状态合并。
     * @param force true=用户主动刷新（显示 loading）；false=进页面自动刷新（30s 节流，静默刷新）。
     */
    fun refresh(force: Boolean = false) {
        if (inFlight) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAt < 30_000) return
        lastRefreshAt = now
        val silent = !force && _ui.value.stations.isNotEmpty()
        val creds = repo.credentials.value
        val loggedIn = creds.keys.toSet()
        if (loggedIn.isEmpty()) {
            _ui.value = ExpressUiState(
                error = "还没有登录任何快递平台，点右上角「账号」登录顺丰 / 淘宝 / 拼多多 / 京东",
            )
            return
        }
        _ui.value = _ui.value.copy(
            loading = !silent,
            error = null,
            loggedInPlatforms = loggedIn,
            searchResult = null,
            searchNotice = null,
        )
        viewModelScope.launch {
            inFlight = true
            try {
                rawItems.clear()
                val errors = mutableListOf<String>()
                // 短信取件码与平台拉取并行（本地提取，独立容错）
                launch { runCatching { scanSmsQuiet() } }
                coroutineScope {
                    for (platform in PLATFORM_ORDER) {
                        val cred = creds[platform] ?: continue
                        launch {
                            try {
                                val activeCred = if (platform == Platform.SF &&
                                    cred.extra["mimp"] == "1" && cred.extra["staticSeg"].isNullOrBlank()
                                ) {
                                    try {
                                        repo.ensureSfDurableCredential(cred)
                                    } catch (e: PlatformError.NeedRelogin) {
                                        throw e
                                    } catch (e: Exception) {
                                        // 长期参数补取失败不阻断本次列表请求，会话有效时仍可刷新。
                                        AppLog.w("Express", "顺丰长期身份参数补取失败：${e.message}")
                                        cred
                                    }
                                } else {
                                    cred
                                }
                                val items = mutableListOf<ExpressItem>()
                                for (page in 1..MAX_PAGES) {
                                    val batch = adapters.getValue(platform).fetchExpressList(activeCred, page)
                                    items += batch
                                    if (batch.size < PAGE_SIZE) break
                                }
                                rawItems[platform] = items
                                publishPartial()
                            } catch (e: PlatformError.NeedRelogin) {
                                val durableSf = platform == Platform.SF &&
                                    !repo.credentials.value[Platform.SF]?.extra?.get("staticSeg").isNullOrBlank()
                                val message = if (durableSf) {
                                    "包裹列表会话已过期（身份码仍可用），重新短信登录后可刷新列表"
                                } else {
                                    e.message
                                }
                                errors += "${platformLabel(platform)}：$message"
                                AppLog.e("Express", "${platform.label} 登录会话失效", e)
                            } catch (e: Exception) {
                                errors += "${platformLabel(platform)}：${e.message}"
                                AppLog.e("Express", "${platform.label} 列表拉取失败", e)
                            }
                        }
                    }
                }
                finalizeRefresh(silent, creds, errors)
            } finally {
                inFlight = false
            }
        }
    }

    /** 流式上屏：已完成平台的三分区拆分后立即显示 */
    private fun publishPartial() {
        val all = dedupeByTrackingNo(rawItems.values.flatten() + trackedCache.values)
        val (wait, transit, picked) = segmentsOf(all)
        if (wait.isEmpty() && transit.isEmpty() && picked.isEmpty()) return
        _ui.value = _ui.value.copy(
            loading = false,
            stations = if (wait.isNotEmpty()) groupByStation(wait) else _ui.value.stations,
            inTransit = if (transit.isNotEmpty()) groupByStation(transit) else _ui.value.inTransit,
            picked = if (picked.isNotEmpty()) groupByStation(picked) else _ui.value.picked,
        )
    }

    /** 收尾：去重 → 互补补码 → 跟踪单补查 → 分组上屏 */
    private suspend fun finalizeRefresh(
        silent: Boolean,
        creds: Map<Platform, Credential>,
        errors: List<String>,
    ) {
        // 全量索引（含签收，供跟踪状态判断）
        val byNo = mutableMapOf<String, ExpressItem>()
        for (items in rawItems.values) {
            for (item in items) item.trackingNo?.let { byNo[it] = item }
        }
        // ① 跨平台运单号去重
        val deduped = dedupeByTrackingNo(rawItems.values.flatten())
        // ② 无码待取件：用运单号调其他平台查件接口互补补码
        val completed = backfillPickupCodes(deduped, creds)
        // ③ 跟踪单：列表没有的按来源平台单独查状态
        var pddListCache: List<ExpressItem>? = null
        val trackedMap = tracked.value.toMutableMap()
        val trackedItems = mutableListOf<ExpressItem>()
        for ((no, plat) in trackedMap.toList()) {
            val inList = byNo[no]
            if (inList != null) {
                if (inList.status == ExpressStatus.PICKED || inList.status == ExpressStatus.TIMEOUT) {
                    trackedItems += inList
                    trackedCache[no] = inList
                }
                continue
            }
            val cred = creds[plat] ?: continue // 来源平台未登录：保留跟踪不误删
            try {
                when (plat) {
                    Platform.PDD -> {
                        val list = pddListCache
                            ?: adapters.getValue(Platform.PDD).fetchExpressList(cred, 1)
                                .also { pddListCache = it }
                        val found = list.firstOrNull { it.trackingNo == no }
                        if (found == null) {
                            trackedMap.remove(no)
                            trackedCache.remove(no)
                        } else {
                            trackedItems += found
                            trackedCache[no] = found
                        }
                    }
                    else -> {
                        val code = adapters.getValue(plat).fetchPickupCode(cred, no) ?: continue
                        val item = ExpressItem(
                            id = no,
                            platform = plat,
                            station = "跟踪单号",
                            stationAddress = null,
                            trackingNo = no,
                            pickupCode = code.code,
                            summary = null,
                            status = ExpressStatus.WAIT_PICKUP,
                            arrivedAt = null,
                            fetchDeadline = null,
                            raw = null,
                        )
                        trackedItems += item
                        trackedCache[no] = item
                    }
                }
            } catch (_: Exception) {
                // 单次状态查询失败：保留跟踪，下次刷新再查
            }
        }
        if (trackedMap != tracked.value) {
            tracked.value = trackedMap
            saveTracked(trackedMap)
        }
        val (wait, transit, picked) = segmentsOf(dedupeByTrackingNo(completed + trackedItems))
        val groups = groupByStation(wait)
        val transitGroups = groupByStation(transit)
        val pickedGroups = groupByStation(picked)
        val allEmpty = groups.isEmpty() && transitGroups.isEmpty() && pickedGroups.isEmpty()
        val keepOld = silent && allEmpty && errors.isNotEmpty() // 静默刷新全部失败时保留旧列表
        // 首页卡片角标：只缓存数量，不参与业务（首页不必创建本 ViewModel、不触发网络）
        prefs.edit()
            .putInt(KEY_HOME_WAIT_COUNT, groups.sumOf { it.items.size })
            .putLong(KEY_HOME_UPDATED_AT, System.currentTimeMillis())
            .apply()
        _ui.value = _ui.value.copy(
            loading = false,
            stations = if (keepOld) _ui.value.stations else groups,
            inTransit = if (keepOld) _ui.value.inTransit else transitGroups,
            picked = if (keepOld) _ui.value.picked else pickedGroups,
            error = if (silent) {
                null
            } else if (allEmpty && errors.isNotEmpty()) errors.joinToString("\n") else null,
        )
    }

    /** 三分区拆分：手动标记「已取出」的单号强制落入已签收 */
    private fun segmentsOf(items: List<ExpressItem>): Triple<List<ExpressItem>, List<ExpressItem>, List<ExpressItem>> {
        val overrides = loadOverrides()
        val wait = mutableListOf<ExpressItem>()
        val transit = mutableListOf<ExpressItem>()
        val picked = mutableListOf<ExpressItem>()
        for (item in items) {
            val no = item.trackingNo ?: item.id
            when {
                overrides.containsKey(no) -> picked += item.copy(status = ExpressStatus.PICKED)
                item.status == ExpressStatus.WAIT_PICKUP -> wait += item
                item.status == ExpressStatus.PICKED || item.status == ExpressStatus.TIMEOUT -> picked += item
                else -> transit += item // IN_TRANSIT / UNKNOWN
            }
        }
        return Triple(wait, transit, picked)
    }

    /** 按驿站分组（跨平台合并） */
    private fun groupByStation(items: List<ExpressItem>): List<StationGroup> {
        val groups = linkedMapOf<String, MutableList<ExpressItem>>()
        for (item in items) {
            val name = item.station.ifBlank { "未知驿站" }
            groups.getOrPut(name) { mutableListOf() } += item
        }
        return groups.map { (name, list) -> StationGroup(name, list.toList()) }
    }

    /** 跨平台运单号去重：同号多平台仅保留一条（保持首次出现顺序） */
    private fun dedupeByTrackingNo(items: List<ExpressItem>): List<ExpressItem> {
        val byNo = linkedMapOf<String, ExpressItem>()
        for (item in items) {
            val no = item.trackingNo ?: continue
            val exist = byNo[no]
            byNo[no] = if (exist == null) item else mergeDuplicate(exist, item)
        }
        return byNo.values.toList()
    }

    /** 同单合并：有取件码者优先为主体；站点/地址/码/描述互补，入仓时间取更早者 */
    private fun mergeDuplicate(a: ExpressItem, b: ExpressItem): ExpressItem {
        val main = if (a.pickupCode != null) a else b
        val other = if (main === a) b else a
        return main.copy(
            station = main.station.ifBlank { other.station },
            stationAddress = main.stationAddress ?: other.stationAddress,
            pickupCode = main.pickupCode ?: other.pickupCode,
            pickupCodeSource = main.pickupCodeSource ?: other.pickupCodeSource,
            summary = main.summary ?: other.summary,
            arrivedAt = listOfNotNull(main.arrivedAt, other.arrivedAt).minOrNull(),
        )
    }

    /**
     * 无码待取件互补查询：按「上次命中渠道 → FALLBACK_ORDER」依次用运单号调其他已登录平台查件。
     * 查到 → 填码并记录来源渠道（持久化，下次优先）；查不到 → 原样展示。
     */
    private suspend fun backfillPickupCodes(
        items: List<ExpressItem>,
        creds: Map<Platform, Credential>,
    ): List<ExpressItem> {
        val channels = loadPickupChannels()
        var channelsDirty = false
        val out = mutableListOf<ExpressItem>()
        for (item in items) {
            val no = item.trackingNo
            val effectiveCode = item.pickupCode?.takeIf { it.isNotBlank() && isFakePickupCode(it) }
            if (no == null || item.status != ExpressStatus.WAIT_PICKUP || effectiveCode == null) {
                out += item
                continue
            }
            val recorded = channels[no]
            val candidates = buildList {
                if (recorded != null && recorded != item.platform && creds.containsKey(recorded)) add(recorded)
                for (p in FALLBACK_ORDER) {
                    if (p != item.platform && p != recorded && creds.containsKey(p)) add(p)
                }
            }
            var filled: ExpressItem? = null
            for (plat in candidates) {
                val code = try {
                    adapters.getValue(plat).fetchPickupCode(creds.getValue(plat), no)
                } catch (e: Exception) {
                    AppLog.e("Express", "fillCode $no: ${platformLabel(plat)} fetchPickupCode 失败", e)
                    null
                }
                if (code != null && !isFakePickupCode(code.code)) {
                    filled = item.copy(pickupCode = code.code, pickupCodeSource = plat)
                    if (channels[no] != plat) {
                        channels[no] = plat
                        channelsDirty = true
                    }
                    break
                }
            }
            out += filled ?: item
        }
        if (channelsDirty) savePickupChannels(channels)
        return out
    }

    fun setTab(tab: ExpressTab) {
        _ui.value = _ui.value.copy(tab = tab)
    }

    /** 平台筛选（点同一平台取消；空集 = 全部） */
    fun togglePlatformFilter(platform: Platform) {
        val cur = _ui.value.platformFilter
        _ui.value = _ui.value.copy(
            platformFilter = if (platform in cur) cur - platform else cur + platform,
        )
    }

    /** 伪码判定：含中文（如「取件出示单号后五位08186」）视为提示文案非真码 */
    private fun isFakePickupCode(code: String): Boolean =
        code.any { it.code > 0x4E00 && it.code < 0x9FFF }

    // ============ 短信取件码（本地提取，数据仅存本机） ============

    fun loadSmsPickups() {
        val ctx = getApplication<Application>()
        _ui.value = _ui.value.copy(
            smsPickups = dedupeSmsByExisting(SmsCodeExtractor.loadAll(ctx)),
            smsPickedIds = SmsCodeExtractor.pickedIds(ctx),
        )
    }

    private fun dedupeSmsByExisting(
        list: List<SmsCodeExtractor.SmsPickup>,
    ): List<SmsCodeExtractor.SmsPickup> {
        val codes = _ui.value.stations.asSequence()
            .flatMap { it.items.asSequence() }
            .mapNotNull { it.pickupCode }
            .toSet()
        return list.filterNot { it.code in codes }
    }

    private suspend fun scanSmsQuiet() {
        val ctx = getApplication<Application>()
        if (!SmsCodeExtractor.hasReadSmsPermission(ctx)) return
        SmsCodeExtractor.scanAndMerge(ctx).onSuccess {
            _ui.value = _ui.value.copy(
                smsPickups = dedupeSmsByExisting(SmsCodeExtractor.loadAll(ctx)),
                smsPickedIds = SmsCodeExtractor.pickedIds(ctx),
            )
        }
    }

    fun markSmsPicked(id: String) {
        SmsCodeExtractor.markPicked(getApplication(), id)
        _ui.value = _ui.value.copy(smsPickedIds = _ui.value.smsPickedIds + id)
    }

    fun deleteSmsPickup(id: String) {
        SmsCodeExtractor.delete(getApplication(), id)
        _ui.value = _ui.value.copy(smsPickups = _ui.value.smsPickups.filterNot { it.id == id })
    }

    // ============ 手动标记已取出 ============

    fun markPicked(item: ExpressItem) {
        val no = item.trackingNo ?: item.id
        val overrides = loadOverrides()
        if (!overrides.containsKey(no)) {
            saveOverrides(overrides + (no to System.currentTimeMillis()))
        }
        val marked = item.copy(status = ExpressStatus.PICKED)
        _ui.value = _ui.value.copy(
            stations = removeFromGroups(_ui.value.stations, no),
            inTransit = removeFromGroups(_ui.value.inTransit, no),
            picked = addToGroups(_ui.value.picked, marked),
        )
    }

    private fun removeFromGroups(groups: List<StationGroup>, no: String): List<StationGroup> =
        groups.mapNotNull { g ->
            g.items.filterNot { (it.trackingNo ?: it.id) == no }
                .takeIf { it.isNotEmpty() }?.let { StationGroup(g.stationName, it) }
        }

    private fun addToGroups(groups: List<StationGroup>, item: ExpressItem): List<StationGroup> {
        val name = item.station.ifBlank { "未知驿站" }
        val out = groups.toMutableList()
        val idx = out.indexOfFirst { it.stationName == name }
        if (idx >= 0) out[idx] = StationGroup(name, out[idx].items + item)
        else out.add(0, StationGroup(name, listOf(item)))
        return out
    }

    // ============ 详情 ============

    fun loadDetail(item: ExpressItem) {
        _ui.value = _ui.value.copy(detailFor = item, detail = null, detailLoading = true, detailError = null)
        viewModelScope.launch {
            val cred = repo.credentials.value[item.platform]
            if (cred == null) {
                _ui.value = _ui.value.copy(
                    detailLoading = false,
                    detailError = "${platformLabel(item.platform)}未登录，无法查询详情",
                )
                return@launch
            }
            val now = System.currentTimeMillis()
            val cached = detailCache[item.id]
            if (cached != null) {
                val ttl = if (item.status == ExpressStatus.PICKED || item.status == ExpressStatus.TIMEOUT) {
                    DETAIL_CACHE_TTL_TERMINAL
                } else {
                    DETAIL_CACHE_TTL_TRANSIT
                }
                if (now - cached.first < ttl) {
                    _ui.value = _ui.value.copy(detailLoading = false, detail = cached.second)
                    return@launch
                }
            }
            try {
                val d = adapters.getValue(item.platform).fetchDetail(cred, item)
                if (d != null) detailCache[item.id] = now to d
                _ui.value = _ui.value.copy(
                    detailLoading = false,
                    detail = d,
                    detailError = if (d == null) "该包裹暂不支持物流详情" else null,
                )
            } catch (e: Exception) {
                AppLog.e("Express", "detail ${item.trackingNo} 失败", e)
                _ui.value = _ui.value.copy(detailLoading = false, detailError = "查询失败：${e.message}")
            }
        }
    }

    fun dismissDetail() {
        _ui.value = _ui.value.copy(detailFor = null, detail = null, detailLoading = false, detailError = null)
    }

    // ============ 运单号查询 ============

    fun lookupByTrackingNo(waybill: String) {
        val no = waybill.trim().uppercase()
        if (no.isEmpty()) return
        _ui.value = _ui.value.copy(searchResult = null, searchNotice = null)
        val creds = repo.credentials.value
        viewModelScope.launch {
            _ui.value = _ui.value.copy(searching = true)
            try {
                // 1) 顺丰单号
                if (SF_WAYBILL_REGEX.matches(no)) {
                    val cred = creds[Platform.SF]
                    if (cred == null) {
                        _ui.value = _ui.value.copy(searching = false, searchNotice = "请先登录顺丰")
                        return@launch
                    }
                    val code = try {
                        adapters.getValue(Platform.SF).fetchPickupCode(cred, no)
                    } catch (e: Exception) {
                        AppLog.e("Express", "lookup $no: 顺丰 fetchPickupCode 失败", e)
                        null
                    }
                    if (code != null) {
                        addTracked(no, Platform.SF)
                        _ui.value = _ui.value.copy(searching = false, searchResult = code)
                    } else {
                        _ui.value = _ui.value.copy(
                            searching = false,
                            needSuffixFor = no,
                            searchNotice = "该运单不在列表中，需验证收件手机后 4 位查询",
                        )
                    }
                    return@launch
                }
                // 2) 圆通单号（YT+13 位）→ 拼多多取件码优先，淘宝兜底
                //    （原来还有一条如意邻里轨迹；该平台已移除，改由拼多多/淘宝出码）
                if (YT_WAYBILL_REGEX.matches(no)) {
                    val pddCode = creds[Platform.PDD]?.let { c ->
                        try {
                            adapters.getValue(Platform.PDD).fetchPickupCode(c, no)
                        } catch (e: Exception) {
                            AppLog.e("Express", "lookup $no: 拼多多 fetchPickupCode 失败", e)
                            null
                        }
                    }
                    if (pddCode != null) {
                        addTracked(no, Platform.PDD)
                        _ui.value = _ui.value.copy(searching = false, searchResult = pddCode)
                        return@launch
                    }
                    val tbCode = creds[Platform.TAOBAO]?.let { c ->
                        try {
                            adapters.getValue(Platform.TAOBAO).fetchPickupCode(c, no)
                        } catch (e: Exception) {
                            AppLog.e("Express", "lookup $no: 淘宝 fetchPickupCode 失败", e)
                            null
                        }
                    }
                    if (tbCode != null) {
                        addTracked(no, Platform.TAOBAO)
                        _ui.value = _ui.value.copy(searching = false, searchResult = tbCode)
                    } else {
                        _ui.value = _ui.value.copy(
                            searching = false,
                            searchNotice = "未查到 $no（已查拼多多/淘宝；单可能已取出或不在驿站在架列表）",
                        )
                    }
                    return@launch
                }
                // 3) 其他单号 → 淘宝 → 拼多多
                val tbCred = creds[Platform.TAOBAO]
                if (tbCred != null) {
                    val code = try {
                        adapters.getValue(Platform.TAOBAO).fetchPickupCode(tbCred, no)
                    } catch (e: Exception) {
                        AppLog.e("Express", "lookup $no: 淘宝 fetchPickupCode 失败", e)
                        null
                    }
                    if (code != null) {
                        addTracked(no, Platform.TAOBAO)
                        _ui.value = _ui.value.copy(searching = false, searchResult = code)
                        return@launch
                    }
                }
                val pddCred = creds[Platform.PDD]
                if (pddCred != null) {
                    val code = try {
                        adapters.getValue(Platform.PDD).fetchPickupCode(pddCred, no)
                    } catch (e: Exception) {
                        AppLog.e("Express", "lookup $no: 拼多多 fetchPickupCode 失败", e)
                        null
                    }
                    if (code != null) {
                        addTracked(no, Platform.PDD)
                        _ui.value = _ui.value.copy(searching = false, searchResult = code)
                        return@launch
                    }
                }
                _ui.value = _ui.value.copy(
                    searching = false,
                    searchNotice = "未查到 $no 的取件码（已查淘宝/拼多多，未登录或查不到）",
                )
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(searching = false, searchNotice = "查询失败：${e.message}")
            }
        }
    }

    /** 单号 + 手机后 4 位验证查询 */
    fun lookupWithSuffix(suffix: String) {
        val no = _ui.value.needSuffixFor ?: return
        val s = suffix.trim()
        if (s.length != 4 || !s.all { it.isDigit() }) {
            _ui.value = _ui.value.copy(searchNotice = "请输入 4 位数字手机尾号")
            return
        }
        val plat = Platform.SF
        val cred = repo.credentials.value[plat] ?: run {
            _ui.value = _ui.value.copy(searchNotice = "请先登录${platformLabel(plat)}")
            return
        }
        _ui.value = _ui.value.copy(searching = true, searchNotice = null)
        viewModelScope.launch {
            try {
                val code = (adapters.getValue(Platform.SF) as SfAdapter)
                    .fetchPickupCodeWithSuffix(cred, no, s)
                if (code != null) addTracked(no, plat)
                _ui.value = if (code != null) {
                    _ui.value.copy(searching = false, searchResult = code, needSuffixFor = null)
                } else {
                    _ui.value.copy(
                        searching = false,
                        searchNotice = "尾号 $s 未查到取件码（尾号错误/已取走/运单号有误）",
                    )
                }
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(searching = false, searchNotice = "查询失败：${e.message}")
            }
        }
    }

    fun dismissSuffix() {
        _ui.value = _ui.value.copy(needSuffixFor = null, searchNotice = null)
    }

    fun clearSearch() {
        _ui.value = _ui.value.copy(
            searchResult = null,
            searchNotice = null,
            needSuffixFor = null,
        )
    }

    fun clearSearchResult() {
        _ui.value = _ui.value.copy(searchResult = null, searchNotice = null)
    }

    // ============ 持久化小工具 ============

    private fun addTracked(no: String, plat: Platform) {
        if (tracked.value[no] == plat) return
        val m = tracked.value + (no to plat)
        tracked.value = m
        saveTracked(m)
    }

    private fun loadTracked(): Map<String, Platform> =
        prefs.getStringSet(KEY_TRACKED, emptySet()).orEmpty().mapNotNull { s ->
            val i = s.lastIndexOf('|')
            if (i <= 0) return@mapNotNull null
            val plat = runCatching { Platform.valueOf(s.substring(i + 1)) }.getOrNull()
                ?: return@mapNotNull null
            s.substring(0, i) to plat
        }.toMap()

    private fun saveTracked(m: Map<String, Platform>) {
        prefs.edit().putStringSet(KEY_TRACKED, m.map { "${it.key}|${it.value.name}" }.toSet()).apply()
    }

    private fun loadPickupChannels(): MutableMap<String, Platform> =
        prefs.getStringSet(KEY_PICKUP_CHANNELS, emptySet()).orEmpty().mapNotNull { s ->
            val i = s.lastIndexOf('|')
            if (i <= 0) return@mapNotNull null
            val plat = runCatching { Platform.valueOf(s.substring(i + 1)) }.getOrNull()
                ?: return@mapNotNull null
            s.substring(0, i) to plat
        }.toMap().toMutableMap()

    private fun savePickupChannels(m: Map<String, Platform>) {
        prefs.edit()
            .putStringSet(KEY_PICKUP_CHANNELS, m.map { "${it.key}|${it.value.name}" }.toSet())
            .apply()
    }

    private fun loadOverrides(): Map<String, Long> =
        prefs.getStringSet(KEY_PICKED_OVERRIDES, emptySet()).orEmpty().mapNotNull { s ->
            val i = s.lastIndexOf('|')
            if (i <= 0) return@mapNotNull null
            val ts = s.substring(i + 1).toLongOrNull() ?: return@mapNotNull null
            s.substring(0, i) to ts
        }.toMap()

    private fun saveOverrides(m: Map<String, Long>) {
        val entries = m.entries.sortedByDescending { it.value }.take(OVERRIDES_MAX)
        prefs.edit()
            .putStringSet(KEY_PICKED_OVERRIDES, entries.map { "${it.key}|${it.value}" }.toSet())
            .apply()
    }

    private fun platformLabel(p: Platform) = p.label

    private companion object {
        const val MAX_PAGES = 3
        const val PAGE_SIZE = 10
        const val PREFS_NAME = "express_tracked"
        const val KEY_TRACKED = "tracked_nos"
        const val KEY_PICKUP_CHANNELS = "pickup_channels"
        const val KEY_PICKED_OVERRIDES = "picked_overrides"

        /** 首页卡片角标（ExpressHomeCard 读取，避免首页创建 ViewModel 触发网络） */
        const val KEY_HOME_WAIT_COUNT = "home_wait_count"
        const val KEY_HOME_UPDATED_AT = "home_updated_at"

        const val DETAIL_CACHE_TTL_TRANSIT = 60_000L
        const val DETAIL_CACHE_TTL_TERMINAL = 24 * 60 * 60 * 1000L
        const val OVERRIDES_MAX = 200

        /** 并行拉取的平台（顺序仅决定合并次序） */
        val PLATFORM_ORDER = listOf(Platform.SF, Platform.TAOBAO, Platform.PDD, Platform.JD)

        /** 无码待取件互补查询顺序：淘宝轻量优先，PDD 限频靠后 */
        val FALLBACK_ORDER = listOf(Platform.TAOBAO, Platform.PDD, Platform.SF, Platform.JD)
        val SF_WAYBILL_REGEX = Regex("^SF\\d{12,15}$")
        val YT_WAYBILL_REGEX = Regex("^YT\\d{13}$")
    }
}
