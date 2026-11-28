package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.auth.GdkmCasClient
import okhttp3.OkHttpClient
import java.net.URLEncoder

/**
 * 广东科贸职业学院教务（正方 jsxsd，**新版 assets_newL**）的成绩 / 学籍只读客户端。
 *
 * ## 端点（2026-11-28 用真实账号逐条实测）
 * | 模块 | 端点 | 说明 |
 * |---|---|---|
 * | 成绩 | `GET /jsxsd/kscj/cjcx_list` | JSON（layui table），参数 `pageNum`/`pageSize` |
 * | 成绩检索页 | `GET /jsxsd/kscj/cjcx_frm` | 表单页，学期下拉从这里来 |
 * | 学籍 | `GET /jsxsd/grxx/xsxx` | 学籍卡片（`layui-form-item` + `input[value]`） |
 *
 * ## 旧端点为什么不能用了
 * 老代码写的 `/jsxsd/xscj/cjcx_list`、`/jsxsd/xsxj/xjxx_list.do` 在这套新版里
 * **已经废弃**：登录后请求它们返回 925 字节的「系统功能暂未开放，敬请等待」
 * （页面 `<title>no-open</title>`）。App 里"成绩/学籍一片空白"就是这个原因，
 * 不是解析器写错。
 *
 * 只做只读查询：不做选课、不做退课、不做任何写操作。
 */
class GdkmGradeClient(private val client: OkHttpClient) {

    /**
     * 成绩列表 JSON（原样，解析交给 [QzGradeParser]）。
     *
     * @param termId 形如 `2026-2027-1`；null/空 = 全部学期
     * @param xsfs   `max` = 显示最好成绩，`all` = 显示全部成绩（学校表单默认 all）
     */
    suspend fun fetchGradesJson(
        cookie: String,
        termId: String? = null,
        xsfs: String = "all",
    ): String {
        val query = buildString {
            append("kksj=").append(enc(termId.orEmpty()))
            append("&kcxz=&kcsx=&kcmc=")
            append("&xsfs=").append(enc(xsfs))
            append("&sfxsbcxq=1")
            // ⚠️ 必须是 pageNum/pageSize；换成 page/limit 会拿到 200 + 0 字节
            append("&pageNum=1&pageSize=200")
        }
        return GdkmScheduleClient.fetchJwJson(client, "$GRADES_API?$query", cookie, "成绩")
    }

    /** 成绩检索页 HTML（含学期下拉，可当"接口变了"时的兜底） */
    suspend fun fetchGradesFormHtml(cookie: String): String =
        GdkmScheduleClient.fetchJwHtml(client, GRADES_FORM_URL, cookie, "成绩检索")

    /** 学籍卡片页 HTML */
    suspend fun fetchStudentInfoHtml(cookie: String): String =
        GdkmScheduleClient.fetchJwHtml(client, STUDENT_INFO_URL, cookie, "学籍")

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val JW = GdkmCasClient.JW_BASE

        /** 成绩列表 JSON 接口 */
        const val GRADES_API = "$JW/jsxsd/kscj/cjcx_list"

        /** 成绩检索表单页（学期下拉来源） */
        const val GRADES_FORM_URL = "$JW/jsxsd/kscj/cjcx_frm"

        /** 学籍卡片（新版入口；`/jsxsd/xsxj/xjxx_list.do` 已废弃） */
        const val STUDENT_INFO_URL = "$JW/jsxsd/grxx/xsxx"

        /** 等级考试成绩 */
        const val LEVEL_EXAM_URL = "$JW/jsxsd/kscj/djkscj_list"

        /** 考试安排 */
        const val EXAM_PLAN_URL = "$JW/jsxsd/xsks/xsksap_query"
    }
}
