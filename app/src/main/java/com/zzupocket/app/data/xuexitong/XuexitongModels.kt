package com.zzupocket.app.data.xuexitong

import kotlinx.serialization.Serializable

/**
 * 学习通通知中心的一条消息（作业 / 签到 / 公告 / 其他）。
 *
 * 字段与 `notice.chaoxing.com/pc/notice/getNoticeList` 返回的结构对应；
 * 接口的 `content` 已经是**全文**（不是摘要），所以详情不用再发请求。
 */
@Serializable
data class XuexitongNotice(
    val id: String,
    val title: String,
    val content: String = "",
    val sender: String = "",
    val timeText: String = "",
    /** 服务端时间解析出的毫秒；0 = 解析失败 */
    val timeMillis: Long = 0L,
    /** 服务端未读标记 */
    val serverUnread: Boolean = true,
    val category: NoticeCategory = NoticeCategory.OTHER,
    /** 从标题/正文里抠出来的截止时间原文（如「10月30日 23:59」） */
    val deadline: String? = null,
    val attachmentName: String = "",
    val attachmentUrl: String = "",
    /** `work` = 作业/考试，`file` = 云盘附件 */
    val attachmentKind: String = "",
) {
    /** 列表里显示的标题：去掉「作业:」「【作业】」这类与类型徽标重复的前缀 */
    val displayTitle: String get() = XuexitongFormat.cleanTitle(title, category)

    /** 正文首行，给卡片做一行预览 */
    val preview: String
        get() = XuexitongFormat.cleanContent(content, title, attachmentName)
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

    /** 发送者 → 「张老师」；系统账号返回空串（不显示） */
    val senderLabel: String get() = XuexitongFormat.senderLabel(sender)
}

@Serializable
enum class NoticeCategory(val label: String) {
    /** 作业 / 测验 / 实验报告 / 考试 */
    HOMEWORK("作业"),

    /** 签到（手势 / 位置 / 扫码 / 签到码） */
    SIGNIN("签到"),

    /** 公告 / 调课 / 资料 */
    ANNOUNCEMENT("公告"),

    OTHER("通知"),
}

/** 登录结果：成功/失败都带一句能给用户看的话 */
sealed interface XuexitongLoginResult {
    data object Success : XuexitongLoginResult
    data class Failure(val message: String) : XuexitongLoginResult
}

/** 一次刷新的结果。刻意区分"要重新登录"和"网络挂了"：前者点一下能修，后者只能等。 */
sealed interface XuexitongRefresh {
    data class Success(
        val notices: List<XuexitongNotice>,
        val unreadCount: Int,
        /** 本次新出现的未读（首次抓取恒为空：只建基线，不把历史未读当新消息） */
        val fresh: List<XuexitongNotice>,
    ) : XuexitongRefresh

    data class NeedLogin(val message: String) : XuexitongRefresh
    data class Failure(val message: String) : XuexitongRefresh
    data object NotConfigured : XuexitongRefresh
}

/** 会话失效：登录态被服务端清掉，必须重登（不是网络问题） */
class XuexitongSessionExpired(message: String = "学习通登录已失效，请重新登录") : Exception(message)
