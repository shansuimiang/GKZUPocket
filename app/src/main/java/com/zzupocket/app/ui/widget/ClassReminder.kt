package com.zzupocket.app.ui.widget

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zzupocket.app.data.repo.TodayTimetable
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.ui.nav.AppRoutes
import com.zzupocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「上课提醒」：每节课**上课前 N 分钟**发一条通知，通知栏里写着课程名和教室。
 *
 * 为什么用闹钟而不是 WorkManager / 前台轮询：
 *  · 提醒必须准到分钟（用户要的是"提前 15 分钟"），WorkManager 的周期任务最小 15 分钟还会漂；
 *  · 一节课只需要一个点，`setExactAndAllowWhileIdle` 一次就够，不必常驻。
 *
 * 为什么只定**下一个**提醒而不是把所有课都排进去：
 *  · 课表会同步、会改课，排一周的闹钟迟早和真实课表对不上；
 *  · 每次触发后重新算下一个，永远以数据库当前状态为准 —— 这也让"改课表后不用重启就生效"。
 *
 * 权限：
 *  · Android 12+ 的 `SCHEDULE_EXACT_ALARM` 没授予时退回 `setAndAllowWhileIdle`（可能晚几分钟，
 *    但不会崩，也不会弹权限页）；
 *  · Android 13+ 的 `POST_NOTIFICATIONS` 没授予时静默跳过发通知（提醒开关还在，用户去开权限即可）。
 */
object ClassReminder {

    const val ACTION_CLASS_REMIND = "com.zzupocket.app.action.CLASS_REMIND"

    /** 通知渠道 id（IMPORTANCE_HIGH：要能响一声 + 横幅） */
    const val CHANNEL_ID = "class_reminder"

    private const val CHANNEL_NAME = "上课提醒"
    private const val REQUEST_REMIND = 7_001
    private const val NOTIFICATION_ID = 7_001
    private const val TAG = "ClassReminder"

    /** 往后找多少天。放假一周内也能找到下一节课，够用且不会把库读太狠 */
    private const val LOOKAHEAD_DAYS = 14

    /** 找到的下一节课 */
    private data class NextReminder(
        val name: String,
        val place: String,
        val timeText: String,
        val triggerAtMillis: Long,
        val leadMin: Int,
    )

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            description = "上课前提醒课程与教室"
            enableVibration(true)
        }
        runCatching { mgr.createNotificationChannel(channel) }
    }

    /**
     * 按当前课表重新排「下一个」提醒。
     *
     * 关掉开关、没有课、或者下一节课已经过点了都没关系：这里会先把旧闹钟撤销，
     * 所以"关掉提醒"立刻生效，不会留下一个还响的闹钟。
     */
    suspend fun arm(context: Context) {
        val appContext = context.applicationContext
        val prefs = runCatching { WidgetData.prefs() }.getOrNull() ?: return
        cancel(appContext)
        if (!prefs.classReminderEnabled) return

        val next = runCatching { nextReminder(prefs) }.getOrNull() ?: return
        ensureChannel(appContext)

        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = remindIntent(appContext, next)
        runCatching {
            if (canScheduleExact(am)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAtMillis, pi)
            } else {
                // 没有精确闹钟权限：晚几分钟也能接受，别为一条提醒把用户拽去系统设置
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAtMillis, pi)
            }
        }.onFailure { Log.w(TAG, "排上课提醒失败", it) }
    }

    /** 撤销已排的提醒（关开关、退出登录、组件被删时用） */
    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(remindIntent(appContext, null)) }
    }

    /** 发通知。放在这里而不是接收者里，方便自检页/调试直接调 */
    fun notify(context: Context, name: String, place: String, timeText: String, leadMin: Int) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val body = if (place.isBlank()) timeText else "$timeText · $place"
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.zzupocket.app.R.drawable.ic_stat_class)
            .setContentTitle(if (name.isBlank()) "该上课了" else name)
            .setContentText(body)
            .setSubText(if (leadMin > 0) "还有 $leadMin 分钟上课" else "现在上课")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(Widgets.openApp(context, AppRoutes.SCHEDULE))
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        }.onFailure { Log.w(TAG, "发上课提醒失败", it) }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun canScheduleExact(am: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

    /** 从现在起往后找第一节「还没到提醒时刻」的课 */
    private suspend fun nextReminder(prefs: UiPrefs): NextReminder? {
        val repo = AppGraph.scheduleRepository
        val prefsStore = AppGraph.uiPrefsStore
        val periods = runCatching { repo.periods() }.getOrDefault(emptyList())
        val lead = prefs.classReminderLeadMin.coerceIn(1, 120)
        val now = System.currentTimeMillis()
        // 只认"提醒时刻还在未来"的课；留 5 秒余量，避免刚好踩点排一个立刻响的闹钟
        val earliest = now + 5_000L
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()

        for (offset in 0..LOOKAHEAD_DAYS) {
            val date = today.plusDays(offset.toLong())
            val courses = runCatching { TodayTimetable.sessionsOn(repo, prefsStore, date) }
                .getOrDefault(emptyList())
                .mapNotNull { WidgetSchedule.toCourse(it, periods) }
                .sortedBy { it.startMin }
            for (course in courses) {
                val startMillis = date.atTime(course.startMin / 60, course.startMin % 60)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
                val trigger = startMillis - lead * 60_000L
                if (trigger < earliest) continue
                // 已经下课的节次不提醒（数据脏的时候兜一下）
                if (offset == 0 && course.endMin <= LocalTime.now().let { it.hour * 60 + it.minute }) continue
                return NextReminder(
                    name = course.name,
                    place = course.place,
                    timeText = course.timeText,
                    triggerAtMillis = trigger,
                    leadMin = lead,
                )
            }
        }
        return null
    }

    private fun remindIntent(context: Context, next: NextReminder?): PendingIntent {
        val intent = Intent(context, ClassReminderReceiver::class.java).setAction(ACTION_CLASS_REMIND)
        if (next != null) {
            intent.putExtra(EXTRA_NAME, next.name)
            intent.putExtra(EXTRA_PLACE, next.place)
            intent.putExtra(EXTRA_TIME, next.timeText)
            intent.putExtra(EXTRA_LEAD, next.leadMin)
        }
        // requestCode 固定：同一时刻只该有一个待发的上课提醒，后建的覆盖先建的
        return PendingIntent.getBroadcast(
            context,
            REQUEST_REMIND,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val EXTRA_NAME = "class_name"
    private const val EXTRA_PLACE = "class_place"
    private const val EXTRA_TIME = "class_time"
    private const val EXTRA_LEAD = "class_lead"
}

/**
 * 上课提醒的接收者。
 *
 * 三个入口共用：闹钟到点（[ClassReminder.ACTION_CLASS_REMIND]）、开机（BOOT_COMPLETED）、
 * 覆盖安装（MY_PACKAGE_REPLACED）。后两个只是"把闹钟重新排上"——系统清理闹钟后，
 * 不重排就等于用户关掉了提醒，而用户并没有关。
 *
 * 用 `goAsync()` 是因为 `onReceive` 一返回进程随时可能被回收，而重排要读一次 Room。
 */
class ClassReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (action) {
                    ClassReminder.ACTION_CLASS_REMIND -> {
                        ClassReminder.notify(
                            context = context,
                            name = intent.getStringExtra("class_name").orEmpty(),
                            place = intent.getStringExtra("class_place").orEmpty(),
                            timeText = intent.getStringExtra("class_time").orEmpty(),
                            leadMin = intent.getIntExtra("class_lead", 15),
                        )
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                    -> Unit  // 下面统一 arm 一次
                }
                // 无论哪条路径都重排下一个：触发过的那节已经过去了，必须往后挪
                ClassReminder.arm(context)
            } catch (t: Throwable) {
                Log.w("ClassReminderReceiver", "处理上课提醒失败", t)
            } finally {
                pending.finish()
            }
        }
    }
}
