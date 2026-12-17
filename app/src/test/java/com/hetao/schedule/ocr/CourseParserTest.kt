package com.hetao.schedule.ocr

import com.hetao.schedule.data.model.Course
import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.util.SlotLayout
import com.hetao.schedule.util.WeekPattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用真实课表截图的 OCR 输出验证解析器。
 *
 * 样本:山东大学教务系统导出的 1440x6112 长截图,经「分块识别」得到 700 行带坐标文本。
 * 该课表特征:单元格内每门课固定为「<<课程名>>;学分 / 地点 / 教师 / 周次 / 学时类型」,
 * 周次写法包含 "第17周"、"第1-10双周"、"第12.14.16周"、"1,2,4,6,8,10,12,14,15,16" 等。
 */
class CourseParserTest {

    private fun sampleLines(): List<OcrLine> {
        val stream = javaClass.classLoader!!.getResourceAsStream("ocr_sample.tsv")
            ?: error("缺少测试资源 ocr_sample.tsv")
        return stream.bufferedReader(Charsets.UTF_8).readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 5) return@mapNotNull null
            val l = p[1].toIntOrNull() ?: return@mapNotNull null
            val t = p[2].toIntOrNull() ?: return@mapNotNull null
            val r = p[3].toIntOrNull() ?: return@mapNotNull null
            val b = p[4].toIntOrNull() ?: return@mapNotNull null
            OcrLine(p[0], TextBox(l, t, r, b))
        }
    }

    private val times = (1..12).map { TimeSlot(it, "08:00", "08:45") }

    private fun parse() = CourseParser.parse(sampleLines(), times, 20)

    @Test
    fun keepsSecondCourseWhenItsMarkerAndWeeksAreLost() {
        // 手机端 OCR 经常把 `<<` 标记连同学时行一起吃掉。
        // 一个格子里排两门课时(第17周的集中实践课 + 整学期的主课),
        // 若切块逻辑要求"上一门已经出现周次/学时"才肯另起一块,第二门课就会被整块并进第一门,
        // 课名被静默丢弃 —— 这是"某一节课凭空消失"最隐蔽的来源。两门课都必须保住。
        val lines = listOf(
            line("周一", 230, 40, 280, 70),
            line("周二", 430, 40, 480, 70),
            line("第1节", 90, 140, 150, 165),
            line("第2节", 90, 390, 150, 415),
            // 同一格里的两门课:标记没了,也没有"学时"行
            line("数据库原理课程设计", 160, 100, 360, 125),
            line("物理楼机房E1108", 180, 130, 340, 152),
            line("冯敏", 200, 160, 245, 180),
            line("人工智能及医学应用", 160, 210, 365, 235),
            line("计算机实验室E1307", 175, 240, 350, 262),
            line("彭磊", 205, 270, 250, 290),
            line("第1-11周", 195, 300, 330, 322),
            // 再放一门课,保证解析器认定这是"表格课表"(少于 3 门会退化成通用兜底路径)
            line("第3节", 90, 640, 150, 665),
            line("软件工程", 200, 600, 320, 625),
            line("教学北楼B-08", 190, 630, 340, 652),
            line("孙增武", 220, 660, 300, 680)
        )
        val result = CourseParser.parse(lines, times, 20)
        val names = result.courses.map { it.name }
        assertTrue("《数据库原理课程设计》必须保留,实际 $names", names.any { it.contains("数据库原理课程设计") })
        assertTrue("《人工智能及医学应用》必须保留,实际 $names", names.any { it.contains("人工智能及医学应用") })
        assertEquals(
            "同一格的两门课必须各自独立,实际 $names",
            2, names.count { it.contains("数据库原理") || it.contains("人工智能") }
        )

        // 课名绝不能被误存成教师名(那会让课名变空,进而整块被丢弃)
        val ai = result.courses.first { it.name.contains("人工智能") }
        assertEquals("课程名不能落到教师字段上", "彭磊", ai.teacher)
        assertEquals("计算机实验室E1307", ai.location)
        assertEquals("1-11", ai.weekPattern)
    }

    @Test
    fun mapsColumnsByGeometryWhenHeaderIsUnreadable() {
        // 星期表头整行都没被识别到时,仍然要靠列的**几何位置**把两列分到不同星期。
        // 早先用"相邻已知列 ± 列下标差"推算,遇到中间有空列的课表就会整列错位。
        val lines = listOf(
            line("第1节", 90, 140, 150, 165),
            line("第2节", 90, 390, 150, 415),
            line("医学信息安全", 200, 100, 400, 125),
            line("教学北楼B3015", 220, 130, 380, 152),
            line("李鹏", 250, 160, 300, 180),
            line("Java EE", 640, 100, 760, 125),
            line("泰山图书馆机房C", 620, 130, 800, 152),
            line("宋颜云", 660, 160, 740, 180),
            line("软件工程", 200, 350, 320, 375),
            line("教学北楼B-08", 190, 380, 340, 402),
            line("孙增武", 220, 410, 300, 430),
            line("医学数字图像处理", 620, 350, 800, 375),
            line("教学北楼A3004", 620, 380, 800, 402),
            line("尚宪刚", 660, 410, 740, 430)
        )
        val result = CourseParser.parse(lines, times, 20)
        val days = result.courses.map { it.dayOfWeek }.distinct().sorted()
        assertEquals("两列必须落到两个不同的星期,实际 $days", 2, days.size)
        assertTrue("星期应在 1..7 内,实际 $days", days.all { it in 1..7 })
    }

    @Test
    fun readingTextKeepsVisualRows() {
        // 交给 AI 复核的文本必须保留"同一行上有哪几列"的版面信息,
        // 否则模型无法判断某一格是空的还是漏读了。
        val lines = listOf(
            line("<<人工智能及医学应用", 160, 100, 360, 125),
            line("<<医学信息安全>>;2", 400, 100, 580, 125),
            line("计算机实验室E1307", 175, 130, 350, 152)
        )
        val text = CourseParser.toReadingText(lines)
        val rows = text.lines().filter { it.isNotBlank() }
        assertEquals("前两行文字纵向位置相同,应还原成同一版面行", 2, rows.size)
        assertTrue("同一行的多列必须用分隔符保留,实际 ${rows[0]}", rows[0].contains("|"))
        assertTrue(rows[0].contains("人工智能"))
        assertTrue(rows[0].contains("医学信息安全"))
    }

    @Test
    fun dropsLocationThatWouldHaveBecomeTeacher() {
        // 手机端 OCR 会把长地名读成两行(「泰山图书馆机房」+「奉山图书馆机房」)。
        // 第二行满足"2~6 个汉字"的教师形状,一旦落到教师字段,
        // 卡片上就会出现两行机房名,而真正的教师(张兰华)消失 —— 用户截图里就是这样。
        val lines = listOf(
            line("周一", 230, 40, 280, 70),
            line("周二", 430, 40, 480, 70),
            line("第1节", 90, 140, 150, 165),
            line("第2节", 90, 780, 150, 805),
            // 周一:一门普通课 + 再放一门,保证解析器认定这是"表格课表"(少于 3 门会退化成通用兜底路径)
            line("<<软件工程>>;2", 160, 100, 380, 125),
            line("教学北楼B-08", 180, 130, 340, 152),
            line("孙增武", 200, 160, 245, 180),
            line("第1-5周", 195, 190, 330, 212),
            line("<<形势与政策5>>;2", 160, 240, 380, 265),
            line("教学南楼C3007", 180, 270, 340, 292),
            line("代勇", 200, 300, 245, 320),
            line("第6-9周", 195, 328, 330, 350),
            // 周二:地点被读成两行,后面才是真正的教师
            line("<<医学信息系统>>;2", 400, 100, 620, 125),
            line("泰山图书馆机房", 420, 130, 580, 152),
            line("奉山图书馆机房", 420, 158, 580, 180),
            line("张兰华", 440, 186, 520, 208),
            line("第1-16周双周", 430, 214, 570, 236)
        )
        val c = CourseParser.parse(lines, times, 20).courses
            .firstOrNull { it.name.contains("医学信息系统") }
        assertNotNull("应解析出医学信息系统", c)
        assertEquals("地点应取第一段", "泰山图书馆机房", c!!.location)
        assertEquals("教师不能被机房名顶掉", "张兰华", c.teacher)
    }

    @Test
    fun unifiesOcrVariantsOfCourseNameAcrossDays() {
        // 同一门课在不同格子里的读数不同时,只要有一处读对了就足以全部纠正:
        //  「八微处理器原理及应用」是 OCR 把相邻的节次序号粘进了课名;
        //  「软件程」是漏了一个"工"字。
        val lines = listOf(
            line("周一", 230, 40, 280, 70),
            line("周二", 430, 40, 480, 70),
            line("第1节", 90, 140, 150, 165),
            line("第2节", 90, 780, 150, 805),
            // 周一:课名被粘了"八"
            line("<<八微处理器原理及应用>>;3", 160, 100, 380, 125),
            line("教学北楼B2003", 180, 130, 340, 152),
            line("田娟", 200, 160, 245, 180),
            line("第1-5周", 195, 190, 330, 212),
            line("<<软件工程>>;2", 160, 230, 360, 255),
            line("教学北楼B-08", 180, 260, 340, 282),
            line("孙增武", 200, 290, 245, 310),
            line("第1-5周", 195, 318, 330, 340),
            // 周二:同一门课读对了 + 一门漏字的课
            line("<<微处理器原理及应用>>;3", 400, 100, 620, 125),
            line("教学北楼B2003", 420, 130, 580, 152),
            line("田娟", 440, 160, 485, 180),
            line("第1-5周", 435, 190, 570, 212),
            line("<<软件程>>;2", 400, 230, 560, 255),
            line("教学北楼B-08", 420, 260, 580, 282),
            line("孙增武", 440, 290, 520, 310),
            line("第1-5周", 435, 318, 570, 340)
        )
        val names = CourseParser.parse(lines, times, 20).courses.map { it.name }
        val dump = names.joinToString()
        assertTrue("「八」这个粘连前缀必须被去掉,实际 $dump", names.none { it.startsWith("八") })
        assertTrue("被粘连的写法应统一成正确的课名,实际 $dump", names.any { it == "微处理器原理及应用" })
        assertTrue("漏字的「软件程」应补回成「软件工程」,实际 $dump", names.any { it == "软件工程" })
        assertTrue("不该留下半截课名,实际 $dump", names.none { it == "软件程" })
    }

    @Test
    fun keepsMultiTeacherLineFromStartingANewCourse() {
        // 「冯敏、彭磊」这种一行写两位老师的写法,汉字数正好 4 ——
        // 满足"4 个以上汉字就是课名"的启发式,于是切块时被判成"新的一门课":
        // 一门课被拆成两条,还凭空多出一条以教师名当课名的假课程。
        // 症状就是"课程条数明显偏多 + 教师字段消失"。
        val lines = listOf(
            line("周一", 230, 40, 280, 70),
            line("周二", 430, 40, 480, 70),
            line("第1节", 90, 140, 150, 165),
            line("第2节", 90, 780, 150, 805),
            // 周一:一门教师写了两人的课
            line("<<临床技能学>>;2", 160, 100, 360, 125),
            line("临床技能中心", 180, 130, 340, 152),
            line("冯敏、彭磊", 190, 160, 320, 182),
            line("第1-16周", 195, 190, 330, 212),
            // 再放两门普通课,保证解析器认定这是"表格课表"
            //(表格路径产出少于 3 门时会退化成通用兜底路径,那样测不到这里想测的东西)
            line("<<软件工程>>;2", 160, 240, 360, 265),
            line("教学北楼B-08", 180, 270, 340, 292),
            line("孙增武", 200, 300, 245, 320),
            line("第1-5周", 195, 328, 330, 350),
            line("<<医学信息系统>>;2", 400, 100, 620, 125),
            line("教学北楼B1009", 420, 130, 580, 152),
            line("张兰华", 440, 160, 520, 182),
            line("第1-16周", 435, 190, 570, 212)
        )
        val courses = CourseParser.parse(lines, times, 20).courses
        val names = courses.map { it.name }
        val c = courses.firstOrNull { it.name.contains("临床技能学") }
        assertNotNull("应解析出临床技能学,实际 $names", c)
        assertEquals("多位教师必须完整保留在教师字段", "冯敏、彭磊", c!!.teacher)
        assertTrue(
            "教师行绝不能被当成课名,实际 $names",
            names.none { it.contains("冯敏") || it.contains("彭磊") }
        )
        assertEquals("该格只应产出一条课程,实际 $names", 1, courses.count { it.name.contains("临床技能") })
    }

    private fun line(text: String, l: Int, t: Int, r: Int, b: Int) =
        OcrLine(text, TextBox(l, t, r, b))

    /** 把完整解析结果落到 UTF-8 文本,便于人工核对(控制台是 GBK,中文会乱码) */
    private fun dump(result: ParseResult) {
        val sb = StringBuilder()
        sb.appendLine("=== 共 ${result.courses.size} 条 ===")
        result.courses
            .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.name }))
            .forEach {
                sb.appendLine(
                    "周${it.dayOfWeek} 第${it.startSection}-${it.endSection}节 | ${it.name} | " +
                        "教师=${it.teacher} | 地点=${it.location} | 周次=${it.weekPattern} | " +
                        "源=${it.sourceText.take(80)}"
                )
            }
        sb.appendLine()
        sb.appendLine("=== 第 2 周应显示的课程 ===")
        result.courses.filter { WeekPattern.contains(it.weekPattern, 2) || it.weekPattern.isBlank() }
            .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.name }))
            .forEach {
                sb.appendLine(
                    "周${it.dayOfWeek} 第${it.startSection}-${it.endSection}节 | ${it.name} | ${it.location}"
                )
            }
        val f = java.io.File("build/parse_dump.txt")
        f.parentFile?.mkdirs()
        f.writeText(sb.toString(), Charsets.UTF_8)
    }

    @Test
    fun recognizesRealScheduleScreenshot() {
        val result = parse()
        dump(result)
        println("=== 识别到 ${result.courses.size} 门课程 ===")
        result.courses.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection })).forEach {
            println(
                "周${it.dayOfWeek} 第${it.startSection}-${it.endSection}节 | ${it.name} | " +
                    "${it.teacher} | ${it.location} | ${it.weekPattern}"
            )
        }
        assertTrue("应识别出足够多的课程,实际 ${result.courses.size}", result.courses.size >= 20)
    }

    @Test
    fun mergesConsecutiveSameCourseIntoSpan() {
        // 教务系统里连上两节的课会在每个节次行重复一遍,必须合并成一条跨节课程
        val c = parse().courses.firstOrNull { it.name.contains("软件工程") && it.dayOfWeek == 3 }
        assertNotNull("应解析出周三的《软件工程》", c)
        assertEquals("周三的《软件工程》应跨第 7-8 节", 7, c!!.startSection)
        assertEquals("周三的《软件工程》应跨第 7-8 节", 8, c.endSection)
    }

    @Test
    fun mergesAcrossEightSections() {
        // 《数据库原理课程设计》在周一第 1~8 节的每一行都重复出现,应合并成一条
        val c = parse().courses.firstOrNull {
            it.dayOfWeek == 1 && it.name.contains("数据库原理课程设计")
        }
        assertNotNull(c)
        assertEquals(1, c!!.startSection)
        assertEquals(8, c.endSection)
    }

    @Test
    fun mergesWeekVariantsIntoSingleCard() {
        // 教务系统会把同一门课的"第1-10双周"与"第12.14.16周"写成两行(讲课/实验),
        // 但地点、教师完全相同 —— 必须并成一条(等价于第2-16周的双周),
        // 否则同一个时段会叠压两张卡,看起来就像识别错了。
        val ai = parse().courses.filter {
            it.dayOfWeek == 1 && it.name.contains("人工智能及医学应用")
        }
        assertEquals("周一的人工智能及医学应用应只有 1 条记录,实际 ${ai.size}", 1, ai.size)
        val c = ai.first()
        assertEquals(1, c.startSection)
        assertEquals(2, c.endSection)
        assertTrue("周次应表达成双周,实际 ${c.weekPattern}", c.weekPattern.endsWith("|E"))
        assertTrue("第 2 周应上课", WeekPattern.contains(c.weekPattern, 2))
        assertFalse("第 3 周不该上课", WeekPattern.contains(c.weekPattern, 3))
        assertTrue("第 14 周应上课", WeekPattern.contains(c.weekPattern, 14))
    }

    @Test
    fun mergesOcrVariantsOfOneCourse() {
        // 同一门课被 OCR 读成"医学数字图像处理"/"医学数学图像处理"(错字),
        // 且文字块被拆成第3节、第4节两半 —— 都必须归回跨节记录
        val courses = parse().courses
        assertTrue(
            "错字变体应与正名合并,不该出现「医学数学图像处理」",
            courses.none { it.name.contains("医学数学图像处理") }
        )
        // 周二这门课有两条:讲课在教学北楼A3004(1-7,12周)、实验在泰山图书馆机房B(8-11周)
        // 教室不同必须各自保留,但每一条都要是完整的第 3-4 节,不能裂成 3-3 / 4-4
        val tue = courses.filter { it.dayOfWeek == 2 && it.name.contains("医学数字图像处理") }
        assertEquals("周二应有 2 条(讲课/实验分开),实际 ${tue.size}", 2, tue.size)
        tue.forEach {
            assertEquals("必须跨第 3-4 节,实际 ${it.startSection}-${it.endSection}", 3, it.startSection)
            assertEquals("必须跨第 3-4 节,实际 ${it.startSection}-${it.endSection}", 4, it.endSection)
        }
    }

    @Test
    fun mergesSplitBlocksIntoContiguousSpan() {
        // 周四 Java EE:讲课(泰山图书馆机房D,第1-16周)+ 实验(物理楼机房E1516,第1/2/3周分行写)
        // 实验的三行必须并成一条 3-4 节的记录,不能留成 3-3 / 4-4 残片
        val ee = parse().courses.filter { it.dayOfWeek == 4 && it.name.equals("Java EE", true) }
        assertTrue("周四 Java EE 应为 2 条(讲课/实验各一),实际 ${ee.size}", ee.size == 2)
        ee.forEach {
            assertEquals("周四 Java EE 必须跨第 3-4 节", 3, it.startSection)
            assertEquals("周四 Java EE 必须跨第 3-4 节", 4, it.endSection)
        }
    }

    private fun ParsedCourse.occurs(week: Int): Boolean =
        if (weekPattern.isBlank()) week in startWeek..endWeek
        else WeekPattern.contains(weekPattern, week)

    /** 解析结果 -> 落库实体,用于验证渲染层的"一个时段只画一张卡"收敛 */
    private fun ParsedCourse.toCourse() = Course(
        name = name,
        teacher = teacher,
        location = location,
        dayOfWeek = dayOfWeek,
        startSection = startSection,
        endSection = endSection,
        startWeek = startWeek,
        endWeek = endWeek,
        weekType = weekType,
        weekPattern = weekPattern
    )

    @Test
    fun weekTwoMatchesSourceSchedule() {
        // 源课表 2026 秋季第 2 周(9/14~9/20)真实安排 —— 与目标课表 App 的截图逐条一致。
        // 这里刻意走"渲染层收敛后"的结果:同一时段换教室的多条记录只显示该周要去的那个。
        val expected = listOf(
            Triple(1, 1 to 2, "人工智能及医学应用"),
            Triple(1, 7 to 8, "医学信息系统"),
            Triple(2, 1 to 2, "医学信息安全"),
            Triple(2, 3 to 4, "医学数字图像处理"),
            Triple(2, 5 to 6, "微处理器原理及应用"),
            Triple(3, 3 to 4, "医学数字图像处理"),
            Triple(3, 5 to 6, "Java EE"),
            Triple(3, 7 to 8, "软件工程"),
            Triple(4, 1 to 2, "人工智能及医学应用"),
            Triple(4, 3 to 4, "Java EE"),
            Triple(4, 7 to 8, "软件工程"),
            Triple(5, 1 to 2, "医学信息系统"),
            Triple(5, 3 to 4, "微处理器原理及应用")
        )
        val actual = SlotLayout.cards(parse().courses.map { it.toCourse() }, 2)
            .map { Triple(it.dayOfWeek, it.startSection to it.endSection, it.name) }
        assertEquals(expected.sortedBy { it.toString() }, actual.sortedBy { it.toString() })
    }

    @Test
    fun weekOneMatchesSourceSchedule() {
        // 第 1 周(9/7~9/13)的真实安排 —— 用户截图里"周四第一二节没录上"的回归测试。
        // 关键点:《人工智能及医学应用》在源表里出现两次 ——
        //   周一第1节是「第1-10双周」,第 1 周(单周)不上;
        //   周四第1节是「第1-11周」,第 1 周必须上。
        // 因此第 1 周周四 1-2 节一定要有这张卡,不能被丢掉。
        val courses = parse().courses.map { it.toCourse() }
        val cards = SlotLayout.cards(courses, 1)
        val dump = cards
            .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))
            .joinToString("\n") {
                "周${it.dayOfWeek} 第${it.startSection}-${it.endSection}节 | ${it.name} | " +
                    "${it.location} | ${it.weekPattern}"
            }
        val f = java.io.File("build/week1_dump.txt")
        f.parentFile?.mkdirs()
        f.writeText(dump, Charsets.UTF_8)

        val thu = cards.firstOrNull { it.dayOfWeek == 4 && it.startSection == 1 }
        assertNotNull("第 1 周周四第 1-2 节应有课,实际:\n$dump", thu)
        assertTrue(
            "第 1 周周四第 1-2 节应为《人工智能及医学应用》,实际:${thu!!.name}\n$dump",
            thu.name.contains("人工智能")
        )
        assertEquals("周四该课应跨第 1-2 节", 2, thu.endSection)
        assertEquals("第 1 周是单周,周一那条双周课不该出现", 1, cards.count { it.name.contains("人工智能") })
    }

    @Test
    fun weekTwoPicksRoomOfThatWeek() {
        // 换教室的课必须按当前周挑教室:软件工程第 1-5 周在 B-08、第 6-11 周在线上教室02
        val courses = parse().courses.map { it.toCourse() }
        fun roomAt(week: Int) = SlotLayout.cards(courses, week)
            .first { it.dayOfWeek == 3 && it.startSection == 7 && it.name.contains("软件工程") }
            .location

        assertEquals("教学北楼B-08", roomAt(2))
        assertTrue("第 7 周应换到线上教室,实际 ${roomAt(7)}", roomAt(7).contains("线上"))
    }

    @Test
    fun extractsAllFieldsOfCell() {
        val c = parse().courses.firstOrNull {
            it.dayOfWeek == 1 && it.startSection == 1 && it.name.contains("数据库原理")
        }
        assertNotNull("周一第1节应解析出《数据库原理课程设计》", c)
        assertEquals("物理楼机房E1108", c!!.location)
        assertEquals("冯敏", c.teacher)
        assertEquals("17", c.weekPattern)
    }

    @Test
    fun splitsMultipleCoursesInOneCell() {
        // 周一第1节的格子里排了多门课(数据库原理课程设计 + 人工智能及医学应用),
        // 必须拆成独立记录,不能糊成一门
        val cell = parse().courses.filter { it.dayOfWeek == 1 && it.startSection == 1 }
        assertTrue("同一格内的多门课应被拆开,实际 ${cell.size} 条", cell.size >= 2)
        assertTrue(cell.any { it.name.contains("数据库原理课程设计") })
        assertTrue(cell.any { it.name.contains("人工智能及医学应用") })
    }

    @Test
    fun resolvesEvenWeeks() {
        val even = parse().courses.firstOrNull { it.weekPattern.endsWith("|E") }
        assertNotNull("应解析出双周课程", even)
        assertTrue(WeekPattern.contains(even!!.weekPattern, 2))
        assertFalse(WeekPattern.contains(even.weekPattern, 3))
    }

    @Test
    fun resolvesDiscreteWeeks() {
        // 物理楼机房E1506 的实验课只在第 6 周和第 12-16 周上 —— 离散周次必须原样保留
        val discrete = parse().courses.firstOrNull { it.weekPattern == "6,12-16" }
        assertNotNull("应解析出离散周次,实际 ${parse().courses.map { it.weekPattern }.distinct()}", discrete)
        assertTrue(WeekPattern.contains(discrete!!.weekPattern, 14))
        assertTrue(WeekPattern.contains(discrete.weekPattern, 6))
        assertFalse("第 11 周不上课", WeekPattern.contains(discrete.weekPattern, 11))
    }

    @Test
    fun resolvesMergedWeekList() {
        // 原文被换行切成 "1,2,4,6,8,10,12,14,1" + "5,16",需拼回完整列表
        val merged = parse().courses.firstOrNull { it.weekPattern.contains("14-16") }
        assertNotNull("应正确拼接被换行切断的周次列表", merged)
        assertTrue(WeekPattern.contains(merged!!.weekPattern, 15))
    }

    @Test
    fun hasNoCoursesOnWeekend() {
        // 该课表周六、周日两列没有任何课程
        assertTrue(parse().courses.none { it.dayOfWeek == 6 || it.dayOfWeek == 7 })
    }

    /** 地点只比较"主体"部分:OCR 会把括号里的说明截断/补全("机房B（可网" / "机房B（可网考）") */
    private fun ParsedCourse.roomKey(): String =
        location.substringBefore("（").substringBefore("(").trim()

    /** 逐条比对:星期 | 节次跨度 | 课名 | 教室 */
    private fun ParsedCourse.signature(): String =
        "$dayOfWeek|$startSection-$endSection|$name|${roomKey()}"

    @Test
    fun matchesFullSourceSchedule() {
        // 源课表(2026 秋 4124080138 大节课表)周一~周五的全部课程,逐条硬核对。
        // 这是"这张课表必须识别不出错"的底线测试:少一条、多一条、节次合并出错、
        // 课名读错、教室串位,都会在这里失败。
        val expected = listOf(
            // 周一
            "1|1-8|数据库原理课程设计|物理楼机房E1108",
            "1|1-2|人工智能及医学应用|计算机实验室E1307",
            "1|5-6|形势与政策5|教学南楼C3007",
            "1|7-8|医学信息系统|泰山图书馆机房",
            // 周二
            "2|1-8|数据库原理课程设计|物理楼机房E1108",
            "2|1-2|医学信息安全|教学北楼B3015",
            "2|1-2|医学信息安全|线上教室07",
            "2|3-4|医学数字图像处理|教学北楼A3004",
            "2|3-4|医学数字图像处理|泰山图书馆机房B",
            "2|5-6|微处理器原理及应用|教学北楼B2003",
            "2|5-6|微处理器原理及应用|物理楼机房E1506",
            // 周三
            "3|1-8|数据库原理课程设计|物理楼机房E1108",
            "3|3-4|医学数字图像处理|教学北楼A3004",
            "3|3-4|医学数字图像处理|泰山图书馆机房B",
            "3|5-6|Java EE|泰山图书馆机房C",
            "3|5-6|Java EE|物理楼机房E1516",
            "3|7-8|软件工程|教学北楼B-08",
            "3|7-8|软件工程|线上教室02",
            "3|7-8|软件工程|泰山图书馆机房A",
            // 周四
            "4|1-8|数据库原理课程设计|物理楼机房E1108",
            "4|1-2|人工智能及医学应用|计算机实验室E1307",
            "4|3-4|Java EE|泰山图书馆机房D",
            "4|3-4|Java EE|物理楼机房E1516",
            "4|7-8|软件工程|教学北楼B-08",
            "4|7-8|软件工程|线上教室02",
            "4|7-8|软件工程|泰山图书馆机房A",
            // 周五
            "5|1-2|医学信息系统|教学北楼B1009",
            "5|1-2|医学信息系统|线上教室05",
            "5|3-4|微处理器原理及应用|教学北楼B2003",
            "5|3-4|微处理器原理及应用|物理楼机房E1504"
        )
        val actual = parse().courses.map { it.signature() }.sorted()
        assertEquals(expected.sorted(), actual)

        val courses = parse().courses
        fun one(day: Int, room: String) =
            courses.first { it.dayOfWeek == day && it.roomKey() == room }

        // 周次表达必须正确(只查关键几条,避免把"1-6,9-14,16"这种等价写法写死)
        assertEquals("17", one(1, "物理楼机房E1108").weekPattern)
        assertEquals("6-9", one(1, "教学南楼C3007").weekPattern)
        assertTrue(
            "周一人工智能应为双周,实际 ${one(1, "计算机实验室E1307").weekPattern}",
            one(1, "计算机实验室E1307").weekPattern.endsWith("|E")
        )
        assertEquals("8-11", one(2, "泰山图书馆机房B").weekPattern)
        assertTrue(
            "周五线上教室05应为单周,实际 ${one(5, "线上教室05").weekPattern}",
            one(5, "线上教室05").weekPattern.endsWith("|O")
        )
    }

    @Test
    fun creditTailNeverBecomesAWeekPattern() {
        // 课程行是 "<<课名>>;学分",按标点拆开后残留的 ";3" 长得几乎就是"第 3 周"。
        // 一旦被当成周次,"数据库原理课程设计"(真实只在第 17 周上)就会在第 3 周
        // 也冒出来,把第 3 周当天真正的课压掉 —— 这是"导入后课程重叠"的来源之一。
        val db = parse().courses.filter { it.name.contains("数据库原理课程设计") }
        assertTrue("应解析出数据库原理课程设计", db.isNotEmpty())
        assertTrue(
            "学分尾巴不能变成周次,实际 ${db.map { it.weekPattern }}",
            db.all { it.weekPattern == "17" }
        )
    }

    @Test
    fun numberFromUnderstandsWhatModelsActuallyWrite() {
        // AI 返回的 newValue 很少是纯数字,常见的是"周三""第3节""3-4节"。
        // 老代码用 toIntOrNull(),这些写法**全部返回 null**,于是 applyField 静默保留原值 ——
        // 用户点了「采纳」界面纹丝不动,看起来就像"AI 修复没生效"。
        assertEquals(3, CourseParser.numberFrom("周三") ?: -1)
        assertEquals(3, CourseParser.numberFrom("3") ?: -1)
        assertEquals(3, CourseParser.numberFrom("第3节") ?: -1)
        assertEquals(2, CourseParser.numberFrom("第2-3节") ?: -1)
        // 结束节次要取最后一个数字:"第3-4节" -> 4
        assertEquals(4, CourseParser.numberFrom("第3-4节", last = true) ?: -1)
        assertEquals(5, CourseParser.numberFrom("第5周") ?: -1)
        assertEquals(16, CourseParser.numberFrom("第1-16周", last = true) ?: -1)
        // 抠不出数字时返回 null,调用方据此保持原值不动
        assertNull(CourseParser.numberFrom("老师还没定"))
    }

    @Test
    fun reconsolidateRemovesExactDuplicatesButKeepsDistinctSlots() {
        // 采纳 AI 修正/补充之后要重跑一次去重:模型报的"漏课"本地其实已经有了
        // (只是教室/周次写法略有不同),直接追加就会多出一条,在课表上叠成两张卡。
        // 但同一天同名同地点的**不同时段**必须保留 —— 那是真的两节课。
        fun c(day: Int, s: Int, e: Int) = ParsedCourse(
            name = "软件工程", teacher = "孙增武", location = "教学北楼B-08",
            dayOfWeek = day, startSection = s, endSection = e, weekPattern = "1-16"
        )
        val out = CourseParser.reconsolidate(
            listOf(
                c(1, 1, 2),
                c(1, 1, 2),   // 完全重复 -> 去掉
                c(1, 7, 8),   // 同天同名同地点,但时段不同 -> 保留
                c(3, 1, 2)    // 换到周三 -> 保留
            )
        )
        assertEquals(3, out.size)
        assertEquals(
            setOf(1 to 1, 1 to 7, 3 to 1),
            out.map { it.dayOfWeek to it.startSection }.toSet()
        )

        // weekPattern 生效时起止周要跟着走,否则导出/ICS 用的是过期的旧值
        val one = CourseParser.reconsolidate(
            listOf(parsed(name = "A", weekPattern = "3-9"))
        )
        assertEquals(3, one[0].startWeek)
        assertEquals(9, one[0].endWeek)
    }

    private fun parsed(name: String, weekPattern: String) = ParsedCourse(
        name = name, dayOfWeek = 1, startSection = 1, endSection = 2, weekPattern = weekPattern
    )
}
