package com.zzupocket.app.ui.widget

import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.prefs.UiPrefs
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalTime

/**
 * 小组件一次刷新要用到的全部课表数据。
 *
 * 打包成一个结构而不是让几个组件各查一遍库：它们看的是同一批数据，
 * 一次读到内存里，判断口径也不可能出现两边不一致。
 */
data class WidgetScheduleBundle(
    /** 库里到底有没有课表数据（区分"今天没课"和"还没同步过课表"） */
    val hasSchedule: Boolean,
    /** 今天属于第几教学周；假期/学期外为 null */
    val week: Int?,
    /** 明天属于第几教学周：周日跨周时「明日预告」表头要跟明天的课走 */
    val tomorrowWeek: Int? = null,
    /** 今天 / 明天（用日期拼「今天 9.29 周二」这种列头） */
    val todayDate: LocalDate,
    val tomorrowDate: LocalDate,
    /** 今天的课 */
    val today: List<WidgetCourse>,
    /** 明天的课 */
    val tomorrow: List<WidgetCourse>,
    /** 现在几点（当天第几分钟）；22:00 之后顺延到明天时记为 0（明天的课全都还没上） */
    val nowMin: Int,
    /** 下一个上下课时间点（毫秒时间戳），用来定"该变的时候变一次"的闹钟 */
    val nextBoundaryMillis: Long?,
    /**
     * 列头覆盖（「周一 12.01」）：只有 [jumped] 时才有值，其余时候 null = 「今天/明天」。
     */
    val todayHeader: String? = null,
    val tomorrowHeader: String? = null,
    /** 展示窗口是否被顺延到了后面某个有课的日子（此时 nowMin 按 0 算，表头写真实日期） */
    val jumped: Boolean = false,
    /** 「今日课程」组件用的：那天**全部**的课（不按时段过滤） */
    val focusCourses: List<WidgetCourse> = emptyList(),
    /** 「今日课程」左栏上面那行：「今天」/「周一 12.01」 */
    val focusHeader: String = "今天",
    /** 「今日课程」那天的教学周 */
    val focusWeek: Int? = null,
    /** 「今日课程」判定"现在/下一节"用的分钟数 */
    val focusNowMin: Int = 0,
) {
    /** 4×2 课表：左列今天、右列明天（尺寸知道时按换行感知账本裁行，防最后一行被裁字） */
    fun twoDayPlan(
        maxRows: Int,
        columnWidthDp: Int = 0,
        columnHeightDp: Int = 0,
        rowStyle: String = "auto",
    ): WidgetTwoDayPlan =
        WidgetSchedule.twoDayPlan(
            hasSchedule = hasSchedule,
            week = week,
            todayDate = todayDate,
            tomorrowDate = tomorrowDate,
            today = today,
            tomorrow = tomorrow,
            nowMin = nowMin,
            maxRows = maxRows,
            columnWidthDp = columnWidthDp,
            columnHeightDp = columnHeightDp,
            rowStyle = rowStyle,
            todayHeader = todayHeader,
            tomorrowHeader = tomorrowHeader,
        )

    /** 2×2：两行 4×2 同款行样式（本节 + 下一节）；今天没了就顶明天的头两节 */
    fun nextClassPlan(headerStyle: String = WidgetSchedule.HEADER_CLASSIC): WidgetNextClassPlan =
        WidgetSchedule.nextClassPlan(
            hasSchedule = hasSchedule,
            week = week,
            today = today,
            tomorrow = tomorrow,
            nowMin = nowMin,
            tomorrowWeek = tomorrowWeek,
            headerStyle = headerStyle,
            // 顺延过就没有"今天/明日预告"了，表头直接写「周一」
            todayTitle = if (jumped) todayHeader?.substringBefore(' ') else null,
            tomorrowTitle = if (jumped) tomorrowHeader?.substringBefore(' ') else null,
        )

    /** 「今日课程」组件（4×2）：左边这一节 + 进度，右边今天全部 */
    fun focusPlan(selectedIndex: Int = -1): WidgetSchedule.WidgetFocusPlan =
        WidgetSchedule.focusPlan(
            hasSchedule = hasSchedule,
            week = focusWeek,
            courses = focusCourses,
            nowMin = focusNowMin,
            selectedIndex = selectedIndex,
            headerText = focusHeader,
            weekLabelOverride = WidgetSchedule.weekLabel(focusWeek),
        )
}

/**
 * 小组件的取数。
 *
 * 两条铁律（沿用上一版组件的口径，别"顺手优化"掉）：
 *
 *  1. **只读本地数据**（课表在 Room）。
 *     小组件里不打任何网络请求 —— 桌面是系统在后台唤醒我们去画的，在那里发请求
 *     等于让用户莫名其妙地耗电，而且网络一慢组件就白屏。拉数据交给 App 打开时
 *     （`Widgets.refreshAll`）和已有的定时任务，组件只负责把库里已有的东西画出来。
 *  2. 判"第几周、今天有哪些课"全部走 [com.zzupocket.app.data.repo.ScheduleRepository]，
 *     也就是和 App 课表页同一套口径（优先按真实日期匹配，学校调休自动正确）。
 */
object WidgetData {

    /** 读一次界面偏好（主题、深浅色、课程配色、房间名） */
    suspend fun prefs(): UiPrefs = runCatching { AppGraph.uiPrefsStore.flow.first() }
        .getOrDefault(UiPrefs())

    suspend fun loadSchedule(): WidgetScheduleBundle {
        val repo = AppGraph.scheduleRepository
        val prefsStore = AppGraph.uiPrefsStore
        val prefs = prefs()
        val today = LocalDate.now()
        val realNowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val nowMillis = System.currentTimeMillis()

        // ① 2026-11-28 用户口径：2×2 与 4×2 **不再按上午/下午/晚上分段**，整天的课一起显示。
        //    之前按时段过滤，晚上打开桌面就只剩"晚上那几节"，看着像课表缺了一大半。
        // ② 22:00 之后当天已经上完，整块顺延到明天，表头写真实日期而不是"今天"。
        val shiftDays = if (WidgetSchedule.WidgetSlot.rollsOver(realNowMin)) 1L else 0L
        val planNowMin = if (shiftDays > 0) 0 else realNowMin
        val baseDay = today.plusDays(shiftDays)

        // 与今日页统一口径（没有学期行也照样能取到课）
        val hasSchedule = com.zzupocket.app.data.repo.TodayTimetable
            .hasAnySchedule(repo, prefsStore)
        val periods = repo.periods()

        /** 某天的全部课（整天，不按时段过滤） */
        suspend fun dayCourses(date: LocalDate): List<WidgetCourse> =
            com.zzupocket.app.data.repo.TodayTimetable
                .sessionsOn(repo, prefsStore, date)
                .mapNotNull {
                    WidgetSchedule.toCourse(
                        it,
                        periods,
                        timeAsPeriod = prefs.widgetTimeAsPeriod,
                        hidePlace = !prefs.widgetShowPlace,
                        hideTime = !prefs.widgetShowTime,
                    )
                }
                .sortedBy { it.startMin }

        var day0 = baseDay
        var day1 = day0.plusDays(1)
        // ④ 会把 allToday 换成顺延那天的课，「今日课程」要的是**基准那天**的，先存一份
        val baseCourses = dayCourses(day0)
        var allToday = baseCourses
        var allTomorrow = dayCourses(day1)

        var jumped = false
        var todayHeader: String? = if (shiftDays > 0) WidgetSchedule.dayHeader(day0) else null
        var tomorrowHeader: String? = if (shiftDays > 0) WidgetSchedule.dayHeader(day1) else null
        var planNow = planNowMin

        // ③ 日期兜底（2026-11-28 用户报的那一版）：周六 19:35 打开桌面，今天和明天都没课 ——
        //    两个组件就都写着「无课程」，看着像坏了。实际的下一节课在周一。
        //    所以这里往后找第一个**整天都有课**的日子，把窗口顺延过去，
        //    列头改成真实日期（「周一 12.01」），不再假装是"今天"。
        if (allToday.isEmpty() && allTomorrow.isEmpty()) {
            for (offset in 2L..8L) {
                val candidate = day0.plusDays(offset)
                val courses = dayCourses(candidate)
                if (courses.isEmpty()) continue
                day0 = candidate
                day1 = candidate.plusDays(1)
                allToday = courses
                allTomorrow = dayCourses(day1)
                todayHeader = WidgetSchedule.dayHeader(day0)
                tomorrowHeader = WidgetSchedule.dayHeader(day1)
                // 顺延过去的那些课全都在未来，不能拿"现在几点"去判早退/已下课
                planNow = 0
                jumped = true
                break
            }
        }

        val todayCourses = allToday
        val tomorrowCourses = allTomorrow

        val week = com.zzupocket.app.data.repo.TodayTimetable.currentWeekAt(repo, prefsStore, day0)
        val tomorrowWeek = com.zzupocket.app.data.repo.TodayTimetable.currentWeekAt(repo, prefsStore, day1)

        // ⑤ 「今日课程」组件：要的是"这天有什么"，所以**不按时段过滤**；
        //    今天整天都没课时同样顺延到下一个有课的日子（周末打开不能是一片空白）。
        //    注意基准日不等于"今天"：22:00 之后 baseDay 已经是明天了，表头要写真实日期。
        var focusDay = baseDay
        var focusCourses = baseCourses
        var focusHeader = if (shiftDays > 0) WidgetSchedule.dayHeader(baseDay) else "今天"
        if (jumped) {
            // 日期已经顺延过（周六晚 → 周一），左栏跟着顺延那天走，别写"今天"
            focusDay = day0
            focusCourses = allToday
            focusHeader = WidgetSchedule.dayHeader(day0)
        } else if (focusCourses.isEmpty()) {
            for (offset in 1L..8L) {
                val candidate = focusDay.plusDays(offset)
                val courses = dayCourses(candidate)
                if (courses.isEmpty()) continue
                focusDay = candidate
                focusCourses = courses
                focusHeader = WidgetSchedule.dayHeader(candidate)
                break
            }
        }

        return WidgetScheduleBundle(
            hasSchedule = hasSchedule,
            week = week,
            tomorrowWeek = tomorrowWeek,
            todayDate = day0,
            tomorrowDate = day1,
            today = todayCourses,
            tomorrow = tomorrowCourses,
            nowMin = planNow,
            // 顺延到明天时"下一个上下课时间点"在十几小时之后，交给系统的 30 分钟刷新即可
            nextBoundaryMillis = if (shiftDays > 0 || jumped) {
                null
            } else {
                WidgetSchedule.nextBoundaryMillis(todayCourses, planNowMin, nowMillis)
            },
            todayHeader = todayHeader,
            tomorrowHeader = tomorrowHeader,
            jumped = jumped,
            focusCourses = focusCourses,
            focusHeader = focusHeader,
            focusWeek = com.zzupocket.app.data.repo.TodayTimetable
                .currentWeekAt(repo, prefsStore, focusDay),
            focusNowMin = if (focusDay == day0) planNow else if (focusDay == baseDay) planNowMin else 0,
        )
    }

    /** 「周课表」组件要用的数据：本周每天一列（周一..周日），只读本地 */
    data class WidgetWeekBundle(
        /** 库里到底有没有课表数据（区分"假期"和"还没同步过"） */
        val hasSchedule: Boolean,
        /** 本周是第几教学周；假期/学期外为 null */
        val week: Int?,
        /** 周一..周日（1..7）各自的课（已按节次排序） */
        val coursesByDay: Map<Int, List<WidgetCourse>>,
        /** 今天（决定"今"列头与高亮） */
        val today: LocalDate,
        /** 周末明细条开关（小组件设置页） */
        val showWeekendStrip: Boolean = true,
    ) {
        fun weekPlan(): WidgetSchedule.WidgetWeekPlan = WidgetSchedule.weekPlan(
            hasSchedule = hasSchedule,
            week = week,
            coursesByDay = coursesByDay,
            today = today,
            showWeekendStrip = showWeekendStrip,
        )
    }

    /**
     * 「周课表」组件要用的数据。
     *
     * ⚠️ 七天各查一次库——**只读本地**（组件铁律不变），courseSessionDao 有内存外的主键索引，
     * 7 次 bySemester 全量扫描的代价在桌面刷新场景可以忽略（几十毫秒级）。
     * 周一取自今天的 ISO 周（`previousOrSame(MONDAY)`，与教务 weekday 1..7 口径一致）。
     */
    suspend fun loadWeekSchedule(): WidgetWeekBundle {
        val repo = AppGraph.scheduleRepository
        val prefsStore = AppGraph.uiPrefsStore
        val prefs = prefs()
        val today = LocalDate.now()
        val monday = today.minusDays(((today.dayOfWeek.value + 6) % 7).toLong())
        val hasSchedule = com.zzupocket.app.data.repo.TodayTimetable
            .hasAnySchedule(repo, prefsStore)
        val periods = repo.periods()
        val coursesByDay = (1..7).associateWith { day ->
            val date = monday.plusDays((day - 1).toLong())
            com.zzupocket.app.data.repo.TodayTimetable
                .sessionsOn(repo, prefsStore, date)
                .mapNotNull {
                    WidgetSchedule.toCourse(
                        it,
                        periods,
                        timeAsPeriod = prefs.widgetTimeAsPeriod,
                        // 周课表格子里的地点/时刻有独立开关
                        hidePlace = !prefs.widgetWeekShowPlace,
                        hideTime = !prefs.widgetWeekShowTime,
                    )
                }
                .sortedBy { it.startUnit }
        }
        return WidgetWeekBundle(
            hasSchedule = hasSchedule,
            week = com.zzupocket.app.data.repo.TodayTimetable.currentWeekAt(repo, prefsStore, today),
            coursesByDay = coursesByDay,
            today = today,
            showWeekendStrip = prefs.widgetWeekendStrip,
        )
    }
}
