package com.zzupocket.app.data.gdkm

/**
 * 正方教务（jsxsd）成绩查询页 `xscj/cjcx_list` 的 HTML 解析。
 *
 * 正方通用结构（各校模板细节略有差异，**刻意宽松**）：
 *
 * ```
 * <select name="kksj"> <option value="2026-2027-1">2026-2027-1</option> … </select>
 * <table id="dataList">
 *   <tr><th>序号</th><th>开课学期</th><th>课程编号</th><th>课程名称</th>…<th>成绩</th>…<th>学分</th>…<th>绩点</th>…</tr>
 *   <tr><td>1</td><td>2026-2027-1</td><td>…</td><td>大学英语</td>…<td>88</td>…<td>3</td>…<td>3.8</td>…</tr>
 * </table>
 * ```
 *
 * 策略：找到含「课程名称/课程名」表头的表格，按表头列名定位「成绩/学分/绩点/
 * 课程性质/考核方式/开课学期」列；列名对不上时退化为「课名后第一个数字列是成绩」。
 * 解析失败返回空列表，由上层提示学校可能改版，不抛异常。
 */
object CjcxParser {

    data class Grade(
        val term: String?,
        val courseName: String,
        /** 原始成绩文本：可能是数字，也可能是「优秀/良好/合格」等级制 */
        val score: String,
        val credit: String?,
        val point: String?,
        val courseType: String?,
        val examType: String?,
    )

    data class Result(
        val grades: List<Grade>,
        /** 页面学期下拉里的全部学期（新→旧原样），用于切换查询 */
        val terms: List<String>,
        /** 当前选中的学期；解析不到为 null */
        val selectedTerm: String?,
    )

    fun parse(html: String): Result {
        val terms = termsOf(html)
        val table = gradeTable(html) ?: return Result(emptyList(), terms, null)
        val rows = rowsOf(table)
        if (rows.isEmpty()) return Result(emptyList(), terms, null)

        val header = cellsOf(rows.first()).map { plainText(it).trim() }
        fun col(vararg names: String): Int =
            header.indexOfFirst { h -> names.any { h.contains(it) } }

        val nameCol = col("课程名称", "课程名").let { if (it >= 0) it else header.indexOfFirst { c -> c.contains("课程") && !c.contains("编号") } }
        val scoreCol = col("成绩", "总评")
        val creditCol = col("学分")
        val pointCol = col("绩点")
        val typeCol = col("课程性质", "课程属性", "课程类别")
        val examCol = col("考核方式", "考试性质")
        val termCol = col("开课学期", "学期")
        if (nameCol < 0) return Result(emptyList(), terms, null)

        val grades = rows.drop(1).mapNotNull { row ->
            val cells = cellsOf(row).map { plainText(it).trim() }
            if (cells.size <= nameCol) return@mapNotNull null
            val name = cells[nameCol]
            if (name.isBlank() || name.contains("课程名称")) return@mapNotNull null
            val score = when {
                scoreCol in cells.indices -> cells[scoreCol]
                else -> cells.drop(nameCol + 1).firstOrNull { it.isNotEmpty() && (it.toDoubleOrNull() != null || LEVEL_SCORE.containsMatchIn(it)) }.orEmpty()
            }
            Grade(
                term = cells.getOrNull(termCol)?.takeIf { termCol >= 0 && it.isNotBlank() },
                courseName = name,
                score = score,
                credit = cells.getOrNull(creditCol)?.takeIf { creditCol >= 0 && it.isNotBlank() },
                point = cells.getOrNull(pointCol)?.takeIf { pointCol >= 0 && it.isNotBlank() },
                courseType = cells.getOrNull(typeCol)?.takeIf { typeCol >= 0 && it.isNotBlank() },
                examType = cells.getOrNull(examCol)?.takeIf { examCol >= 0 && it.isNotBlank() },
            )
        }
        return Result(grades, terms, selectedTermOf(html) ?: terms.firstOrNull())
    }

    private val LEVEL_SCORE = Regex("^(优秀|良好|中等|及格|合格|不及格|不合格|通过|免修|缓考|缺考)$")

    // ── 学期下拉 ────────────────────────────────────────────────────────

    private fun termsOf(html: String): List<String> {
        val select = Regex(
            "<select[^>]*name\\s*=\\s*[\"']?kksj[\"']?[^>]*>(.*?)</select>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(html)?.groupValues?.get(1) ?: return emptyList()
        return Regex("<option[^>]*value\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .findAll(select).map { it.groupValues[1] }
            .filter { it.isNotBlank() && it != "0" }.toList()
    }

    private fun selectedTermOf(html: String): String? {
        val select = Regex(
            "<select[^>]*name\\s*=\\s*[\"']?kksj[\"']?[^>]*>(.*?)</select>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(html)?.groupValues?.get(1) ?: return null
        return Regex(
            "<option[^>]*selected[^>]*value\\s*=\\s*[\"']([^\"']+)[\"']|<option[^>]*value\\s*=\\s*[\"']([^\"']+)[\"'][^>]*selected",
            RegexOption.IGNORE_CASE,
        ).find(select)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
    }

    // ── 表格 ────────────────────────────────────────────────────────────

    private fun gradeTable(html: String): String? {
        Regex("<table[^>]*id\\s*=\\s*[\"']?dataList", RegexOption.IGNORE_CASE).find(html)?.let { m ->
            tableAt(html, m.range.first)?.let { return it }
        }
        // 没有 dataList：找含「课程名称」表头的那张表
        return Regex("<table[^>]*>.*?</table>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html)
            .firstOrNull { it.value.contains("课程名称") || it.value.contains("课程名") }
            ?.value
    }

    private fun tableAt(html: String, pos: Int): String? {
        val openStart = html.lastIndexOf("<table", pos, ignoreCase = true)
        if (openStart < 0) return null
        val openEnd = html.indexOf('>', openStart)
        val close = html.indexOf("</table", openEnd, ignoreCase = true)
        return if (close > 0) html.substring(openStart, close) else null
    }

    private fun rowsOf(table: String): List<String> =
        Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(table).map { it.groupValues[1] }.toList()

    private fun cellsOf(row: String): List<String> =
        Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(row).map { it.groupValues[1] }.toList()

    private fun plainText(fragment: String): String {
        var s = fragment
        s = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("<[^>]+>").replace(s, "")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        return s.replace("\u00a0", " ").trim()
    }
}
