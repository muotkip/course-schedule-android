package com.hetao.schedule.ocr

import com.hetao.schedule.data.model.TimeSlot
import com.hetao.schedule.data.model.WeekType
import com.hetao.schedule.util.TextMatch
import com.hetao.schedule.util.WeekPattern
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 课程表图片解析引擎。
 *
 * 解析顺序:
 * 1) [parseTable] —— 针对"教务系统导出的规则表格课表"(带星期表头 + 节次列)的解析器。
 *    这是识别率最高的一条路径:先用节次列定位每行,再用覆盖掩码精修行边界,
 *    按 x 中心聚类分列并映射到星期,最后把单元格内容拆成多门课程块。
 * 2) [parseGenericGrid] —— 表格结构还原兜底(无节次列或结构不标准时)。
 * 3) [parseList] —— 逐行正则抽取兜底(非表格的自由排版)。
 */
object CourseParser {

    private val LOCATION_KEYWORDS = listOf(
        "楼", "教", "室", "馆", "场", "区", "阶", "厅", "中心", "实验",
        "机房", "多媒体", "操场", "报告厅", "阶梯", "校区", "书院", "基地", "机位"
    )

    private val TEACHER_SUFFIX = listOf("老师", "教师", "教授", "讲师", "副教授", "助教")

    private val WEEKDAY_MAP = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6, "日" to 7, "天" to 7
    )

    private val CN_NUM = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
        "十一" to 11, "十二" to 12, "十三" to 13, "十四" to 14
    )

    // ---- 表格课表专用于解析 ----
    private val RE_WEEKDAY_TOKEN = Regex("""(?:周|星期)\s*([一二三四五六日天])""")

    /**
     * 宽松的星期表头匹配(仅用于表头行)。
     *
     * 教务系统截图里的表头常被 OCR 读成单个汉字 "一 二 三 四 五" ——
     * 没有"周"或"星期"前缀,[RE_WEEKDAY_TOKEN] 就一个都匹配不到,
     * 整个表格路径会因为拿不到星期映射而直接失效(退化成兜底解析,列会错位)。
     * 这里允许"整行就是一个星期字"的情况;因为只作用在表头行上,
     * 不会把正文里的"一""三"误认成星期。
     */
    private val RE_WEEKDAY_LOOSE = Regex("""^(?:周|星期)?([一二三四五六日天])$""")
    private val RE_CREDIT_TAIL = Regex("""^[>》;；,，.]*\d{1,2}(\.\d+)?$""")
    private val RE_SECTION = Regex("""第?\s*(\d{1,2}|[一二三四五六七八九十]{1,2})\s*节""")
    private val RE_OPEN = Regex("""[<《]{1,2}""")
    private val RE_CLOSE = Regex("""[>》]{1,2}""")
    private val RE_CLOSE_START = Regex("""^\s*[>》]{1,2}""")
    private val RE_HOURS = Regex("""学时""")
    private val RE_NOISE = Regex("""[<《>》;；]""")
    /**
     * 教师名:2~6 个汉字(可带顿号/斜杠表示多位老师,如"冯敏、彭磊")。
     *
     * 上限刻意收得很紧。原来放到 12,结果"奉山图书馆机房"(7 字)这类
     * OCR 撕裂出来的地名残片也能匹配上,直接占掉教师字段。
     */
    private val RE_TEACHER_TOKEN = Regex("""[\u4e00-\u9fa5、,，/]{2,6}""")
    private val RE_DIGIT_ONLY = Regex("""[\d,，.]+""")

    // ---- 通用兜底用 ----
    private val RE_RANGE_WEEK = Regex("""(\d{1,2})\s*[-~—－至到]\s*(\d{1,2})\s*周""")
    private val RE_SINGLE_WEEK = Regex("""第?\s*(\d{1,2})\s*周(?!期)""")
    private val RE_PAREN_RANGE = Regex("""[（(]\s*(\d{1,2})\s*[-~—－]\s*(\d{1,2})\s*[)）]""")
    private val RE_ODD = Regex("""单\s*周|[(（]\s*单\s*[)）]""")
    private val RE_EVEN = Regex("""双\s*周|[(（]\s*双\s*[)）]""")
    private val RE_WEEKDAY = Regex("""(?:周|星期)\s*([一二三四五六日天])""")
    private val RE_SECTION_RANGE = Regex("""第?\s*(\d{1,2}|[一二三四五六七八九十]{1,2})\s*[-~—－]\s*(\d{1,2}|[一二三四五六七八九十]{1,2})\s*节""")
    private val RE_TIME_RANGE = Regex("""(\d{1,2})[:：](\d{2})\s*[-~—－至]\s*(\d{1,2})[:：](\d{2})""")
    private val RE_ROOM = Regex("""^[A-Za-z]{1,4}[-—]?\d{2,4}$""")

    /**
     * 列聚类的容忍度 = 中位字高 × 本系数。
     *
     * 刻意用"字号的倍数"而不是绝对像素:同一张课表在 1440 宽的截图里字高约 20px,
     * 在 4000 宽的原图里可能是 60px。写死的阈值必然有一边要错,
     * 错的后果就是整列错位或课程凭空消失。
     */
    private const val COL_GAP_RATIO = 2.2f

    /** 相邻列中心距小于「中位列距 × 本系数」时,判定为同一列被拆开,合并回去 */
    private const val OVERSPLIT_RATIO = 0.5f

    // ==================================================================
    // 入口
    // ==================================================================

    fun parse(lines: List<OcrLine>, sectionTimes: List<TimeSlot>, totalWeeks: Int): ParseResult {
        if (lines.isEmpty()) {
            return ParseResult(emptyList(), "", "empty", listOf("图片中未识别到任何文字"))
        }
        val rawText = lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))
            .joinToString("\n") { it.text }

        val table = runCatching { parseTable(lines, totalWeeks) }.getOrNull()
        if (table != null && table.courses.size >= 3) {
            return table.copy(rawText = rawText)
        }

        val grid = runCatching { parseGenericGrid(lines, sectionTimes, totalWeeks) }
            .getOrElse { ParseResult(emptyList(), rawText, "grid", listOf("表格解析异常:${it.message}")) }
        val list = runCatching { parseList(lines, sectionTimes, totalWeeks) }
            .getOrElse { ParseResult(emptyList(), rawText, "list") }

        val best = when {
            grid.courses.size >= 3 -> grid
            grid.courses.size > list.courses.size -> grid
            list.courses.isNotEmpty() -> list
            else -> grid
        }
        val warnings = mutableListOf<String>()
        if (table == null) warnings += "未检测到标准表格结构,已按通用规则解析,结果可能不完整"
        else warnings += table.warnings
        if (best.courses.isEmpty()) {
            warnings += "未能自动解析出课程,请手动添加或检查图片是否清晰、是否为标准课表格式"
        }
        return best.copy(rawText = rawText, warnings = warnings + best.warnings)
    }

    // ==================================================================
    // 模式一:规则表格课表(主路径)
    // ==================================================================

    private class Col(
        var left: Int,
        var right: Int,
        var cxLast: Float,
        var count: Int,
        var cxSum: Float
    ) {
        /**
         * 该列的代表中心 = 落入本列的所有文字 x 中心的平均值。
         *
         * 不能用 (left + right)/2:一列里只要有一行超宽文字(例如跨列的合并单元格
         * "数据库原理课程设计"),这个中点就会被拽偏,导致后面按中心分列时串列。
         */
        val center: Float get() = if (count > 0) cxSum / count else cxLast
    }

    /** 节次标签:第 N 节及其纵向中心 */
    private class SecLabel(val n: Int, val cy: Float)

    /** 星期表头:推测的中心 x、对应星期、所在行 top */
    private class Head(val cx: Float, val dow: Int, val top: Int)

    /**
     * 一行文本里某个字符区间对应的 x 坐标。
     *
     * OCR 给的是整行的包围盒。当一行里塞了多个星期字("周一 周二 周三")时,
     * 必须按字符在行内的相对位置换算各自的 x —— 否则几个表头会挤在同一个 x 上,
     * 列映射整片错位。
     */
    private fun xOfMatch(l: OcrLine, start: Int, end: Int, txt: String): Float {
        val len = txt.length.coerceAtLeast(1)
        val mid = (start + end + 1) / 2f
        return l.box.left + l.box.width * (mid / len)
    }

    /**
     * 某一列里的一段课程内容。
     *
     * 带纵向范围是为了把「整段课」而不是「单行文字」归到节次行 ——
     * 一个课程块有 5 行(课名/地点/教师/周次/学时),若按行号切分,
     * 跨越行边界的块会被拦腰截断,产出"有课名没周次"的残缺课程。
     */
    private class Block(
        val course: ParsedCourse,
        val top: Int,
        val bottom: Int,
        val text: String
    )

    private fun parseTable(lines: List<OcrLine>, totalWeeks: Int): ParseResult? {
        // 0) 全页尺寸与字号。
        //    下面所有的"这是表头吗/这是节次标签吗"都不能再用写死的像素值 ——
        //    同一张课表,教务系统网页截图是 1440 宽,手机相册原图可能是 4000 宽,
        //    降采样后还能差好几倍。写死的阈值换一张图就全错,课程会整列错位或消失。
        val pageLeft = lines.minOf { it.box.left }
        val pageRight = lines.maxOf { it.box.right }
        val pageWidth = (pageRight - pageLeft).coerceAtLeast(1)
        val heights = lines.map { it.box.height }.sorted()
        val medLineH = (if (heights.isEmpty()) 20 else heights[heights.size / 2]).toFloat().coerceAtLeast(6f)

        // 1) 星期表头。优先用"周X/星期X",再退化到"整行只有一个星期字",
        //    最后兜底"整行被 OCR 挤成 一二三四五六日"。
        val allHeads = mutableListOf<Head>()
        for (l in lines) {
            val txt = l.text.trim()
            if (txt.isEmpty() || txt.length > 40) continue
            val strict = RE_WEEKDAY_TOKEN.findAll(txt).toList()
            if (strict.isNotEmpty()) {
                for (m in strict) {
                    val dow = WEEKDAY_MAP[m.groupValues[1]] ?: continue
                    allHeads += Head(xOfMatch(l, m.range.first, m.range.last, txt), dow, l.box.top)
                }
                continue
            }
            val loose = RE_WEEKDAY_LOOSE.find(txt)
            if (loose != null) {
                WEEKDAY_MAP[loose.groupValues[1]]?.let {
                    allHeads += Head(l.cx.toFloat(), it, l.box.top)
                }
                continue
            }
            // "一 二 三 四 五 六 日" 被读成一行:按字符位置换算每个字的 x
            val compact = txt.filter { WEEKDAY_MAP.containsKey(it.toString()) }
            if (compact.length >= 2 && compact.length == txt.count { !it.isWhitespace() }) {
                var cursor = 0
                for (ch in txt) {
                    if (WEEKDAY_MAP.containsKey(ch.toString())) {
                        val x = l.box.left + l.box.width * ((cursor + 0.5f) / txt.length)
                        allHeads += Head(x, WEEKDAY_MAP.getValue(ch.toString()), l.box.top)
                    }
                    cursor++
                }
            }
        }
        val headerTop = allHeads.minOfOrNull { it.top }
        val heads = if (headerTop == null) emptyList()
        else allHeads.filter { abs(it.top - headerTop) < max(medLineH * 1.8f, 24f) }

        // 2) 节次标签(最左侧"第 N 节"),并据此推出每个节次行的纵向区间。
        //    标签只可能出现在最左侧一条窄带里,宽度按整页比例取(约 24%),
        //    并对最右边加个上限,避免"第1节 08:15"这类被合并成一行时把内容区一起吞掉。
        val secZoneRight = pageLeft + (pageWidth * 0.24f).toInt()
        val labelCandidates = mutableListOf<Pair<SecLabel, Int>>()
        for (l in lines) {
            if (l.box.left > secZoneRight) continue
            val m = RE_SECTION.find(l.text) ?: continue
            val n = numOf(m.groupValues[1]) ?: continue
            if (n !in 1..20) continue
            labelCandidates += SecLabel(n, l.box.cy.toFloat()) to min(l.box.right, secZoneRight)
        }
        // 按纵向位置去重(同一行可能被切成两段,例如"第1节"与"08:15"两行都在阈值内)
        val labels = mutableListOf<SecLabel>()
        var sectionColRight = 0
        for ((lab, right) in labelCandidates.sortedBy { it.first.cy }) {
            if (labels.isNotEmpty() && abs(lab.cy - labels.last().cy) < medLineH * 2.5f) continue
            labels += lab
            sectionColRight = max(sectionColRight, right)
        }
        labels.sortBy { it.cy }
        if (labels.size < 2) return null

        val leftBound = sectionColRight + 4
        val course = lines.filter {
            it.box.left >= leftBound && (headerTop == null || it.box.top > headerTop + medLineH * 0.8f)
        }
        if (course.isEmpty()) return null

        // 末行若被图片裁掉(标签落在所有文字下方、该行本身没有任何内容),
        // 就不能参与行划分 —— 否则上一节的课程会被"最近标签"吸到末行去。
        val contentBottom = course.maxOf { it.box.bottom }
        while (labels.size > 2 && labels.last().cy >= contentBottom) {
            labels.removeAt(labels.size - 1)
        }
        labels.sortBy { it.cy }

        // 相邻标签中心的中点即两行的分界。用标签定位而不是找表格线,
        // 是因为截图里的表格线颜色极浅,JPEG 压缩后基本不可靠。
        val rowTops = FloatArray(labels.size) { i ->
            if (i == 0) Float.NEGATIVE_INFINITY else (labels[i - 1].cy + labels[i].cy) / 2f
        }
        val rowBots = FloatArray(labels.size) { i ->
            if (i == labels.size - 1) Float.POSITIVE_INFINITY else (labels[i].cy + labels[i + 1].cy) / 2f
        }
        val medianRowH = (1 until labels.size - 1)
            .map { rowBots[it] - rowTops[it] }
            .sorted()
            .let { if (it.isEmpty()) 0f else it[it.size / 2] }

        // 3) 列聚类(按 x 中心)。
        //    阈值不能用写死的像素:同一列里文字宽度的波动大致正比于字号,
        //    所以用"中位字高 × 2.2"作为同列容忍度,并以"中位列距的一半"封顶。
        val colGap = (medLineH * COL_GAP_RATIO).coerceAtLeast(18f)
        val cols = mutableListOf<Col>()
        for (l in course.sortedBy { it.cx }) {
            val cx = l.cx.toFloat()
            val last = cols.lastOrNull()
            if (last != null && cx - last.cxLast < colGap) {
                last.cxLast = cx
                last.left = min(last.left, l.box.left)
                last.right = max(last.right, l.box.right)
                last.count++
                last.cxSum += cx
            } else {
                cols += Col(l.box.left, l.box.right, cx, 1, cx)
            }
        }
        if (cols.isEmpty()) return null

        // 3b) 过分裂修复。字距忽宽忽窄时,同一列很容易被拆成两列 ——
        //     后果是同一门课被分到两个星期上,渲染时互相叠压。
        //     若相邻列的中心距显著小于典型列距,就并回去。
        if (cols.size >= 3) {
            val gaps = (1 until cols.size).map { cols[it].center - cols[it - 1].center }.sorted()
            val medGap = gaps[gaps.size / 2]
            if (medGap > 0f) {
                var i = 1
                while (i < cols.size) {
                    if (cols[i].center - cols[i - 1].center < medGap * OVERSPLIT_RATIO) {
                        val keep = cols[i - 1]
                        val drop = cols[i]
                        keep.left = min(keep.left, drop.left)
                        keep.right = max(keep.right, drop.right)
                        keep.count += drop.count
                        keep.cxSum += drop.cxSum
                        keep.cxLast = drop.cxLast
                        cols.removeAt(i)
                    } else {
                        i++
                    }
                }
            }
        }

        // 5) 列 -> 星期:表头精确匹配,未匹配的按**几何位置**推算。
        //
        //    这里刻意不用"相邻已知列 ± 列下标差":没有内容的星期(例如周末)根本聚不成列,
        //    列下标与星期序号并不连续,用下标做算术会把课程推到隔壁星期上。
        //    改成"最近表头 + 列距步数",和表格的几何布局一致。
        val avgWidth = cols.sumOf { it.right - it.left }.toFloat() / cols.size
        val tol = max(medLineH * 3f, avgWidth * 0.5f)
        val headPitch = if (heads.size >= 2) {
            heads.map { it.cx }.sorted().zipWithNext { a, b -> b - a }
                .filter { it > 0f }.sorted()
                .let { if (it.isEmpty()) 0f else it[it.size / 2] }
        } else 0f

        val days = HashMap<Int, Int>()
        cols.forEachIndexed { idx, c ->
            val cc = c.center
            var bestDow: Int? = null
            var bestDist = Float.MAX_VALUE
            for (h in heads) {
                val d = abs(h.cx - cc)
                if (d < bestDist && d <= tol) {
                    bestDow = h.dow
                    bestDist = d
                }
            }
            if (bestDow != null) {
                days[idx] = bestDow
                return@forEachIndexed
            }
            val nearest = heads.minByOrNull { abs(it.cx - cc) }
            if (nearest != null && headPitch > 0f) {
                val steps = ((cc - nearest.cx) / headPitch).roundToInt()
                val d = nearest.dow + steps
                if (d in 1..7) days[idx] = d
            }
        }
        // 表头一个都没认出来 —— 不能退回通用兜底解析(那条路靠水平间隙猜列,极容易整体错位)。
        // 教务课表永远从周一列开始按序排,且纵向有课的位置一定成列,
        // 于是"第 i 列 = 星期 i"在此处反而更可靠。
        if (days.isEmpty()) {
            cols.indices.forEach { days[it] = it + 1 }
        }
        if (days.isEmpty()) return null

        // 6) 逐列切出课程块,再按块中心归到节次行
        //
        //    注意:教务系统的表里,一门跨 2 节的课会在**每个节次行都重复一遍**,
        //    所以这里必然得到重复条目,统一交给 mergeAdjacent 合并成一条跨节课程。
        //
        //    列边界取「相邻列中心的中点」,保证一行文字只会落进一列。
        //    早先用 [col.left - 22, col.right + 22] 做过滤,只要某列里有一行超宽文字
        //    (例如跨列的合并单元格),这个范围就会一路吞掉相邻列,
        //    结果同一门课被复制到周一到周四好几个格子里,渲染时互相叠压。
        val centers = cols.map { it.center }
        fun spanOf(idx: Int): ClosedFloatingPointRange<Float> {
            val lo = if (idx == 0) Float.NEGATIVE_INFINITY
            else (centers[idx - 1] + centers[idx]) / 2f
            val hi = if (idx == cols.size - 1) Float.POSITIVE_INFINITY
            else (centers[idx] + centers[idx + 1]) / 2f
            return lo..hi
        }
        val collected = mutableListOf<ParsedCourse>()
        var unnamed = 0
        cols.forEachIndexed { idx, _ ->
            // 该列既没命中表头、几何推算也没落到合法星期时,退一步用列序号兜底。
            // "整列课程凭空消失"是最难被用户发现的错误,宁可标错也要先留住。
            val day = days[idx] ?: (idx + 1).takeIf { it in 1..7 } ?: return@forEachIndexed
            val span = spanOf(idx)
            val colLines = course
                .filter { it.cx.toFloat() in span }
                .sortedBy { it.box.top }
            if (colLines.isEmpty()) return@forEachIndexed
            for (b in blocksIn(colLines)) {
                val secs = sectionsOf(b, labels, rowTops, rowBots, medianRowH)
                if (secs.isEmpty()) continue
                if (b.course.name.isBlank()) unnamed++
                for (s in secs) {
                    val (sw, ew, wt) = compatWeeks(b.course.weekPattern, totalWeeks)
                    collected += ParsedCourse(
                        name = b.course.name,
                        teacher = b.course.teacher,
                        location = b.course.location,
                        dayOfWeek = day,
                        startSection = s,
                        endSection = s,
                        startWeek = sw,
                        endWeek = ew,
                        weekType = wt,
                        weekPattern = b.course.weekPattern.orEmpty(),
                        confidence = 0.85f,
                        sourceText = b.text
                    )
                }
            }
        }

        val result = consolidate(collected)
        val warnings = mutableListOf<String>()
        if (result.isEmpty()) warnings += "表格结构已识别,但未能提取到有效课程"
        val distinctDays = days.values.toSet()
        if (distinctDays.size < 2) {
            warnings += "仅识别到 ${distinctDays.size} 个星期列,请核对课程所属星期"
        }
        if (unnamed > 0) {
            warnings += "有 $unnamed 处格子的课程名没能完整读出,已尽量保留,请重点核对"
        }
        return ParseResult(result, "", "grid", warnings)
    }

    /**
     * 一列文字 -> 若干课程块。
     *
     * 以 `<<课程名` 标记切块;若整列都没有该标记,退化成"以『学时』行结尾"分组。
     * 每个块都带上纵向范围,供 [sectionsOf] 判定它属于哪一节。
     */
    private fun blocksIn(lines: List<OcrLine>): List<Block> {
        data class Seg(val text: String, val top: Int, val bottom: Int)

        // a) 合并被换行切断的片段
        val merged = mutableListOf<Seg>()
        for (raw in lines) {
            val t = raw.text.trim()
            if (t.isEmpty()) continue
            val prev = merged.lastOrNull()
            val join = prev != null && when {
                // "<<课程名" 未闭合,且下一行以 ">>" 开头 -> 课程名折行
                RE_OPEN.containsMatchIn(prev.text) && !RE_CLOSE.containsMatchIn(prev.text) ->
                    RE_CLOSE_START.containsMatchIn(t)
                // 周次列表折行,如 "1,2,4,6,8,10,12,14," + "15,16"
                WeekPattern.looksLikeWeeks(prev.text) && WeekPattern.looksLikeWeeks(t) &&
                    !prev.text.contains("周") && !t.contains("周") -> true
                else -> false
            }
            if (prev != null && join) {
                merged[merged.size - 1] = Seg(prev.text + t, prev.top, max(prev.bottom, raw.box.bottom))
            } else {
                merged += Seg(t, raw.box.top, raw.box.bottom)
            }
        }

        // b) 切块。
        //    正常情况靠每一块开头的 `<<课名` 定位;但 OCR 经常把标记吃掉,
        //    这时若出现"看着就是课名的一行",就要判定为新的一门课开始。
        //
        //    这里刻意**不要求**上一块已经读到周次/学时再切 ——
        //    一个格子里排两门课时(常见:第17周的课程设计 + 整学期的主课),
        //    若"第17周"那一行恰好没读出来,旧逻辑就认为上一块还没写完,
        //    于是把第二门课整块并进第一门,课名被静默丢弃 ——
        //    这正是"某一节课凭空消失"最隐蔽的来源。
        val groups = mutableListOf<MutableList<Seg>>()
        var cur: MutableList<Seg>? = null
        for (s in merged) {
            val curHasName = cur?.any {
                RE_OPEN.containsMatchIn(it.text) || looksLikeNameToken(it.text)
            } == true
            val startsNew = cur == null ||
                RE_OPEN.containsMatchIn(s.text) ||
                (curHasName && looksLikeNameToken(s.text))
            if (startsNew) {
                cur = mutableListOf(s)
                groups += cur
            } else {
                cur?.add(s)
            }
        }
        if (groups.isEmpty()) {
            var tmp = mutableListOf<Seg>()
            for (s in merged) {
                tmp += s
                if (RE_HOURS.containsMatchIn(s.text)) {
                    groups += tmp
                    tmp = mutableListOf()
                }
            }
            if (tmp.isNotEmpty()) groups += tmp
        }

        // c) 块内抽取字段。
        //    即使 [extractBlock] 没能拼出课名,也不能直接把这一块扔掉 ——
        //    那正是"某节课凭空消失"的入口。先用宽松规则从块内挑一个最像课名的片段,
        //    实在挑不出来(连地点/教师也全空)才放弃。
        val blocks = groups.mapNotNull { blk ->
            val texts = blk.map { it.text }
            val parsed = extractBlock(texts)
            val name = parsed?.name.orEmpty().ifBlank { looseNameFrom(texts) }
            if (name.isBlank() && parsed?.location.isNullOrBlank() && parsed?.teacher.isNullOrBlank()) {
                return@mapNotNull null
            }
            Block(
                course = (parsed ?: ParsedCourse()).copy(name = name),
                top = blk.minOf { it.top },
                bottom = blk.maxOf { it.bottom },
                text = blk.joinToString(" / ") { it.text }
            )
        }.sortedBy { it.top }

        // d) 丢掉 OCR 重复识别出的同一块。
        //    长图分块识别时相邻分块有重叠区,同一段文字会被读两遍(坐标只差几像素),
        //    不去掉就会出现两张内容几乎一样、完全叠压的卡片。
        //    注意:重复读出的两份里常常有一份是"只有课名"的残块(续行落在另一个分块里),
        //    必须保留信息更完整的那一份。
        val kept = mutableListOf<Block>()
        for (b in blocks) {
            val idx = kept.indexOfFirst { k ->
                val ov = min(k.bottom, b.bottom) - max(k.top, b.top)
                val shorter = min(k.bottom - k.top, b.bottom - b.top)
                ov > 0 && shorter > 0 && ov.toFloat() / shorter >= 0.6f
            }
            when {
                idx < 0 -> kept += b
                b.text.length > kept[idx].text.length -> kept[idx] = b
            }
        }
        return kept
    }

    /**
     * 一行文字"看起来像课程名"吗?
     *
     * 用于 OCR 把 `<<` 标记吃掉时的兜底切块:课名一般是 4 个汉字以上
     * (或 "Java EE" 这种含空格的拉丁词组);地点带方位/场所关键词、
     * 周次行、学时行、以及 2~3 字的教师名都不算。
     */
    private fun looksLikeNameToken(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 4) return false
        if (RE_HOURS.containsMatchIn(s)) return false
        if (WeekPattern.looksLikeWeeks(s)) return false
        if (LOCATION_KEYWORDS.any { s.contains(it) }) return false
        // 多位教师写成一行("冯敏、彭磊" = 4 个汉字)时,汉字数会满足下面的课名条件,
        // 于是被当成"新的一门课" —— 一门课被拆成两条,教师还被挂到那条假课程上。
        // 教师行在切块阶段必须先被排除掉。
        if (looksLikeTeacherOnly(s)) return false
        val cn = s.count { it in '\u4e00'..'\u9fff' }
        if (cn >= 4) return true
        return cn == 0 && s.contains(' ') && s.count { it.isLetter() && it.code < 128 } >= 2
    }

    /**
     * 这一行是否**只可能是教师**(而不是课名)。
     *
     * 判据:整体符合教师形状(2~6 个汉字,可含顿号/斜杠分隔多位老师),
     * 且不是地点/周次/学时行。
     * 关键在"含分隔符"这一条 —— "冯敏、彭磊" 与 "微处理器原理及应用" 的差别就在这里,
     * 后者不含顿号。长度上限 6 也挡掉了"计算机网络、操作系统原理"这类真课名。
     */
    private fun looksLikeTeacherOnly(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 8) return false
        if (RE_HOURS.containsMatchIn(s)) return false
        if (WeekPattern.looksLikeWeeks(s)) return false
        if (LOCATION_KEYWORDS.any { s.contains(it) }) return false
        if (!RE_TEACHER_TOKEN.matches(s)) return false
        val cn = s.count { it in '\u4e00'..'\u9fff' }
        if (cn > 6) return false
        val hasSep = s.any { it == '、' || it == '/' || it == ',' || it == '，' }
        return hasSep
    }

    /**
     * 宽松兜底:从块内文本里挑一个最像课程名的片段。
     *
     * 只在 [extractBlock] 认不出课名时使用 —— 例如 `<<` 标记被 OCR 吃掉、
     * 课名和地点被挤成一行。宁可给出一条需要用户核对的课程,也不要静默丢掉一节课。
     */
    private fun looseNameFrom(texts: List<String>): String {
        val cands = texts
            .map {
                RE_NOISE.replace(it, "")
                    .replace(Regex("""^[>》;；,，、\d]+"""), "")
                    .trim()
            }
            .filter { it.length >= 4 }
            .filter { !RE_HOURS.containsMatchIn(it) }
            .filter { !WeekPattern.looksLikeWeeks(it) }
            .filter { s -> LOCATION_KEYWORDS.none { s.contains(it) } }
            .filter { !looksLikeTeacherOnly(it) }
            .filter { it.count { c -> c in '\u4e00'..'\u9fff' } >= 4 }
        return cands.maxByOrNull { it.length }?.take(30).orEmpty()
    }

    /** 一个课程块(几行文字)-> 课程字段;课名为空则返回 null */
    private fun extractBlock(texts: List<String>): ParsedCourse? {
        // 先处理「课名与后面的字段被 OCR 挤在同一行」的情况:
        // "《课名》;学分 物理楼机房E1108 冯敏 第17周" -> 拆成课名 + 后续字段若干段
        val items = mutableListOf<String>()
        for (t in texts) {
            val cut = maxOf(
                t.lastIndexOf(">>"), t.lastIndexOf("》》"), t.lastIndexOf(">"), t.lastIndexOf("》")
            )
            if (cut >= 0 && cut + 1 < t.length) {
                // 尾巴里可能还带着学分前的分号/逗号(">>;3" -> ";3"),**
                // 刻意不把它 trim 掉**:留着这个前导标点,才不会被误认成周次。
                val tail = t.substring(cut + 1).trim()
                items += t.substring(0, cut + 1)
                if (tail.isNotEmpty()) items += tail.split(Regex("""\s+"""))
            } else {
                items += t
            }
        }

        var name = ""
        var teacher = ""
        var location = ""
        var wp: String? = null
        for (t in items) {
            // 学分残片:">>;3" 拆出来的 ";3" / ",1",或孤立的 "3"。
            // 它们长得很像"纯数字周次",是"课程被读成整学期每周"的元凶之一。
            if (RE_CREDIT_TAIL.matches(t)) continue
            if (name.isEmpty() && RE_OPEN.containsMatchIn(t)) {
                val head = t.split(">>")[0].split("》》")[0]
                val nm = RE_NOISE.replace(head, "")
                    .replace(Regex("""^[>》;；,，]+"""), "")
                    .replace(Regex("""^\d+\s*[，,]\s*"""), "")
                    .trim()
                if (nm.isNotEmpty()) {
                    name = nm
                    continue
                }
            }
            if (RE_HOURS.containsMatchIn(t)) continue
            if (wp == null && WeekPattern.looksLikeWeeks(t)) {
                val w = WeekPattern.normalize(t)
                if (w != null) {
                    wp = w
                    continue
                }
            }
            // 地点行**永远不参与教师判定**。
            // 教务系统一格里的行是「课名 / 地点 / 教师 / 周次 / 学时」,但 OCR 会把长地名
            // 读成两行("泰山图书馆机房" + "奉山图书馆机房")。第二行如果继续往下走,
            // 就满足"2 个以上汉字"的教师形状 → 卡片上教师位置出现一串机房名、
            // 真正的教师(张兰华)反而丢了 —— 截图里就是这么表现的。
            if (LOCATION_KEYWORDS.any { t.contains(it) }) {
                if (location.isEmpty()) location = t
                continue
            }
            // 课名判定必须**排在教师判定前面**。
            // `<<` 标记被 OCR 吃掉时,课名就是一行普通中文,而"2~12 个汉字"同样满足
            // 教师名的形状 —— 顺序反了就会把课名存成教师,课名最终为空,整块被判为
            // "无效课程"丢弃:某节课就这么无声无息地消失了,而且换一张图/换一次运行
            // 结果还可能不一样,极难定位。
            if (name.isEmpty() && looksLikeNameToken(t)) {
                name = t
                continue
            }
            // 教师名一般为 2~3 字,且只会出现在课名之后
            if (name.isNotEmpty() && teacher.isEmpty() && RE_TEACHER_TOKEN.matches(t)) {
                teacher = t
                continue
            }
        }
        val cleanName = RE_NOISE.replace(name, "").trim()
        if (cleanName.length < 2 || RE_DIGIT_ONLY.matches(cleanName)) return null
        return ParsedCourse(
            name = cleanName,
            teacher = teacher,
            location = location,
            weekPattern = wp.orEmpty()
        )
    }

    /**
     * 判定一个课程块落在哪些节次上。
     *
     * 常规情况(源表每节一行、跨节的课重复出现):取与块中心最近的节次标签。
     * 若块高度明显超过一行,说明源表用了「合并单元格」把多节合成一格,则覆盖所有重叠够大的节次。
     */
    private fun sectionsOf(
        b: Block,
        labels: List<SecLabel>,
        rowTops: FloatArray,
        rowBots: FloatArray,
        medianRowH: Float
    ): List<Int> {
        val h = (b.bottom - b.top).toFloat()
        val center = (b.top + b.bottom) / 2f
        if (medianRowH > 0f && h >= medianRowH * 1.5f) {
            val spanned = mutableListOf<Int>()
            for (i in labels.indices) {
                if (rowTops[i].isInfinite() || rowBots[i].isInfinite()) continue
                val ov = min(b.bottom.toFloat(), rowBots[i]) - max(b.top.toFloat(), rowTops[i])
                if (ov > h * 0.4f) spanned += labels[i].n
            }
            if (spanned.isNotEmpty()) return spanned.distinct().sorted()
        }
        val idx = labels.indices.minByOrNull { abs(labels[it].cy - center) } ?: return emptyList()
        return listOf(labels[idx].n)
    }

    /**
     * 合并同一时段的同一门课 —— 这是"识别看着乱"的关键修复点。
     *
     * 教务系统的课表有三层重复:
     *  1. 连上多节的课,在每个节次行都重复一遍(内容相同)→ 必须并成一条跨节课程;
     *  2. 同一门课的「讲课」(第1-16周)与「实验」(第2.3.4周)会写成多行 → 周次取并集;
     *  3. 长图分块 OCR 会把同一块读出细微差异("医学数字图像处理"/"医学数学图像处理")
     *     或把块拆成上下两半(第3节、第4节各一条)→ 用近似匹配归组再按节次取并集。
     *
     * 归组键**刻意不含周次,也不含教师**:周次不同只代表换教室或换教学形式,
     * 教师不同则多半是 OCR 把相邻课程的教师串了过来。地点仍参与归组 ——
     * 讲课在北楼、实验在机房时必须保留两条记录,
     * 由渲染层按「当前周」挑出该周该去的那间教室(见 SlotLayout)。
     */
    private fun mergeAdjacent(list: List<ParsedCourse>): List<ParsedCourse> {
        if (list.isEmpty()) return list

        val groups = mutableListOf<MutableList<ParsedCourse>>()
        for (c in list.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.name }))) {
            val hit = groups.firstOrNull { g ->
                val p = g.first()
                p.dayOfWeek == c.dayOfWeek &&
                    TextMatch.sameName(p.name, c.name) &&
                    TextMatch.sameField(p.location, c.location)
            }
            if (hit != null) hit += c else groups += mutableListOf(c)
        }

        val out = mutableListOf<ParsedCourse>()
        for (g in groups) {
            // 节次区间取并集再切成连续段:同一门课"第1-2节"+"第5-6节"要保留成两条;
            // 每条记录本身可能已跨多节(1-2),不能只看 startSection。
            val ranges = g.map { it.startSection..it.endSection }.sortedBy { it.first }
            val runs = mutableListOf<IntRange>()
            for (r in ranges) {
                val last = runs.lastOrNull()
                when {
                    last == null -> runs += r
                    r.first <= last.last + 1 -> runs[runs.size - 1] = last.first..maxOf(last.last, r.last)
                    else -> runs += r
                }
            }
            if (runs.isEmpty()) continue

            // 字段取"多数票":同一门课在多行里重复出现时,
            // OCR 偶尔会把某个字段读成别的(例如把隔壁课的教师串过来),
            // 按出现次数投票取最可信的那一份,顺带修正 "JaVa EE" 这类大小写噪声。
            val votedName = vote(g.map { it.name })
            val votedLocation = vote(g.map { it.location })
            val votedTeacher = vote(g.map { it.teacher })
            val proto = g.firstOrNull { it.name == votedName } ?: g.first()

            val pattern = unionOfPatterns(g.map { it.weekPattern })
            val bounds = WeekPattern.bounds(pattern)
            val sw = bounds?.first ?: proto.startWeek
            val ew = bounds?.last ?: proto.endWeek
            val wt = when {
                pattern.isBlank() -> proto.weekType
                pattern.endsWith(WeekPattern.SUFFIX_ODD) -> WeekType.ODD
                pattern.endsWith(WeekPattern.SUFFIX_EVEN) -> WeekType.EVEN
                else -> WeekType.ALL
            }
            val conf = g.maxOf { it.confidence }
            for (r in runs) {
                out += proto.copy(
                    name = votedName.ifBlank { proto.name },
                    location = votedLocation.ifBlank { proto.location },
                    teacher = votedTeacher.ifBlank { proto.teacher },
                    startSection = r.first,
                    endSection = r.last,
                    startWeek = sw,
                    endWeek = ew,
                    weekType = wt,
                    weekPattern = pattern,
                    confidence = conf
                )
            }
        }
        return out.sortedWith(
            compareBy({ it.dayOfWeek }, { it.startSection }, { it.endSection }, { it.name })
        )
    }

    /** 一组重复读数里出现次数最多的那一份(次数相同取更长的,通常信息更完整) */
    private fun vote(values: List<String>): String {
        val items = values.filter { it.isNotBlank() }
        if (items.isEmpty()) return ""
        val counts = items.groupingBy { it }.eachCount()
        return items.distinct().maxWithOrNull(compareBy({ counts[it] ?: 0 }, { it.length })) ?: ""
    }

    /**
     * 周次取并集,但**忽略读空的那几行**。
     *
     * 同一门课在 8 个节次行里重复出现时,OCR 难免有某一行把周次读丢;
     * 若直接把空串丢进并集,并集会被"空 = 每周"污染成整学期,
     * 课程就会在每一周都出现 —— 这正是"课程重叠"的典型来源。
     */
    private fun unionOfPatterns(patterns: List<String>): String {
        val nonBlank = patterns.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return ""
        return WeekPattern.union(nonBlank)
    }

    /**
     * 补全同一门课在相邻节次里漏读的字段。
     * OCR 偶发漏字会导致"同一天的同一门课,某一行少了教师或地点",
     * 字段不一致就合并不到一起,于是同一门课被拆成两张卡。
     * 这里用近似课名匹配,连"数字/数学"这类错字也能对上。
     */
    private fun backfillFields(list: List<ParsedCourse>): List<ParsedCourse> {
        return list.map { c ->
            // 只在"同一天 + 同名 + 地点相容"的记录之间补字段:
            // 地点不同说明是另一间教室的记录(换教室),不能拿它的教师来填。
            val sameDay = list.filter {
                it.dayOfWeek == c.dayOfWeek &&
                    TextMatch.sameName(it.name, c.name) &&
                    TextMatch.sameField(it.location, c.location)
            }
            val t = c.teacher.ifBlank { sameDay.firstOrNull { it.teacher.isNotBlank() }?.teacher.orEmpty() }
            val l = c.location.ifBlank { sameDay.firstOrNull { it.location.isNotBlank() }?.location.orEmpty() }
            if (t == c.teacher && l == c.location) c else c.copy(teacher = t, location = l)
        }
    }

    private fun compatWeeks(pattern: String?, totalWeeks: Int): Triple<Int, Int, Int> {
        if (pattern.isNullOrBlank()) return Triple(1, totalWeeks, WeekType.ALL)
        val range = WeekPattern.bounds(pattern) ?: return Triple(1, totalWeeks, WeekType.ALL)
        val type = when {
            pattern.endsWith(WeekPattern.SUFFIX_ODD) -> WeekType.ODD
            pattern.endsWith(WeekPattern.SUFFIX_EVEN) -> WeekType.EVEN
            else -> WeekType.ALL
        }
        return Triple(range.first, range.last, type)
    }

    /**
     * 解析结果收口:清洗噪声 -> 去重 -> 补全漏读字段 -> 合并同一门课的多条记录。
     *
     * 注意:这里**不**合并"地点不同、周次不同"的记录(例如某门课第 6-11 周换教室),
     * 它们必须各自保留,才能在对应周次显示出正确的地点。
     * 同一时段多张卡叠压的问题在渲染层按"当前周"处理(见 ScheduleScreen.slotCards)。
     */
    private fun consolidate(list: List<ParsedCourse>): List<ParsedCourse> =
        canonicalizeNames(mergeAdjacent(backfillFields(dedupeParsed(cleanParsed(list)))))

    /**
     * 全表统一同一门课的课名写法。
     *
     * 手机端 OCR 对同一门课的多次读数常有细微差别:截图里就出现过
     * 「微处理器原理及应用」被读成「**八**微处理器原理及应用」(把相邻笔形粘了进来)、
     * 「软件工程」被读成「软件程」(漏字)。
     *
     * 同一列的重复节次行会靠 [mergeAdjacent] 的多数票收敛,但**整列都读错**时
     * 投票救不回来 —— 只要全表还有别处读对了(例如同一门课在周五那一格),
     * 就能用它把错的写法纠正过来。
     *
     * 只在很窄的条件下替换,避免把名字相近但不同的两门课并成一个名字:
     *  1. 一个是另一个的**前缀/后缀扩展**,且多出来的只是 1~2 个汉字数字或标点
     *     (典型的"把节次序号粘进课名");
     *  2. 两者只差**一个汉字**(漏字/多字),且这个字不是数字或拉丁字母 ——
     *     "形势与政策5" 与 "形势与政策6" 因此不会被当成同一门课。
     */
    private fun canonicalizeNames(list: List<ParsedCourse>): List<ParsedCourse> {
        if (list.size < 2) return list
        val counts = list.filter { it.name.isNotBlank() }.groupingBy { it.name }.eachCount()
        val names = counts.keys.toList()
        if (names.size < 2) return list

        val canonical = HashMap<String, String>()
        for (n in names) {
            // 同一门课的所有写法(含自己)
            val family = names.filter { it == n || sameCourseVariant(n, it) }
            val topCount = family.maxOf { counts[it] ?: 0 }
            val top = family.filter { (counts[it] ?: 0) == topCount }
            canonical[n] = when {
                // 最高票里有"被别人粘连了数字/标点前缀"的写法 -> 取被粘连的那个(更短的)
                top.any { x -> top.any { y -> x != y && isStrayExtensible(x, y) } } ->
                    top.minByOrNull { it.length } ?: n
                // 否则(只差一个汉字,漏字/多字)-> 取更长的,把漏掉的字补回来
                else -> top.maxByOrNull { it.length } ?: n
            }
        }
        return list.map { c ->
            val cn = canonical[c.name]
            if (cn == null || cn == c.name) c else c.copy(name = cn)
        }
    }

    /** 两个课名写法是否"显然是同一门课的不同 OCR 读数" */
    private fun sameCourseVariant(a: String, b: String): Boolean {
        if (a == b) return false
        if (a.length < 3 || b.length < 3) return false
        val short = if (a.length <= b.length) a else b
        val long = if (a.length <= b.length) b else a

        // 情形一:前缀/后缀扩展,且多出来的字符是数字或标点
        if (isStrayExtensible(long, short)) return true

        // 情形二:只差一个汉字(漏字/多字),且这个字不是数字或拉丁字母
        if (long.length - short.length == 1) {
            for (i in long.indices) {
                if (long.removeRange(i, i + 1) == short) {
                    return long[i] in '\u4e00'..'\u9fff'
                }
            }
        }
        return false
    }

    /**
     * [long] 是否就是 [short] 被"粘上了 1~2 个数字/标点"的写法。
     *
     * 这正是「微处理器原理及应用」被读成「八微处理器原理及应用」的形态 ——
     * 多出来的"八"是 OCR 把相邻的节次序号并进了课名。
     */
    private fun isStrayExtensible(long: String, short: String): Boolean {
        if (long.length <= short.length || long.length - short.length > 2) return false
        val extra = when {
            long.startsWith(short) -> long.substring(short.length)
            long.endsWith(short) -> long.substring(0, long.length - short.length)
            else -> return false
        }
        return extra.isNotEmpty() && extra.all { ch ->
            ch in "一二三四五六七八九十" || ch.isDigit() || !ch.isLetterOrDigit()
        }
    }

    /** 丢弃同一格内信息全空的重复残留(块切分噪声) */
    private fun cleanParsed(list: List<ParsedCourse>): List<ParsedCourse> {
        fun key(c: ParsedCourse) =
            "${c.dayOfWeek}|${c.startSection}|${TextMatch.norm(c.name)}"

        val solid = list
            .filter { it.teacher.isNotBlank() || it.location.isNotBlank() || it.weekPattern.isNotBlank() }
            .map { key(it) }
            .toHashSet()
        return list.filter {
            it.teacher.isNotBlank() || it.location.isNotBlank() || it.weekPattern.isNotBlank() ||
                key(it) !in solid
        }
    }

    private fun dedupeParsed(list: List<ParsedCourse>): List<ParsedCourse> {
        val seen = HashSet<String>()
        return list.filter {
            seen.add(
                "${it.dayOfWeek}|${it.startSection}|${TextMatch.norm(it.name)}|" +
                    "${it.weekPattern}|${TextMatch.norm(it.location)}"
            )
        }
    }

    // ==================================================================
    // 模式二:通用表格还原(兜底)
    // ==================================================================

    private fun parseGenericGrid(
        lines: List<OcrLine>,
        sectionTimes: List<TimeSlot>,
        totalWeeks: Int
    ): ParseResult {
        val imgRight = lines.maxOf { it.box.right }
        val avgH = lines.map { it.box.height.coerceAtLeast(1) }.average().toFloat()
        val rowGap = max(8f, avgH * 0.75f)

        // 1) 垂直方向聚成"带"
        val sorted = lines.sortedBy { it.box.top }
        val bands = mutableListOf<MutableList<OcrLine>>()
        for (l in sorted) {
            val cur = bands.lastOrNull()
            if (cur != null) {
                val prevBottom = cur.maxOf { it.box.bottom }
                if (l.box.top - prevBottom < rowGap) {
                    cur.add(l)
                    continue
                }
            }
            bands.add(mutableListOf(l))
        }

        // 过滤跨整幅图的标题行
        val contentBands = bands.filter { band ->
            val w = band.maxOf { it.box.right } - band.minOf { it.box.left }
            w < imgRight * 0.85f
        }

        if (contentBands.size < 2) {
            return ParseResult(emptyList(), "", "grid", listOf("未检测到表格结构"))
        }

        // 2) 每个带内按水平间距切成格
        val colGap = max(12f, avgH * 1.2f)
        val grid: List<List<OcrCell>> = contentBands.map { band ->
            val sortedBand = band.sortedBy { it.box.left }
            val cells = mutableListOf<MutableList<OcrLine>>()
            for (l in sortedBand) {
                val cur = cells.lastOrNull()
                if (cur != null) {
                    val prevRight = cur.maxOf { it.box.right }
                    if (l.box.left - prevRight < colGap) {
                        cur.add(l)
                        continue
                    }
                }
                cells.add(mutableListOf(l))
            }
            cells.map { group ->
                OcrCell(
                    text = group.joinToString("\n") { it.text },
                    left = group.minOf { it.box.left },
                    top = group.minOf { it.box.top },
                    right = group.maxOf { it.box.right },
                    bottom = group.maxOf { it.box.bottom }
                )
            }
        }

        // 3) 找表头带(含 >=2 个星期标识)
        var headerIdx = -1
        var dayColumns: List<Pair<Int, IntRange>> = emptyList()
        for ((i, row) in grid.withIndex()) {
            if (i > 2) break
            val found = mutableListOf<Pair<Int, IntRange>>()
            for (cell in row) {
                val d = parseDayOfWeek(cell.text)
                if (d != null) found.add(d to (cell.left..cell.right))
            }
            if (found.size >= 2) {
                headerIdx = i
                dayColumns = found.sortedBy { it.second.first }
                break
            }
        }

        val colCount = if (dayColumns.isNotEmpty()) dayColumns.size else grid.maxOf { it.size }
        if (colCount < 3) {
            return ParseResult(emptyList(), "", "grid", listOf("列数不足,不像课表"))
        }

        // 4) 逐带处理
        val courses = mutableListOf<ParsedCourse>()
        var inferredSection = 1
        val warnings = mutableListOf<String>()

        for ((i, row) in grid.withIndex()) {
            if (i == headerIdx) continue
            if (row.isEmpty()) continue

            val joinedRow = row.joinToString("") { it.text }
            if (Regex("""^[上下中晚早]{1,2}(午|晚|上)?$""").matches(joinedRow.replace("\n", ""))) continue
            if (joinedRow.contains("上午") && joinedRow.replace("\n", "").length <= 4) continue

            val sec = detectSection(row, dayColumns, colCount)
            val secStart: Int
            val secEnd: Int
            if (sec != null) {
                secStart = sec.first
                secEnd = sec.last
            } else {
                secStart = inferredSection
                secEnd = inferredSection
            }
            inferredSection = secEnd + 1

            for (cell in row) {
                val day = dayForCell(cell, dayColumns, row, colCount) ?: continue
                if (day !in 1..7) continue
                val fields = parseCellContent(cell.text, totalWeeks)
                if (fields.name.isBlank()) continue
                courses.add(
                    ParsedCourse(
                        name = fields.name,
                        teacher = fields.teacher,
                        location = fields.location,
                        dayOfWeek = day,
                        startSection = secStart,
                        endSection = secEnd,
                        startWeek = fields.startWeek,
                        endWeek = fields.endWeek,
                        weekType = fields.weekType,
                        weekPattern = fields.weekPattern.orEmpty(),
                        confidence = fields.confidence,
                        sourceText = cell.text.replace("\n", " / ")
                    )
                )
            }
        }

        if (courses.isEmpty()) warnings.add("表格结构已识别,但未能提取到有效课程")
        return ParseResult(consolidate(courses), "", "grid", warnings)
    }

    /** 从一行(带)中检测节次:优先看最左侧、非星期列的短文本格 */
    private fun detectSection(
        row: List<OcrCell>,
        dayColumns: List<Pair<Int, IntRange>>,
        colCount: Int
    ): IntRange? {
        val minDayLeft = dayColumns.minOfOrNull { it.second.first } ?: Int.MAX_VALUE
        val candidates = row.filter { it.right <= minDayLeft + 8 }.ifEmpty { row.take(1) }

        for (cell in candidates) {
            val txt = cell.text.replace("\n", " ")
            if (txt.length > 14) continue
            val r = RE_SECTION_RANGE.find(txt)
            if (r != null) {
                val a = numOf(r.groupValues[1])
                val b = numOf(r.groupValues[2])
                if (a != null && b != null && a >= 1) return a..max(a, b)
            }
            val s = RE_SECTION.find(txt)
            if (s != null) {
                val a = numOf(s.groupValues[1])
                if (a != null && a >= 1) return a..a
            }
            val nums = Regex("""\d{1,2}""").findAll(txt).mapNotNull { it.value.toIntOrNull() }
                .filter { it in 1..14 }.toList()
            if (nums.isNotEmpty()) return nums.min()..nums.max()
            val cn = CN_NUM.entries.filter { txt.contains(it.key) }.map { it.value }
            if (cn.isNotEmpty()) return cn.min()..cn.max()
        }
        return null
    }

    /** 判断单元格属于星期几 */
    private fun dayForCell(
        cell: OcrCell,
        dayColumns: List<Pair<Int, IntRange>>,
        row: List<OcrCell>,
        colCount: Int
    ): Int? {
        if (dayColumns.isNotEmpty()) {
            var best: Pair<Int, Int>? = null
            for ((day, range) in dayColumns) {
                val overlap = min(cell.right, range.last) - max(cell.left, range.first)
                val dist = if (overlap > 0) -overlap else min(
                    abs(cell.cx - range.first),
                    abs(cell.cx - range.last)
                )
                if (best == null || dist < best.second) best = day to dist
            }
            val tolerance = (dayColumns.maxOf { it.second.last } - dayColumns.minOf { it.second.first }) /
                (dayColumns.size * 2) + 40
            return if (best != null && best.second <= tolerance) best.first else null
        }
        val idx = row.indexOf(cell)
        if (idx <= 0) return null
        val day = idx
        return if (day in 1..min(7, colCount)) day else null
    }

    // ==================================================================
    // 模式三:逐行正则抽取(兜底)
    // ==================================================================

    private fun parseList(
        lines: List<OcrLine>,
        sectionTimes: List<TimeSlot>,
        totalWeeks: Int
    ): ParseResult {
        val avgH = lines.map { it.box.height.coerceAtLeast(1) }.average().toFloat()
        val rowGap = max(8f, avgH * 0.75f)
        val sorted = lines.sortedBy { it.box.top }
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (l in sorted) {
            val cur = rows.lastOrNull()
            if (cur != null && l.box.top - cur.maxOf { it.box.bottom } < rowGap) {
                cur.add(l)
            } else {
                rows.add(mutableListOf(l))
            }
        }

        val courses = mutableListOf<ParsedCourse>()
        for (row in rows) {
            val text = row.sortedBy { it.box.left }.joinToString(" ") { it.text }
            val day = parseDayOfWeek(text) ?: continue
            val (secStart, secEnd) = detectSectionInText(text, sectionTimes) ?: continue
            val fields = parseCellContent(text, totalWeeks)
            if (fields.name.isBlank()) continue
            courses.add(
                ParsedCourse(
                    name = fields.name,
                    teacher = fields.teacher,
                    location = fields.location,
                    dayOfWeek = day,
                    startSection = secStart,
                    endSection = secEnd,
                    startWeek = fields.startWeek,
                    endWeek = fields.endWeek,
                    weekType = fields.weekType,
                    weekPattern = fields.weekPattern.orEmpty(),
                    confidence = fields.confidence * 0.9f,
                    sourceText = text
                )
            )
        }
        return ParseResult(consolidate(courses), "", "list")
    }

    private fun detectSectionInText(
        text: String,
        sectionTimes: List<TimeSlot>
    ): Pair<Int, Int>? {
        RE_SECTION_RANGE.find(text)?.let { r ->
            val a = numOf(r.groupValues[1])
            val b = numOf(r.groupValues[2])
            if (a != null && b != null && a >= 1) return a to max(a, b)
        }
        RE_SECTION.find(text)?.let { r ->
            val a = numOf(r.groupValues[1])
            if (a != null && a >= 1) return a to a
        }
        RE_TIME_RANGE.find(text)?.let { r ->
            val sh = r.groupValues[1].toIntOrNull() ?: return@let
            val sm = r.groupValues[2].toIntOrNull() ?: return@let
            val eh = r.groupValues[3].toIntOrNull() ?: return@let
            val em = r.groupValues[4].toIntOrNull() ?: return@let
            return mapTimeToSection(sh * 60 + sm, eh * 60 + em, sectionTimes) ?: Pair(1, 1)
        }
        return null
    }

    private fun mapTimeToSection(
        startMin: Int,
        endMin: Int,
        sectionTimes: List<TimeSlot>
    ): Pair<Int, Int>? {
        if (sectionTimes.isEmpty()) return null
        fun toMin(s: String): Int {
            val p = s.split(":")
            return (p.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0)
        }
        var lo: Int? = null
        var hi: Int? = null
        sectionTimes.forEach { slot ->
            val ss = toMin(slot.start)
            val ee = toMin(slot.end)
            if (ee > startMin && ss < endMin) {
                if (lo == null) lo = slot.index
                hi = slot.index
            }
        }
        val l = lo
        val h = hi
        return if (l != null && h != null) l to h else null
    }

    // ==================================================================
    // 单元格文本 -> 课程字段(通用兜底路径)
    // ==================================================================

    private data class CellFields(
        val name: String,
        val teacher: String,
        val location: String,
        val startWeek: Int,
        val endWeek: Int,
        val weekType: Int,
        val weekPattern: String?,
        val confidence: Float
    )

    private fun parseCellContent(text: String, totalWeeks: Int): CellFields {
        val (sw, ew, wt) = extractWeeks(text, totalWeeks)

        val segs = text.split("\n", " ", "　")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filter { !isWeekToken(it) }

        var teacher = ""
        var location = ""
        val nameParts = mutableListOf<String>()

        for (seg in segs) {
            when {
                TEACHER_SUFFIX.any { seg.endsWith(it) } -> if (teacher.isEmpty()) teacher = seg
                seg.contains("老师") || seg.contains("教师") -> if (teacher.isEmpty()) teacher = seg
                isLocation(seg) -> if (location.isEmpty()) location = seg
                else -> {
                    val cleaned = cleanToken(seg)
                    if (cleaned.isNotBlank()) nameParts.add(cleaned)
                }
            }
        }

        var name = nameParts.take(2).joinToString("").take(30)
        if (name.isBlank() && location.isNotBlank()) {
            name = location
            location = ""
        }

        var conf = 0.45f
        if (name.isNotBlank()) conf += 0.25f
        if (RE_RANGE_WEEK.containsMatchIn(text) || RE_SINGLE_WEEK.containsMatchIn(text)) conf += 0.12f
        if (location.isNotBlank()) conf += 0.08f
        if (teacher.isNotBlank()) conf += 0.05f
        if (name.length >= 2) conf += 0.05f

        return CellFields(
            name = name.trim(),
            teacher = teacher,
            location = location,
            startWeek = sw,
            endWeek = ew,
            weekType = wt,
            weekPattern = WeekPattern.normalize(text),
            confidence = conf.coerceIn(0f, 1f)
        )
    }

    private fun extractWeeks(text: String, totalWeeks: Int): Triple<Int, Int, Int> {
        val normalized = WeekPattern.normalize(text)
        if (normalized != null) {
            val range = WeekPattern.bounds(normalized)
            if (range != null) {
                val type = when {
                    normalized.endsWith(WeekPattern.SUFFIX_ODD) -> WeekType.ODD
                    normalized.endsWith(WeekPattern.SUFFIX_EVEN) -> WeekType.EVEN
                    else -> WeekType.ALL
                }
                return Triple(range.first, range.last, type)
            }
        }
        return Triple(1, totalWeeks, WeekType.ALL)
    }

    private fun isWeekToken(s: String): Boolean =
        RE_RANGE_WEEK.find(s)?.value == s ||
            RE_SINGLE_WEEK.find(s)?.value == s ||
            RE_ODD.matches(s) || RE_EVEN.matches(s) ||
            s == "周" || s == "单周" || s == "双周"

    private fun isLocation(s: String): Boolean {
        if (s.length > 24) return false
        if (LOCATION_KEYWORDS.any { s.contains(it) }) return true
        if (RE_ROOM.matches(s)) return true
        return Regex("""^\d{1,4}\s*[号楼室馆]$""").matches(s)
    }

    private fun cleanToken(s: String): String {
        var out = s
        RE_RANGE_WEEK.findAll(out).forEach { out = out.replace(it.value, "") }
        RE_SINGLE_WEEK.findAll(out).forEach { out = out.replace(it.value, "") }
        RE_ODD.findAll(out).forEach { out = out.replace(it.value, "") }
        RE_EVEN.findAll(out).forEach { out = out.replace(it.value, "") }
        RE_WEEKDAY.findAll(out).forEach { out = out.replace(it.value, "") }
        out = out.replace(Regex("""[（(]\s*[)）]"""), "")
        return out.trim().trim('·', '-', '—', '－', '_', ',', '，', '。', '、', ':').trim()
    }

    // ==================================================================
    // 工具
    // ==================================================================

    /**
     * 把 OCR 行还原成「人眼看到的表格文本」,供 AI 复核使用。
     *
     * 按纵向位置聚成视觉行,同一行内按横向位置用 " | " 连接 ——
     * 模型看到的就与真实表格结构一致:"第几行上有哪几列内容"。
     * 直接把 700 行带坐标的原始输出丢过去,模型既难读懂也白烧 token。
     */
    fun toReadingText(lines: List<OcrLine>): String {
        if (lines.isEmpty()) return ""
        val heights = lines.map { it.box.height }.sorted()
        val medH = (if (heights.isEmpty()) 20 else heights[heights.size / 2]).toFloat().coerceAtLeast(6f)
        val gap = medH * 0.6f
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (l in lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))) {
            val cur = rows.lastOrNull()
            if (cur != null && l.box.top - cur.first().box.top < gap) cur.add(l)
            else rows.add(mutableListOf(l))
        }
        return rows.joinToString("\n") { r ->
            r.sortedBy { it.box.left }.joinToString(" | ") { it.text.trim() }
        }
    }

    fun parseDayOfWeek(text: String): Int? {
        RE_WEEKDAY.find(text)?.let { return WEEKDAY_MAP[it.groupValues[1]] }
        val lower = text.lowercase()
        return when {
            lower.contains("mon") -> 1
            lower.contains("tue") -> 2
            lower.contains("wed") -> 3
            lower.contains("thu") -> 4
            lower.contains("fri") -> 5
            lower.contains("sat") -> 6
            lower.contains("sun") -> 7
            else -> null
        }
    }

    // ==================================================================
    // 供「AI 复核采纳」使用:把 AI/人工写的值解析成内部数值
    // ==================================================================

    /**
     * 从任意写法里抠出整数。
     *
     * AI 返回的 newValue 很少是纯数字,常见的是 `"周三"`、`"第3节"`、`"3-4节"`、`"第1-16周"`。
     * 老代码直接 `value.toIntOrNull()` —— 这些写法**全部返回 null**,
     * 于是 applyField 静默保留原值:用户点了「采纳」,界面纹丝不动,
     * 看起来就像"AI 修正了但还是错的"。
     *
     * @param last 取最后一个数字(`"3-4节"` 的结束节次取 4),默认取第一个
     */
    fun numberFrom(raw: String, last: Boolean = false): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val nums = Regex("""\d+""").findAll(s).mapNotNull { it.value.toIntOrNull() }.toList()
        if (nums.isNotEmpty()) return if (last) nums.last() else nums.first()
        // 没有阿拉伯数字时退回中文数字("第三节");"[十一]"这类双字词按单字拆,够用即可
        val cn = s.mapNotNull { CN_NUM[it.toString()] }
        return when {
            cn.isEmpty() -> null
            last -> cn.last()
            else -> cn.first()
        }
    }

    /**
     * 对**已经解析好**的课程列表重跑一次去重。
     *
     * 用在 AI 复核采纳之后:一旦采纳了修正/补充项,列表就偏离了当初解析出来的状态 ——
     * 最常见的是"AI 补了一门本地其实已有的课,只是教室/周次写法不同",于是就多出一条重复。
     * 老代码采纳后什么都不做,重复项会原样进库、在课表页上叠成两张卡。
     *
     * 刻意**只做完全重复的去除**,不动别的:
     *  - 不调 `mergeAdjacent`:它按「同天+同名+同地点」归并,原本是给 OCR 同一格内的重复行用的;
     *    套到"用户确认过的列表"上,会把同一天同一门课的两个不同时段(周一 1-2 与周一 7-8)
     *    误并成一条 1-8 节的大课。
     *  - 不调 `canonicalizeNames`:那是全表多数票自动纠错,会把刚确认下来的课名又改回去,
     *    让人以为"采纳了但没生效"。
     */
    fun reconsolidate(list: List<ParsedCourse>): List<ParsedCourse> {
        if (list.isEmpty()) return list
        return dedupeParsed(list).map { c ->
            if (c.weekPattern.isBlank()) c
            else WeekPattern.bounds(c.weekPattern)?.let { c.copy(startWeek = it.first, endWeek = it.last) } ?: c
        }
    }

    // ==================================================================
    // 模式四:教务系统网页课表(WebView 里 JS 抽取出来的表格矩阵)
    // ==================================================================

    /**
     * 解析教务系统网页里的课表。
     *
     * 与 OCR 路径的根本区别:**行列结构是 DOM 直接给的,不需要猜坐标** ——
     * 表头就是"星期一…星期日"那一行,首列就是节次,某个格子属于哪天完全确定。
     * 于是 OCR 特有的错列、串教室、整行漏读、通篇重复在这条路上**不可能发生**,
     * 这是"识别不准"的根治办法(而不是继续给 OCR 打补丁)。
     *
     * @param tables 每张表 -> 每行 -> 每格文本(JS 已按 rowspan/colspan 展开成完整矩阵)
     */
    fun parseHtmlGrid(tables: List<List<List<String>>>, totalWeeks: Int): ParseResult {
        val collected = mutableListOf<ParsedCourse>()
        val warnings = mutableListOf<String>()
        var unnamed = 0
        var used = 0

        for (raw in tables) {
            if (raw.size < 2) continue
            val width = raw.maxOf { it.size }
            if (width < 2) continue
            val rows = raw.map { r -> List(width) { i -> r.getOrNull(i)?.trim().orEmpty() } }

            // 方向一:首行是星期表头(绝大多数教务系统)
            var part = parseHtmlPart(rows, totalWeeks)
            // 方向二:首列是星期、首行是节次(少数把星期竖着排的系统)
            if (part == null) part = parseHtmlPart(transpose(rows), totalWeeks)
            // 方向三:"一行一门课"的课程列表(课程名 / 教师 / 上课时间 / 上课地点)。
            // 教务系统里两种版式都有,有的页面只提供列表形式,网格页要另外点进去。
            if (part == null) part = parseHtmlCourseList(rows, totalWeeks)
            if (part == null) continue

            used++
            collected += part.courses
            unnamed += part.unnamed
        }

        if (used == 0) {
            warnings += "这一页没找到可识别的课表。请确认当前页面能看到「星期一~星期日」和「第1节…」" +
                "(只看到菜单的话,先用导入面板上的「找课表页」跳过去),再点提取"
            return ParseResult(emptyList(), "", "web", warnings)
        }
        val result = consolidate(collected)
        if (result.isEmpty()) warnings += "表格结构已识别,但格子里没解析出课程"
        if (unnamed > 0) {
            warnings += "有 $unnamed 处信息不全(课程名或上课时间缺失)已跳过," +
                "可点「AI 复核」让模型从页面文字里补"
        }
        return ParseResult(result, "", "web", warnings)
    }

    private class HtmlPart(val courses: List<ParsedCourse>, val unnamed: Int)

    /** 解析"首行是星期表头"的矩阵;看起来不是课表就返回 null */
    private fun parseHtmlPart(rows: List<List<String>>, totalWeeks: Int): HtmlPart? {
        // 1) 表头行 = 含星期字最多的那一行,至少两个星期才算课表
        val headIdx = rows.indices.maxByOrNull { i -> rows[i].count { weekdayOfCell(it) != null } }
            ?: return null
        val dayAt = HashMap<Int, Int>()
        rows[headIdx].forEachIndexed { i, t ->
            weekdayOfCell(t)?.let { d -> if (d !in dayAt.values) dayAt[i] = d }
        }
        if (dayAt.size < 2) return null

        // 2) 只解析表头**下方**的行。表头上方是标题行(整行合并成一格),
        //    当成课程会凭空多出好几条假课。
        // 3) 节次:优先读首列的文字标签("第3节"/"3-4节"/"0102"),
        //    标签普遍读不出时按行序兜底 —— 大节课表本来就是逐节一行。
        val bodyRows = (headIdx + 1 until rows.size).toList()
        val labels = HashMap<Int, List<Int>>()
        for (i in bodyRows) labels[i] = sectionsOfCell(rows[i].firstOrNull().orEmpty()).orEmpty()
        val useLabels = labels.values.count { it.isNotEmpty() } >= 2 &&
            labels.values.flatten().distinct().size >= 2

        val out = mutableListOf<ParsedCourse>()
        var unnamed = 0
        var seq = 0
        for (i in bodyRows) {
            seq++
            val row = rows[i]
            // 重复出现的表头行跳过
            if (row.count { weekdayOfCell(it) != null } >= 2) continue
            // 整行合并成一格(标题/说明行)也跳过
            if (row.filter { it.isNotBlank() }.distinct().size <= 1) continue
            val secs = if (useLabels) labels[i].orEmpty().ifEmpty { listOf(seq) } else listOf(seq)
            for ((col, day) in dayAt) {
                val text = row.getOrNull(col).orEmpty()
                if (!hasCourseText(text)) continue
                val lines = text.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) continue
                // 造一组等距的"行坐标":块切分与字段抽取和 OCR 路径共用同一套实现,
                // 这里只需要它按顺序分辨行,不需要真实像素。
                val ocrLines = lines.mapIndexed { k, t ->
                    OcrLine(t, TextBox(0, k * 20, 240, k * 20 + 14))
                }
                for (b in blocksIn(ocrLines)) {
                    if (b.course.name.isBlank()) unnamed++
                    val (sw, ew, wt) = compatWeeks(b.course.weekPattern, totalWeeks)
                    for (s in secs) {
                        out += ParsedCourse(
                            name = b.course.name,
                            teacher = b.course.teacher,
                            location = b.course.location,
                            dayOfWeek = day,
                            startSection = s,
                            endSection = s,
                            startWeek = sw,
                            endWeek = ew,
                            weekType = wt,
                            weekPattern = b.course.weekPattern.orEmpty(),
                            confidence = 0.95f,
                            sourceText = b.text
                        )
                    }
                }
            }
        }
        return if (out.isEmpty()) null else HtmlPart(out, unnamed)
    }

    // ---- 网页"课程列表"式表格 ----
    // 名字刻意带 WEEKDAY 前缀:RE_TIME_RANGE 已被"上下课时间"用了(见上方常量区)。

    private val RE_WEEKDAY_SECTION_RANGE = Regex(
        """(?:周|星期)\s*([一二三四五六日天])[^0-9一二三四五六七八九十]{0,4}?第?\s*(\d{1,2})\s*[-~—－至到,，、]\s*(\d{1,2})\s*节"""
    )
    private val RE_WEEKDAY_SECTION_SINGLE = Regex(
        """(?:周|星期)\s*([一二三四五六日天])[^0-9一二三四五六七八九十]{0,4}?第?\s*(\d{1,2})\s*节"""
    )
    private val RE_SECTION_ONLY_RANGE = Regex("""(\d{1,2})\s*[-~—－至到,，、]\s*(\d{1,2})\s*节""")
    private val RE_SECTION_ONLY = Regex("""第?\s*(\d{1,2})\s*节""")

    /**
     * 解析"一行一门课"的课程列表表格。
     *
     * 与课表网格的区别:网格每行是"第几节"、每列是星期;课程列表每行就是一门课,
     * 列是 课程名称 / 任课教师 / 上课时间 / 上课地点。
     * 两种版式教务系统里都常见,只支持网格会白跑一趟。
     *
     * 时间格子的写法都能处理:`星期一第1-2节{第1-16周}`、`周三 3-4节 1-10周(双)`、
     * 以及"星期单独一列 + 时间列只写 `1-2节`"的分栏版式。
     */
    private fun parseHtmlCourseList(rows: List<List<String>>, totalWeeks: Int): HtmlPart? {
        if (rows.size < 2) return null
        // 表头行:含"课程"字样,且至少还有一列是教师 / 地点 / 时间
        val headIdx = rows.indexOfFirst { r ->
            val j = r.joinToString("")
            j.contains("课程") &&
                (j.contains("教师") || j.contains("老师") || j.contains("地点") ||
                    j.contains("教室") || j.contains("时间") || j.contains("节"))
        }
        if (headIdx < 0 || headIdx >= rows.size - 1) return null

        fun colOf(vararg keys: String): Int = rows[headIdx].indexOfFirst { cell ->
            val c = cell.replace(" ", "").replace("\n", "")
            keys.any { c.contains(it) }
        }

        val nameCol = colOf("课程名称", "课程名", "课程")
        if (nameCol < 0) return null
        val teacherCol = colOf("任课教师", "教师", "老师", "主讲")
        val locCol = colOf("上课地点", "授课地点", "地点", "教室")
        val timeCol = colOf("上课时间", "时间", "节次", "上课安排")
        val dayCol = colOf("星期", "周几")
        // 既没有时间列、也没有星期列 —— 这不是课程表(是课程清单/成绩单之类),不认领,
        // 免得把"这一页不是课表"的提示换成一句莫名其妙的"信息不全"。
        if (timeCol < 0 && dayCol < 0) return null

        val out = mutableListOf<ParsedCourse>()
        var unnamed = 0
        for (i in headIdx + 1 until rows.size) {
            val row = rows[i]
            val name = sanitizeWebName(row.getOrNull(nameCol).orEmpty())
            if (name.isBlank()) continue
            val timeText = timeCol.takeIf { it >= 0 }?.let { row.getOrNull(it).orEmpty() }.orEmpty()

            var slices = parseTimeSlices(timeText)
            if (slices.isEmpty()) {
                // 分栏版式:星期单独一列,时间列只写"1-2节"
                val day = dayCol.takeIf { it >= 0 }
                    ?.let { weekdayOfCell(row.getOrNull(it).orEmpty()) }
                val range = parseSectionRange(timeText)
                if (day != null && range != null) slices = listOf(day to range)
            }
            if (slices.isEmpty()) {
                // 时间读不出来就**不猜** —— 宁可让用户用 AI 复核,
                // 也不要凭空塞一条时间错的课程进去(那类错最难被发现)。
                unnamed++
                continue
            }

            val teacher = teacherCol.takeIf { it >= 0 }
                ?.let { row.getOrNull(it).orEmpty() }.orEmpty().trim()
            val loc = locCol.takeIf { it >= 0 }
                ?.let { row.getOrNull(it).orEmpty() }.orEmpty()
                .replace('\n', ' ').trim()
            val pattern = WeekPattern.extractFrom(timeText).orEmpty()
            val (sw, ew, wt) = compatWeeks(pattern, totalWeeks)
            for ((day, range) in slices) {
                out += ParsedCourse(
                    name = name,
                    teacher = teacher,
                    location = loc,
                    dayOfWeek = day,
                    startSection = range.first,
                    endSection = range.last,
                    startWeek = sw,
                    endWeek = ew,
                    weekType = wt,
                    weekPattern = pattern,
                    confidence = 0.95f,
                    sourceText = "网页课程列表:$timeText"
                )
            }
        }
        // 即使一条都没解析出来也认领这张表:调用方据此提示"识别到了课程列表,
        // 但上课时间读不出来,可交给 AI 复核" —— 比笼统的"这一页没找到课表"有用得多。
        return HtmlPart(out, unnamed)
    }

    /** 从"星期一第1-2节;周五 3-4节"这类文本里抠出所有时间段 */
    private fun parseTimeSlices(raw: String): List<Pair<Int, IntRange>> {
        val s = raw.replace('\n', ' ')
        val out = mutableListOf<Pair<Int, IntRange>>()
        for (m in RE_WEEKDAY_SECTION_RANGE.findAll(s)) {
            val d = WEEKDAY_MAP[m.groupValues[1]] ?: continue
            val a = m.groupValues[2].toIntOrNull() ?: continue
            val b = m.groupValues[3].toIntOrNull() ?: continue
            if (a < 1 || b < 1) continue
            out += d to (minOf(a, b)..maxOf(a, b))
        }
        if (out.isNotEmpty()) return out
        for (m in RE_WEEKDAY_SECTION_SINGLE.findAll(s)) {
            val d = WEEKDAY_MAP[m.groupValues[1]] ?: continue
            val a = m.groupValues[2].toIntOrNull() ?: continue
            if (a < 1) continue
            out += d to (a..a)
        }
        return out
    }

    /** 只解析节次区间("1-2节" / "第3节"),不含星期 */
    private fun parseSectionRange(raw: String): IntRange? {
        val s = raw.replace('\n', ' ')
        RE_SECTION_ONLY_RANGE.find(s)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            if (a != null && b != null && a >= 1 && b >= 1) return minOf(a, b)..maxOf(a, b)
        }
        RE_SECTION_ONLY.find(s)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            if (a != null && a >= 1) return a..a
        }
        return null
    }

    /** 清洗网页课名:去掉标记符号、尾部的学分数字、页面注记 */
    private fun sanitizeWebName(raw: String): String {
        var s = raw.replace('\n', ' ').trim()
        s = s.replace(Regex("""[<《>》]"""), "")
        s = s.replace(Regex("""[（(]\s*(讲课|实验|上机|实践|理论|双语|全英)\s*[)）]"""), "")
        s = s.replace(Regex("""\s*[;；,，]\s*\d+(\.\d+)?\s*$"""), "")
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    /** 格子里的文本值不值得当课程解析(排掉空白、"无"、"——" 这类占位) */
    private fun hasCourseText(raw: String): Boolean {
        val s = raw.trim()
        if (s.length < 2) return false
        if (RE_DIGIT_ONLY.matches(s)) return false
        if (s == "-" || s == "--" || s == "—" || s == "/" || s == "无" || s == "暂无") return false
        return s.any { it in '\u4e00'..'\u9fff' } || s.count { it.isLetter() } >= 3
    }

    /** 一个格子是否就是某个星期(表头用) */
    private fun weekdayOfCell(raw: String): Int? {
        val s = raw.trim().replace("\n", "")
        if (s.isEmpty() || s.length > 24) return null
        RE_WEEKDAY_TOKEN.find(s)?.let { return WEEKDAY_MAP[it.groupValues[1]] }
        RE_WEEKDAY_LOOSE.find(s)?.let { return WEEKDAY_MAP[it.groupValues[1]] }
        return parseDayOfWeek(s)
    }

    /**
     * 首列表格里写的是第几节。
     *
     * 支持"第3节" / "3" / "3-4节" / "0102"(强智科技把连排两小节写成 0102) /
     * "第三节" 等写法。含 `/`、`.`、`月`、`:` 的一律判否 ——
     * 课表上方常有一行日期("9/1"、"9.1"),若当成节次会把那一整行的课挂到第 9 节上。
     */
    private fun sectionsOfCell(raw: String): List<Int>? {
        val s0 = raw.trim().replace("\n", " ")
        if (s0.isEmpty() || s0.length > 40) return null
        // 先把"08:15-09:00"这类上下课时间剔掉:节次列里常和"第1节"写在同一格
        // (例如"第1节 08:15-09:00"),时间不该参与判断。
        val s = s0.replace(Regex("""\d{1,2}[:：]\d{2}"""), " ").trim()
        if (s.isEmpty()) return null
        if (s.any { it == '/' || it == '.' || it == '月' }) return null
        if (RE_WEEKDAY.containsMatchIn(s)) return null
        RE_SECTION_RANGE.find(s)?.let { r ->
            val a = numOf(r.groupValues[1])
            val b = numOf(r.groupValues[2])
            if (a != null && b != null && a >= 1) return (a..max(a, b)).toList()
        }
        RE_SECTION.find(s)?.let { r ->
            numOf(r.groupValues[1])?.let { a -> if (a >= 1) return listOf(a) }
        }
        val digits = Regex("""\d{1,2}""").findAll(s).mapNotNull { it.value.toIntOrNull() }
            .filter { it in 1..14 }.distinct().sorted().toList()
        if (digits.isNotEmpty()) return digits
        val cn = CN_NUM.entries.filter { s.contains(it.key) }.map { it.value }
            .filter { it in 1..14 }.distinct().sorted()
        if (cn.isNotEmpty()) return cn
        return null
    }

    private fun transpose(rows: List<List<String>>): List<List<String>> {
        val width = rows.maxOf { it.size }
        return (0 until width).map { c -> rows.map { it.getOrNull(c).orEmpty() } }
    }

    private fun numOf(s: String): Int? = s.toIntOrNull() ?: CN_NUM[s]
}
