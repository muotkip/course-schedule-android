package com.hetao.schedule.util

/**
 * 周次表达式工具。
 *
 * 课表里的周次写法五花八门:"第17周"、"第1-10双周"、"第12.14.16周"、
 * "1,2,3,4,5,6,9,10,11,12,13,14,16"、"1-7,12"、"(单)"……
 * 仅靠「起止周 + 单双周」无法表达"只上 12、14、16 周"这类离散周次,
 * 因此统一规范化为如下表达式后存库:
 *
 *   "1-16"      每周,第 1~16 周
 *   "1-10|E"    仅双周(1~10 周里的双周)
 *   "1-10|O"    仅单周
 *   "12,14,16"  仅第 12、14、16 周
 *   "1-7,12"    第 1~7 周及第 12 周
 */
object WeekPattern {

    const val SUFFIX_ODD = "|O"
    const val SUFFIX_EVEN = "|E"

    private val RE_RANGE = Regex("""(\d{1,2})\s*[-~—－至到]\s*(\d{1,2})""")
    private val RE_NUM = Regex("""\d{1,2}""")
    private val RE_PAREN = Regex("""[（(][^）)]*[)）]""")
    private val RE_ODD = Regex("""单\s*周|[（(]\s*单\s*[)）]""")
    private val RE_EVEN = Regex("""双\s*周|[（(]\s*双\s*[)）]""")
    private val RE_PURE_LIST = Regex("""[\d,.、\-~—－至到]+""")

    /**
     * "数字/区间列表 + 周"。
     *
     * 用于从一段混合文本里抠周次:"星期一第1-2节{第1-16周}" 里只有 "1-16周" 这一段是周次,
     * 前面的 "1-2" 是节次 —— 必须要求数字**紧挨着**"周"字才认,
     * 否则 "周三3-4节 第5-10周" 会把节次 3-4 一起算成周次。
     */
    private val RE_WEEK_BEFORE = Regex(
        """(\d{1,2}(?:\s*[-~—－至到]\s*\d{1,2})?(?:\s*[,，、]\s*\d{1,2}(?:\s*[-~—－至到]\s*\d{1,2})?)*)\s*周"""
    )

    /** 是否像周次描述(含"周"或纯数字/逗号列表) */
    fun looksLikeWeeks(raw: String): Boolean {
        val s = raw.replace(" ", "").replace("　", "")
        if (s.isEmpty()) return false
        if (s.contains("周")) return true
        return Regex("""[\d,.、\-~—－]+""").matches(s)
    }

    /**
     * 从一段**混合文本**里抠出周次表达。
     *
     * 教务系统网页的"课程列表"页把时间和周次写在同一个格子里:
     * `星期一第1-2节{第1-16周}`、`周三 3-4节 1-10周(双)`。
     * 整串丢给 [normalize] 会因为夹着星期与节次而失败 ——
     * 所以先用 [RE_WEEK_BEFORE] 把贴着"周"字的那一段切出来,再规范化。
     *
     * 一段里有多处周次(如 `第1周,3,5,7周`)时取并集。
     *
     * @return 规范化后的表达式;这段文本里没有周次则返回 null
     */
    fun extractFrom(text: String): String? {
        val s = text.replace('\n', ' ')
        if (s.isBlank()) return null
        val parts = mutableListOf<String>()
        for (m in RE_WEEK_BEFORE.findAll(s)) {
            // 把"周"后面紧跟的单双周说明一起带上(通常是 "(双)" / "双周")
            val tail = s.substring(m.range.last + 1, minOf(s.length, m.range.last + 8))
            normalize(m.value + tail)?.let { parts += it }
        }
        if (parts.isEmpty()) return null
        return if (parts.size == 1) parts.first() else union(parts)
    }

    /**
     * 把原始周次描述规范化为标准表达式。
     * 无法识别或过滤后为空时返回 null。
     */
    fun normalize(raw: String): String? {
        val s = raw.replace(" ", "").replace("　", "")
        if (s.isEmpty()) return null
        // 守卫 1:必须含"周",或整体就是一个周次列表。
        // 否则"物理楼机房E1108"这类含数字的地点名会被误解析出周次。
        if (!s.contains("周") && !RE_PURE_LIST.matches(s)) return null
        // 守卫 2:不含"周"时必须以数字开头。
        // 教务系统的课程行是 "<<课名>>;学分",按标点拆开后残留的 ";3" ",1"
        // 都长成"纯数字列表",会被误当成"第3周""第1周" —— 这一条把学分挡在门外。
        if (!s.contains("周") && !s.first().isDigit()) return null

        val odd = RE_ODD.containsMatchIn(s)
        val even = RE_EVEN.containsMatchIn(s)
        val body = RE_PAREN.replace(s, "")

        val weeks = sortedSetOf<Int>()
        val rest = StringBuilder(body)
        RE_RANGE.findAll(body).forEach { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            if (a != null && b != null && a in 1..40 && b in a..40) {
                for (w in a..b) weeks.add(w)
                // 挖掉已消费的区间,避免其中的数字被下面的单值分支重复计入
                for (i in m.range) rest.setCharAt(i, ' ')
            }
        }
        // 区间之外的独立周次,如 "6,12-16" 中的 6
        RE_NUM.findAll(rest.toString()).forEach { m ->
            val v = m.value.toIntOrNull()
            if (v != null && v in 1..40) weeks.add(v)
        }
        if (weeks.isEmpty()) return null

        val kept = when {
            odd -> weeks.filter { it % 2 == 1 }
            even -> weeks.filter { it % 2 == 0 }
            else -> weeks.toList()
        }
        if (kept.isEmpty()) return null

        val suffix = when {
            odd -> SUFFIX_ODD
            even -> SUFFIX_EVEN
            else -> ""
        }
        // 单双周时奇偶性已由后缀表达,正文只需记录周次范围,避免
        // "2,4,6,8,10|E" 这种冗余写法
        val bodyText = if (suffix.isEmpty()) {
            compact(kept)
        } else {
            val lo = weeks.first()
            val hi = weeks.last()
            if (lo == hi) "$lo" else "$lo-$hi"
        }
        return bodyText + suffix
    }

    /** 把有序周次列表压缩成区间串:[1,2,3,5] -> "1-3,5" */    internal fun compact(weeks: List<Int>): String {
        if (weeks.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        while (i < weeks.size) {
            var j = i
            while (j + 1 < weeks.size && weeks[j + 1] == weeks[j] + 1) j++
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(weeks[i])
            if (j > i) sb.append('-').append(weeks[j])
            i = j + 1
        }
        return sb.toString()
    }

    /** 该课程在第 week 周是否上课 */
    fun contains(pattern: String, week: Int): Boolean {
        if (pattern.isBlank()) return false
        val onlyOdd = pattern.endsWith(SUFFIX_ODD)
        val onlyEven = pattern.endsWith(SUFFIX_EVEN)
        if (onlyOdd && week % 2 == 0) return false
        if (onlyEven && week % 2 == 1) return false

        val body = pattern.removeSuffix(SUFFIX_ODD).removeSuffix(SUFFIX_EVEN)
        for (part in body.split(',')) {
            if (part.isBlank()) continue
            val dash = part.indexOf('-')
            if (dash > 0) {
                val a = part.substring(0, dash).toIntOrNull() ?: continue
                val b = part.substring(dash + 1).toIntOrNull() ?: continue
                if (week in a..b) return true
            } else if (part.toIntOrNull() == week) {
                return true
            }
        }
        return false
    }

    /** 展开为周次集合(供导出/统计使用) */
    fun toWeeks(pattern: String, maxWeek: Int = 40): List<Int> =
        (1..maxWeek).filter { contains(pattern, it) }

    /** 最小~最大周次范围,用于兼容旧的起止周字段 */
    fun bounds(pattern: String): IntRange? {
        val weeks = toWeeks(pattern, 40)
        if (weeks.isEmpty()) return null
        return weeks.first()..weeks.last()
    }

    /** 人类可读文本,如 "1~10周(双)"、"12,14,16周" */
    fun display(pattern: String): String {
        if (pattern.isBlank()) return ""
        val suffix = when {
            pattern.endsWith(SUFFIX_ODD) -> "周(单)"
            pattern.endsWith(SUFFIX_EVEN) -> "周(双)"
            else -> "周"
        }
        val body = pattern.removeSuffix(SUFFIX_ODD).removeSuffix(SUFFIX_EVEN)
        val pretty = body.split(',').joinToString(",") { it.replace('-', '~') }
        return pretty + suffix
    }

    /**
     * 合并多个周次表达式(取并集)。
     * 全部为单周 / 全部为双周时保留单双周后缀;任一条目为空(表示每周)则结果视为每周。
     */
    fun union(patterns: List<String>): String {
        if (patterns.isEmpty()) return ""
        // 有空表达式(表示"每周")时,并集就是每周
        if (patterns.any { it.isBlank() }) return ""
        val weeks = sortedSetOf<Int>()
        patterns.forEach { weeks.addAll(toWeeks(it, 40)) }
        if (weeks.isEmpty()) return ""
        val list = weeks.toList()

        // 全是偶数且等差 2 → "1-16|E";全是奇数且等差 2 → "1-15|O"。
        // 这一步很关键:教务系统把同一门课的"第1-10周双周"与"第12.14.16周"
        // 拆成两行,并集恰好是"第2-16周的双周",用后缀表达既准确又短。
        val arithmeticByTwo = list.size >= 2 && list.zipWithNext().all { (a, b) -> b - a == 2 }
        if (arithmeticByTwo && list.all { it % 2 == 0 }) {
            return if (list.size == 1) "${list.first()}$SUFFIX_EVEN"
            else "${list.first()}-${list.last()}$SUFFIX_EVEN"
        }
        if (arithmeticByTwo && list.all { it % 2 == 1 }) {
            return if (list.size == 1) "${list.first()}$SUFFIX_ODD"
            else "${list.first()}-${list.last()}$SUFFIX_ODD"
        }
        return compact(list)
    }

    /**
     * 课程卡片角标文本。
     * 单/双周只显示「单周」「双周」;整学期每周都上的返回空串(不显示角标);
     * 其余离散/部分周次显示压缩后的区间串。
     */
    fun badge(pattern: String, totalWeeks: Int): String {
        if (pattern.isBlank()) return ""
        if (totalWeeks > 0 && (1..totalWeeks).all { contains(pattern, it) }) return ""
        if (pattern.endsWith(SUFFIX_ODD)) return "单周"
        if (pattern.endsWith(SUFFIX_EVEN)) return "双周"
        val weeks = toWeeks(pattern, 40)
        if (weeks.isEmpty()) return ""
        // 角标只有 ~34dp 宽,超过 6 个字符就会被裁掉("1~6,9~14,16周" -> "1~6,9~")
        // 因此过长的表达式退化成首末周区间,信息量略减但可读
        val pretty = compact(weeks).replace('-', '~') + "周"
        return if (pretty.length <= 6) pretty else "${weeks.first()}~${weeks.last()}周"
    }
}
