package com.zzupocket.app.data.xuexitong

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest

/**
 * 学习通（超星）只读接口。
 *
 * 只有两个端点：
 *  - 登录 `POST https://passport2.chaoxing.com/fanyalogin`
 *  - 通知 `POST https://notice.chaoxing.com/pc/notice/getNoticeList`
 *
 * 刻意**不做任何写操作**（不交作业、不签退）：本 App 只做"把待办聚合到眼前"，
 * 交作业这类动作留在学习通官方端完成。
 *
 * 用 kotlinx-serialization 的 [JsonElement] 而不是 `org.json`：项目里已经有这套
 * 依赖，请求失败时也不必担心 `JSONObject` 对畸形输入的宽容度差异。
 */
class XuexitongApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val jar: XuexitongCookieJar,
    private val passportBase: String = PASSPORT_BASE,
    private val noticeBase: String = NOTICE_BASE,
) {

    /**
     * 在共享客户端（UA / 限频 / 日志拦截器都复用 [HttpClients]）上挂 Cookie：
     * 学习通的会话跨 `passport2` / `notice` / `mooc*` 多个子域，只有 [okhttp3.CookieJar]
     * 能按域自动带上，手拼请求头必漏。`followRedirects=true` 是有意的 ——
     * 会话失效时会被 302 到 passport 域，跟完再看最终 URL 才能判定"掉登录"。
     */
    private val http: OkHttpClient = client.newBuilder()
        .cookieJar(jar)
        .followRedirects(true)
        .build()

    // ---------------------------------------------------------------- 登录

    fun login(account: String, password: String): XuexitongLoginResult {
        val encryptedAccount = XuexitongCrypto.encrypt(account.trim())
        val encryptedPassword = XuexitongCrypto.encrypt(password)
        if (encryptedAccount.isEmpty() || encryptedPassword.isEmpty()) {
            return XuexitongLoginResult.Failure("账号或密码含无法编码的字符")
        }
        val form = FormBody.Builder()
            .add("fid", "-1")
            .add("uname", encryptedAccount)
            .add("password", encryptedPassword)
            .add("refer", "https%3A%2F%2Fi.chaoxing.com")
            .add("t", "true")
            .add("forbidotherlogin", "0")
            .add("validate", "")
            .add("doubleFactorLogin", "0")
            .add("independentId", "0")
            .build()
        val request = Request.Builder()
            .url("$passportBase/fanyalogin")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com")
            .post(form)
            .build()

        return try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return XuexitongLoginResult.Failure("学习通登录服务暂时不可用（${response.code}）")
                }
                // 响应体以 `<` 开头 = 返回了 HTML 页面，通常是触发了安全验证/滑块
                if (body.trimStart().startsWith("<")) {
                    return XuexitongLoginResult.Failure(
                        "学习通要求安全验证，请先在浏览器或官方 App 登录一次再重试",
                    )
                }
                val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: return XuexitongLoginResult.Failure("登录响应无法解析，可能是学习通改版了")
                val ok = root["status"]?.jsonPrimitive?.let { p ->
                    p.booleanOrNull ?: (p.intOrNull == 1)
                } ?: false
                val message = root["msg2"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: root["msg"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: if (ok) "登录成功" else "账号或密码错误"
                if (ok) XuexitongLoginResult.Success else XuexitongLoginResult.Failure(message)
            }
        } catch (e: IOException) {
            XuexitongLoginResult.Failure("网络不可达：${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ---------------------------------------------------------------- 通知

    /**
     * 拉通知列表。服务端已按时间倒序返回，`content` 即全文。
     *
     * @param pages 要翻几页（首次建基线多取一页，日常只取第一页以降低风控风险）
     */
    fun fetchNotices(pages: Int = 1): List<XuexitongNotice> {
        val result = mutableListOf<XuexitongNotice>()
        var cursor = ""
        var fetched = 0
        val limit = pages.coerceIn(1, 5)
        while (fetched < limit) {
            val form = FormBody.Builder()
                .add("type", "0")
                .add("notice_type", "0")
                .add("lastValue", cursor)
                .add("sort", "0")
                .add("folderUUID", "")
                .add("kw", "")
                .add("startTime", "")
                .add("endTime", "")
                .add("gKw", "")
                .add("gName", "")
                .add("year", "")
                .add("tag", "")
                .add("fidsCode", "")
                .add("filterSenderPuids", "")
                .add("filterTags", "")
                .build()
            val request = Request.Builder()
                .url("$noticeBase/pc/notice/getNoticeList")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://notice.chaoxing.com/pc/notice/myNotice")
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("X-Requested-With", "XMLHttpRequest")
                .post(form)
                .build()

            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                // 会话失效的三条判据：被跳到 passport 域 / 正文是 HTML / 明确提示未登录
                if (response.request.url.host.contains("passport") || body.trimStart().startsWith("<")) {
                    throw XuexitongSessionExpired()
                }
                if (!response.isSuccessful) {
                    throw IOException("通知服务暂时不可用（${response.code}）")
                }
                val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: throw IOException("通知接口返回的不是 JSON，可能已改版")
                if (!isStatusOk(root)) {
                    val msg = root["msg"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (msg.contains("登录") || msg.contains("失效") || msg.contains("未授权")) {
                        throw XuexitongSessionExpired()
                    }
                    throw IOException(msg.ifBlank { "通知接口返回失败" })
                }
                val notices = root["notices"] as? JsonObject
                val list = notices?.get("list") as? JsonArray
                list?.forEach { element ->
                    (element as? JsonObject)?.let { result += parseNotice(it) }
                }
                fetched++
                val next = notices?.get("lastGetId")?.jsonPrimitive?.contentOrNull.orEmpty()
                val lastPage = notices?.get("lastPage")?.jsonPrimitive?.let { p ->
                    p.booleanOrNull ?: (p.intOrNull == 1)
                } ?: false
                if (lastPage || next.isBlank() || next == cursor || list.isNullOrEmpty()) {
                    cursor = ""
                    fetched = limit
                } else {
                    cursor = next
                }
            }
        }
        return result.distinctBy { it.id }
    }

    private fun isStatusOk(root: JsonObject): Boolean {
        val status = root["status"] ?: return true
        val primitive = status as? JsonPrimitive ?: return true
        return primitive.booleanOrNull ?: (primitive.intOrNull == 1) ?: true
    }

    private fun parseNotice(item: JsonObject): XuexitongNotice {
        val title = XuexitongFormat.stripHtml(text(item, "title"))
        val content = XuexitongFormat.stripHtml(text(item, "content"))
        val sender = XuexitongFormat.stripHtml(text(item, "createrName"))
        val timeText = text(item, "completeTime").ifBlank { text(item, "createTime") }
        val id = ID_KEYS.asSequence()
            .map { text(item, it) }
            .firstOrNull { it.isNotBlank() }
            ?: sha256("$title|$timeText|$sender").take(32)
        val attachment = parseAttachment(text(item, "attachment"))
        val category = XuexitongFormat.classify(title, content)
        return XuexitongNotice(
            id = id,
            title = title,
            content = content,
            sender = sender,
            timeText = timeText,
            timeMillis = XuexitongFormat.parseTime(timeText),
            serverUnread = readState(item),
            category = category,
            deadline = XuexitongFormat.extractDeadline(title, content),
            attachmentName = attachment?.name.orEmpty(),
            attachmentUrl = attachment?.url.orEmpty(),
            attachmentKind = attachment?.kind.orEmpty(),
        )
    }

    private data class Attachment(val name: String, val url: String, val kind: String)

    /**
     * 附件字段是个**字符串化的 JSON**（不是对象），两种形态：
     * `att_web`（作业/考试，带访问链接）与 `att_clouddisk`（云盘文件）。
     */
    private fun parseAttachment(raw: String): Attachment? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "[]" || trimmed == "null") return null
        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        val first = when (element) {
            is JsonArray -> element.firstOrNull() as? JsonObject
            is JsonObject -> element
            else -> null
        } ?: return null

        (first["att_web"] as? JsonObject)?.let { web ->
            return Attachment(
                name = prim(web, "title").ifBlank { prim(web, "atypeName") },
                url = prim(web, "url"),
                kind = prim(web, "examOrWork").ifBlank { "work" },
            )
        }
        (first["att_clouddisk"] as? JsonObject)?.let { disk ->
            return Attachment(
                name = prim(disk, "name"),
                url = prim(disk, "downPath"),
                kind = "file",
            )
        }
        return null
    }

    /** `isread` 的形态在线上见过 bool / 数字 / 字符串三种，缺字段时按未读处理 */
    private fun readState(item: JsonObject): Boolean {
        val element = item["isread"] ?: return true
        val primitive = element as? JsonPrimitive ?: return true
        return when {
            primitive.booleanOrNull != null -> !primitive.booleanOrNull!!
            primitive.intOrNull != null -> primitive.intOrNull == 0
            else -> {
                val text = primitive.contentOrNull.orEmpty()
                text == "0" || text.equals("false", ignoreCase = true)
            }
        }
    }

    private fun text(item: JsonObject, key: String): String = prim(item, key)

    private fun prim(obj: JsonObject, key: String): String {
        val element: JsonElement = obj[key] ?: return ""
        return (element as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val PASSPORT_BASE = "https://passport2.chaoxing.com"
        const val NOTICE_BASE = "https://notice.chaoxing.com"

        /** 与网页端一致；学习通对 UA 不敏感，但带上能少踩风控 */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Mobile Safari/537.36"

        /** 通知 id 的取值优先级：不同版本接口给的字段名不一样，都得试 */
        val ID_KEYS = listOf("idCode", "uuid", "id", "noticeId", "noticeid", "notice_id", "noticeID")
    }
}
