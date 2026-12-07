package com.zzupocket.app.data.repo

import android.util.Log
import androidx.room.withTransaction
import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.CourseEntity
import com.zzupocket.app.data.db.CourseSessionEntity
import com.zzupocket.app.data.db.DisplayOverrideEntity
import com.zzupocket.app.data.db.KvCacheEntity
import com.zzupocket.app.data.db.PeriodEntity
import com.zzupocket.app.data.db.SemesterEntity
import com.zzupocket.app.data.db.TimetableSyncEntity
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.core.WeekStartDay
import com.zzupocket.app.data.gdkm.GdkmScheduleClient
import com.zzupocket.app.data.gdkm.QzTimetableParser
import com.zzupocket.app.data.gdkm.XskbParser
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.conflictDisplayKey
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Plan
import com.zzupocket.app.domain.PlanSpec
import com.zzupocket.app.domain.bigSectionOf
import com.zzupocket.app.domain.defaultPeriods
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.WeekAlignment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * 课表仓库。
 *
 * 设计要点：**拉一次整学期，之后全部本地算**。切周、课程详情、课程总览都不再发请求，
 * 所以课表页很快而且**离线可用**。
 *
 * 教学周号由服务端下发（每条上课记录自带 `weekIndex`），"今天的课"优先按**真实日期**匹配
 * ——这样学校调休/调课时不需要任何特殊处理。
 */
class ScheduleRepository(
    private val db: AppDatabase,
    private val gdkm: GdkmScheduleClient,
    private val auth: AuthRepository,
    private val tokenStore: com.zzupocket.app.data.auth.TokenStore,
) {

    // ── 同步 ─────────────────────────────────────────────────────────────

    /**
     * 同步学期。
     *
     * GDKM 教务（正方 jsxsd）**没有「学期列表」接口**：课表页一次只呈现当前学期，
     * 所以本地就一行学期（id 固定为 [GDKM_SEMESTER_ID]），每次同步用页面上的学期名覆盖它。
     *
     * 学期起始日：**教务主框架页给了当前第几周**（`2026-2027-1 第13周`），拿它反推第 1 周周一，
     * 比让用户猜开学日期靠谱得多。取不到才留 null，退回到 `WeekSettings` 那套兜底。
     */
    suspend fun refreshSemesters() {
        // withSession：会话可能已经被学校清掉，本地存着密码时先自动重登一次再来
        val (parsed, currentWeek) = auth.withSession { cookie ->
            val html = gdkm.fetchTimetableHtml(cookie)
            // 主框架页的「第 N 周」是学校自己的口径；失败不影响同步，所以单独吞掉异常
            XskbParser.parse(html) to runCatching { gdkm.fetchCurrentWeek(cookie) }.getOrNull()
        }

        val name = parsed.termName ?: DEFAULT_TERM_NAME
        val schoolYear = parsed.schoolYear ?: name.substringBefore('-')
        val weeks = (1..weeksCountOf(parsed.maxWeek)).toList()
        val startDate = currentWeek?.let {
            WeekMath.weekOneStart(LocalDate.now(), it.week, WeekStartDay.MONDAY).toString()
        }
        val now = System.currentTimeMillis()

        db.withTransaction {
            db.semesterDao().upsertAll(
                listOf(
                    SemesterEntity(
                        id = GDKM_SEMESTER_ID,
                        code = name,
                        nameZh = name,
                        schoolYear = schoolYear,
                        startDate = startDate,
                        endDate = null,
                        weekStartOnSunday = false,
                        weekIndicesCsv = weeks.joinToString(","),
                        isCurrent = true,
                        updatedAt = now,
                    ),
                ),
            )
            db.semesterDao().clearCurrent()
            db.semesterDao().markCurrent(GDKM_SEMESTER_ID)
        }
    }

    /** 总周次：课表里出现过的最大周优先；一个都没解析出来就按 [DEFAULT_WEEKS] 周（界面可改） */
    private fun weeksCountOf(maxWeek: Int): Int =
        (if (maxWeek > 0) maxWeek else DEFAULT_WEEKS).coerceIn(1, MAX_WEEKS)


    /**
     * 拉整学期课表并落库。
     *
     * 数据源：`GET /jsxsd/xskb/xskb_list.do?viweType=0`（正方课表页 HTML，带会话 Cookie），
     * 解析见 [XskbParser]。正方给的是**按周重复**的排课（一格 = 一门课 + 一串周次），
     * 而本地表结构是按「一条记录 = 一周」存的（周网格、今天、翻周都按 `weekIndex` 取），
     * 所以这里把每个周次展开成一行。
     *
     * 只清理 `source = "eas"`（教务来源的历史键名）的记录 —— **自定义日程不能被误删**。
     */
    suspend fun refreshCourseTable(semesterId: Int) {
        val html = auth.withSession { cookie -> gdkm.fetchTimetableHtml(cookie) }
        val parsed = XskbParser.parse(html)
        if (parsed.courses.isEmpty()) {
            // 「结构认得但没课」和「结构都不认得」要分开说：前者是学校还没排课/
            // 这周没课，用户等几天就好；后者才是真改版。混淆会让人白等或白慌。
            throw AppError.Parse(
                if (QzTimetableParser.looksLike(html)) {
                    "这个学期的课表是空的（学校可能还没排课），已保留上次缓存"
                } else {
                    "没从教务课表页解析出课程，页面结构可能变了（已保留上次缓存）"
                },
            )
        }

        val now = System.currentTimeMillis()
        val periods = defaultPeriods()
        val sessionEntities = mutableListOf<CourseSessionEntity>()

        parsed.courses.forEach { c ->
            val code = courseCodeOf(c.name)
            // 解析器给的是**小节**号（教务写「[1-4节]」「[9-10节]」），
            // 而作息表是 6 个大节，所以落库前折算成大节：1-2→1、3-4→2 … 11-12→6。
            val startBig = bigSectionOf(c.startUnit)
            val endBig = bigSectionOf(c.endUnit).coerceAtLeast(startBig)
            // 周次解析不出来（页面列没写周次）时按整学期铺开，总比整门课消失好
            val weeks = c.weeks.ifEmpty { (1..weeksCountOf(parsed.maxWeek)).toList() }
            weeks.forEach { week ->
                sessionEntities.add(
                    CourseSessionEntity(
                        id = sessionIdOf(
                            semesterId = semesterId,
                            courseCode = code,
                            weekIndex = week,
                            weekday = c.weekday,
                            startUnit = startBig,
                            date = null,
                            experiment = false,
                        ),
                        courseKey = courseKeyOf(semesterId, code),
                        semesterId = semesterId,
                        source = SOURCE_EAS,
                        courseName = c.name,
                        weekIndex = week,
                        weekday = c.weekday,
                        startUnit = startBig,
                        endUnit = endBig,
                        date = null,
                        startTime = timeOf(periods, startBig, start = true),
                        endTime = timeOf(periods, endBig, start = false),
                        teacherName = c.teacher,
                        roomText = c.room,
                        campusText = null,
                        color = null,
                        experiment = c.name.contains("实验") || c.name.contains("实训"),
                        updatedAt = now,
                    ),
                )
            }
        }

        val courseEntities = parsed.courses.groupBy { courseCodeOf(it.name) }.map { (code, list) ->
            CourseEntity(
                key = courseKeyOf(semesterId, code),
                semesterId = semesterId,
                code = code,
                nameZh = list.first().name,
                credits = 0.0,
                openDepartment = null,
                teachersCsv = list.mapNotNull { it.teacher }.distinct().joinToString(","),
                updatedAt = now,
            )
        }

        db.withTransaction {
            db.courseSessionDao().deleteEasBySemester(semesterId)
            db.courseDao().deleteBySemester(semesterId)
            db.courseDao().upsertAll(courseEntities)
            db.courseSessionDao().upsertAll(sessionEntities)
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(
                    source = SOURCE_EAS,
                    semesterId = semesterId,
                    fetchedAt = now,
                    lastError = null,
                    lastErrorAt = null,
                    contentHash = sessionEntities.map { e ->
                        "${e.weekIndex}|${e.weekday}|${e.startUnit}|${e.endUnit}|${e.courseName}|" +
                            "${e.roomText.orEmpty()}|${e.teacherName.orEmpty()}"
                    }.sorted().joinToString("\n").hashCode().toString(),
                    cacheVersion = CACHE_VERSION,
                ),
            )
        }
        logGridCollisions(sessionEntities)
    }

    /**
     * 课名 → 课程代码。
     *
     * 正方课表页只有课名、没有课程代码，而本地表用 `courseCode` 当聚合键
     * （课程总览、显示覆盖、冲突选择都按它分组）。课名去掉冒号即可当代码：
     * `courseKey = "学期:代码"`，冒号会破坏 `substringAfterLast(':')` 的反解。
     */
    private fun courseCodeOf(name: String): String =
        name.replace(":", "").replace("：", "").replace(" ", "").trim()

    /** 节次 → 时刻（`"08:00"`）；节次表里没有就返回 null（界面会退化成不显示时间） */
    private fun timeOf(periods: List<Period>, unit: Int, start: Boolean): String? {
        val p = periods.firstOrNull { it.indexNo == unit } ?: return null
        return if (start) p.startText else p.endText
    }

    /**
     * 节次时刻表（作息）。
     *
     * 正方课表页不给每节课的具体时间，用内置的 [defaultPeriods] 落库 ——
     * 与课表网格原来「拉不到就用默认作息」的兜底是同一份数据，所以界面不会变样。
     */
    suspend fun refreshPeriods() {
        if (!auth.isLoggedIn()) return
        val now = System.currentTimeMillis()
        db.periodDao().upsertAll(
            defaultPeriods().map { p ->
                PeriodEntity(
                    indexNo = p.indexNo,
                    nameZh = p.nameZh,
                    startTime = p.startTime,
                    endTime = p.endTime,
                    dayPart = p.dayPart,
                    segmentIndex = p.segmentIndex,
                    updatedAt = now,
                )
            },
        )
    }

    // ── 读取 ─────────────────────────────────────────────────────────────

    fun observeSemesters(): Flow<List<Semester>> =
        db.semesterDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeCourses(semesterId: Int): Flow<List<Course>> =
        combine(
            db.courseDao().observeBySemester(semesterId),
            db.courseSessionDao().observeBySemester(semesterId),
        ) { courses, sessions ->
            buildCourses(courses, sessions.map { it.toDomain() }.withOverrides(semesterId))
                .withNameOverrides(semesterId)
        }

    fun observePeriods(): Flow<List<Period>> =
        db.periodDao().observeAll().map { list -> list.map { it.toDomain() } }

    /** 番茄钟标签候选：课名 */
    fun observeCourseNames(): Flow<List<String>> = db.courseDao().observeAllNames()

    suspend fun periods(): List<Period> = db.periodDao().all().map { it.toDomain() }

    suspend fun semesters(): List<Semester> = db.semesterDao().all().map { it.toDomain() }

    suspend fun semester(id: Int): Semester? =
        db.semesterDao().all().firstOrNull { it.id == id }?.toDomain()

    suspend fun currentSemester(): Semester? =
        db.semesterDao().current()?.toDomain() ?: db.semesterDao().all().firstOrNull()?.toDomain()

    suspend fun courses(semesterId: Int): List<Course> = loadCourses(semesterId)

    private suspend fun loadCourses(semesterId: Int): List<Course> =
        buildCourses(
            db.courseDao().bySemester(semesterId),
            db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId),
        ).withNameOverrides(semesterId)

    private fun buildCourses(
        courses: List<CourseEntity>,
        sessions: List<Session>,
    ): List<Course> {
        val byCode = sessions.groupBy { it.courseCode }
        return courses.map { c ->
            Course(
                key = c.key,
                semesterId = c.semesterId,
                code = c.code,
                nameZh = c.nameZh,
                credits = c.credits,
                openDepartment = c.openDepartment,
                teachers = c.teachersCsv.split(",").filter { it.isNotBlank() },
                sessions = byCode[c.code].orEmpty(),
            )
        }
    }

    // ── 本地计算 ─────────────────────────────────────────────────────────

    /**
     * 由学期起始日推算某一天属于第几教学周；落在学期外（假期）返回 null。
     *
     * 算法在 [WeekAlignment.indexOf]（纯函数、有单测）：对齐到周首再算，
     * 这样即使 startDate 是周中某天也不会错一周。
     */
    fun resolveCurrentWeek(semester: Semester, today: LocalDate = LocalDate.now()): Int? =
        WeekAlignment.indexOf(
            startDate = semester.startDate,
            weekStartOnSunday = semester.weekStartOnSunday,
            weekIndices = semester.weekIndices,
            date = today,
        )

    /**
     * 只有日期、没有周网格信息的记录（临时补课）：按日期算出「星期 + 教学周」。
     *
     * 星期直接用 ISO（周一=1…周日=7，与教务一致）；教学周用同一套对齐算法，
     * 落到学期周次之外（比如假期补课）就返回 0 —— 那种记录只能按日期匹配显示，不硬塞进某一周。
     */
    private fun weekdayAndWeekOf(semester: Semester?, date: String?): Pair<Int, Int>? {
        val d = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val week = semester?.let { resolveCurrentWeek(it, d) } ?: 0
        return d.dayOfWeek.value to week
    }

    /**
     * 某一天的课。
     *
     * **优先按真实日期匹配**（教务每条记录都带 date），这样学校调休/调课自动正确；
     * 只有少数记录没有日期时才回退到「星期 + 教学周」。
     */
    suspend fun sessionsOn(
        semesterId: Int,
        date: LocalDate,
        currentWeek: Int? = null,
    ): List<Session> {
        val all = db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }
            .withOverrides(semesterId)
        val iso = date.toString()
        val byDate = all.filter { it.date == iso }
        val wd = date.dayOfWeek.value // ISO: 周一=1 … 周日=7，与教务的 weekday 一致
        val withoutDate = if (currentWeek == null) {
            emptyList()
        } else {
            all.filter { it.date == null && it.weekday == wd && it.weekIndex == currentWeek }
        }
        return (byDate + withoutDate).distinctBy { it.id }.sortedBy { it.startUnit }
    }

    /** 某一教学周的全部课（用于周课表网格） */
    suspend fun sessionsOfWeek(semesterId: Int, weekIndex: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId)
            .map { it.toDomain() }
            .filter { it.weekIndex == weekIndex }

    /**
     * 整学期全部课。
     * 界面一次性拿全，翻周时在内存里过滤 —— 这样滑周不会闪空白，也不发请求。
     */
    suspend fun sessionsOfSemester(semesterId: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId)

    fun observeSessionsOfWeek(semesterId: Int, weekIndex: Int): Flow<List<Session>> =
        db.courseSessionDao().observeBySemester(semesterId).map { list ->
            list.map { it.toDomain() }.withOverrides(semesterId).filter { it.weekIndex == weekIndex }
        }

    suspend fun hasCourseData(semesterId: Int): Boolean =
        db.courseSessionDao().countBySemester(semesterId) > 0

    /**
     * 诊断：**同一个 (周, 星期, 起始节次) 上有多门课**的格子有多少个（`ScheduleGrid` 标签）。
     *
     * 用于核对接口/入库记录；网格现在显示冲突占位，并允许用户按周选择显示课程。
     * 这里只统计同起始节次，不作为 UI 的冲突判断。只记坐标与条数，不含课程名/教室。
     */
    private fun logGridCollisions(rows: List<CourseSessionEntity>) {
        runCatching {
            val dated = rows.filter { it.weekIndex > 0 && it.weekday in 1..7 }
            val collisions = dated
                .groupBy { Triple(it.weekIndex, it.weekday, it.startUnit) }
                .filter { (_, list) -> list.map { it.courseKey }.distinct().size > 1 }
            val dates = rows.mapNotNull { it.date }.distinct().sorted()
            // 星期分布：**周末有没有课**是判断"这个接口给不给补课"的关键 ——
            // 学校自己的课表能显示周六/周日的补课，如果这里一周七天里只有周一到周五，
            // 基本可以断定这个接口只返回常规周课表，补课来自别处。
            val weekdayCounts = (1..7).joinToString(" ") { d ->
                val n = dated.count { it.weekday == d }
                "周${"一二三四五六日"[d - 1]}$n"
            }
            Log.i(
                TAG_GRID,
                "课表入库：${rows.size} 条，日期 ${dates.size} 天（${dates.joinToString(",")}）；" +
                    "星期分布($weekdayCounts)；" +
                    "同起始节次多门课的格子 ${collisions.size} 个：" +
                    collisions.entries.take(12).joinToString(" ") { (k, v) ->
                        "第${k.first}周${k.second}/${k.third}节×${v.map { it.courseKey }.distinct().size}"
                    },
            )
        }
    }

    // ── 自定义日程 ──────────────────────────────────────────────────────

    /**
     * 一个自定义日程 = 若干周的同一条记录（每周一行），和教务课程一个存法。
     * 这样网格、今天、翻周全都不用改；教务刷新时也只删 source = 'eas' 的行。
     */
    suspend fun customPlans(semesterId: Int): List<Plan> =
        db.courseSessionDao().bySemesterAndSource(semesterId, SOURCE_CUSTOM)
            .groupBy { it.courseKey }
            .map { (courseKey, rows) ->
                val head = rows.minByOrNull { it.weekIndex } ?: rows.first()
                Plan(
                    // 表格里没有单列 courseCode，日程标识就存在 courseKey 里
                    code = courseKey.removePrefix("$semesterId:"),
                    semesterId = semesterId,
                    name = head.courseName,
                    weekday = head.weekday,
                    startUnit = head.startUnit,
                    endUnit = head.endUnit,
                    weeks = rows.map { it.weekIndex }.distinct().sorted(),
                    roomText = head.roomText,
                    colorKey = head.color,
                    teacherName = head.teacherName,
                )
            }
            .sortedWith(compareBy({ it.weekday }, { it.startUnit }))

    /** 新建或改写一个日程；返回它的 code（新建时是刚生成的） */
    suspend fun savePlan(spec: PlanSpec): String {
        val wanted = com.zzupocket.app.domain.PlanKind.codePrefix(spec.kind)
        // 类型记在 code 前缀上：编辑时如果换了类型（日程↔课程），前缀也要跟着换，
        // 否则读回来的 kind 还是旧的（2026-10-25 真机验证时踩到）
        val code = spec.code
            ?.takeIf { it.isNotBlank() }
            ?.let { if (it.startsWith(wanted)) it else wanted + it.drop(1) }
            ?: newPlanCode(spec.kind)
        val dao = db.courseSessionDao()
        // 先删旧行：改了周次/时段之后不能留下孤儿记录
        dao.deleteByCourseKey(courseKeyOf(spec.semesterId, code))

        val periods = periods().associateBy { it.indexNo }
        val startTime = periods[spec.startUnit]?.startText
        val endTime = periods[spec.endUnit]?.endText
        val now = System.currentTimeMillis()
        val rows = spec.weeks.distinct().sorted().map { week ->
            CourseSessionEntity(
                id = sessionIdOf(spec.semesterId, code, week, spec.weekday, spec.startUnit),
                courseKey = courseKeyOf(spec.semesterId, code),
                semesterId = spec.semesterId,
                source = SOURCE_CUSTOM,
                courseName = spec.name.trim(),
                weekIndex = week,
                weekday = spec.weekday,
                startUnit = spec.startUnit,
                endUnit = spec.endUnit,
                // 自定义日程不绑定真实日期：它按"教学周 + 星期"重复，
                // 学校调休时不会跟着跑（那本来也不是这门"课"的事）。
                date = null,
                startTime = startTime,
                endTime = endTime,
                teacherName = spec.teacherName?.trim()?.takeIf { it.isNotEmpty() },
                roomText = spec.roomText?.trim()?.takeIf { it.isNotEmpty() },
                campusText = null,
                color = spec.colorKey,
                updatedAt = now,
            )
        }
        if (rows.isNotEmpty()) dao.upsertAll(rows)
        return code
    }

    suspend fun deletePlan(semesterId: Int, code: String) =
        db.courseSessionDao().deleteByCourseKey(courseKeyOf(semesterId, code))

    /**
     * 这个日程和哪些教务课程撞了（同一天、周次有交集、节次有重叠）。
     * 只提醒不阻止 —— 有些"撞课"其实是自己想要的重叠安排。
     */
    suspend fun planConflicts(semesterId: Int, spec: PlanSpec): List<Session> {
        val weeks = spec.weeks.toSet()
        if (weeks.isEmpty()) return emptyList()
        return db.courseSessionDao().bySemester(semesterId)
            .filter { it.source == SOURCE_EAS }
            .map { it.toDomain() }
            .filter {
                it.weekday == spec.weekday &&
                    it.weekIndex in weeks &&
                    it.startUnit <= spec.endUnit &&
                    spec.startUnit <= it.endUnit
            }
            .distinctBy { it.courseName to it.startUnit }
            .sortedBy { it.startUnit }
    }

    /** 已保存的学号 —— 用来推断入学年（学号前 4 位） */
    suspend fun settingsAccount(): String? = tokenStore.account

    // ── 课表缓存：写入与同步状态 ──────────────────────────────────────────

    /**
     * 把某个来源的课表整体写入（先按来源删、再插；**不会碰 `custom` 日程**）。
     *
     * 教务以外的数据源（例如自定义日程）走这条，按 `source` 区分。
     *
     * @return true = 内容与上次不同（界面上课表确实变了）；false = 只是刷新了一遍，内容一模一样
     *   —— 后者按用户要求**界面一个字都不该动**，但"获取时间"仍会更新。
     */
    suspend fun saveTimetable(
        source: String,
        semesterId: Int,
        sessions: List<Session>,
        courses: List<Course>,
        fetchedAt: Long = System.currentTimeMillis(),
        scopeKey: String? = null,
    ): Boolean {
        val hash = timetableHash(sessions)
        val existing = db.timetableSyncDao().get(source, semesterId)
        val changed = existing?.contentHash != hash
        val courseEntities = courses.map { c ->
            CourseEntity(
                key = courseKeyOf(semesterId, c.code),
                semesterId = semesterId,
                code = c.code,
                nameZh = c.nameZh,
                credits = c.credits,
                openDepartment = c.openDepartment,
                teachersCsv = c.teachers.joinToString(","),
                updatedAt = fetchedAt,
            )
        }
        val sessionEntities = sessions.map { s ->
            CourseSessionEntity(
                id = s.id,
                courseKey = courseKeyOf(semesterId, s.courseCode),
                semesterId = semesterId,
                source = source,
                courseName = s.courseName,
                weekIndex = s.weekIndex,
                weekday = s.weekday,
                startUnit = s.startUnit,
                endUnit = s.endUnit,
                date = s.date,
                startTime = s.startTime,
                endTime = s.endTime,
                    teacherName = s.teacherName,
                    roomText = s.roomText,
                    campusText = s.campusText,
                    color = s.color,
                    experiment = s.experiment,
                    updatedAt = fetchedAt,
                )
        }
        db.withTransaction {
            db.courseSessionDao().deleteBySemesterAndSource(semesterId, source)
            db.courseDao().deleteBySemester(semesterId)
            db.courseDao().upsertAll(courseEntities)
            db.courseSessionDao().upsertAll(sessionEntities)
            if (scopeKey != null) {
                // 缓存实际抓到的学期标识，避免显示选择跨学期串用。
                db.kvCacheDao().put(KvCacheEntity(timetableScopeKey(source, semesterId), scopeKey, fetchedAt, 0L))
            }
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(
                    source = source,
                    semesterId = semesterId,
                    fetchedAt = fetchedAt,
                    lastError = null,
                    lastErrorAt = null,
                    contentHash = hash,
                    cacheVersion = CACHE_VERSION,
                ),
            )
        }
        return changed
    }

    /**
     * 最近一次成功抓取的时间（毫秒）；null = 从没成功过，或缓存结构版本已过时。
     *
     * 版本过时返回 null 的效果是"当作没有缓存、重新拉"，比拿旧结构渲染出错更稳。
     */
    suspend fun lastFetchedAt(source: String, semesterId: Int): Long? {
        val row = db.timetableSyncDao().get(source, semesterId) ?: return null
        if (row.cacheVersion != CACHE_VERSION) return null
        return row.fetchedAt.takeIf { it > 0L }
    }

    /** 缓存结构版本；改字段就 +1，旧缓存会被当作不存在 */
    private fun timetableHash(sessions: List<Session>): String = sessions
        .map {
            "${it.weekIndex}|${it.weekday}|${it.startUnit}|${it.endUnit}|" +
                "${it.courseName}|${it.roomText.orEmpty()}|${it.teacherName.orEmpty()}"
        }
        .sorted()
        .joinToString("\n")
        .hashCode()
        .toString()

    /** 记一次失败原因（供「失败但保留缓存」的提示用；不要吞掉调用方的异常） */
    suspend fun markSyncError(source: String, semesterId: Int, error: String) {
        val now = System.currentTimeMillis()
        val existing = db.timetableSyncDao().get(source, semesterId)
        if (existing == null) {
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(source, semesterId, 0L, error.take(200), now),
            )
        } else {
            db.timetableSyncDao().markError(source, semesterId, error.take(200), now)
        }
    }

    /** 某个来源已经缓存了多少节课（判断"有没有缓存可显示"用） */
    suspend fun cachedSessionCount(source: String, semesterId: Int): Int =
        db.courseSessionDao().bySemesterAndSource(semesterId, source).size

    /** 读某个来源的缓存（返回领域模型；没有缓存就是空表） */
    suspend fun cachedSessions(source: String, semesterId: Int): List<Session> =
        db.courseSessionDao().bySemesterAndSource(semesterId, source)
            .map { it.toDomain() }.withOverrides(semesterId)

    fun observeTimetableSync(source: String, semesterId: Int): Flow<TimetableSyncEntity?> =
        db.timetableSyncDao().observe(source, semesterId)

    /** 与课表缓存同生命周期的学期标识；元数据不使用通用缓存的 TTL。 */
    suspend fun timetableScope(source: String, semesterId: Int): String? =
        db.kvCacheDao().get(timetableScopeKey(source, semesterId))?.payload

    private fun timetableScopeKey(source: String, semesterId: Int) = "timetable-scope:$source:$semesterId"

    /**
     * 清掉某个来源的缓存（退出登录时用）。
     *
     * 课表是按账号抓的，退出后不该留在设备上；`custom` 日程不在此列（那是用户自己的数据）。
     */
    suspend fun clearTimetable(source: String, semesterId: Int) {
        db.withTransaction {
            db.courseSessionDao().deleteBySemesterAndSource(semesterId, source)
            db.courseDao().deleteBySemester(semesterId)
            db.timetableSyncDao().clearBySource(source)
            db.kvCacheDao().remove(timetableScopeKey(source, semesterId))
            // 显示覆盖跟课表同生命周期：按账号抓的数据退出后不该留在设备上
            if (source != SOURCE_CUSTOM) db.displayOverrideDao().deleteBySemester(semesterId)
        }
    }

    // ── 显示覆盖（issue #6 保底）：用户自定义教务课程的显示 ──────────────

    /** 某学期全部显示覆盖（详情页编辑用） */
    suspend fun displayOverrides(semesterId: Int): List<DisplayOverrideEntity> =
        db.displayOverrideDao().bySemester(semesterId)

    suspend fun conflictDisplayChoices(semesterId: Int): List<ConflictDisplayChoice> =
        readConflictDisplayChoices(displayOverrides(semesterId))

    /**
     * 冲突选择复用本地显示覆盖表；一周一条，改部分周不会清掉其他周的选择。
     * null = 恢复冲突占位。课程同步只改课表表，不触碰这些记录。
     */
    suspend fun saveConflictDisplay(block: ScheduleBlock, weeks: Set<Int>, sessionKey: String?) {
        require(block.isConflict && weeks.isNotEmpty() && weeks.all { it > 0 })
        require(sessionKey == null || block.sessions.any { it.conflictDisplayKey() == sessionKey })
        db.withTransaction {
            weeks.forEach { week ->
                val id = "${block.semesterId}|$KIND_CONFLICT|${block.conflictKey}|$week"
                if (sessionKey == null) {
                    db.displayOverrideDao().deleteById(id)
                } else {
                    db.displayOverrideDao().upsert(
                        DisplayOverrideEntity(
                            id = id, semesterId = block.semesterId, courseCode = block.conflictKey,
                            kind = KIND_CONFLICT, weekday = block.weekday, startUnit = block.startUnit,
                            weeks = week.toString(), value = sessionKey, updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    /**
     * 保存/清除课程名覆盖。[value] 空白 = 清除（恢复教务原名）。
     * @return 落库后的值（null = 已无覆盖）
     */
    suspend fun saveDisplayNameOverride(semesterId: Int, courseCode: String, value: String?): String? {
        val id = nameOverrideId(semesterId, courseCode)
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) {
            db.displayOverrideDao().deleteById(id)
        } else {
            db.displayOverrideDao().upsert(
                DisplayOverrideEntity(
                    id = id, semesterId = semesterId, courseCode = courseCode,
                    kind = KIND_NAME, weekday = null, startUnit = null,
                    value = v, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        return v.ifEmpty { null }
    }

    /**
     * 保存/清除某时段的教室覆盖（同一门课不同时段可不同教室）。空白 = 清除。
     *
     * [weeks] 为 null = 该时段**全部周**（保存前清场：把该时段既有的分周覆盖一并删掉，
     * 否则旧值会在没被新保存覆盖的周上阴魂不散）；非 null = 只作用这些教学周
     * （单双周换教室的场景，编辑框会按教室分组各存一条）。
     */
    suspend fun saveDisplayRoomOverride(
        semesterId: Int,
        courseCode: String,
        weekday: Int,
        startUnit: Int,
        weeks: List<Int>?,
        value: String?,
    ): String? {
        val v = value?.trim().orEmpty()
        if (weeks == null) {
            // 「全部周」是该时段的唯一真相：先清光分周条目再落这一条
            db.displayOverrideDao().deleteRoomBySlot(semesterId, courseCode, weekday, startUnit)
        } else {
            db.displayOverrideDao().deleteById(roomOverrideId(semesterId, courseCode, weekday, startUnit, null))
        }
        if (v.isNotEmpty()) {
            db.displayOverrideDao().upsert(
                DisplayOverrideEntity(
                    id = roomOverrideId(semesterId, courseCode, weekday, startUnit, weeks),
                    semesterId = semesterId, courseCode = courseCode,
                    kind = KIND_ROOM, weekday = weekday, startUnit = startUnit,
                    weeks = weeks?.joinToString(","),
                    value = v, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        return v.ifEmpty { null }
    }

    /** 清掉一门课的全部覆盖（恢复默认） */
    suspend fun clearDisplayOverrides(semesterId: Int, courseCode: String) =
        db.displayOverrideDao().deleteByCourse(semesterId, courseCode)

    private suspend fun overridesOrNull(semesterId: Int): List<DisplayOverrideEntity>? =
        runCatching { db.displayOverrideDao().bySemester(semesterId) }.getOrNull()

    private suspend fun List<Session>.withOverrides(semesterId: Int): List<Session> {
        val ovs = overridesOrNull(semesterId) ?: return this
        if (ovs.isEmpty()) return this
        return applyDisplayOverrides(this, ovs)
    }

    /** 课程名覆盖作用于 [Course.nameZh]（详情页/总览的标题） */
    private suspend fun List<Course>.withNameOverrides(semesterId: Int): List<Course> {
        val ovs = overridesOrNull(semesterId)?.filter { it.kind == KIND_NAME } ?: return this
        if (ovs.isEmpty()) return this
        val by = ovs.associate { it.courseCode to it.value }
        return map { c -> by[c.code]?.let { c.copy(nameZh = it) } ?: c }
    }

    private fun nameOverrideId(semesterId: Int, courseCode: String) =
        "$semesterId|$courseCode|$KIND_NAME"

    private fun roomOverrideId(
        semesterId: Int,
        courseCode: String,
        weekday: Int,
        startUnit: Int,
        weeks: List<Int>?,
    ) = "$semesterId|$courseCode|$KIND_ROOM|$weekday|$startUnit|" + (weeks?.joinToString(",") ?: "all")


    companion object {
        /**
         * 课表/同步状态用的来源键。
         *
         * 历史键名（`"eas"`，沿用既有数据库里的来源标记）：广东科贸职业学院课表**继续沿用它**，
         * 这样 `deleteEasBySemester`（DAO 里写死了 `'eas'`）、`timetableSync` 表和
         * 界面上的「获取于 HH:MM」都不用改，也不会因为换源头把用户已有缓存判成孤儿。
         */
        const val SOURCE_EAS = "eas"

        /** GDKM 只有一个（当前）学期，id 固定，刷新时覆盖同一行 */
        const val GDKM_SEMESTER_ID = 1

        /** 解析不出版面学期名时的兜底展示名（`prettifySemesterName` 认 `YYYY-YYYY-N` 格式） */
        private const val DEFAULT_TERM_NAME = "当前学期"

        /** 解析不出总周次时的默认值（界面上的「周次设置」可以改） */
        private const val DEFAULT_WEEKS = 20

        /** 教学周上限（防脏数据把周选择器撑爆） */
        private const val MAX_WEEKS = 30
        const val SOURCE_CUSTOM = "custom"

        /** 显示覆盖的类型：课程名（整门课）/ 教室（单时段） */
        const val KIND_NAME = "name"
        const val KIND_ROOM = "room"
        const val KIND_CONFLICT = "conflict"

        internal fun readConflictDisplayChoices(rows: List<DisplayOverrideEntity>): List<ConflictDisplayChoice> =
            rows.filter { it.kind == KIND_CONFLICT }.mapNotNull { row ->
                val week = row.weeks?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                ConflictDisplayChoice(row.semesterId, row.courseCode, week, row.value)
            }

        /**
         * 把显示覆盖应用到 Session 列表（纯函数，单测见 DisplayOverrideTest）。
         *
         * 名称覆盖键 = (semesterId, courseCode)，替换 courseName（网格/今天/组件全生效）；
         * 教室覆盖键 = (semesterId, courseCode, weekday, startUnit) + 周次——
         * `weeks == null` 作用该时段全部周；否则只作用 [DisplayOverrideEntity.weeks]
         * 列的教学周（单双周换教室的课拆成两条互不干扰），**精确周优先于全部周**。
         */
        fun applyDisplayOverrides(
            sessions: List<Session>,
            overrides: List<DisplayOverrideEntity>,
        ): List<Session> {
            if (overrides.isEmpty()) return sessions
            val nameBy = overrides.filter { it.kind == KIND_NAME }
                .associate { (it.semesterId to it.courseCode) to it.value }
            val roomBy = overrides.filter { it.kind == KIND_ROOM && it.weekday != null && it.startUnit != null }
                .groupBy { Triple(it.semesterId, it.courseCode, it.weekday!! to it.startUnit!!) }
            return sessions.map { s ->
                var out = s
                nameBy[s.semesterId to s.courseCode]?.let { out = out.copy(courseName = it) }
                roomBy[Triple(s.semesterId, s.courseCode, s.weekday to s.startUnit)]
                    ?.let { slotOverrides ->
                        val exact = slotOverrides.firstOrNull { parseWeeks(it.weeks)?.contains(s.weekIndex) == true }
                        val anyWeek = slotOverrides.firstOrNull { it.weeks == null }
                        (exact ?: anyWeek)?.let { out = out.copy(roomText = it.value) }
                    }
                out
            }
        }

        /** "1,3,5" → {1,3,5}；null/空/全非法 → null（= 全部周） */
        internal fun parseWeeks(csv: String?): Set<Int>? =
            csv?.takeIf { it.isNotBlank() }
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                ?.takeIf { it.isNotEmpty() }?.toSet()

        /**
         * 课表缓存结构版本；改字段就 +1，旧缓存会被当作不存在。
         *
         * v2（2026-10-25）：解析修复（一格多条 `<br/>`）会改变同一接口的解析结果，
         * 而缓存 TTL 是 24 小时——不升版本的话，升级后旧解析结果（缺周次）最长滞留一天。
         * v3（2026-10-25）：本科 course-table 改带 `hasExperiment=true`（issue #7 真修复），
         * 实验排课的 experiment 标志来自新响应——旧缓存里全是 false，必须重拉一次。
         * 升版本的效果：`lastFetchedAt` 视为无缓存 → 立即触发一次后台刷新；
         * 旧缓存仍先显示（内容哈希没变的界面纹丝不动，变了才更新）。
         */
        // v4：同课程同时间的理论/实验使用不同主键，重拉一次恢复旧版本被覆盖的记录。
        // v5：作息从 10 节制换成学校 6 大节，节次号从"小节 1..12"折算成"大节 1..6"——
        //     旧缓存里的节次号全部作废，必须重拉一次。
        const val CACHE_VERSION = 5


        private const val TAG_GRID = "ScheduleGrid"

        fun courseKeyOf(semesterId: Int, courseCode: String) = "$semesterId:$courseCode"

        /**
         * 稳定主键：同一学期 + 同一门课 + 同一周 + 同一天 + 同一节 + **同一日期** = 同一节课。
         *
         * [date] 必须进主键：学校的**补课**可能和正常课落在同一周同一天同一节
         * （比如把周二的课补在某周周二），不含日期就会互相覆盖，只剩一条。
         * 自定义日程没有日期（按周重复），传 null 即可。
         */
        fun sessionIdOf(
            semesterId: Int,
            courseCode: String,
            weekIndex: Int,
            weekday: Int,
            startUnit: Int,
            date: String? = null,
            experiment: Boolean = false,
        ) = "$semesterId:$courseCode:$weekIndex:$weekday:$startUnit:${date.orEmpty()}" +
            if (experiment) ":experiment" else ""

        /** code 前缀记类型：C = 手动补录的课程，P = 普通日程（老数据全是 P） */
        fun newPlanCode(kind: com.zzupocket.app.domain.PlanKind = com.zzupocket.app.domain.PlanKind.EVENT): String =
            com.zzupocket.app.domain.PlanKind.codePrefix(kind) + System.currentTimeMillis().toString(36)
    }
}

// ── 实体 ↔ 领域模型 ─────────────────────────────────────────────────────

private fun SemesterEntity.toDomain() = Semester(
    id = id,
    nameZh = nameZh,
    schoolYear = schoolYear,
    startDate = startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    endDate = endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    weekStartOnSunday = weekStartOnSunday,
    weekIndices = weekIndicesCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.sorted(),
    isCurrent = isCurrent,
)

private fun CourseSessionEntity.toDomain() = Session(
    id = id,
    semesterId = semesterId,
    source = source,
    courseCode = courseKey.substringAfterLast(':'),
    courseName = courseName,
    weekIndex = weekIndex,
    weekday = weekday,
    startUnit = startUnit,
    endUnit = endUnit,
    date = date,
    startTime = startTime,
    endTime = endTime,
    teacherName = teacherName,
    roomText = roomText,
    campusText = campusText,
    color = color,
    experiment = experiment,
)

private fun PeriodEntity.toDomain() = Period(
    indexNo = indexNo,
    nameZh = nameZh,
    startTime = startTime,
    endTime = endTime,
    dayPart = dayPart,
    segmentIndex = segmentIndex,
)
