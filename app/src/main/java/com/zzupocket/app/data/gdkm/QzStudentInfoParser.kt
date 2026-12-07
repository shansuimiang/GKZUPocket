package com.zzupocket.app.data.gdkm

/**
 * 广东科贸职业学院学籍卡片（`/jsxsd/grxx/xsxx`，新版 assets_newL）的解析。
 *
 * ## 抓包实证（2026-11-28，真实账号）
 * ```html
 * <div class="HeaderContentDetailtext">
 *   <span class="detiailtextItem">院系：餐旅学院</span>
 *   <span class="detiailtextItem">专业：酒店管理与数字化运营</span>
 *   <span class="detiailtextItem">学制：3</span>
 *   <span class="detiailtextItem">班级：26酒店管理与数字化运营1</span>
 *   <span class="detiailtextItem">学号：20260000001</span>
 * </div>
 * …
 * <div class="layui-form-item" style="width: 40%;">
 *   <label class="layui-form-label">姓名</label>
 *   <div class="layui-input-block">
 *     <input name="kkbs" lay-on="inputChange" value="张三" class="layui-input" readonly>
 *   </div>
 * </div>
 * ```
 * 即 **`label` 文本 + 相邻 `input[value]`**，不是 `<table><tr><td>`。
 * 老代码按 `tr/td` 配对，在这套页面上一个字段都抽不到 —— 这就是"学籍信息空白"的原因。
 *
 * 页里还有 `<textarea>`（家庭住址之类的长字段）与一个 `row-span` 的证件照格子，
 * 照片没有 label，会被自然跳过。
 */
object QzStudentInfoParser {

    fun looksLike(html: String): Boolean =
        html.contains("layui-form-label", ignoreCase = true) ||
            html.contains("detiailtextItem", ignoreCase = true)

    /**
     * @return 「字段名 → 值」，顺序与页面一致，按字段名去重。
     *         解析不到返回空列表（上层显示"学校页面可能已改版"）。
     */
    fun parse(html: String): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()

        // 1) 头部概要：<span class="detiailtextItem">院系：餐旅学院</span>
        Regex(
            """<span[^>]*class="[^"]*detiailtextItem[^"]*"[^>]*>(.*?)</span>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).forEach { m ->
            val text = plain(m.groupValues[1])
            val idx = text.indexOfFirst { it == '：' || it == ':' }
            if (idx in 1 until text.length - 1) {
                val label = text.substring(0, idx).trim()
                val value = text.substring(idx + 1).trim()
                if (label.isNotEmpty() && value.isNotEmpty()) out.putIfAbsent(label, value)
            }
        }

        // 2) 明细：<label class="layui-form-label">姓名</label> … <input … value="张三" …>
        //    每个 form-item 单独切，避免把别的格子的 value 配错行。
        Regex(
            """<div[^>]*class="[^"]*layui-form-item[^"]*"[^>]*>(.*?)(?=<div[^>]*class="[^"]*layui-form-item|</form>)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).findAll(html).forEach { item ->
            val block = item.groupValues[1]
            val label = Regex(
                """<label[^>]*class="[^"]*layui-form-label[^"]*"[^>]*>(.*?)</label>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(block)?.groupValues?.get(1)?.let { plain(it) }?.trimEnd('：', ':', ' ')?.trim()
                ?: return@forEach
            if (label.isEmpty() || label.length > 16) return@forEach

            val value = inputValue(block) ?: return@forEach
            if (value.isEmpty()) return@forEach
            out.putIfAbsent(label, value)
        }

        // 3) 兜底：万一以后又换回表格版，按「表头/单元格」成对抽
        if (out.isEmpty()) return parseTablePairs(html)
        return out.toList()
    }

    /** 一个 form-item 里可能有多对 label/input（例如"籍贯"两段），取第一个有值的 */
    private fun inputValue(block: String): String? {
        Regex(
            """<input[^>]*?\bvalue\s*=\s*(["'])(.*?)\1""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(block)?.let { return plain(it.groupValues[2]).trim() }

        Regex(
            """<textarea[^>]*>(.*?)</textarea>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(block)?.let { return plain(it.groupValues[1]).trim() }

        return null
    }

    private fun parseTablePairs(html: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html).forEach { row ->
                val cells = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .findAll(row.groupValues[1]).map { plain(it.groupValues[1]) }.toList()
                var i = 0
                while (i + 1 < cells.size) {
                    val label = cells[i].trimEnd('：', ':', ' ')
                    val value = cells[i + 1]
                    if (label.isNotBlank() && label.length <= 12 && value.isNotBlank() && !label.contains(' ')) {
                        out += label to value
                    }
                    i += 2
                }
            }
        return out.distinctBy { it.first }
    }

    private fun plain(fragment: String): String {
        var s = Regex("<[^>]+>").replace(fragment, "")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")
        return s.replace('\u00a0', ' ').trim()
    }
}
