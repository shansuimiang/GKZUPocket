package com.zzupocket.app.data.gdkm.sxqn

import com.zzupocket.app.core.AppError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup

/** 将 SXQN1 的 JSON 包转成原生页面需要的模型。 */
object SxqnParser {
    private val json = Json { isLenient = true }

    /**
     * 未登录时该系统常返回空正文、空对象或登录 HTML，而不是明确的 401。
     * 这些情况统一交给上层重走单点登录；其它业务错误不能被吞成空列表。
     */
    fun envelope(body: String): JsonObject {
        if (body.isBlank()) throw AppError.ReLoginRequired("十项全能会话已失效")
        val trimmed = body.trimStart()
        if (trimmed.startsWith("<html", ignoreCase = true) ||
            trimmed.startsWith("<!doctype", ignoreCase = true)
        ) {
            throw AppError.ReLoginRequired("十项全能登录已失效")
        }
        val root = try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (e: Throwable) {
            if (body.contains("<html", ignoreCase = true) || body.contains("<!doctype", ignoreCase = true)) {
                throw AppError.ReLoginRequired("十项全能登录已失效")
            }
            throw AppError.Parse("十项全能接口返回的不是 JSON", e)
        } ?: throw AppError.Parse("十项全能接口格式异常")

        if (root.isEmpty()) throw AppError.ReLoginRequired("十项全能会话已失效")
        val code = root.int("code")
        if (code != null && code != 0 && code != 200) {
            val message = root.str("msg").orEmpty()
            if (code == 401 || code == 403 || code == 1001 ||
                (code == 500 && (message.contains("登录") || message.contains("登陆")))
            ) {
                throw AppError.ReLoginRequired("十项全能登录已失效")
            }
            throw AppError.Server(code, message.takeIf { it.isNotBlank() } ?: "十项全能接口返回错误 $code")
        }
        val data = root["data"]
        if (data == null || data is JsonNull) {
            throw AppError.ReLoginRequired("十项全能会话已失效，请重新连接")
        }
        return root
    }

    fun report(envelope: JsonObject, fallbackStuCard: String): SxqnReport {
        val data = envelope["data"] as? JsonObject
            ?: throw AppError.Parse("成长报告格式异常")
        val aspects = listOf(
            "德育" to "dy",
            "智育" to "zy",
            "体育" to "ty",
            "美育" to "my",
            "劳育" to "ly",
        ).mapNotNull { (label, key) ->
            val aspect = data[key] as? JsonObject ?: return@mapNotNull null
            SxqnAspect(
                label = label,
                score = aspect.num("total"),
                bonus = aspect.num("bonus"),
                deduction = aspect.num("deduction"),
                scoreLine = aspect.num("scoreLine"),
                warning = aspect.str("warning").orEmpty(),
                items = items(aspect["sxqnDetails"] as? JsonArray),
            )
        }
        return SxqnReport(
            stuName = data.str("stuName").orEmpty(),
            stuCard = data.str("stuCard")?.takeIf { it.isNotBlank() } ?: fallbackStuCard,
            className = data.str("className").orEmpty(),
            baseScore = data.num("baseScore"),
            totalScore = data.num("totalScore"),
            schoolSort = data.str("schoolSort").orEmpty(),
            collegeSort = data.str("collegeSort").orEmpty(),
            gradeSort = data.str("njSort").orEmpty(),
            majorSort = data.str("majorSort").orEmpty(),
            classSort = data.str("classSort").orEmpty(),
            aspects = aspects,
        )
    }

    fun scores(envelope: JsonObject): List<SxqnScore> = rows(envelope).map { row ->
        SxqnScore(
            type = row.str("类型").orEmpty(),
            score = row.num("分值"),
            schoolRank = row.str("全校排名").orEmpty(),
            schoolTotal = row.str("全校人数").orEmpty(),
            collegeRank = row.str("学院排名").orEmpty(),
            collegeTotal = row.str("学院人数").orEmpty(),
            gradeRank = row.str("年级排名").orEmpty(),
            gradeTotal = row.str("年级人数").orEmpty(),
            majorRank = row.str("专业排名").orEmpty(),
            majorTotal = row.str("专业人数").orEmpty(),
            classRank = row.str("班级排名").orEmpty(),
            classTotal = row.str("班级人数").orEmpty(),
        )
    }

    fun dynamics(envelope: JsonObject): List<SxqnDynamic> = rows(envelope).map { row ->
        val teacher = row.str("teaName").orEmpty()
        val department = row.str("teaDepart").orEmpty()
        SxqnDynamic(
            time = shortTime(row.str("createTime").orEmpty()),
            by = if (department.isBlank()) teacher else "$teacher（$department）",
            type = row.str("type").orEmpty(),
            detailName = row.str("detailName").orEmpty(),
            activityName = row.str("activityName").orEmpty(),
            score = row.num("score"),
            note = cleanHtml(row.str("note").orEmpty()),
        )
    }

    fun activities(envelope: JsonObject): List<SxqnActivity> = rows(envelope).map { row ->
        SxqnActivity(
            id = row.str("id").orEmpty(),
            title = row.str("activityTheme").orEmpty(),
            module = row.str("activeModule").orEmpty(),
            level = row.str("activityLevel").orEmpty(),
            dept = row.str("sponsorDepartment").orEmpty(),
            teacher = row.str("hostTeacher").orEmpty(),
            venue = row.str("activeVenue").orEmpty(),
            time = row.str("activeTime").orEmpty().substringBefore('T'),
            status = row.str("checkStuta").orEmpty(),
            evaluate = row.str("isEvaluate").orEmpty(),
            score = row.numOrNull("score"),
            detail = row.str("detail").orEmpty(),
        )
    }

    private fun rows(envelope: JsonObject): List<JsonObject> {
        val array = envelope["data"] as? JsonArray
            ?: throw AppError.Parse("十项全能列表格式异常")
        return array.mapNotNull { it as? JsonObject }
    }

    private fun items(array: JsonArray?): List<SxqnItem> =
        array.orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            SxqnItem(
                name = item.str("name").orEmpty(),
                type = item.str("type").orEmpty(),
                kind = item.str("boOrde").orEmpty(),
                note = item.str("note")?.takeIf { it.isNotBlank() }
                    ?: item.str("activity").orEmpty(),
                score = item.num("score"),
            )
        }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeUnless { it == "null" }

    private fun JsonObject.num(key: String): Double = numOrNull(key) ?: 0.0

    private fun JsonObject.numOrNull(key: String): Double? =
        str(key)?.replace("%", "")?.trim()?.toDoubleOrNull()

    private fun JsonObject.int(key: String): Int? =
        str(key)?.trim()?.toIntOrNull()

    private fun cleanHtml(value: String): String =
        if (value.isBlank()) "" else Jsoup.parseBodyFragment(value).text().trim()

    private fun shortTime(value: String): String =
        value.replace("上午", " AM").replace("下午", " PM").substringBefore('.').trim()
}
