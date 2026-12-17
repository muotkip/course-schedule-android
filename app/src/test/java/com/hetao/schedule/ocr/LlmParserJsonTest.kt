package com.hetao.schedule.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 大模型返回内容的「抠取」测试。
 *
 * 背景(真机踩坑):模型返回的明明是合法 JSON,程序却弹「模型返回的 JSON 无法解析」。
 * 根因是老代码**只认 `[ ... ]` 数组**,而模型实际给了单个对象(或把多个对象换行排开)。
 *
 * 这里只测纯字符串的抠取逻辑(不碰 org.json,单元测试里它是桩实现),
 * 覆盖四种真实出现过的返回形态。
 */
class LlmParserJsonTest {

    private val parser = LlmParser()

    private val course1 = """{"name":"数据库原理课程设计","teacher":"冯敏","location":"物理楼机房E1108","dayOfWeek":1,"startSection":1,"endSection":2,"startWeek":17,"endWeek":17,"weekType":0}"""
    private val course2 = """{"name":"医学信息安全","teacher":"张兰华","location":"B3015","dayOfWeek":2,"startSection":1,"endSection":2,"startWeek":1,"endWeek":16,"weekType":0}"""

    @Test
    fun `singleObjectReplyIsRecoverable`() {
        // 真机截图里的形态:只有一个对象,而且前面还挂着一个杂字符
        val reply = "I\n$course1"
        val blobs = parser.collectBalanced(parser.stripFence(reply), '{', '}')
        assertEquals(1, blobs.size)
        assertEquals(course1, blobs[0])
    }

    @Test
    fun `objectsPastedLineByLineAreAllCollected`() {
        // 模型把多门课一个个对象依次排开(JSONL),也必须全部拿到
        val reply = "$course1\n$course2\n$course1"
        val blobs = parser.collectBalanced(parser.stripFence(reply), '{', '}')
        assertEquals(3, blobs.size)
        assertTrue(blobs[0].contains("数据库原理课程设计"))
        assertTrue(blobs[1].contains("医学信息安全"))
    }

    @Test
    fun `fencedArrayWithTrailingProseIsSlicedExactly`() {
        // 有 markdown 围栏 + 数组后面还补了一段解释:方括号必须精确配对,
        // 不能把后面解释文字里的括号一起圈进来
        val reply = """
            ```json
            [
              $course1,
              $course2
            ]
            ```
            说明:以上共两门课,其中第二门的周次是按 [1-16] 推断的。
        """.trimIndent()
        val arr = parser.sliceBalanced(parser.stripFence(reply), '[', ']')
        assertNotNull(arr)
        assertTrue(arr!!.startsWith("["))
        assertTrue(arr.endsWith("]"))
        assertTrue(arr.contains(course1))
        assertTrue(arr.contains(course2))
        assertTrue(!arr.contains("说明"))
    }

    @Test
    fun `bracesInsideStringsDoNotBreakPairing`() {
        // reason 里带大括号是常见现象,字符串状态机必须能识别
        val reply = """{"fixes":[{"index":0,"field":"location","newValue":"机房{3}","reason":"原文写作 {机房3}"}]}"""
        val obj = parser.sliceBalanced(parser.stripFence(reply), '{', '}')
        assertNotNull(obj)
        assertTrue(obj!!.startsWith("{"))
        assertTrue(obj.endsWith("}"))
        assertTrue(obj.contains("机房{3}"))
    }

    @Test
    fun `nestedObjectsAreNotSplitApart`() {
        // additions 里每一项本身也是对象:顶层收集时不能被拆成好几段
        val reply = """{"additions":[$course1,$course2],"fixes":[],"notes":"ok"}"""
        val blobs = parser.collectBalanced(parser.stripFence(reply), '{', '}')
        assertEquals(1, blobs.size)
        assertTrue(blobs[0].contains("additions"))
    }

    @Test
    fun `noJsonAtAllYieldsNothing`() {
        val reply = "抱歉,这张图片我看不清楚,请重新上传。"
        assertNull(parser.sliceBalanced(parser.stripFence(reply), '[', ']'))
        assertTrue(parser.collectBalanced(parser.stripFence(reply), '{', '}').isEmpty())
    }

    // ==================================================================
    // 回复被截断(输出长度用尽)——真机截图里的第三个变种
    // ==================================================================

    @Test
    fun `truncatedReplyIsRecognised`() {
        val reply = """{"additions":[{"name":"医学信息系统","tea"""
        assertTrue(parser.looksTruncated(reply))
        assertTrue(!parser.looksTruncated("""{"additions":[]}"""))
    }

    @Test
    fun `wholeItemsAreSalvagedFromTruncatedAdditions`() {
        // 模型写到一半被截断:JSON 没有右括号。
        // 老代码在这里整份失败,把前面已经正确写好的条目全部丢掉,只弹一句"无法解析"。
        val reply =
            """{"additions":[""" +
                """{"name":"医学信息系统","teacher":"张兰华","dayOfWeek":5,"startSection":1,""" +
                """"endSection":2,"startWeek":1,"endWeek":16,"weekType":0},""" +
                """{"name":"软件工程","teach"""

        val items = parser.salvageItems(parser.stripFence(reply), "additions")
        assertEquals(1, items.size)
        assertTrue(items[0].contains("医学信息系统"))
        assertTrue(items[0].startsWith("{"))
        assertTrue(items[0].endsWith("}"))
    }

    @Test
    fun `truncatedFixesAreSalvagedAsWell`() {
        val reply =
            """{"additions":[],"fixes":[""" +
                """{"index":0,"field":"location","oldValue":"机房C","newValue":"机房D","reason":"原文第5行"},""" +
                """{"index":3,"field":"week"""

        val items = parser.salvageItems(parser.stripFence(reply), "fixes")
        assertEquals(1, items.size)
        assertTrue(items[0].contains("机房D"))
    }

    @Test
    fun `arrayBodyStopsAtItsOwnClosingBracket`() {
        // 数组后面还跟着别的字段(notes):不能把后面的内容一起圈进来
        val s = """{"additions":[{"a":1},{"b":[1,2]}],"notes":"x"}"""
        val open = s.indexOf('[', s.indexOf("\"additions\""))
        val body = parser.arrayBody(s, open)
        assertEquals("""{"a":1},{"b":[1,2]}""", body)
        assertEquals(2, parser.collectBalanced(body, '{', '}').size)
    }

    @Test
    fun `arrayBodyOfTruncatedArrayReturnsRest`() {
        // 数组没闭合时返回剩余全部,交给 collectBalanced 去捡完整的对象
        val s = """{"additions":[{"a":1},{"b":"""
        val open = s.indexOf('[', s.indexOf("\"additions\""))
        val body = parser.arrayBody(s, open)
        assertEquals("""{"a":1},{"b":""", body)
        assertEquals(1, parser.collectBalanced(body, '{', '}').size)
    }

    @Test
    fun `ocrVariantNamesAreRecognisedSoTheyAreNotAppliedInBulk`() {
        // 这类差异是 OCR 读错造成的,**不能**拿去"纠正"本地结果:
        // 本地解析层对课名做过全表统一,往往是本地才对。
        // 一旦被当成普通修正批量采纳,就会把对的课名改成错的 ——
        // 用户反馈的"AI 修完还是错的"很大一部分来自这里。
        assertTrue(looksLikeOcrVariant("软件工程", "软件程"))                 // 漏字
        assertTrue(looksLikeOcrVariant("微处理器原理及应用", "八微处理器原理及应用")) // 粘连笔形
        assertTrue(looksLikeOcrVariant("医学信息安全", "医学信息安全2"))        // 粘了序号

        // 数字 / 字母不同 = 两门不同的课,绝不能并成一个名字
        assertFalse(looksLikeOcrVariant("形势与政策5", "形势与政策6"))
        assertFalse(looksLikeOcrVariant("Java EE", "Java ME"))
        // 完全一样 / 太短的名字都不算"变体"
        assertFalse(looksLikeOcrVariant("软件工程", "软件工程"))
        assertFalse(looksLikeOcrVariant("体育", "体"))
    }
}
