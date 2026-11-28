package com.zzupocket.app.data.gdkm

/**
 * 正方教务（jsxsd）课表页 `xskb_list.do` 的 HTML 解析。
 *
 * 页面结构（正方 2019 版起的通用结构）：
 *
 * ```
 * <table id="kbtable">
 *   <tr><td>节次/星期</td><th>星期一</th><th>星期二</th> … <th>星期日</th></tr>
 *   <tr>
 *     <td>第1-2节<br>08:00-09:40</td>
 *     <td><div class="kbcontent1">高等数学<br>张三<br>1-16周<br>实训楼A-101</div></td>
 *     …
 *   </tr>
 *   …
 * </table>
 * ```
 *
 * 解析策略（**刻意宽松**，因为各校模板细节不一样、也拿不到真实页面样本）：
 *
 *  1. 优先找 `id="kbtable"` 那张表，找不到就挑 `<tr>` 最多的一张表；
 *  2. 每行第一格是「节次」，从中读「第a-b节」或时间区间；读不出来就按行序号推（第 n 行 → 2n-1, 2n 节）；
 *  3. 一行里第 j 格（j≥1）= 星期几：先看格子里的「星期三」字样，没有就按列序当星期；
 *  4. 每个 `class="kbcontent…"` 的 div 是一段排课（一格可能有多门课）；
 *  5. 段内按 `<br>` 切行，第 1 行是课名；含「周」和数字的行是周次；其余按形态分教师/教室。
 *
 * 解析失败不抛异常，返回空列表交给上层报「学校可能改版了」。
 */
object XskbParser {

    data class Course(
        val name: String,
        val teacher: String?,
        val room: String?,
        /** 实际要展开的教学周（已处理单/双周），可能为空 = 未知 */
        val weeks: List<Int>,
        /** 1..7（周一..周日） */
        val weekday: Int,
        val startUnit: Int,
        val endUnit: Int,
        /** 原始周次文本（如 `1-16周(单)`），排障用 */
        val rawWeeks: String?,
    )

    data class Result(
        /** 形如 `2026-2027-1`（给 [com.zzupocket.app.domain.Semester] 用）；解析不到为 null */
        val termName: String?,
        /** 形如 `2026-2027` */
        val schoolYear: String?,
        val courses: List<Course>,
        /** 数据里出现过的最大教学周（学期总周次兜底用） */
        val maxWeek: Int,
    )

    fun parse(html: String): Result {
        // 新版正方（assets_newL / qz-weeklyTable）走独立解析器：结构完全不同
        if (QzTimetableParser.looksLike(html)) {
            val qz = QzTimetableParser.parse(html)
            if (qz.courses.isNotEmpty()) return qz
        }

        val (schoolYear, termName) = termInfo(html)
        val table = timetableTable(html)
        val courses = mutableListOf<Course>()

        var dataRow = 0
        rowsOf(table).forEach { rowHtml ->
            val cells = cellsOf(rowHtml)
            if (cells.size < 2) return@forEach
            val label = plainText(cells.first())
            // 表头（「节次/星期」「星期一…」）与分组标题（「上午」）
            if (label.contains("星期") || label.contains("节次") || label.contains("时间")) return@forEach
            // 首格为空、其余全是「星期一…」的表头行：不跳过的话会被当成 7 门课
            val body = cells.drop(1)
            if (body.isNotEmpty() && body.all { WEEKDAY_HEADER.matches(plainText(it).trim()) }) return@forEach
            val units = unitsOf(label)
            dataRow++
            val fallbackStart = dataRow * 2 - 1

            cells.drop(1).forEachIndexed { idx, cell ->
                val weekday = weekdayOf(cell) ?: (idx + 1)
                if (weekday !in 1..7) return@forEachIndexed
                for (block in blocksOf(cell)) {
                    val lines = linesOf(block)
                    if (lines.isEmpty()) continue
                    // 一格多门课：用「----」分隔线再切一层
                    for (group in splitBySeparator(lines)) {
                        val start = units?.first ?: fallbackStart
                        val end = units?.second ?: (fallbackStart + 1)
                        courseFrom(group, weekday, start, end)?.let { courses.add(it) }
                    }
                }
            }
        }

        val deduped = courses
            .filter { it.name.isNotBlank() && it.weekday in 1..7 }
            .distinctBy { listOf(it.name, it.weekday, it.startUnit, it.endUnit, it.weeks.joinToString(",")) }

        return Result(
            termName = termName,
            schoolYear = schoolYear,
            courses = deduped,
            maxWeek = deduped.flatMap { it.weeks }.maxOrNull() ?: 0,
        )
    }

    // ── 学期名 ──────────────────────────────────────────────────────────

    private fun termInfo(html: String): Pair<String?, String?> {
        // 形态一：「2026-2027 学年 第 1 学期」
        Regex("(\\d{4})\\s*[-–—]\\s*(\\d{4})\\s*学年\\s*第?\\s*([12一二三])\\s*学期")
            .find(html)?.let { m ->
                val term = when (m.groupValues[3]) {
                    "一" -> "1"; "二" -> "2"; "三" -> "3"; else -> m.groupValues[3]
                }
                return "${m.groupValues[1]}-${m.groupValues[2]}" to "${m.groupValues[1]}-${m.groupValues[2]}-$term"
            }
        // 形态二：直接就是「2026-2027-1」（下拉框 / 标题里最常见）
        Regex("(\\d{4})\\s*[-–—]\\s*(\\d{4})\\s*[-–—]\\s*([123])").find(html)?.let { m ->
            return "${m.groupValues[1]}-${m.groupValues[2]}" to
                "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
        }
        return null to null
    }

    // ── 表格 / 行 / 格 ──────────────────────────────────────────────────

    private fun timetableTable(html: String): String {
        Regex("<table[^>]*id\\s*=\\s*[\"']?kbtable", RegexOption.IGNORE_CASE).find(html)?.let { m ->
            val openStart = html.lastIndexOf("<table", m.range.first, ignoreCase = true)
            if (openStart >= 0) {
                val openEnd = html.indexOf('>', openStart)
                val close = html.indexOf("</table", openEnd, ignoreCase = true)
                if (close > 0) return html.substring(openStart, close)
            }
        }
        // 没找到 kbtable：挑 <tr> 最多的那张表
        return Regex("<table[^>]*>.*?</table>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html)
            .maxByOrNull { Regex("<tr", RegexOption.IGNORE_CASE).findAll(it.value).count() }
            ?.value
            .orEmpty()
    }

    private fun rowsOf(table: String): List<String> =
        Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(table).map { it.groupValues[1] }.toList()

    private fun cellsOf(row: String): List<String> =
        Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(row).map { it.groupValues[1] }.toList()

    /** 一个格子里可能有多个排课块（`kbcontent1` / `kbcontent` / 无 class 的 div） */
    private fun blocksOf(cell: String): List<String> {
        val blocks = Regex(
            "<div[^>]*class\\s*=\\s*[\"'][^\"']*kbcontent[^\"']*[\"'][^>]*>(.*?)</div>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(cell).map { it.groupValues[1] }.toList()
        if (blocks.isNotEmpty()) return blocks
        // 没写 class 的格子：只认带 <br> 的多行内容（真课程至少「课名 + 周次」两行），
        // 否则表头里的「星期一」这种单行文字也会被当成一门课
        if (!cell.contains("<br", ignoreCase = true)) return emptyList()
        return if (plainText(cell).isBlank()) emptyList() else listOf(cell)
    }

    // ── 节次 / 星期 ─────────────────────────────────────────────────────

    /** 从「第1-2节 08:00-09:40」里读起止节次 */
    private fun unitsOf(label: String): Pair<Int, Int>? {
        Regex("(\\d{1,2})\\s*[-–~至]\\s*(\\d{1,2})\\s*节").find(label)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            val b = m.groupValues[2].toIntOrNull() ?: return@let
            if (a in 1..20 && b >= a) return a to b
        }
        Regex("第?\\s*(\\d{1,2})\\s*节").find(label)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            if (a in 1..20) return a to a
        }
        return null
    }

    private fun weekdayOf(cell: String): Int? {
        Regex("(?:星期|周)\\s*([一二三四五六日天])").find(plainText(cell))?.let { m ->
            return when (m.groupValues[1]) {
                "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4
                "五" -> 5; "六" -> 6; "日", "天" -> 7; else -> null
            }
        }
        return null
    }

    // ── 一格里的排课文本 ────────────────────────────────────────────────

    private fun courseFrom(
        lines: List<String>,
        weekday: Int,
        startUnit: Int,
        endUnit: Int,
    ): Course? {
        val name = lines.firstOrNull()?.trim().orEmpty()
        if (name.isEmpty()) return null
        if (WEEKDAY_HEADER.matches(name)) return null

        val weekIdx = lines.indexOfFirst { it.contains("周") && it.any { ch -> ch.isDigit() } }
        val weekLine = if (weekIdx >= 0) lines[weekIdx] else null
        val weeks = weekLine?.let { parseWeeks(it) } ?: emptyList()

        var teacher: String? = null
        var room: String? = null

        if (weekIdx >= 0) {
            val after = lines.drop(weekIdx + 1).filter { it.isNotBlank() }
            room = after.firstOrNull { looksLikeRoom(it) } ?: after.firstOrNull()
            teacher = lines.subList(1, weekIdx).firstOrNull { it.isNotBlank() && !looksLikeRoom(it) }
        } else {
            val rest = lines.drop(1).filter { it.isNotBlank() }
            room = rest.firstOrNull { looksLikeRoom(it) }
            teacher = rest.firstOrNull { it != room }
        }

        return Course(
            name = name,
            teacher = teacher?.takeIf { it.isNotBlank() && it != room },
            room = room?.takeIf { it.isNotBlank() },
            weeks = weeks,
            weekday = weekday,
            startUnit = startUnit,
            endUnit = endUnit,
            rawWeeks = weekLine,
        )
    }

    /** 教室的形态特征：有楼/室/机房等字，或「1-101」「A301」这种门牌 */
    private fun looksLikeRoom(s: String): Boolean {
        if (s.length !in 2..28) return false
        if (Regex("[楼室栋馆场]|机房|实验|中心|阶梯|校区").containsMatchIn(s)) return true
        return Regex("^[A-Za-z]?\\d{1,3}-\\d{2,4}$").matches(s.trim())
    }

    /**
     * 周次文本 → 教学周列表。
     *
     * 支持 `1-16周`、`1-16周(单)`、`2-16周(双)`、`1,3,5-8周`、`第1-8周,第10周`。
     * 单双周以「单/双」字样出现为准（中文里「单周」「双周」不混用）。
     */
    fun parseWeeks(text: String): List<Int> {
        val weeks = sortedSetOf<Int>()
        var rest = text
        Regex("(\\d{1,2})\\s*[-–~至]\\s*(\\d{1,2})").findAll(text).forEach { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            if (a != null && b != null && a in 1..30 && b in a..30) weeks.addAll(a..b)
            rest = rest.replace(m.value, " ")
        }
        Regex("\\d{1,2}").findAll(rest).forEach { m ->
            val v = m.value.toIntOrNull() ?: return@forEach
            if (v in 1..30) weeks.add(v)
        }
        val odd = text.contains("单")
        val even = text.contains("双")
        val list = weeks.toList()
        return when {
            odd && !even -> list.filter { it % 2 == 1 }
            even && !odd -> list.filter { it % 2 == 0 }
            else -> list
        }
    }

    // ── HTML → 纯文本 ──────────────────────────────────────────────────

    /** 表头/占位文字：纯「星期一」「周日」不是课程 */
    private val WEEKDAY_HEADER = Regex("^(星期|周)[一二三四五六日天]$")

    private val SEPARATOR = Regex("^[-—_]{3,}$")

    private fun splitBySeparator(lines: List<String>): List<List<String>> {
        val groups = mutableListOf<MutableList<String>>()
        var current = mutableListOf<String>()
        lines.forEach { line ->
            if (SEPARATOR.matches(line)) {
                if (current.isNotEmpty()) groups.add(current)
                current = mutableListOf()
            } else {
                current.add(line)
            }
        }
        if (current.isNotEmpty()) groups.add(current)
        return groups
    }

    private fun linesOf(block: String): List<String> =
        plainText(block).split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    private fun plainText(fragment: String): String {
        var s = fragment
        s = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("</p>|</div>|</tr>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("<[^>]+>").replace(s, "")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("\r", "")
        return s.replace("\u00a0", " ")
    }
}
