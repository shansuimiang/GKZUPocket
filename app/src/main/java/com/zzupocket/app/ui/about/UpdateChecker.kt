package com.zzupocket.app.ui.about

import com.zzupocket.app.core.net.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * 「关于」页用到的外部链接与 GitHub 版本检查。
 *
 * 只读 GitHub 的公开 API，不带任何凭证、不写本地文件；仓库还没发过 release 时按
 * 「已是最新」处理，不让用户看到一个红色的错误。
 */
object UpdateChecker {

    /** 开源许可：代码仓库（作者 3beuml）。 */
    const val OPEN_SOURCE_URL = "https://github.com/3beuml/ZZUPocket"

    /** 检查更新失败或已有新版本时，让用户去看的 Release 列表页。 */
    const val RELEASES_PAGE = "https://github.com/shansuimiang/GKZUPocket/releases"

    /** 第三方仓库（123 云盘）下载页。 */
    const val THIRD_PARTY_URL = "https://1843795343.share.123pan.cn/123pan/NgwbTd-7ZheA"

    private const val OWNER = "shansuimiang"
    private const val REPO = "GKZUPocket"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=10"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * 检查结果。[note] 是直接给用户看的一句话，网络异常、404、解析失败都归一到这里。
     */
    data class Info(
        val latestTag: String?,
        val hasUpdate: Boolean,
        val note: String,
    )

    suspend fun check(current: String): Info = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "GKZU-$current")
            .get()
            .build()
        try {
            HttpClients.gdkmData.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val note = if (response.code == 404) {
                        "仓库还没有发布版本"
                    } else {
                        "检查失败（HTTP ${response.code}）"
                    }
                    return@withContext Info(null, false, note)
                }
                val body = response.body?.string().orEmpty()
                val tags = runCatching {
                    json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
                        (element as? JsonObject)?.get("tag_name")?.jsonPrimitive?.content
                    }
                }.getOrNull()
                if (tags == null) return@withContext Info(null, false, "GitHub 返回的内容看不懂")

                val newest = tags
                    .filter { it.isNotBlank() }
                    .maxWithOrNull(Comparator { a, b -> compareVersions(a, b) })
                if (newest == null) return@withContext Info(null, false, "仓库还没有发布版本")

                if (isNewer(newest, current)) {
                    Info(newest, true, "有新版本 $newest，点「去下载」")
                } else {
                    Info(newest, false, "已是最新版本（$current）")
                }
            }
        } catch (e: Exception) {
            Info(null, false, "网络不通：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** `v1.2.3` / `1.2.3-beta` → `[1, 2, 3]`；非数字段按 0。 */
    internal fun parts(version: String): List<Int> =
        version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .split('.')
            .map { it.toIntOrNull() ?: 0 }
            .ifEmpty { listOf(0) }

    internal fun compareVersions(a: String, b: String): Int {
        val left = parts(a)
        val right = parts(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 } - right.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    internal fun isNewer(latest: String, current: String): Boolean = compareVersions(latest, current) > 0
}
