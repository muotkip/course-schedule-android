package com.hetao.schedule.util

import com.hetao.schedule.data.model.Course

/**
 * 周课表的"时段布局"收敛逻辑 —— 决定屏幕上每一格到底画哪张卡。
 *
 * 为什么需要它:教务系统的课表会把同一门课拆成多条记录:
 *   - 一门连上两节的课,在校务表里每个节次行都重复一遍;
 *   - 同一门课按「讲课 / 实验」或「换教室」拆成好几条(周次不同);
 *   - OCR 分块识别还会把同一段内容读成两块(坐标只差几像素)。
 * 如果直接把记录一条条画出来,就会出现"同一门课裂成两张卡""两张卡互相叠压"
 * —— 这正是反馈里的"连续两节没连上""识别错误导致重叠"。
 *
 * 处理顺序:
 *   1. 只保留当前周要上的课;
 *   2. 同一天里**课名相近**的记录归为一门课(错字/大小写/括号截断都算同一门);
 *   3. 把该门课重叠或相邻的节次区间并成一张跨节卡片(周次取并集);
 *   4. 同一(天, 节次区间)若还剩多条(换教室/讲课实验并存),只留该周真正要上的那条;
 *   5. 兜底:同一天里互相压住的卡片只留最可信的一条,保证屏幕上不出现叠压。
 *
 * 纯 Kotlin 实现(不依赖 Android/Compose),可直接被单元测试覆盖。
 */
object SlotLayout {

    /** 一个时段该画的卡片列表 */
    fun cards(courses: List<Course>, week: Int): List<Course> {
        val visible = courses.filter { it.occursOnWeek(week) }
        if (visible.isEmpty()) return emptyList()

        // 1) 同一天 + 近似同名 归组
        val groups = mutableListOf<MutableList<Course>>()
        for (c in visible.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.name }))) {
            val hit = groups.firstOrNull { g ->
                val p = g.first()
                p.dayOfWeek == c.dayOfWeek && TextMatch.sameName(p.name, c.name)
            }
            if (hit != null) hit += c else groups += mutableListOf(c)
        }

        // 2) 组内把节次区间并成"连续段",每段一张卡
        val merged = groups.flatMap { mergeSections(it, courses) }

        // 3) 同一(天, 节次区间)多条 -> 挑主记录
        val picked = merged
            .groupBy { it.dayOfWeek to (it.startSection to it.endSection) }
            .values
            .map { pickPrimary(it) }

        // 4) 同一天内仍互相压住的(不同课名、节次交错)-> 只留一条
        return resolveOverlaps(picked)
    }

    /**
     * 把同一门课在本周出现的若干条记录,按节次区间并成"连续段"。
     *
     * 例:某门课被读成「第1节」「第2节」两条 → 合成「第1-2节」一张卡;
     * 「第1-2节」与「第7-8节」是同一门课的两个时段 → 保持两张卡。
     */
    private fun mergeSections(group: List<Course>, all: List<Course>): List<Course> {
        // 区间并集:注意每条记录本身可能已经跨了多节(1-2),不能只看 startSection,
        // 否则"1-2 节"会被悄悄压成"1 节"。
        val ranges = group.map { it.startSection..it.endSection }.sortedBy { it.first }
        val runs = mutableListOf<IntRange>()
        for (r in ranges) {
            val last = runs.lastOrNull()
            when {
                last == null -> runs += r
                r.first <= last.last + 1 -> runs[runs.size - 1] = last.first..maxOf(last.last, r.last)
                else -> runs += r
            }
        }
        if (runs.isEmpty()) return emptyList()

        // 主记录 = 覆盖周次最多者(讲课 1-16 周胜过实验 第2-4 周);
        // 同分则取节次跨度更大、课名更长的那条。
        val primary = group.maxWithOrNull(
            compareBy({ weekCount(it) }, { it.endSection - it.startSection }, { it.name.length })
        ) ?: group.first()

        // 角标周次取"同一天 + 同教室"的全部分身记录的并集(含本周不上的那些),
        // 这样第 2 周看到的就是「1~5周」而不是被本周切片后的残缺区间。
        val siblings = all.filter {
            it.dayOfWeek == primary.dayOfWeek &&
                TextMatch.sameName(it.name, primary.name) &&
                TextMatch.sameField(it.location, primary.location)
        }.ifEmpty { group }
        val pattern = WeekPattern.union(siblings.map { it.weekPattern }.filter { it.isNotBlank() })
        val bounds = WeekPattern.bounds(pattern)

        return runs.map { r ->
            primary.copy(
                startSection = r.first,
                endSection = r.last,
                weekPattern = pattern,
                startWeek = bounds?.first ?: primary.startWeek,
                endWeek = bounds?.last ?: primary.endWeek
            )
        }
    }

    /** 同槽多条时挑"该周真正要去的那条" */
    private fun pickPrimary(list: List<Course>): Course =
        list.maxWithOrNull(compareBy({ weekCount(it) }, { -it.startSection })) ?: list.first()

    /**
     * 同一天里互相压住的卡片如何取舍。
     *
     * 走到这一步说明数据本身就矛盾了(典型来源:早期版本的解析残留 ——
     * 例如「数据库原理课程设计」实际只在第 17 周,却被存成了整学期每周 1-8 节的记录)。
     *
     * 判优顺序:**有明确周次表达 > 覆盖周数多 > 节次跨度小**。
     *
     * 处理方式分两档,而不是一律整条丢掉 ——
     * 一律丢掉的话,一条被读成"周四 1-8 节"的脏记录会让这天真正的课
     * (3-4 节、7-8 节)跟着消失,用户看到的就是"某节课没录上",
     * 而且随 OCR 波动时有时无,极难定位:
     *   - **脏数据**(周次表达缺失,或大半跨度都被高分记录占掉):整条丢弃,不留残卡;
     *   - **边缘重叠**(只是碰上一点):裁掉重叠的节次,剩下的照常显示。
     */
    private fun resolveOverlaps(list: List<Course>): List<Course> {
        val takenByDay = HashMap<Int, MutableList<IntRange>>()
        val out = mutableListOf<Course>()
        for (c in list.sortedByDescending { score(it) }) {
            val taken = takenByDay.getOrPut(c.dayOfWeek) { mutableListOf() }
            val span = c.endSection - c.startSection + 1
            var segs: List<IntRange> = listOf(c.startSection..c.endSection)
            var covered = 0
            for (t in taken) {
                segs.forEach { s -> covered += overlapLength(s, t) }
                segs = segs.flatMap { subtractRange(it, t) }
                if (segs.isEmpty()) break
            }
            if (segs.isEmpty()) continue
            val dirty = c.weekPattern.isBlank() || covered * 2 >= span
            if (dirty) continue
            taken += c.startSection..c.endSection
            for (s in segs) {
                out += if (s.first == c.startSection && s.last == c.endSection) c
                else c.copy(startSection = s.first, endSection = s.last)
            }
        }
        return out.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }, { it.endSection }, { it.name }))
    }

    /** 区间 a 去掉区间 b 之后剩下的连续段 */
    private fun subtractRange(a: IntRange, b: IntRange): List<IntRange> {
        if (b.last < a.first || b.first > a.last) return listOf(a)
        val out = mutableListOf<IntRange>()
        if (b.first > a.first) out += a.first..(b.first - 1)
        if (b.last < a.last) out += (b.last + 1)..a.last
        return out
    }

    private fun overlapLength(a: IntRange, b: IntRange): Int =
        (minOf(a.last, b.last) - maxOf(a.first, b.first) + 1).coerceAtLeast(0)

    private fun score(c: Course): Int =
        (if (c.weekPattern.isNotBlank()) 1_000_000 else 0) +
            weekCount(c) * 100 -
            (c.endSection - c.startSection)

    /** 该记录一学期要上多少周,用于在同门课的多条记录里挑"主记录" */
    private fun weekCount(c: Course): Int =
        if (c.weekPattern.isNotBlank()) WeekPattern.toWeeks(c.weekPattern, 40).size
        else (c.endWeek - c.startWeek + 1).coerceAtLeast(0)
}
