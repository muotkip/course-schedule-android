package com.hetao.schedule.util

import com.hetao.schedule.data.model.Course
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 渲染层"一个时段一张卡"的收敛测试。
 *
 * 这里用构造的数据模拟真实会遇到的三种脏数据:
 *  1. 一门连上两节的课被存成了两条记录(第1节、第2节各一条);
 *  2. 同一时段换教室/讲课实验并存,存了多条;
 *  3. 早期版本残留的错误记录(周次读丢 -> 变成整学期每周都上),压在同一天真正的课上面。
 */
class SlotLayoutTest {

    private fun course(
        name: String,
        day: Int,
        from: Int,
        to: Int = from,
        room: String = "教学北楼B2003",
        pattern: String = "1-16",
        teacher: String = "田娟"
    ) = Course(
        name = name,
        teacher = teacher,
        location = room,
        dayOfWeek = day,
        startSection = from,
        endSection = to,
        startWeek = WeekPattern.bounds(pattern)?.first ?: 1,
        endWeek = WeekPattern.bounds(pattern)?.last ?: 20,
        weekPattern = pattern
    )

    @Test
    fun mergesConsecutiveSectionsIntoOneCard() {
        // 同一门课被存成"第1节"+"第2节"两条 -> 屏幕上必须是一张跨 1-2 节的卡
        val courses = listOf(
            course("人工智能及医学应用", day = 1, from = 1, to = 1),
            course("人工智能及医学应用", day = 1, from = 2, to = 2)
        )
        val cards = SlotLayout.cards(courses, 2)
        assertEquals("同一门课的连续节次必须合成一张卡,实际 ${cards.size} 张", 1, cards.size)
        assertEquals(1, cards[0].startSection)
        assertEquals(2, cards[0].endSection)
    }

    @Test
    fun mergesOcrVariantNamesToo() {
        // 课名被 OCR 读错一个字(数字/数学),也属于同一门课
        val courses = listOf(
            course("医学数字图像处理", day = 2, from = 3),
            course("医学数学图像处理", day = 2, from = 4)
        )
        val cards = SlotLayout.cards(courses, 2)
        assertEquals(1, cards.size)
        assertEquals(3, cards[0].startSection)
        assertEquals(4, cards[0].endSection)
    }

    @Test
    fun keepsBothWeekPatternsWhenMerging() {
        // 讲课"1-10双周"与实验"12,14,16周"合并后,角标周次应是二者的并集
        val courses = listOf(
            course("人工智能及医学应用", day = 1, from = 1, pattern = "2,4,6,8,10"),
            course("人工智能及医学应用", day = 1, from = 2, pattern = "12,14,16")
        )
        val card = SlotLayout.cards(courses, 2).single()
        assertTrue("第 6 周应上课", WeekPattern.contains(card.weekPattern, 6))
        assertTrue("第 14 周应上课", WeekPattern.contains(card.weekPattern, 14))
        assertFalse("第 7 周不该上课", WeekPattern.contains(card.weekPattern, 7))
    }

    @Test
    fun keepsSeparateSpansApart() {
        // 同一门课上午、下午各一节 -> 仍然是两张卡,不能粘成一张
        val courses = listOf(
            course("形势与政策5", day = 1, from = 1, to = 2),
            course("形势与政策5", day = 1, from = 7, to = 8)
        )
        assertEquals(2, SlotLayout.cards(courses, 2).size)
    }

    @Test
    fun picksSingleCardWhenRoomsChangeByWeek() {
        // 周三 Java EE:泰山图书馆机房C(第1-16周讲课)+ 物理楼机房E1516(第2-4周)
        // 第 2 周两条都"命中",但同一时段只应画一张 —— 取覆盖周次更多的主记录(机房C)
        val courses = listOf(
            course("Java EE", day = 3, from = 5, to = 6, room = "泰山图书馆机房C（可网考）", pattern = "1-16"),
            course("Java EE", day = 3, from = 5, to = 6, room = "物理楼机房E1516（可网考）", pattern = "2-4")
        )
        val cards = SlotLayout.cards(courses, 2)
        assertEquals("同一时段只能画一张卡,实际 ${cards.size} 张", 1, cards.size)
        assertTrue("应显示覆盖整学期的主记录,实际 ${cards[0].location}", cards[0].location.contains("机房C"))
    }

    @Test
    fun dropsWrongRecordThatOverlapsRealCourse() {
        // 模拟脏数据:数据库原理课程设计实际只在第 17 周(那天是空的),
        // 但早期版本把周次读丢,于是存成了"整学期每周 1-8 节" —— 它会把同一天真正的课压住。
        // 渲染层必须丢掉这条错记录,显示周次表达明确的那门课。
        val courses = listOf(
            course("数据库原理课程设计", day = 4, from = 1, to = 8, room = "物理楼机房E1108", pattern = ""),
            course("人工智能及医学应用", day = 4, from = 1, to = 2, room = "计算机实验室E1307", pattern = "1-16")
        )
        val cards = SlotLayout.cards(courses, 2)
        assertEquals("重叠的错记录必须被丢掉,实际 ${cards.map { it.name }}", 1, cards.size)
        assertTrue(cards[0].name.contains("人工智能"))
    }

    @Test
    fun zoomedPracticeCourseYieldsToRealCourses() {
        // 更隐蔽的一种脏数据:「数据库原理课程设计」是第 17 周的集中实践课,横跨第 1-8 节。
        // 它的周次一旦被读成整学期,周次数就和当天的正常课打平了 ——
        // 这时判优只能靠节次跨度:跨度大的必须让位,
        // 否则同一天真正的两节课(人工智能 1-2、软件工程 7-8)会被整条压住。
        val courses = listOf(
            course(
                "数据库原理课程设计", day = 4, from = 1, to = 8,
                room = "物理楼机房E1108", pattern = "1-16"
            ),
            course(
                "人工智能及医学应用", day = 4, from = 1, to = 2,
                room = "计算机实验室E1307", pattern = "1-16"
            ),
            course("软件工程", day = 4, from = 7, to = 8, room = "教学北楼B-08", pattern = "1-16")
        )
        val cards = SlotLayout.cards(courses, 2)
        val names = cards.map { it.name }
        assertEquals("跨 1-8 节的异常记录必须让位,实际 $names", 2, cards.size)
        assertTrue("人工智能应显示,实际 $names", names.any { it.contains("人工智能") })
        assertTrue("软件工程应显示,实际 $names", names.any { it.contains("软件工程") })
    }

    @Test
    fun noCardEverOverlapsAnother() {
        // 综合场景:任何一周、任何一天都不允许出现两张互相压住的卡片
        val courses = listOf(
            course("数据库原理课程设计", day = 1, from = 1, to = 8, pattern = ""),
            course("人工智能及医学应用", day = 1, from = 1, to = 2, pattern = "2,4,6,8,10"),
            course("医学信息系统", day = 1, from = 7, to = 8, pattern = "2,4,6,8,10,12,14,16"),
            course("医学信息安全", day = 2, from = 1, to = 2, pattern = "1-16"),
            course("Java EE", day = 3, from = 5, to = 6, room = "机房C", pattern = "1-16"),
            course("Java EE", day = 3, from = 5, to = 6, room = "机房E1516", pattern = "2-4"),
            course("软件工程", day = 3, from = 7, to = 8, room = "B-08", pattern = "1-5,16"),
            course("软件工程", day = 3, from = 7, to = 8, room = "线上教室02", pattern = "6-11")
        )
        for (week in 1..16) {
            val cards = SlotLayout.cards(courses, week)
            for (a in cards.indices) {
                for (b in a + 1 until cards.size) {
                    val x = cards[a]
                    val y = cards[b]
                    val overlap = x.dayOfWeek == y.dayOfWeek &&
                        x.startSection <= y.endSection && y.startSection <= x.endSection
                    assertFalse(
                        "第 $week 周 ${x.name}(${x.startSection}-${x.endSection}) 与 " +
                            "${y.name}(${y.startSection}-${y.endSection}) 重叠",
                        overlap
                    )
                }
            }
        }
    }
}
