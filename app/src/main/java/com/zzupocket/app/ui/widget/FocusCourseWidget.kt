package com.zzupocket.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.zzupocket.app.R
import com.zzupocket.app.data.prefs.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 「今日课程」桌面组件（4×2）。
 *
 * ```
 * ┌──────────────────────────────┬─────────────────────────┐
 * │ (正在上课)            第 13 周│ 今日课程           2 节 │
 * │ 大学英语高级…                │ 08:20 大学英语高…       │
 * │ 第二公共教学C317             │ 14:00 马克思主义…       │
 * │                              │                         │
 * │ 还剩 9 分钟                  │                         │
 * │ ▬▬▬▬▬▬▬▬▬▬▬▬▭▭▭▭▭▭▭▭▭▭▭▭▭▭ │                         │
 * └──────────────────────────────┴─────────────────────────┘
 * ```
 *
 * ## 交互：点一下切课
 * 整块的可点区域绑的是**发给我自己的广播**（[ACTION_CYCLE]），不是打开 App：
 * 桌面上下一次课想知道"再后面那节是什么"是很自然的动作，为这个动作跳进 App
 * 反而打断人。每点一次把该组件的选中下标 +1，绕回第 0 节。
 *
 * 选中下标按 appWidgetId 存在独立的 SharedPreferences 里（不能进 DataStore：
 * 组件渲染发生在系统广播里，走 DataStore 要起协程 + 首次读盘更慢，而这里只需要一个 int）。
 *
 * ## 数据
 * 一律来自 [WidgetScheduleBundle.focusCourses]（当天**全部**的课，不按时段过滤），
 * 判断全在纯函数 [WidgetSchedule.focusPlan] 里（有单测），这里只负责画。
 */
class FocusCourseWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        refresh(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        refresh(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { FocusWidgetState.clear(context, it) }
    }

    override fun onDisabled(context: Context) {
        Widgets.onProviderDisabled(context, FocusCourseWidget::class.java)
    }

    /** 点组件 → 换一节，然后把**这一个**组件重画（不动别人） */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CYCLE) {
            val id = intent.getIntExtra(EXTRA_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                FocusWidgetState.cycle(context, id)
                val pending = goAsync()
                CoroutineScope(Dispatchers.Default).launch {
                    try {
                        val mgr = AppWidgetManager.getInstance(context.applicationContext)
                            ?: return@launch
                        val schedule = runCatching { WidgetData.loadSchedule() }.getOrNull()
                            ?: return@launch
                        render(context.applicationContext, mgr, intArrayOf(id), schedule, WidgetData.prefs())
                    } catch (t: Throwable) {
                        Log.w(TAG, "切换课程后重画失败", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    private fun refresh(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val ctx = context.applicationContext
                val schedule = WidgetData.loadSchedule()
                render(ctx, mgr, ids, schedule, WidgetData.prefs())
                Widgets.scheduleNextBoundary(ctx, schedule.nextBoundaryMillis)
            } catch (t: Throwable) {
                Log.w(TAG, "刷新「今日课程」失败", t)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {

        private const val TAG = "FocusCourseWidget"

        /** 点一下换一节（只发给自家 receiver，不对外导出） */
        const val ACTION_CYCLE = "com.zzupocket.app.action.FOCUS_WIDGET_CYCLE"
        private const val EXTRA_APP_WIDGET_ID = "appWidgetId"

        /** 4×2 卡片内边距（XML 里 12dp）+ 中间竖线两侧各 10dp，算左栏可用宽时要扣掉 */
        private const val CARD_PAD_DP = 12
        private const val DIVIDER_BLOCK_DP = 21

        fun render(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray,
            schedule: WidgetScheduleBundle,
            prefs: UiPrefs,
        ) {
            val colors = WidgetStyle.colors(context, prefs)
            val dark = WidgetStyle.isDark(context, prefs)
            ids.forEach { id ->
                val (widthDp, heightDp) = Widgets.sizeDp(mgr, id)
                val plan = schedule.focusPlan(FocusWidgetState.index(context, id))
                val rv = build(context, id, plan, colors, dark, widthDp, heightDp)
                runCatching { mgr.updateAppWidget(id, rv) }
            }
        }

        private fun build(
            context: Context,
            appWidgetId: Int,
            plan: WidgetSchedule.WidgetFocusPlan,
            colors: WidgetColors,
            dark: Boolean,
            widthDp: Int,
            heightDp: Int,
        ): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_focus_card)
            WidgetStyle.paintBackground(rv, R.id.focus_card, colors)
            rv.setOnClickPendingIntent(R.id.widget_root, cycleIntent(context, appWidgetId))

            // 整块状态（假期 / 还没同步过课表）：内容区全部让位给居中一句话
            rv.setViewVisibility(R.id.focus_card, if (plan.hasOverlay) View.GONE else View.VISIBLE)
            rv.setViewVisibility(R.id.focus_overlay, if (plan.hasOverlay) View.VISIBLE else View.GONE)
            if (plan.hasOverlay) {
                rv.setTextViewText(R.id.focus_overlay_title, plan.overlayTitle)
                rv.setTextColor(R.id.focus_overlay_title, colors.text)
                rv.setTextViewText(R.id.focus_overlay_message, plan.overlayMessage)
                rv.setTextColor(R.id.focus_overlay_message, colors.dim)
                return rv
            }

            // ── 左栏：胶囊 / 课名 / 地点 / 剩余时间 / 进度条 ──
            rv.setTextViewText(R.id.focus_chip, plan.chipText)
            rv.setTextColor(R.id.focus_chip, if (plan.chipActive) WidgetStyle.textOn(colors.accent) else colors.accent)
            WidgetStyle.tint(
                rv,
                R.id.focus_chip,
                if (plan.chipActive) colors.accent else WidgetStyle.withAlpha(colors.accent, 0.16f),
            )

            rv.setTextViewText(R.id.focus_week, plan.weekText)
            rv.setTextColor(R.id.focus_week, colors.hint)

            rv.setTextViewText(R.id.focus_name, plan.courseName)
            rv.setTextColor(R.id.focus_name, colors.text)

            rv.setTextViewText(R.id.focus_place, plan.place)
            rv.setTextColor(R.id.focus_place, colors.dim)
            rv.setViewVisibility(R.id.focus_place, if (plan.place.isBlank()) View.GONE else View.VISIBLE)

            rv.setTextViewText(R.id.focus_remain, plan.remainText)
            rv.setTextColor(R.id.focus_remain, colors.dim)

            // 进度条：槽是浅一档的文字色（压到 18% 才不抢眼），已上掉那段是主色。
            // 宽度用 setViewLayoutWidth（API 31+，minSdk 31 正好）——RemoteViews 里没法用 layout_weight。
            rv.setFloat(R.id.focus_bar_bg, "setAlpha", 0.18f)
            WidgetStyle.tint(rv, R.id.focus_bar_fill, colors.accent)
            val leftWidthDp = (((widthDp - CARD_PAD_DP * 2 - DIVIDER_BLOCK_DP) * 46) / 100).coerceAtLeast(24)
            val fillDp = leftWidthDp * plan.progressPercent.coerceIn(0, 100) / 100f
            val fillPx = (fillDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(0)
            rv.setViewLayoutWidth(R.id.focus_bar_fill, fillPx.toFloat(), TypedValue.COMPLEX_UNIT_PX)

            // ── 右栏：那天全部课程的时刻列表 ──
            rv.setTextViewText(R.id.focus_header, plan.headerText)
            rv.setTextColor(R.id.focus_header, colors.text)
            rv.setTextViewText(R.id.focus_count, plan.countText)
            rv.setTextColor(R.id.focus_count, colors.hint)

            rv.removeAllViews(R.id.focus_rows)
            if (plan.rows.isEmpty()) {
                rv.setViewVisibility(R.id.focus_rows, View.GONE)
                rv.setViewVisibility(R.id.focus_empty, View.VISIBLE)
                rv.setTextViewText(R.id.focus_empty, plan.emptyText)
                rv.setTextColor(R.id.focus_empty, colors.hint)
            } else {
                rv.setViewVisibility(R.id.focus_rows, View.VISIBLE)
                rv.setViewVisibility(R.id.focus_empty, View.GONE)
                plan.rows.take(rowBudget(heightDp)).forEach { row ->
                    val item = RemoteViews(context.packageName, R.layout.widget_focus_row)
                    item.setTextViewText(R.id.focus_row_time, row.timeText)
                    item.setTextColor(R.id.focus_row_time, colors.hint)
                    item.setTextViewText(R.id.focus_row_name, row.name)
                    // 正在看的那一节用主色，其余用正文色 —— 参照样式里也是"当前那行亮一点"
                    item.setTextColor(R.id.focus_row_name, if (row.isNow) colors.accent else colors.text)
                    rv.addView(R.id.focus_rows, item)
                }
            }
            return rv
        }

        /**
         * 右栏能放几行：卡片内边距 + 标题行 + 每行 22dp（10.5dp 字 + 上下各 3dp 呼吸）。
         * 拿不到高度（0）时给 3 行，宁少不多 —— 多画的行会被画布裁掉。
         */
        private fun rowBudget(heightDp: Int): Int {
            if (heightDp <= 0) return 3
            val usable = heightDp - CARD_PAD_DP * 2 - 22
            return (usable / 22).coerceIn(1, 5)
        }

        private fun cycleIntent(context: Context, appWidgetId: Int): PendingIntent {
            val intent = Intent(context, FocusCourseWidget::class.java).apply {
                action = ACTION_CYCLE
                putExtra(EXTRA_APP_WIDGET_ID, appWidgetId)
            }
            // requestCode 用 appWidgetId：两个实例的 PendingIntent 不能互相覆盖
            return PendingIntent.getBroadcast(
                context,
                appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * 「今日课程」每个实例当前在看第几节。
 *
 * 单独一个 SharedPreferences（不进 DataStore）：读写都发生在系统广播回调里，
 * 一个 int 用不着为此起协程、读整份偏好。
 */
internal object FocusWidgetState {

    private const val FILE = "widget_focus_state"
    private const val KEY_PREFIX = "focus_index_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun index(context: Context, appWidgetId: Int): Int =
        prefs(context).getInt(KEY_PREFIX + appWidgetId, -1)

    /** 点一下换到下一节；负数（"跟随现在"）之后从第 0 节开始 */
    fun cycle(context: Context, appWidgetId: Int): Int {
        val next = index(context, appWidgetId) + 1
        prefs(context).edit().putInt(KEY_PREFIX + appWidgetId, next).apply()
        return next
    }

    fun clear(context: Context, appWidgetId: Int) {
        prefs(context).edit().remove(KEY_PREFIX + appWidgetId).apply()
    }
}
