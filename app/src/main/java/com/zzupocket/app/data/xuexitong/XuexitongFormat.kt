package com.zzupocket.app.data.xuexitong

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 学习通通知的**纯函数**解析层：HTML 清洗、分类、截止时间、时间解析。
 *
 * 全部无状态、不碰网络与 Android API —— 平台一改版就能拿真实样本离线回归，
 * 不用开 App 试。列表接口的 `content` 是带 `<p>` `<br>` 的富文本，必须先清洗，
 * 否则界面上会出现可见标签。
 */
object XuexitongFormat {

    private val ZONE: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun fmt(pattern: String) = SimpleDateFormat(pattern, Locale.CHINA).apply {
        timeZone = ZONE
    }

    // ------------------------------------------------------------------ 清洗

    private val BRLike = Regex("(?i)<br\\s*/?>")
    private val BlockEnd = Regex("(?i)</(p|div|li|tr|h[1-6])\\s*>")
    private val ScriptOrStyle = Regex("(?i)<(script|style)[\\s\\S]*?</\\1>")
    private val AnyTag = Regex("<[^>]+>")
    private val BlankLines = Regex("\\n{3,}")

    /** 富文本 → 纯文本。保留换行语义，去掉标签、脚本与常见实体。 */
    fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(BRLike, "\n")
            .replace(BlockEnd, "\n")
            .replace(ScriptOrStyle, " ")
            .replace(AnyTag, " ")
        text = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(Regex("&#(\\d+);")) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
        return text.lines()
            .joinToString("\n") { it.trim() }
            .replace(BlankLines, "\n\n")
            .trim()
    }

    // ------------------------------------------------------------------ 分类

    private val SigninRe = Regex("签到|手势签到|位置签到|签到码|扫码签到")
    private val HomeworkRe = Regex("作业|测验|测试|实验报告|提交|截止|习题|考试|小组任务")
    private val AnnouncementRe = Regex("公告|通知|调课|停课|补课|讲座|活动|课程安排|课件|资料|附件|安装方法|学习资料")

    /**
     * 按关键词给通知分类。顺序有意义：签到最具体，先判；作业次之；
     * 公告词最泛（"通知"二字几乎每条都有），放最后兜底。
     */
    fun classify(title: String, content: String): NoticeCategory {
        val text = "$title\n$content"
        return when {
            SigninRe.containsMatchIn(text) -> NoticeCategory.SIGNIN
            HomeworkRe.containsMatchIn(text) -> NoticeCategory.HOMEWORK
            AnnouncementRe.containsMatchIn(text) -> NoticeCategory.ANNOUNCEMENT
            else -> NoticeCategory.OTHER
        }
    }

    // ------------------------------------------------------------ 截止时间

    /** 「截止时间：10月30日 23:59」这类原文，取第一个命中；越靠前的模式越可信 */
    private val DeadlinePatterns = listOf(
        Regex("""(?:截止|结束)时间[：:\s]*([^，。；;\n]{1,28})"""),
        Regex("""截止(?:时间|日期)?[：:\s]*([^，。；;\n]{1,28})"""),
        Regex("""(?:请)?于\s*([^，。；;\n]{1,24}?)\s*(?:前|之前)"""),
        Regex("""([本今明后]?周[一二三四五六日天]\s*(?:\d{1,2}[:：]\d{2})?)"""),
        Regex("""(\d{1,2}月\d{1,2}日(?:\s*\d{1,2}[:：]\d{2})?)"""),
    )

    fun extractDeadline(title: String, content: String): String? {
        val text = "$title\n$content"
        for (pattern in DeadlinePatterns) {
            val raw = pattern.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val cleaned = raw.trim(' ', '：', ':', '，', ',', '。', '；', ';')
            if (cleaned.isNotBlank()) return cleaned.take(28)
        }
        return null
    }

    // -------------------------------------------------------------- 时间解析

    private val FullFormats = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm",
        "yyyy-MM-dd",
        "yyyy/MM/dd",
    )

    /** 缺年份的写法：通知里大量出现「10-30 23:59」「10月30日」，补当年再判断跨年 */
    private val ShortFormats = listOf(
        "MM-dd HH:mm",
        "MM/dd HH:mm",
        "M月d日 HH:mm",
        "MM-dd",
        "MM/dd",
        "M月d日",
    )

    /**
     * 服务端时间文本 → 毫秒；解析不出来返回 0（界面显示"时间未知"，
     * 而不是 1970 年那种离谱值）。
     */
    fun parseTime(raw: String, now: Long = System.currentTimeMillis()): Long {
        val text = raw.trim()
        if (text.isBlank()) return 0L

        // SimpleDateFormat 解析失败是抛异常（不是返回 null），必须 runCatching 逐个试
        for (pattern in FullFormats) {
            val parsed = runCatching { fmt(pattern).parse(text) }.getOrNull() ?: continue
            return parsed.time
        }

        // 缺年份的写法（「10-30 23:59」「10月30日」）：先补今年，若落到一个多月以后，
        // 说明其实是去年的通知（跨年时通知仍在列表里）。
        val year = Calendar.getInstance(ZONE).apply { timeInMillis = now }.get(Calendar.YEAR)
        val normalized = text.replace("月", "-").replace("日", "").trim()
        val thirtyDays = 30L * 24 * 3600 * 1000
        for (pattern in ShortFormats) {
            val parsed = runCatching { fmt("yyyy-$pattern").parse("$year-$normalized") }.getOrNull()
                ?: continue
            return if (parsed.time > now + thirtyDays) {
                Calendar.getInstance(ZONE).apply {
                    timeInMillis = parsed.time
                    add(Calendar.YEAR, -1)
                }.timeInMillis
            } else {
                parsed.time
            }
        }
        return 0L
    }

    // ------------------------------------------------------------------ 文案

    /** 「作业: xxx」「【作业】xxx」→ 去掉前缀，省 3~4 个字的横向空间 */
    private val BracketPrefix = Regex("""^\s*[\[【]\s*(作业|签到|公告|通知|测验|考试)\s*[\]】]\s*[:：]?\s*""")
    private val ColonPrefix = Regex("""^\s*(作业|签到|公告|通知|测验|考试)\s*[:：]\s*""")

    fun cleanTitle(title: String, category: NoticeCategory): String {
        val text = title.trim()
        if (text.isEmpty()) return ""
        val stripped = text
            .replaceFirst(BracketPrefix, "")
            .replaceFirst(ColonPrefix, "")
            .trim()
        return stripped.ifBlank { text }
    }

    /** 系统账号：作业/签到通知是它们发的，不是老师本人，不该加「老师」二字 */
    private val SystemSenders = setOf("学习通知", "系统通知", "超星", "学习通", "通知中心", "教务通知")

    fun senderLabel(raw: String): String {
        val name = raw.trim()
        if (name.isEmpty()) return ""
        if (name in SystemSenders) return ""
        if (name.any { it.isDigit() }) return ""
        if (name.endsWith("老师") || name.endsWith("助教") || name.endsWith("管理员")) return name
        return if (name.length <= 6) "${name}老师" else ""
    }

    private val StartRe = Regex("""^\s*开始时间\s*[:：]\s*(.+)$""")
    private val EndRe = Regex("""^\s*结束时间\s*[:：]\s*(.+)$""")
    private val CourseRe = Regex("""^课程名称\s*[:：]""")
    private val JobRe = Regex("""^作业名称\s*[:：]\s*(.+)$""")
    private val Spaces = Regex("\\s")

    /**
     * 正文精简。
     *
     * - 「课程名称：xxx」整行丢弃 —— 类型标签与标题已经承担了这个信息；
     * - 「作业名称：xxx」在标题已含该名、或与附件名相同时丢弃（重复）；
     * - 「开始时间：A」+「结束时间：B」两行合并成 `A → B` 一行（实测两行各占一行的
     *   高度，合并后卡片能矮一截）。
     */
    fun cleanContent(content: String, title: String = "", attachmentName: String = ""): String {
        if (content.isBlank()) return ""
        val titleKey = title.replace(Spaces, "")
        val attachKey = attachmentName.replace(Spaces, "")

        var start = ""
        var end = ""
        val kept = ArrayList<String>()
        for (rawLine in content.lines()) {
            val line = rawLine.trim()
            if (CourseRe.containsMatchIn(line)) continue

            val job = JobRe.find(line)
            if (job != null) {
                val name = job.groupValues[1].replace(Spaces, "")
                val duplicated = name.isNotBlank() &&
                    (titleKey.contains(name) || (attachKey.isNotBlank() && attachKey == name))
                if (!duplicated) kept.add(line)
                continue
            }

            val s = StartRe.find(line)
            if (s != null) {
                start = s.groupValues[1].trim()
                continue
            }
            val e = EndRe.find(line)
            if (e != null) {
                end = e.groupValues[1].trim()
                continue
            }
            kept.add(line)
        }

        val head = when {
            start.isNotBlank() && end.isNotBlank() -> listOf("$start → $end")
            start.isNotBlank() -> listOf(start)
            end.isNotBlank() -> listOf(end)
            else -> emptyList()
        }
        return (head + kept)
            .joinToString("\n")
            .replace(BlankLines, "\n\n")
            .trim()
    }

    /** 卡片右上角的时间：一小时内写「x分钟前」，跨天写「昨天」，更早写月日 */
    fun shortTime(millis: Long, now: Long = System.currentTimeMillis()): String {
        if (millis <= 0L) return ""
        val diff = (now - millis).coerceAtLeast(0L)
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour
        return when {
            diff < minute -> "刚刚"
            diff < hour -> "${diff / minute}分钟前"
            diff < day -> "${diff / hour}小时前"
            diff < 2 * day -> "昨天"
            diff < 7 * day -> "${diff / day}天前"
            else -> fmt("M月d日").format(Date(millis))
        }
    }
}
