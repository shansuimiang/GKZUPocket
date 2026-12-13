package com.zzupocket.app.data.gdkm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 广东科贸职业学院正方新版（`assets_newL`）**成绩 JSON 接口**的解析。
 *
 * ## 抓包实证（2026-11-28，真实账号）
 * ```
 * GET /jsxsd/kscj/cjcx_list?kksj=&kcxz=&kcsx=&kcmc=&xsfs=max&sfxsbcxq=1&pageNum=1&pageSize=50
 * Accept: application/json, text/javascript（末尾还有通配段，注释里不写它，避免 `*斜杠` 提前结束注释）
 * X-Requested-With: XMLHttpRequest
 * Referer: https://jw.gdkm.edu.cn/jsxsd/kscj/cjcx_frm
 * →
 * {"msg":"","code":0,"data":[],"count":0,"tjsj":"",
 *  "pjxfjdts":"统计规则发生改变或未计算时，需重新统计。","isXsckpscj":0}
 * ```
 * 分页参数名是 **`pageNum`/`pageSize`**（不是 layui 默认的 `page`/`limit`）——
 * 这是 `qzTable.js` 里 `request:{pageName:'pageNum',limitName:'pageSize'}` 定死的。
 * 用 `page=1` 之类会拿到 **200 + 0 字节**，看上去像"没数据"，其实参数根本没被识别。
 *
 * `data` 里每条的字段来自 `cjcx_frm` 的表头定义：
 * `xnxqid`(开课学期) `kch`(课程编号) `kc_mc`(课程名称) `ksdw`(开课单位)
 * `zcjstr`(成绩) `cjbs`(成绩标识) `xf`(学分) `zxs`(总学时) `jd`(绩点)
 * `bcxq`(补重学期) `ksfs`(考核方式) `ksxz`(考试性质) `kcsx`(课程属性)
 * `kcxzmc`(课程性质) `txklb`(通选课类别)
 *
 * ## 为什么"没成绩"是正常结果
 * 新生（入学 2026-09）第一学期还没录入成绩时，接口就是 `count=0`、`data=[]`，
 * 且指定学期查也一样。所以上层必须把"空列表"显示成「暂无成绩」，而不是"解析异常"。
 */
object QzGradeParser {

    /** 拿到的到底是 JSON 还是登录页/HTML */
    fun looksLikeJson(body: String): Boolean {
        val t = body.trimStart()
        return t.startsWith("{") || t.startsWith("[")
    }

    /** 学校成绩接口直接返回的官方汇总，不在 App 内按单科成绩自行估算。 */
    data class GradeSummary(
        val gpa: String? = null,
        val average: String? = null,
        val credits: String? = null,
        val courseCount: String? = null,
        val statisticsAt: String? = null,
        val note: String? = null,
    ) {
        val hasMetrics: Boolean
            get() = listOf(gpa, average, credits, courseCount).any { !it.isNullOrBlank() }
    }

    data class Outcome(
        val result: CjcxParser.Result,
        /** 接口自带的提示，如「统计规则发生改变或未计算时，需重新统计。」 */
        val hint: String?,
        /** 接口声明的总条数；-1 = 没给 */
        val count: Int,
        /** 接口返回的业务码，0 = 正常 */
        val code: Int,
        val summary: GradeSummary = GradeSummary(),
    )

    fun parse(body: String, fallbackTerm: String? = null): Outcome {
        val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return Outcome(CjcxParser.Result(emptyList(), emptyList(), fallbackTerm), null, -1, -1)

        val code = root.int("code") ?: 0
        val count = root.int("count") ?: -1
        val hint = root.str("pjxfjdts")?.takeIf { it.isNotBlank() }
            ?: root.str("msg")?.takeIf { it.isNotBlank() }

        val rows = runCatching { root["data"]?.jsonArray }.getOrNull() ?: JsonArray(emptyList())
        val grades = rows.mapNotNull { element ->
            val o = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val name = o.str("kc_mc")?.trim().orEmpty()
            if (name.isBlank()) return@mapNotNull null
            val term = o.str("xnxqid")?.trim()?.takeIf { it.isNotBlank() }
            CjcxParser.Grade(
                term = term,
                courseName = name,
                // zcjstr 是学校排好版的显示值；zcj 是裸分（等级制课程里可能是 1/0 之类的标记）。
                // 优先显示 zcjstr，实在没有才退回 zcj。
                score = o.str("zcjstr")?.trim()?.takeIf { it.isNotBlank() }
                    ?: o.str("zcj")?.trim().orEmpty(),
                credit = o.str("xf")?.trim()?.takeIf { it.isNotBlank() },
                point = o.str("jd")?.trim()?.takeIf { it.isNotBlank() },
                courseType = o.str("kcxzmc")?.trim()?.takeIf { it.isNotBlank() }
                    ?: o.str("kcsx")?.trim()?.takeIf { it.isNotBlank() },
                examType = o.str("ksfs")?.trim()?.takeIf { it.isNotBlank() }
                    ?: o.str("ksxz")?.trim()?.takeIf { it.isNotBlank() },
            )
        }

        // 接口本身不给"全部学期"清单，只能用返回数据里出现过的学期反推（新→旧）。
        val terms = grades.mapNotNull { it.term }.distinct().sortedDescending()
        return Outcome(
            result = CjcxParser.Result(
                grades = grades,
                terms = terms,
                selectedTerm = fallbackTerm,
            ),
            hint = hint,
            count = count,
            code = code,
            summary = GradeSummary(
                gpa = root.str("pjxfjd").blankToNull(),
                average = root.str("pjcj").blankToNull(),
                credits = root.str("sxzxf").blankToNull(),
                courseCount = root.str("sxms").blankToNull(),
                statisticsAt = root.str("tjsj").blankToNull(),
                note = root.str("pjxfjdts").blankToNull(),
            ),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun String?.blankToNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}
