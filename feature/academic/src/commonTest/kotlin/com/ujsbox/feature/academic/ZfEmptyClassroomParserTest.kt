package com.ujsbox.feature.academic

import com.ujsbox.core.common.DomainError
import com.ujsbox.schoolauth.CampusFailure
import kotlin.test.*

class ZfEmptyClassroomParserTest {
    private val parser = ZfEmptyClassroomParser
    private val term = AcademicTerm.forSemester(2026, "3")
    private val index = parser.parseIndex("""
        <SELECT id="irrelevant" name='xqh_id'>
            <option value="">全部</option><option value="a">甲</option>
            <option selected value='b'> 乙 </option><option disabled value="c">丙</option>
        </SELECT>
        <select id=lh><option value="01">三山楼<option value='02'>三江楼</select>
        <select name='cdlb_id'><option value='9'>普通&amp;多媒体</option></select>
        <select id='xnm'><option value='2026' selected="selected">2026</option></select>
        <select name="xqm"><option selected value="3">一</option></select>
    """.trimIndent())

    @Test fun discoverPreferredMenuAndRejectExternalPaths() {
        val menu = ZfAcademicParser.parseMenuGnmkdm("""
            <a onclick="clickMenu('N3000','/cdjy/cdjy_foo.html',1)"></a>
            <a onclick="clickMenu('N2155','/cdjy/cdjy_cxKxcdIndex.html',1)"></a>
        """)
        assertEquals("N2155", menu.classroomCode)
        assertEquals("/cdjy/cdjy_cxKxcdIndex.html", menu.classroomIndexPath)
        assertEquals("N3333", ZfAcademicParser.parseMenuGnmkdm(
            """<a href="/cdjy/kxcd.html?x=1&amp;gnmkdm=N3333"></a>""").classroomCode)
        assertEquals("N6001", ZfAcademicParser.parseMenuGnmkdm(
            """<a data-url="cdjy/kxcd.html" data-gnmkdm="N6001"></a>""").classroomCode)
        assertNull(ZfAcademicParser.parseMenuGnmkdm(
            """<a href="https://example.invalid/cdjy/kxcd.html?gnmkdm=N3333"></a>""").classroomCode)
    }

    @Test fun bootstrapOptionsAndDynamicFallback() {
        assertEquals(listOf("a", "b"), index.campuses.map { it.id })
        assertEquals("b", index.defaultCampus)
        assertEquals(listOf("三山楼", "三江楼"), index.buildings.map { it.name })
        assertEquals("普通&多媒体", index.categories.single().name)
        assertEquals(term, index.term)
        assertEquals(ClassroomIndex(), parser.parseIndex("<html><select id='lh'></select></html>"))
    }

    @Test fun completeFormAndMaskBounds() {
        fun form(w: Int = 30, d: Int = 7, p: List<Int> = listOf(11, 3, 1, 1)) =
            parser.query(term, w, d, p, "", "", 2, 1234)
        assertEquals(mapOf(
            "fwzt" to "cx", "xqh_id" to "", "xnm" to "2026", "xqm" to "3", "cdlb_id" to "",
            "cdejlb_id" to "", "qszws" to "", "jszws" to "", "cdmc" to "", "lh" to "", "jyfs" to "0",
            "cdjylx" to "", "sffx" to "", "zcd" to "536870912", "xqj" to "7", "jcd" to "1029",
            "_search" to "false", "nd" to "1234", "queryModel.showCount" to "100", "queryModel.currentPage" to "2",
            "queryModel.sortName" to "cdbh", "queryModel.sortOrder" to "asc", "time" to "0",
        ), form())
        assertEquals("1", form(w = 1)["zcd"])
        for (w in listOf(0, 31)) assertFailsWith<IllegalArgumentException> { form(w = w) }
        for (d in listOf(0, 8)) assertFailsWith<IllegalArgumentException> { form(d = d) }
        for (p in listOf(emptyList(), listOf(0), listOf(12))) assertFailsWith<IllegalArgumentException> { form(p = p) }
    }

    @Test fun normalizeRowsWithoutGuessingAmbiguousFloors() {
        val page = parser.parsePage("""{"totalPage":"12","items":[
            {"cd_id":"A","cdmc":"三山楼201","xqh_id":"a","zws":"0","kszws1":64,"cdlbmc":"多媒体教室"},
            {"cdbh":"B","cdmc":"三江楼1205","xqmc":"乙","jxlmc":"东楼","lh":"E","zws":"-1"},
            {"cdmc":"讲堂群102"},{"cdmc":"创新楼201","lc":"5"},{"cdmc":"3号楼205"},
            {"cdmc":"地下103"},{"cdmc":"教室12"},{"cdmc":"102"}
        ]}""", index, "a", 4)
        assertEquals(12, page.totalPages)
        val rooms = page.rooms
        assertEquals(listOf(2, 12, 1, 5, null, null, null, 1), rooms.map { it.floor })
        assertEquals(listOf("A", "B", "讲堂群102"), rooms.take(3).map { it.roomId })
        assertEquals(listOf("三山楼", "东楼", "讲堂群", "创新楼"), rooms.take(4).map { it.buildingName })
        assertEquals("其他教学楼", rooms.last().buildingName)
        assertEquals("甲", rooms.first().campusName)
        assertEquals("b", rooms[1].campusId)
        assertEquals("E", rooms[1].buildingId)
        assertEquals(64, rooms.first().capacity)
        assertEquals("多媒体教室", rooms.first().roomType)
        assertNull(rooms[1].capacity)
    }

    @Test fun rejectLoginAndMalformedResponses() {
        fun error(body: String) = assertFailsWith<CampusFailure> { parser.parsePage(body, index, "", 2) }.error
        for (bad in listOf("oops", "{", "{}", "<html>error</html>", """{"items":[{}]}""", """{"items":null}""")) {
            assertIs<DomainError.ParseFailure>(error(bad))
        }
        assertIs<DomainError.AuthExpired>(error("<form><input type='password'></form>"))
        assertIs<DomainError.AuthExpired>(assertFailsWith<CampusFailure> {
            parser.parseIndex("<script>location='/cas/login'</script>")
        }.error)
        assertTrue(parser.parsePage("""{"items":[]}""", index, "", 2).rooms.isEmpty())
    }

    @Test fun consecutiveBlocksStopAtFirstGapAndRespectBuildingAndSeason() {
        assertEquals(listOf(4..4, 5..6, 7..8, 9..11), remainingClassroomPeriods(3))
        assertEquals(listOf(10..11), remainingClassroomPeriods(9))
        assertTrue(remainingClassroomPeriods(11).isEmpty())
        val room = parser.parsePage("""{"items":[{"cdmc":"三山楼201"}]}""", index, "", 2).rooms.single()
        val yes = setOf(room.roomId)
        val no = emptySet<String>()
        val later = classroomBlocks.drop(1)
        val gap = room.withAvailability(12, later, listOf(yes, no, yes, yes))
        assertEquals(4, gap.freeUntilPeriod)
        assertEquals(5, gap.nextOccupiedPeriod)
        assertEquals("12:00", gap.freeUntilClockText)
        assertFalse(gap.isRemainingDayFree)
        assertEquals(3, room.withAvailability(6, later, listOf(no, yes, yes, yes)).nextOccupiedPeriod)
        val free = room.withAvailability(6, later, List(4) { yes })
        assertTrue(free.isRemainingDayFree)
        assertEquals(11, free.freeUntilPeriod)
        assertEquals("21:35", free.freeUntilClockText)
        assertNull(free.nextOccupiedPeriod)
        val partial = room.withAvailability(12, later, null)
        assertFalse(partial.isRemainingDayFree)
        assertEquals(2, partial.freeUntilPeriod)
        assertEquals("仅确认所选时段空闲", partial.availabilitySummary)
    }
}
