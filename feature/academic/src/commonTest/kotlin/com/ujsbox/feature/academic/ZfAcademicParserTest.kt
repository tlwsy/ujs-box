package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlin.test.*

class ZfAcademicParserTest {
    @Test fun extractsOnlySafeEvaluationTermsAndNormalizesMarkup() {
        val notice = ZfAcademicParser.parseGradeEvaluationNotice("""
            不合格的用红色标识，通过补考或重修及格的用蓝色标识
            <font color="red">【 2026-2027学年1学期&nbsp; 未<b>完全</b>评价 】</font>
            [2026-2027学年1学期 未完全评价] [2025-2026学年第二学期 未完成教学质量评价]
            【fixture-private 未完全评价】 &lt;span title=&quot;提示&quot;&gt;成绩查询&lt;/span&gt;
            【2026-2027学年1学期正常考成绩】和【2026-2027学年1学期补考成绩】未开放查询!
        """)
        assertEquals(GradeEvaluationNotice(listOf("2026-2027学年1学期", "2025-2026学年第二学期"), true), notice)
        val many = (2000..2040).joinToString { "【$it-${it + 1}学年1学期 未完全评价】" }
        assertEquals(16, assertNotNull(ZfAcademicParser.parseGradeEvaluationNotice(many)).affectedTerms.size)
        assertEquals(GradeEvaluationNotice(), ZfAcademicParser.parseGradeEvaluationNotice(
            "【" + "x".repeat(5000) + " 未完全评价】"))
    }

    @Test fun detectsEvaluationVariantsAndDistinguishesBlockedQueries() {
        for (warning in listOf("未完全评价", "未完成评价", "未完成教学评价", "未完成教学质量评价")) {
            assertEquals(GradeEvaluationNotice(), ZfAcademicParser.parseGradeEvaluationNotice("<p>$warning</p>"))
            for (block in listOf("未开放查询", "暂未开放查询", "不能查询成绩", "无法查询成绩")) {
                assertEquals(GradeEvaluationNotice(queryBlocked = true),
                    ZfAcademicParser.parseGradeEvaluationNotice("$warning &amp; $block"))
            }
        }
        for (body in listOf("""{"error":"未完全评价"}""", """{"success":false,"message":"未完成评价","items":[]}""",
            """<div class="error">未完全评价</div>""", "&lt;div class=&#39;alert-danger&#39;&gt;未完全评价&lt;/div&gt;")) {
            assertEquals(GradeEvaluationNotice(queryBlocked = true), ZfAcademicParser.parseGradeEvaluationNotice(body))
        }
        assertEquals(GradeEvaluationNotice(), ZfAcademicParser.parseGradeEvaluationNotice(
            """{"items":[],"message":"\u672a完成教学评价"}"""))
    }

    @Test fun ignoresNormalGradesInactiveWarningsAndUnrelatedQueryRestrictions() {
        for (body in listOf("", "教学质量评价已完成", "补考成绩未开放查询", "不合格的用红色标识",
            """{"items":[{"kcmc":"未完成评价","cj":90}]}""", "<!-- 未完全评价 --><script>var tip='未完全评价'</script>",
            """<a title="未完成评价">成绩查询</a>""")) {
            assertNull(ZfAcademicParser.parseGradeEvaluationNotice(body))
        }
    }

    @Test fun discoversActionAndCodeFromSameMenuLink() {
        val menu = ZfAcademicParser.parseMenuGnmkdm("""
            <a href="kbcx/generic.html?gnmkdm=N9999">普通查询</a>
            <a onclick="clickMenu('N2151', '/kbcx/xskbcx_cxXskbcxIndex.html', '个人课表')">课表</a>
            <a href='javascript:clickMenu("N305005","cjcx/cjcx_cxDgXscjIndex.html","成绩")'>成绩</a>
            <a href="/kwgl/kscx_cxXsksxxIndex.html?su=fixture&amp;gnmkdm=N358105">考试</a>
            <a onclick="clickMenu('N105515','/xsxy/xsxyqk_cxXsxyqkIndex.html','学生学业情况查询','null'); return false;">学业情况</a>
        """.trimIndent())
        assertEquals(
            DiscoveredAcademicMenu(
                "N2151", "/kbcx/xskbcx_cxXskbcxIndex.html",
                "N305005", "/cjcx/cjcx_cxDgXscjIndex.html",
                "N358105", "/kwgl/kscx_cxXsksxxIndex.html",
                "N105515", "/xsxy/xsxyqk_cxXsxyqkIndex.html",
            ),
            menu,
        )
        assertEquals("N3210", ZfAcademicParser.parseMenuGnmkdm("""<a data-gnmkdm="N3210" data-url="cjcx/cjcx.html"/>""").gradesCode)
    }

    @Test fun rejectsUnpairedCodesAndNonlocalMenuPaths() {
        val menu = ZfAcademicParser.parseMenuGnmkdm("""
            <a href="//other.invalid/kbcx/menu.html?gnmkdm=N2151"></a>
            <a data-gnmkdm="N2151"></a><a href="/kbcx/menu.html"></a>
            <a href="/cjcx/menu.html?gnmkdm=N2151xyz"></a>
            <a onclick="clickMenu('N2151', '/kwgl/../menu.html')"></a>
            <a href="/kbcx/menu.html/extra?gnmkdm=N2151"></a>
        """.trimIndent())
        assertEquals(DiscoveredAcademicMenu(), menu)
    }

    @Test fun classifiesResponseShapesWithoutValues() {
        for ((body, shape) in listOf("  null " to "JSON_NULL", "\"nopermit\"" to "JSON_STRING(len=10)",
            "[123]" to "JSON_ARRAY(len=5)", "<html>private</html>" to "HTML(len=20)", "nopermit" to "NON_JSON(len=8)")) {
            assertEquals(shape, ZfAcademicParser.inspectTopLevelKeys(body))
        }
    }

    @Test fun nullRowsAndUnscheduledCourses() {
        assertTrue(ZfAcademicParser.parseTimetable("""{"kbList":null}""").isEmpty())
        assertTrue(ZfAcademicParser.parseGrades("""{"items":null}""", "T").isEmpty())
        val course = ZfAcademicParser.parseTimetable("""{"kbList":[{"kcmc":"测试","xqj":1,"jcs":"1","zcd":"待定"}]}""").single()
        assertEquals("待定", course.weeksLabel)
        assertTrue(course.weeks.isEmpty())
        assertEquals("items,totalPage", ZfAcademicParser.inspectTopLevelKeys("""{"totalPage":2,"items":"private"}"""))
        assertEquals("NON_JSON(len=3)", ZfAcademicParser.inspectTopLevelKeys("bad"))
    }

    @Test fun weekRanges() {
        val cases = mapOf("1-16周" to (1..16).toList(), "1-15周(单)" to (1..15 step 2).toList(),
            "2-16周（双）" to (2..16 step 2).toList(), "1-8周,10-16周" to ((1..8) + (10..16)),
            "第3周" to listOf(3), "第30周，3周、3周" to listOf(3, 30))
        for ((raw, weeks) in cases) assertEquals(weeks, ZfWeekSpecParser.parseWeeks(raw))
    }

    @Test fun malformedWeeks() {
        for (spec in listOf("", "0", "31", "15-1", "1-16周(abc)", "1-8周,?", "9999999"))
            assertEquals(emptyList(), ZfWeekSpecParser.parseWeeks(spec))
    }

    @Test fun periods() {
        for ((spec, periods) in mapOf("1-2" to (1 to 2), "3-4节" to (3 to 2), "6-8" to (6 to 3), "5" to (5 to 1)))
            assertEquals(periods, ZfPeriodRangeParser.parsePeriods(spec))
        for (spec in listOf("0", "1-99", "5-2", "", "一二")) parseFailure { ZfPeriodRangeParser.parsePeriods(spec) }
    }

    @Test fun timetable() {
        val row = ZfAcademicParser.parseTimetable("""{"kbList":[{"kcmc":"数学","cdmc":"A1","xm":"教师","xqjmc":"星期二","jcs":"3-4节","zcd":"1-3周(单)","kch_id":"M"}]}""").single()
        assertEquals(CourseBlockSummary("M", "数学", "A1", 2, 3, 2, "教师", "1-3周(单)", listOf(1, 3)), row)
    }

    @Test fun optionalTimetableCreditNeverInvalidatesCourse() {
        fun credit(raw: String): Double? = ZfAcademicParser.parseTimetable(
            """{"kbList":[{"kcmc":"数学","xqj":1,"jcs":"1-2","xf":$raw}]}"""
        ).single().credit
        assertEquals(3.5, credit("\" 3.5 \""))
        assertEquals(4.0, credit("4"))
        assertEquals(0.0, credit("0"))
        for (invalid in listOf("null", "-1", "\"\"", "\"--\"", "\"NaN\"", "\"Infinity\"", "1e999", "[]", "{}", "false")) {
            assertNull(credit(invalid))
        }
    }

    @Test fun grades() {
        val grades = ZfAcademicParser.parseGrades(
            """{"items":[
                {"kch":"M","kcmc":"数学","xf":"3.5","cj":60,"jd":"2.0","xnm":"2026","xqm":"3","xnmmc":"2026-2027","xqmmc":"1","kcxzmc":"必修课","kclbmc":"通识教育必修","ksxz":"正常考试","cjsfzf":"否"},
                {"kch":"PE","kcmc":"大学体育","xf":"1.0","cj":"85","jd":"3.5","xnm":"2025","xqm":"12","xnmmc":"2025-2026","xqmmc":"2","kcxzmc":"选修课","kclbmc":"通识教育选修","ksxz":"正常考试"},
                {"kch":"EL","kcmc":"艺术鉴赏","xf":"1.0","cj":"92","jd":"4.2","xnm":"2025","xqm":"12","xnmmc":"2025-2026","xqmmc":"2","kcxzmc":"校选修课","kclbmc":"通识教育选修","ksxz":"正常考试"},
                {"kcmc":"写作","cj":"不及格","cjsfzf":"是"},
                {"kcmc":"阅读","cj":"良好"}
            ]}""",
            "默认学期",
        )
        val math = grades[0]
        assertEquals("M", math.courseId)
        assertEquals("数学", math.courseName)
        assertEquals("2026-2027 第一学期", math.termLabel)
        assertEquals(2026, math.academicYear)
        assertEquals("3", math.semesterCode)
        assertEquals(3.5, math.credit)
        assertEquals("60", math.scoreText)
        assertEquals(2.0, math.gradePoint)
        assertTrue(math.isPassed)
        assertEquals("必修课", math.courseNature)
        assertEquals("通识教育必修", math.courseCategory)
        assertEquals("正常考试", math.examNature)
        assertFalse(math.isSchoolElective)
        assertFalse(math.isInvalidated)

        // Plan elective in 通识教育选修 (kcxzmc = 选修课) MUST NOT be misclassified as 校选课
        val pe = grades[1]
        assertEquals("2025-2026 第二学期", pe.termLabel)
        assertFalse(pe.isSchoolElective)

        // School elective (kcxzmc = 校选修课) IS classified as 校选课
        val elective = grades[2]
        assertTrue(elective.isSchoolElective)

        assertFalse(grades[3].isPassed)
        assertTrue(grades[3].isInvalidated)
        assertTrue(grades[4].isPassed)
        assertNull(grades[4].gradePoint)
        assertEquals("默认学期", grades[4].termLabel)
    }

    @Test fun parsesAcademicAuditOtherCourseParamsAndIds() {
        val html = """
            <input type="hidden" id="xh_id" value="ST001"/>
            <input type="hidden" id="cjlrxn" value="2025"/>
            <input type="hidden" id="cjlrxq" value="12"/>
            <input type="hidden" id="bkcjlrxn" value="2025"/>
            <input type="hidden" id="bkcjlrxq" value="3"/>
            <input type="hidden" id="xscjcxkz" value="1"/>
            <input type="hidden" id="cjcxkzzt" value="1"/>
            <input type="hidden" id="cjztkz" value="0"/>
            <input type="hidden" id="cjzt" value=""/>
            <div xfyqjd_id="qtkcxfyq">其他课程</div>
        """.trimIndent()
        val params = assertNotNull(ZfAcademicParser.parseAcademicAuditOtherCourseParams(html))
        assertEquals("qtkcxfyq", params["xfyqjd_id"])
        assertEquals("ST001", params["xh_id"])
        assertEquals("2025", params["cjlrxn"])
        assertEquals("12", params["cjlrxq"])
        assertEquals("", params["cjzt"])

        val ids = ZfAcademicParser.parseAuditOtherCourseIds(
            """[{"KCH":"06610001","SFJHKC":"否"},{"kch":"06610002","SFJHKC":"否"}]""",
        )
        assertEquals(setOf("06610001", "06610002"), ids)
        assertTrue(ZfAcademicParser.parseAuditOtherCourseIds("[]").isEmpty())
        assertTrue(ZfAcademicParser.parseAuditOtherCourseIds("null").isEmpty())
        assertEquals(setOf("A1"), ZfAcademicParser.parseAuditOtherCourseIds("""{"items":[{"KCH":"A1"}]}"""))
    }

    @Test fun exams() {
        assertEquals(ExamItem("M", "数学", "周五", "A1", "05", "T"), ZfAcademicParser.parseExams(
            """{"items":[{"kch":"M","kcmc":"数学","kssj":"周五","cdmc":"A1","zwh":"05"}]}""", "T").single())
    }

    @Test fun malformedIsNotEmpty() {
        for (raw in listOf("bad", "{}", "[]", "{\"items\": {}}", "{\"items\":[null]}")) {
            parseFailure { ZfAcademicParser.parseTimetable(raw) }
            parseFailure { ZfAcademicParser.parseGrades(raw, "T") }
            parseFailure { ZfAcademicParser.parseExams(raw, "T") }
        }
        assertTrue(ZfAcademicParser.parseTimetable("""{"kbList":[]}""").isEmpty())
    }

    private fun parseFailure(block: () -> Unit) { assertIs<DomainError.ParseFailure>(assertFailsWith<CampusFailure> { block() }.error) }
}
