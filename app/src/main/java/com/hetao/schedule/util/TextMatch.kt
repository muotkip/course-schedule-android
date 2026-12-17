package com.hetao.schedule.util

/**
 * 文本近似比较。
 *
 * 课表截图经 OCR 后,同一门课在不同节次行里可能出现细微差异:
 *   - 错字:"医学数字图像处理" 被读成 "医学数学图像处理";
 *   - 大小写:"Java EE" / "JaVa EE";
 *   - 标点与括号:"泰山图书馆机房B（可网" 与 "…（可网考）"。
 *
 * 若按字符串完全相等去归组,同一门课就会被拆成好几张卡片(彼此叠压),
 * 这正是"识别结果看着很乱"的主要来源之一。这里统一用近似匹配归组。
 */
object TextMatch {

    /** 归一化:去掉空白与各类标点,统一小写 */
    private val PUNCT = Regex("""[\s　·・、,，.。:：;；/\\()（）\[\]【】{}<>《》"'“”‘’\-—_~～]+""")

    fun norm(s: String): String = PUNCT.replace(s, "").lowercase()

    /** 编辑距离 */
    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 相似度 0~1 */
    fun ratio(a: String, b: String): Float {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return if (x == y) 1f else 0f
        if (x == y) return 1f
        return 1f - editDistance(x, y).toFloat() / maxOf(x.length, y.length)
    }

    /**
     * 课名是否视为同一门课。
     *
     * 阈值取 0.8 是权衡的结果:"医学数字图像处理"被读成"医学数学图像处理"
     * (相似度 0.875)要能合并;而本课表里同时存在的
     * "医学信息安全"与"医学信息系统"(相似度 0.667)必须保持独立。
     */
    fun sameName(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        if (x.length >= 3 && y.length >= 3 && (x.contains(y) || y.contains(x))) return true
        return ratio(x, y) >= 0.8f
    }

    /**
     * 地点 / 教师是否视为同一项。
     *
     * 只做「归一化后相等」或「一方包含另一方」(应对 OCR 把括号截断成
     * "泰山图书馆机房B（可网"),**不做**模糊相似度匹配 ——
     * "泰山图书馆机房C（可网考）"与"…机房D（可网考）"只差一个字母,
     * 相似度高达 0.91,一旦按相似度合并就会把两间教室混成一条。
     * 一方为空时返回 true:缺字段是漏读,不是换教室。
     */
    fun sameField(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return true
        if (x == y) return true
        return x.length >= 4 && y.length >= 4 && (x.contains(y) || y.contains(x))
    }
}
