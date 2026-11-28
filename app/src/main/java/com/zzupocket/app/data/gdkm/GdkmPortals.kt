package com.zzupocket.app.data.gdkm

import com.zzupocket.app.data.auth.GdkmAicClient
import com.zzupocket.app.data.auth.GdkmCasClient

/**
 * 广东科贸职业学院**所有已知站点入口**的单一来源。
 *
 * 为什么集中在一个对象里：这些地址散落在导航、更多页、诊断页、WebView 三处以上，
 * 各写一份字面量的话，学校一改版就会出现"有的入口还能进、有的 404"。
 *
 * ## 两类入口
 *
 * - [Entry.native] = 真·原生页（已写解析器：课表 / 成绩 / 学籍）
 * - 其余 = **带会话的网页直达**：把当前教务 Cookie 注入 WebView 再打开学校原版页面。
 *   这类入口不解析 HTML，学校改版也不会崩，代价是界面是学校原样网页。
 *
 * ## 关于"路径是否真的存在"
 *
 * 未登录时 `jw.gdkm.edu.cn` 下任何路径都返回同一个 CAS JS 跳转页（实测连
 * `/jsxsd/zzz_not_exist_xyz_123` 都一样），所以**公网无法验证**下列路径是否都存在。
 * 下面这些是正方 JWGLXT（jsxsd）多年稳定的标准路径，且都落在同一个已确认存在的
 * `/jsxsd/` 应用下；万一某条失效，网页里会直接显示 404，不会让 App 崩。
 * 真正 100% 确定存在的只有两条：教务主框架与 AIC 门户首页。
 */
object GdkmPortals {

    /** 一个站点入口 */
    data class Entry(
        /** 稳定标识（导航路由 / 埋点 / 诊断用） */
        val key: String,
        val title: String,
        val subtitle: String,
        val url: String,
        /** 打开前是否要注入教务会话 Cookie */
        val withJwSession: Boolean = true,
        /** 打开前是否要注入 AIC 门户会话 Cookie */
        val withAicSession: Boolean = false,
        /** 是否已有原生页（true 时不走 WebView） */
        val native: Boolean = false,
        /**
         * 必须用微信打开（学校用微信 OAuth 登录）。
         *
         * 实测：`/wxaic/...` 在普通浏览器里 302 →
         * `https://open.weixin.qq.com/connect/oauth2/authorize?appid=wx0a7312adaaa1df00…`，
         * 停在「请在微信客户端打开链接」，内置 WebView 永远进不去。所以这类入口先把
         * 链接交给微信（分享 / 复制），再由用户在微信里点开。
         */
        val weChatOnly: Boolean = false,
    )

    // ── 教务（正方 jsxsd）──────────────────────────────────────────────

    /** 教务主框架：正方登录后真正落地的页面，左侧菜单能到全部功能（100% 确定存在） */
    const val JW_MAIN_FRAME = "${GdkmCasClient.JW_BASE}/jsxsd/framework/xsMainV.htmlx"

    /** 学生课表（抓包实证） */
    const val JW_TIMETABLE = GdkmScheduleClient.TIMETABLE_URL

    /** 成绩检索页（抓包实证：新版成绩必须先开这个页面拿表单，再查 [JW_GRADES]） */
    const val JW_GRADES_FORM = "${GdkmCasClient.JW_BASE}/jsxsd/kscj/cjcx_frm"

    /** 学生成绩查询（新版 JSON 接口，必须带 pageNum/pageSize） */
    const val JW_GRADES = "${GdkmCasClient.JW_BASE}${GdkmGradeClient.GRADES_API}"

    /** 学籍信息（抓包实证：新版 layui 卡片页） */
    const val JW_STUDENT_INFO = "${GdkmCasClient.JW_BASE}${GdkmGradeClient.STUDENT_INFO_URL}"

    /** 考试安排查询（抓包实证 8874 B） */
    const val JW_EXAMS = "${GdkmCasClient.JW_BASE}/jsxsd/xsks/xsksap_query"

    /** 培养方案（抓包实证 6636 B） */
    const val JW_PROGRAM = "${GdkmCasClient.JW_BASE}/jsxsd/pyfa/pyfa_query"

    /** 学生评教（新版菜单里仍有入口，未单独抓） */
    const val JW_EVALUATION = "${GdkmCasClient.JW_BASE}/jsxsd/xspj/xspj_list"

    /** 选课轮次（抓包实证 7724 B） */
    const val JW_COURSE_SELECT = "${GdkmCasClient.JW_BASE}/jsxsd/xsxk/xklc_list"

    /** 空教室查询（抓包实证 4690 B，新版入口是 Main 不是 classroom） */
    const val JW_CLASSROOM = "${GdkmCasClient.JW_BASE}/jsxsd/kbcx/kbxxMain"

    /** 教务原生页（已实现解析） */
    val nativeAcademic: List<Entry> = listOf(
        Entry(
            key = "jw_timetable",
            title = "课表",
            subtitle = "原生页，自动同步到首页与小组件",
            url = JW_TIMETABLE,
            native = true,
        ),
        Entry(
            key = "jw_grades",
            title = "成绩查询",
            subtitle = "原生页，按学期列出已出成绩",
            url = JW_GRADES,
            native = true,
        ),
        Entry(
            key = "jw_student_info",
            title = "学籍信息",
            subtitle = "原生页，学号 / 学院 / 专业 / 班级",
            url = JW_STUDENT_INFO,
            native = true,
        ),
    )

    /** 教务网页直达（带会话 WebView，学校原版页面） */
    val academicWeb: List<Entry> = listOf(
        Entry(
            key = "jw_main",
            title = "教务系统（完整版）",
            subtitle = "学校原版页面，左侧菜单可到全部功能",
            url = JW_MAIN_FRAME,
        ),
        Entry(
            key = "jw_exams",
            title = "考试安排",
            subtitle = "考场与考试时间查询",
            url = JW_EXAMS,
        ),
        Entry(
            key = "jw_program",
            title = "培养方案",
            subtitle = "本专业课程设置与学分要求",
            url = JW_PROGRAM,
        ),
        Entry(
            key = "jw_evaluation",
            title = "学生评教",
            subtitle = "期末评教入口",
            url = JW_EVALUATION,
        ),
        Entry(
            key = "jw_course_select",
            title = "选课",
            subtitle = "选课轮次与已选课程",
            url = JW_COURSE_SELECT,
        ),
        Entry(
            key = "jw_classroom",
            title = "空教室查询",
            subtitle = "按教学楼 / 节次查空闲教室",
            url = JW_CLASSROOM,
        ),
    )

    // ── AIC 智能校园（aic.gdkm.edu.cn）──────────────────────────────────

    /** AIC 门户首页（100% 确定存在，登录成功后学校自己跳这里） */
    const val AIC_HOME = GdkmAicClient.PORTAL_HOME

    /**
     * AIC 学生中心（微信专用入口）。
     *
     * 实测跳转链：`/wxaic/student/stuCenter/Default.aspx` → 302
     * `/WxAIC/Student/StuCenter/Login.aspx?ReturnUrl=…` → 301
     * `https://open.weixin.qq.com/connect/oauth2/authorize?appid=wx0a7312adaaa1df00&redirect_uri=…&scope=snsapi_userinfo#wechat_redirect`
     * → 微信 OAuth 页（普通浏览器只显示「请在微信客户端打开链接」）。
     * 所以这条入口只能把链接交给微信打开，见 [Entry.weChatOnly]。
     */
    const val AIC_STUDENT_CENTER =
        "https://aic.gdkm.edu.cn/wxaic/student/stuCenter/Default.aspx"

    /** AIC 强制改密页（返回码 "1" 时学校跳这里） */
    const val AIC_PASSWORD_MOD = GdkmAicClient.PASSWORD_MOD_URL

    val portalWeb: List<Entry> = listOf(
        Entry(
            key = "aic_home",
            title = "AIC 智能校园",
            subtitle = "微信里打开的学生中心（成绩、课表、一卡通、缴费）",
            url = AIC_STUDENT_CENTER,
            withJwSession = false,
            weChatOnly = true,
        ),
        Entry(
            key = "aic_portal",
            title = "AIC 门户（浏览器版）",
            subtitle = "老门户首页，内置浏览器可直接打开",
            url = AIC_HOME,
            withJwSession = false,
            withAicSession = true,
        ),
        Entry(
            key = "aic_password",
            title = "修改 AIC 密码",
            subtitle = "初始密码或忘记密码时用",
            url = AIC_PASSWORD_MOD,
            withJwSession = false,
            withAicSession = true,
        ),
    )

    // ── 校园生活服务（首页入口也用这一份，避免两处写字面量）──────────────

    /**
     * 宿舍水电（完美校园 17wanxiao 的 H5 页）。
     *
     * 这个页面靠 URL 里的 `openid` + `token` 认人（学校统一身份授权后的一次性凭据），
     * **不登录也不读 Cookie**：链接本身带着身份。所以仓库里这份**只放学校参数、不带任何人的
     * openid / 学号 / token** —— 每个使用者自己从「完美校园」点进宿舍水电，把地址栏那条链接
     * 长按保存到本机（首页长按「宿舍水电」卡片粘贴，存在 UiPrefs，见
     * [com.zzupocket.app.data.prefs.UiPrefsStore.setWaterElecUrl]）。
     *
     * 解析不出身份时界面会提示「这条链接里没有 openid / 学号，长按首页的『宿舍水电』卡片换一条」。
     */
    const val WATER_ELEC_DEFAULT_URL =
        "https://xqh5.17wanxiao.com/userwaterelec/index.html#/login" +
            "?customerid=3126&command=JBSWaterElecService" +
            "&schoolname=%E5%B9%BF%E4%B8%9C%E7%A7%91%E8%B4%B8%E8%81%8C%E4%B8%9A%E5%AD%A6%E9%99%A2" +
            "&baseurl=https%3A%2F%2Fh5cloud.17wanxiao.com%3A18443" +
            "&alipayBaseurl=https%3A%2F%2Fcloudpaygateway.59wanmei.com%3A8087"

    /**
     * 网络维修报修（`xsbx.gdkm.edu.cn`）。
     *
     * 实测：`/` → 302 `/rump_frontend/login/` → 再 302 到
     * `https://webvpn.gdkm.edu.cn:443/webvpn/<编码段>/<编码段>/cas_server/login?service=…`
     * 即**校内站走 WebVPN + 统一认证**。WebView 能把整条链跟完，用户在网页里过一遍
     * 统一认证即可；WebView 的 Cookie 会持久化，之后就不用再登了。
     */
    const val NET_REPAIR_URL = "https://xsbx.gdkm.edu.cn/"

    val campusServices: List<Entry> = listOf(
        Entry(
            key = "water_elec",
            title = "宿舍水电",
            subtitle = "剩余电量 / 用电明细（完美校园）",
            url = WATER_ELEC_DEFAULT_URL,
            withJwSession = false,
        ),
        Entry(
            key = "net_repair",
            title = "网络报修",
            subtitle = "宿舍网络故障报修（学校报修系统）",
            url = NET_REPAIR_URL,
            withJwSession = false,
        ),
    )

    /** 按 key 找入口（导航路由用） */
    fun entryOf(key: String): Entry? =
        (academicWeb + portalWeb + campusServices).firstOrNull { it.key == key }

    /** 所有网页直达入口（诊断页逐个探活用） */
    val webEntries: List<Entry> = academicWeb + portalWeb + campusServices
}
