package com.zzupocket.app.data.gdkm.academic

/** 教务首页顶部的原生功能分类。 */
enum class AcademicCategory(val label: String) {
    GRADES("成绩"),
    EXAMS("考试"),
    CREDITS("学分"),
    CLASSROOM("教室"),
    PROFILE("学籍"),
    SXQN("十项全能"),
    SERVICES("服务"),
}

enum class AcademicMethod { GET, POST }
enum class AcademicFormat { JSON, HTML }

/** 一个需要展示的字段；key 是学校原始 JSON 字段名，label 是 App 里的中文名称。 */
data class AcademicField(val key: String, val label: String)

/**
 * 已实测的教务只读端点。
 *
 * 这里只登记查询，不包含选课、退课、申请、评教等写操作。UI 与网络层共用这份配置，
 * 避免入口名称、参数和字段标签散落多处。
 */
enum class AcademicFeature(
    val category: AcademicCategory,
    val title: String,
    val subtitle: String,
    val path: String,
    val params: Map<String, String> = emptyMap(),
    val fields: List<AcademicField> = emptyList(),
    val termParameter: String? = null,
    val termRequired: Boolean = false,
    val method: AcademicMethod = AcademicMethod.GET,
    val format: AcademicFormat = AcademicFormat.JSON,
) {
    LEVEL_EXAM(
        AcademicCategory.GRADES, "等级考试成绩", "英语、计算机等等级考试记录",
        "/jsxsd/kscj/djkscj_list", pageParams("type" to "listData"),
        fields(
            "skkcdjmc" to "考级课程", "fslcj" to "总成绩", "djlzcj" to "总等级",
            "skcjdj" to "成绩等级", "fslbscj" to "笔试成绩", "fslsjcj" to "机试成绩",
            "kssj" to "开始时间", "jssj" to "结束时间", "shzt" to "审核状态", "bz" to "备注",
        ),
    ),

    EXAM_PLAN(
        AcademicCategory.EXAMS, "集中考试安排", "考试时间、考场、座位号和准考证号",
        "/jsxsd/xsks/xsksap_list", pageParams(),
        fields(
            "kskcmc" to "课程名称", "kssj" to "考试时间", "ksccmc" to "考试场次",
            "js_mc" to "考场", "zwh" to "座位号", "zkzh" to "准考证号",
            "jsxm" to "授课教师", "xqmc" to "校区", "ksxq" to "考试校区", "bzywmc" to "备注",
        ),
        termParameter = "xnxqid",
    ),
    CLASS_EXAM(
        AcademicCategory.EXAMS, "随堂考试", "随堂、提前期末和平时考察安排",
        "/jsxsd/xsks/xsstk_list", pageParams(),
        fields(
            "kc_mc" to "课程名称", "kssj" to "考试时间", "kszc" to "考试周次",
            "ksxq" to "星期", "ksjc" to "节次", "js_mc" to "考试教室",
            "jkls" to "监考老师", "ks_mc" to "考试类型", "stkbz" to "备注",
        ),
        termParameter = "xnxqid",
    ),
    SCHEDULE_CHANGES(
        AcademicCategory.EXAMS, "调停课明细", "查看课程调整前后的时间、地点与原因",
        "/jsxsd/xskb/loadTtkMxList", pageParams(),
        fields(
            "kcmc" to "课程名称", "teacher_name" to "教师", "dkbzmc" to "调整类型",
            "ykkzc" to "原周次", "ykcsj" to "原时间", "yjsmc" to "原地点",
            "xkkzc" to "新周次", "kcsj" to "新时间", "jsmc" to "新地点",
            "tkyy" to "调整原因", "shzt" to "审核状态", "ktmc" to "班级",
        ),
        termParameter = "xnxqid",
    ),

    ACADEMIC_PROGRESS(
        AcademicCategory.CREDITS, "学业完成情况", "要求、已修、正修读和还需学分",
        "/jsxsd/xxwcqk/xxwcqkOnkctx.do", mapOf("isdb" to "0"),
        format = AcademicFormat.HTML,
    ),
    COURSE_PLAN(
        AcademicCategory.CREDITS, "教学执行计划", "本专业课程、学分、学时和考核方式",
        "/jsxsd/pyfa/pyfa_query", pageParams("islist" to "1"),
        fields(
            "kc_mc" to "课程名称", "kch" to "课程编号", "kkxq" to "开课学期",
            "kctxmc" to "课程体系", "kcxz_mc" to "课程性质", "kclb_mc" to "课程属性",
            "xf" to "学分", "zxs" to "总学时", "khlb_mc" to "考核方式", "yx_mc" to "开课单位",
        ),
        termParameter = "kkxq",
    ),
    TEACHING_PROGRESS(
        AcademicCategory.CREDITS, "教学进程", "按学期和周次查看教学进程安排",
        "/jsxsd/pyfa/pyfajc_query", mapOf("type" to "seach"),
        termParameter = "xnxq", termRequired = true, method = AcademicMethod.POST,
    ),
    GRADUATION(
        AcademicCategory.CREDITS, "毕业情况", "毕业结论、毕业时间和证书信息",
        "/jsxsd/xxwcqk/byqkcx.do", pageParams("initType" to "toData"),
        fields(
            "vbylxjg" to "毕业类型", "byshjlmc" to "毕业结论", "byjb" to "毕业届别",
            "byrq" to "毕业日期", "byzh" to "毕业证书编号",
        ),
    ),
    INNOVATION_CREDITS(
        AcademicCategory.CREDITS, "创新学分", "已认定或申报的创新学分记录",
        "/jsxsd/pyfa/cxxf_list", pageParams(),
        fields(
            "xmmc" to "项目名称", "xmbh" to "项目编号", "xf" to "学分",
            "dmmc" to "学分类型", "xqmc" to "学期", "zb" to "备注",
        ),
    ),

    TEACHING_SCHEDULE(
        AcademicCategory.CLASSROOM, "授课安排", "按课程或教师查询授课计划",
        "/jsxsd/xkgl/skjhxx", pageParams(),
        fields(
            "kcmc" to "课程名称", "kch" to "课程编号", "skbj" to "上课班级",
            "xkrs" to "上课人数", "zxs" to "总学时", "ksdw" to "开课单位",
        ),
        termParameter = "xnxqid",
    ),
    ROOM_LOANS(
        AcademicCategory.CLASSROOM, "教室借用记录", "本人或可见的借用审核记录",
        "/jsxsd/jsjynew/jsjyjl_list", pageParams(),
        fields(
            "jsmc" to "教室", "jysj" to "借用时间", "kcsj" to "使用时间",
            "kkzc" to "周次", "jyyy" to "借用原因", "shzt" to "审核状态",
            "jzwmc" to "教学楼", "xqmc" to "校区",
        ),
        termParameter = "xnxqh",
    ),

    STATUS_WARNING(
        AcademicCategory.PROFILE, "学籍预警", "预警条件、实际值和处理结果",
        "/jsxsd/xsxj/xsyjxx_list.do", pageParams(),
        fields(
            "xjmc" to "预警名称", "xnxq" to "预警学期", "yjtj" to "预警条件",
            "sjz" to "实际值", "cljg" to "处理结果", "tsxx" to "提示信息",
        ),
    ),
    STATUS_CHANGES(
        AcademicCategory.PROFILE, "学籍异动", "转专业、休学、复学等异动记录",
        "/jsxsd/xsxj/xsydxx.do", pageParams("type" to "list"),
        fields(
            "ydlb" to "异动类别", "zszt" to "终审状态", "yxy" to "原院系", "xxy" to "新院系",
            "yzy" to "原专业", "xzy" to "新专业", "ybj" to "原班级", "xbj" to "新班级",
            "yzt" to "原状态", "xzt" to "新状态", "yxj" to "原学籍", "xxj" to "新学籍",
        ),
        termParameter = "xnxq",
    ),

    COURSE_SELECTIONS(
        AcademicCategory.SERVICES, "选课结果", "已选课程、上课时间、地点和教师",
        "/jsxsd/xkgl/loadXsxkjgList", pageParams("lx" to "xkrz", "type" to "list"),
        fields(
            "kc_mc" to "课程名称", "kch" to "课程编号", "xm" to "授课教师",
            "ktmc" to "教学班", "sksj" to "上课时间", "skdd" to "上课地点",
            "xf" to "学分", "zxs" to "总学时", "kclb_mc" to "课程属性",
            "kcxz_mc" to "课程性质", "yx_mc" to "开课单位",
        ),
        termParameter = "xnxqid",
    ),
    PRESELECTED_COURSES(
        AcademicCategory.SERVICES, "学生预选", "预选课程组和已选情况",
        "/jsxsd/xkgl/loadYxxkList", pageParams(),
    ),
    ATTENDANCE(
        AcademicCategory.SERVICES, "学生考勤", "按学期查看个人考勤结果",
        "/jsxsd/kqgl/xskq_list.do", pageParams("islist" to "1"),
        fields(
            "kcmc" to "课程名称", "kqjg" to "考勤结果", "kqsj" to "考勤时间",
            "xnxq" to "学年学期", "zc" to "周次", "xq" to "星期", "jc" to "节次",
            "bj" to "班级", "skjs" to "授课教师", "xss" to "学时数",
        ),
        termParameter = "xnxq",
    ),
    TEXTBOOKS(
        AcademicCategory.SERVICES, "教材账目", "教材领用、定价、实洋和差额明细",
        "/jsxsd/nxsjc/jczmxx", pageParams("type" to "list"),
        fields(
            "jcmc" to "教材名称", "isbn" to "ISBN", "jczz" to "作者", "cbsmc" to "出版社",
            "jcdj" to "定价", "ckzk" to "参考折扣", "ffcs" to "发放册数", "sy" to "实洋",
            "jcbc" to "教材版次", "xqmc" to "学期",
        ),
        termParameter = "xnxqid",
    ),
    FEES(
        AcademicCategory.SERVICES, "缴费信息", "各批次应缴金额、缴款码和缴费状态",
        "/jsxsd/xfxfgl/xsjfck", pageParams("type" to "1"),
        fields("pcmc" to "缴费批次", "zj" to "总计", "isjf" to "缴费状态", "jkm" to "缴款码"),
    ),
    TEACHING_CALENDAR(
        AcademicCategory.SERVICES, "教学日历", "全学期周次与每日日期对照",
        "/jsxsd/jxzl/jxzl_query", format = AcademicFormat.HTML, termParameter = "xnxq",
    ),
    NOTICES(
        AcademicCategory.SERVICES, "教务公告", "已接收的教务公告",
        "/jsxsd/ggly/ysgg_query", pageParams("type" to "list"),
        fields("title" to "标题", "gglbname" to "公告类别", "cjr" to "发布人"),
    ),
    MESSAGES(
        AcademicCategory.SERVICES, "站内消息", "教务系统发送的消息通知",
        "/jsxsd/ggly/xxtz_query", pageParams("type" to "list"),
        fields("xxnr" to "消息内容", "ywmc" to "业务名称", "sqsj" to "发送时间"),
    ),
    RECEIVED_MESSAGES(
        AcademicCategory.SERVICES, "已收留言", "查看已接收的留言",
        "/jsxsd/ggly/ysly_query", pageParams("type" to "list"),
        fields("ggbt" to "留言标题", "gglbname" to "留言类别", "cjr" to "创建人"),
    ),
    ;

    val routeName: String get() = name
}

private fun pageParams(vararg extra: Pair<String, String>): Map<String, String> =
    linkedMapOf("pageNum" to "1", "pageSize" to "100").apply { putAll(extra) }

private fun fields(vararg items: Pair<String, String>): List<AcademicField> =
    items.map { AcademicField(it.first, it.second) }
