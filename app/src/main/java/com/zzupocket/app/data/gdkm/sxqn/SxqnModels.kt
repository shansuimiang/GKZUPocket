package com.zzupocket.app.data.gdkm.sxqn

/** 十项全能自己的内存会话，只保存学校要求的 Cookie 串。 */
data class SxqnTicket(
    val cookie: String,
    val savedAt: Long = System.currentTimeMillis(),
    /** 从 Login/getUserMsg 读回的本人学号，避免信任本地残留账号。 */
    val stuCard: String? = null,
) {
    val expired: Boolean
        get() = System.currentTimeMillis() - savedAt > TTL_MS

    companion object {
        // 服务端通常更早失效；这里只作本地兜底，真正失效时仍会重新走 SSO。
        const val TTL_MS = 6L * 60L * 60L * 1000L
    }
}

data class SxqnItem(
    val name: String,
    val type: String,
    val kind: String,
    val note: String,
    val score: Double,
)

data class SxqnAspect(
    val label: String,
    val score: Double,
    val bonus: Double,
    val deduction: Double,
    val scoreLine: Double,
    val warning: String,
    val items: List<SxqnItem>,
) {
    val passed: Boolean get() = score >= scoreLine && !warning.contains("未修读")
}

data class SxqnReport(
    val stuName: String,
    val stuCard: String,
    val className: String,
    val baseScore: Double,
    val totalScore: Double,
    val schoolSort: String,
    val collegeSort: String,
    val gradeSort: String,
    val majorSort: String,
    val classSort: String,
    val aspects: List<SxqnAspect>,
)

data class SxqnScore(
    val type: String,
    val score: Double,
    val schoolRank: String,
    val schoolTotal: String,
    val collegeRank: String,
    val collegeTotal: String,
    val gradeRank: String = "",
    val gradeTotal: String = "",
    val majorRank: String,
    val majorTotal: String,
    val classRank: String,
    val classTotal: String,
)

data class SxqnDynamic(
    val time: String,
    val by: String,
    val type: String,
    val detailName: String,
    val activityName: String,
    val score: Double,
    val note: String,
)

data class SxqnActivity(
    val id: String,
    val title: String,
    val module: String,
    val level: String,
    val dept: String,
    val teacher: String,
    val venue: String,
    val time: String,
    val status: String,
    val evaluate: String,
    val score: Double?,
    val detail: String,
)
