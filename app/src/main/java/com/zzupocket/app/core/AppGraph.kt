package com.zzupocket.app.core

import android.content.Context
import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.auth.GdkmAicClient
import com.zzupocket.app.data.auth.GdkmCasClient
import com.zzupocket.app.data.auth.TokenStore
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.prefs.FocusPrefsStore
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.gdkm.GdkmScheduleClient
import com.zzupocket.app.data.gdkm.GdkmGradeClient
import com.zzupocket.app.data.gdkm.GdkmAcademicClient
import com.zzupocket.app.data.gdkm.GdkmWaterElecClient
import com.zzupocket.app.data.gdkm.sxqn.SxqnClient
import com.zzupocket.app.data.gdkm.sxqn.SxqnRepository
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.data.xuexitong.XuexitongRepository
import com.zzupocket.app.core.net.HttpClients
import com.zzupocket.app.focus.PomodoroEngine
import com.zzupocket.app.focus.PomodoroNotifications
import kotlinx.serialization.json.Json

/**
 * 极简手动依赖容器（广东科贸职业学院版）。
 *
 * 刻意不上 Hilt：依赖不多，各 Repository/Client 已经是构造器注入的写法，
 * 后续要换注入框架改动面也很小。
 */
object AppGraph {

    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 给需要在非 Composable 环境里拿 Context 的地方用（比如 ViewModel 清理背景图文件） */
    fun appContextOrNull(): Context? = if (::appContext.isInitialized) appContext else null

    val json: Json by lazy {
        Json {
            ignoreUnknownKeys = true   // 学校改版加字段不应该让 App 崩
            isLenient = true
            coerceInputValues = true
            encodeDefaults = true
        }
    }

    val tokenStore: TokenStore by lazy { TokenStore(appContext) }

    val uiPrefsStore: UiPrefsStore by lazy { UiPrefsStore(appContext) }

    /** 广东科贸职业学院统一身份认证（aic.gdkm.edu.cn/cas_server）：表单登录换会话 Cookie */
    val gdkmCasClient: GdkmCasClient by lazy { GdkmCasClient(HttpClients.gdkm) }

    /**
     * AIC 智能校园门户（aic.gdkm.edu.cn/log/eight）：独立登录通道 + 微信扫码。
     *
     * 与 [gdkmCasClient] 并存：门户登录拿到的会话进不了正方教务接口，但有它才能看
     * 门户里的网页版教务入口，也能把"密码初始/被锁"这类原因问出来。
     *
     * 用 [HttpClients.gdkmData]（自动跟跳）：门户单域内全是 302，逐跳手动跟没意义，
     * 而且 Cookie 都在同一个域里，跟完吸收最终响应即可。
     */
    val gdkmAicClient: GdkmAicClient by lazy { GdkmAicClient(HttpClients.gdkmData) }

    val db: AppDatabase by lazy { AppDatabase.get(appContext) }

    /**
     * 教务课表（正方 jsxsd 的 xskb 页面，HTML 解析）。
     *
     * 用 [HttpClients.gdkmData] 而不是 [HttpClients.gdkm]：业务页可以自动跟跳——
     * 正方会话失效时常常先 302 到 xsMainV 再吐登录页，跟完拿最终正文比手动跟更省事。
     */
    val gdkmScheduleClient: GdkmScheduleClient by lazy {
        GdkmScheduleClient(HttpClients.gdkmData)
    }

    /** 教务成绩 / 学籍（正方 jsxsd 的只读页面，HTML 解析） */
    val gdkmGradeClient: GdkmGradeClient by lazy {
        GdkmGradeClient(HttpClients.gdkmData)
    }

    /** 教务考试、学分、空教室、考勤、缴费等只读原生查询。 */
    val gdkmAcademicClient: GdkmAcademicClient by lazy {
        GdkmAcademicClient(HttpClients.gdkmData)
    }

    /** 宿舍水电（完美校园 servlet，原生查询，不依赖微信） */
    val gdkmWaterElecClient: GdkmWaterElecClient by lazy {
        GdkmWaterElecClient(HttpClients.gdkmData)
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(tokenStore, gdkmCasClient, gdkmAicClient, gdkmScheduleClient)
    }

    /** 十项全能单点登录必须逐跳收集 Cookie，因此使用不自动跟随重定向的客户端。 */
    val sxqnClient: SxqnClient by lazy { SxqnClient(HttpClients.gdkm) }

    val sxqnRepository: SxqnRepository by lazy {
        SxqnRepository(authRepository, sxqnClient)
    }

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(db, gdkmScheduleClient, authRepository, tokenStore)
    }

    val focusRepository: FocusRepository by lazy { FocusRepository(db) }

    val focusPrefsStore: FocusPrefsStore by lazy { FocusPrefsStore(appContext, json) }

    /**
     * 学习通（超星）：作业/签到/公告通知的只读聚合。
     *
     * 与学校教务的 [authRepository] 是**两套独立账号**：这里用超星自己的
     * 手机号/学号登录（`passport2.chaoxing.com/fanyalogin`），凭据单独存在
     * 加密文件 `secure_xuexitong` 里，退出教务不会动它。
     */
    val xuexitongRepository: XuexitongRepository by lazy {
        XuexitongRepository(appContext, json)
    }

    val pomodoroNotifications: PomodoroNotifications by lazy { PomodoroNotifications(appContext) }

    val pomodoroEngine: PomodoroEngine by lazy {
        PomodoroEngine(
            context = appContext,
            prefs = focusPrefsStore,
            repo = focusRepository,
            notifier = pomodoroNotifications,
        )
    }
}
