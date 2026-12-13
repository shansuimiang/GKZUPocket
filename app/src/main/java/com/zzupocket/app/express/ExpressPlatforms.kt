package com.zzupocket.app.express

import android.content.Context
import com.zzupocket.app.express.core.model.Platform
import com.zzupocket.app.express.platform.api.NetDebug
import com.zzupocket.app.express.platform.api.PlatformAdapter
import com.zzupocket.app.express.platform.jd.JdAdapter
import com.zzupocket.app.express.platform.pdd.PddAdapter
import com.zzupocket.app.express.platform.pdd.PddAntiContent
import com.zzupocket.app.express.platform.pdd.PddQrClient
import com.zzupocket.app.express.platform.sf.SfAdapter
import com.zzupocket.app.express.platform.taobao.TaobaoAdapter

/**
 * 平台注册表（原 MaShangQu 的 Hilt PlatformRegistryModule 手动化）。
 *
 * 原工程用 Hilt 收集全部 PlatformAdapter；宿主 App 没有 Hilt，
 * 这里用一个普通类把适配器装起来，构造参数与原来的 provide 方法一一对应。
 *
 * 按需求只保留四平台：拼多多 / 淘宝 / 京东 / 顺丰。如意邻里已整体移除。
 */
class ExpressPlatforms(context: Context) {

    private val appContext = context.applicationContext

    /** 拼多多隐藏 WebView（生成 anti-content），PDD 适配器与二维码登录共用同一个实例 */
    val pddAntiContent: PddAntiContent = PddAntiContent(appContext)

    /** 拼多多扫码登录客户端（genQr → checkQr 轮询 → authTicket 换凭据） */
    val pddQrClient: PddQrClient = PddQrClient(pddAntiContent)

    val pdd: PddAdapter = PddAdapter(pddAntiContent)
    val taobao: TaobaoAdapter = TaobaoAdapter()
    val jd: JdAdapter = JdAdapter()
    val sf: SfAdapter = SfAdapter()

    /** 与平台枚举顺序一致，UI 直接遍历 */
    val adapters: Map<Platform, PlatformAdapter> = linkedMapOf(
        Platform.PDD to pdd,
        Platform.TAOBAO to taobao,
        Platform.JD to jd,
        Platform.SF to sf,
    )

    fun adapterOf(platform: Platform): PlatformAdapter? = adapters[platform]

    init {
        // 与原 AggApp 一致：debug 包才开全量请求日志
        val debuggable = (appContext.applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        NetDebug.enabled = debuggable
        NetDebug.withBody = debuggable
    }
}
