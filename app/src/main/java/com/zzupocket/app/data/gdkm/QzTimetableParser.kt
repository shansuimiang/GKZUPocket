package com.zzupocket.app.data.gdkm

/**
 * 新版正方教务（assets_newL 模板）课表页解析。
 *
 * 广东科贸职业学院 2026 年起用的是这套新模板，实测页面结构（`/jsxsd/xskb/xskb_list.do?viweType=0`）：
 *
 * ```
 * <select id="xnxq01id" name="xnxq01id">
 *   <option value="2026-2027-2">…</option>
 *   <option value="2026-2027-1" selected="selected">…</option>   ← 当前学期看这个
 * </select>
 *
 * <table class="qz-weeklyTable">
 *   <thead>
 *     <tr><th>周次</th><th>星期一</th> … <th>星期日</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr>
 *       <td name="timeTd">  第一大节 / (01、02小节) / 08:30~10:00  ← 时间列
 *       <td name="kbDataTd" rowspan="2" class="… qz-hasCourse …">  ← 有课的格
 *         <ul name="kbdataUl">
 *           <li class="courselists-item">
 *             <div class="qz-hasCourse-title">新媒体运营</div>
 *             <span class="qz-hasCourse-detailitem qz-hasCourse-abbrinfo">
 *               老师:教师甲;时间:4,11-18周[1-4节];地点:教学楼(教401)
 *             </span>
 *             <span name="kchSpan">;课程编号:73505</span>
 *             <span name="dealeSpan">班级:…;总人数:54;考核方式 :考查;总学时:36.0</span>
 * ```
 *
 * 与旧模板的区别（也是之前解析不出课程的原因）：
 *  - 没有 `id="kbtable"`，也没有 `kbcontent` 这种 div；
 *  - 课程信息压在一行 `老师:…;时间:…;地点:…` 里，不是 `<br>` 分行；
 *  - 同一天同一大节的课放在同一个 `td` 的多个 `li` 里；
 *  - 跨大节的课用 `rowspan` 合并，导致同一行里 td 个数少于 7 个 —— 必须按
 *    「rowspan 占位 + 列游标」还原星期，不能按 `index + 1` 硬推。
 */
internal object QzTimetableParser {

    fun looksLike(html: String): Boolean = html.contains("qz-weeklyTable")

    fun parse(html: String): XskbParser.Result {
        val term = selectedTerm(html)
        val days = headerDays(html)
        val rows = bodyRows(html)

        val courses = mutableListOf<XskbParser.Course>()
        // row -> 已被上方 rowspan 占用的列
        val occupied = HashMap<Int, HashSet<Int>>()

        rows.forEachIndexed { rowIndex, row ->
            var col = 0
            var sectionStart = 0
            var sectionEnd = 0

            for (cell in cellsOf(row)) {
                while (occupied[rowIndex]?.contains(col) == true) col++

                val rowSpan = attrInt(cell.attrs, "rowspan")
                val colSpan = attrInt(cell.attrs, "colspan")
                if (rowSpan > 1) {
                    for (k in 1 until rowSpan) {
                        occupied.getOrPut(rowIndex + k) { HashSet() }.add(col)
                    }
                }

                when {
                    cell.attrs.contains("timeTd") -> {
                        val units = unitsOf(plainText(cell.body))
                        if (units != null) {
                            sectionStart = units.first
                            sectionEnd = units.second
                        } else {
                            sectionStart = 0
                            sectionEnd = 0
                        }
                    }

                    cell.attrs.contains("qz-hasCourse") -> {
                        val weekday = days.getOrNull(col)
                        for (item in itemsOf(cell.body)) {
                            if (weekday == null) break
                            val course = item.toCourse(weekday, sectionStart, sectionEnd)
                            if (course != null) courses.add(course)
                        }
                    }
                }
                col += colSpan
            }
        }

        val deduped = courses
            .filter { it.name.isNotBlank() && it.weekday in 1..7 }
            .distinctBy {
                listOf(it.name, it.weekday, it.startUnit, it.endUnit, it.weeks.joinToString(","))
            }

        return XskbParser.Result(
            termName = term,
            schoolYear = term?.split("-")?.take(2)?.joinToString("-")?.takeIf { it.count { c -> c == '-' } == 1 },
            courses = deduped,
            maxWeek = deduped.flatMap { it.weeks }.maxOrNull() ?: 0,
        )
    }

    // ── 学期 ────────────────────────────────────────────────────────────

    /** 读 `#xnxq01id` 里 `selected` 的那个学期（形如 `2026-2027-1`） */
    private fun selectedTerm(html: String): String? {
        val select = Regex(
            "<select[^>]*id\\s*=\\s*[\"']?xnxq01id[^>]*>([\\s\\S]*?)</select>",
            RegexOption.IGNORE_CASE,
        ).find(html)?.groupValues?.get(1) ?: return null

        val selected = Regex(
            "<option[^>]*value\\s*=\\s*[\"']([^\"']+)[\"'][^>]*selected|<option[^>]*selected[^>]*value\\s*=\\s*[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE,
        ).find(select)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
        if (!selected.isNullOrBlank()) return selected

        // 没标 selected：退化为第一个像学期的 option
        return Regex("<option[^>]*value\\s*=\\s*[\"'](\\d{4}-\\d{4}-\\d)[\"']", RegexOption.IGNORE_CASE)
            .find(select)?.groupValues?.get(1)
    }

    // ── 表头 / 行 / 格 ──────────────────────────────────────────────────

    /** 表头 `<th>星期一</th>` 的列序 → 星期。列 0 是「周次」，返回列表下标与列号对齐 */
    private fun headerDays(html: String): List<Int?> {
        val thead = Regex("<thead[\\s\\S]*?</thead>", RegexOption.IGNORE_CASE).find(html)?.value
            ?: return listOf(null, 1, 2, 3, 4, 5, 6, 7)
        val result = mutableListOf<Int?>()
        Regex("<th[^>]*>([\\s\\S]*?)</th>", RegexOption.IGNORE_CASE).findAll(thead).forEach { m ->
            val text = plainText(m.groupValues[1])
            val day = WEEKDAY.find(text)?.let { weekDayOf(it.groupValues[1]) }
            result.add(day)
            // colspan 的表头（少见）补空位
            val span = attrInt(Regex("<th([^>]*)>", RegexOption.IGNORE_CASE).find(m.value)?.groupValues?.get(1).orEmpty(), "colspan")
            repeat(span - 1) { result.add(null) }
        }
        return if (result.isEmpty()) listOf(null, 1, 2, 3, 4, 5, 6, 7) else result
    }

    private fun bodyRows(html: String): List<String> {
        val tbody = Regex("<tbody[\\s\\S]*?</tbody>", RegexOption.IGNORE_CASE).find(html)?.value ?: html
        return Regex("<tr[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
            .findAll(tbody).map { it.groupValues[1] }.toList()
    }

    private data class Cell(val attrs: String, val body: String)

    private fun cellsOf(row: String): List<Cell> =
        Regex("<td([^>]*)>([\\s\\S]*?)</td>", RegexOption.IGNORE_CASE)
            .findAll(row).map { Cell(it.groupValues[1], it.groupValues[2]) }.toList()

    // ── 一格里的课程 ────────────────────────────────────────────────────

    private data class Item(val title: String, val detail: String, val code: String?)

    private fun itemsOf(cellBody: String): List<Item> {
        val titles = Regex(
            "<div[^>]*class\\s*=\\s*[\"'][^\"']*qz-hasCourse-title[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
            RegexOption.IGNORE_CASE,
        ).findAll(cellBody).map { plainText(it.groupValues[1]) }.toList()

        val details = Regex(
            "<span[^>]*class\\s*=\\s*[\"'][^\"']*qz-hasCourse-abbrinfo[^\"']*[\"'][^>]*>([\\s\\S]*?)</span>",
            RegexOption.IGNORE_CASE,
        ).findAll(cellBody).map { plainText(it.groupValues[1]) }.toList()

        val codes = Regex(
            "<span[^>]*name\\s*=\\s*[\"']kchSpan[\"'][^>]*>([\\s\\S]*?)</span>",
            RegexOption.IGNORE_CASE,
        ).findAll(cellBody).map { plainText(it.groupValues[1]) }.toList()

        return titles.mapIndexed { i, title ->
            Item(
                title = title,
                detail = details.getOrNull(i).orEmpty(),
                code = codes.getOrNull(i)?.let { CODE.find(it)?.groupValues?.get(1) },
            )
        }
    }

    private fun Item.toCourse(weekday: Int, sectionStart: Int, sectionEnd: Int): XskbParser.Course? {
        val name = title.trim()
        if (name.isEmpty()) return null

        val teacher = segment(detail, "老师")
        val timePart = segment(detail, "时间")
        val place = segment(detail, "地点")

        val weeksText = timePart?.substringBefore('[')?.trim().orEmpty()
        val weeks = if (weeksText.isNotEmpty()) XskbParser.parseWeeks(weeksText) else emptyList()

        val units = timePart?.let { SECTION.find(it) }?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].ifBlank { m.groupValues[1] }.toIntOrNull()
            if (a != null && b != null) a to b else null
        }

        val start = units?.first ?: sectionStart
        val end = units?.second ?: sectionEnd
        // 连节次都读不到时，至少别把课丢掉：用 0 表示「未知起止」
        val finalStart = if (start > 0) start else 0
        val finalEnd = if (end >= finalStart && end > 0) end else finalStart

        return XskbParser.Course(
            name = name,
            teacher = teacher?.takeIf { it.isNotBlank() },
            room = roomOf(place),
            weeks = weeks,
            weekday = weekday,
            startUnit = finalStart,
            endUnit = finalEnd,
            rawWeeks = weeksText.ifBlank { null },
        )
    }

    /** `老师:教师甲;时间:…;地点:…` 里取某一段（到下一个「;」为止） */
    private fun segment(detail: String, key: String): String? =
        Regex("$key\\s*[:：]\\s*([^;；]*)").find(detail)?.groupValues?.get(1)?.trim()

    /** `教学楼(教401)` → `教401`；`()` → null；`其他教学楼(羽毛球场)` → `羽毛球场` */
    private fun roomOf(place: String?): String? {
        if (place.isNullOrBlank()) return null
        val inner = Regex("[(（]([^)）]*)[)）]").find(place)?.groupValues?.get(1)?.trim()
        if (!inner.isNullOrBlank()) return inner
        return place.trim().takeIf { it.isNotEmpty() && it != "()" }
    }

    // ── 基础工具 ────────────────────────────────────────────────────────

    private val WEEKDAY = Regex("(?:星期|周)\\s*([一二三四五六日天])")
    private val SECTION = Regex("\\[\\s*(\\d{1,2})\\s*(?:[-–~]\\s*(\\d{1,2}))?\\s*节\\s*]")
    private val CODE = Regex("课程编号\\s*[:：]\\s*(\\S+)")

    private fun weekDayOf(ch: String): Int? = when (ch) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4
        "五" -> 5; "六" -> 6; "日", "天" -> 7; else -> null
    }

    private fun attrInt(attrs: String, name: String): Int =
        Regex("$name\\s*=\\s*[\"']?(\\d+)", RegexOption.IGNORE_CASE)
            .find(attrs)?.groupValues?.get(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1

    /** 「第一大节 (01、02小节)」→ 1..2 */
    private fun unitsOf(label: String): Pair<Int, Int>? {
        Regex("\\(\\s*(\\d{1,2})\\s*[、,，]\\s*(\\d{1,2})\\s*小节\\s*\\)").find(label)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            if (a != null && b != null && a in 1..30 && b >= a) return a to b
        }
        Regex("(\\d{1,2})\\s*[-–~至]\\s*(\\d{1,2})\\s*节").find(label)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            if (a != null && b != null && a in 1..30 && b >= a) return a to b
        }
        Regex("第\\s*([一二三四五六])\\s*大节").find(label)?.let { m ->
            val n = when (m.groupValues[1]) {
                "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5; "六" -> 6; else -> 0
            }
            if (n > 0) return (n * 2 - 1) to (n * 2)
        }
        return null
    }

    private fun plainText(fragment: String): String {
        var s = fragment
        s = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, " ")
        s = Regex("<[^>]+>").replace(s, " ")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("\u00a0", " ")
        return Regex("\\s+").replace(s, " ").trim()
    }
}
