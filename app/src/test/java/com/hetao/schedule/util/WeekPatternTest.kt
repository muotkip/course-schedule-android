package com.hetao.schedule.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekPatternTest {

    @Test
    fun normalizesRealWorldFormats() {
        assertEquals("17", WeekPattern.normalize("第17周"))
        assertEquals("1-11", WeekPattern.normalize("第1-11周"))
        assertEquals("1-16", WeekPattern.normalize("第1-16周"))
        assertEquals("1-10|E", WeekPattern.normalize("第1-10双周"))
        assertEquals("1-10|O", WeekPattern.normalize("第1-10单周"))
        assertEquals("1-16|E", WeekPattern.normalize("第1-16周双周"))
        assertEquals("12,14,16", WeekPattern.normalize("第12.14.16周"))
        assertEquals("1-6,9-14,16", WeekPattern.normalize("1,2,3,4,5,6,9,10,11,12,13,14,16"))
        assertEquals("1-5,7-11", WeekPattern.normalize("1-5,7-11"))
        assertEquals("6,12-16", WeekPattern.normalize("6,12-16"))
    }

    @Test
    fun returnsNullForNonWeekText() {
        assertNull(WeekPattern.normalize("物理楼机房E1108"))
        assertNull(WeekPattern.normalize("冯敏"))
        assertNull(WeekPattern.normalize(""))
    }

    @Test
    fun checksWhetherWeekIsIncluded() {
        assertTrue(WeekPattern.contains("1-16", 1))
        assertTrue(WeekPattern.contains("1-16", 16))
        assertFalse(WeekPattern.contains("1-16", 17))

        // 双周:偶数周上课,奇数周不上
        assertTrue(WeekPattern.contains("1-10|E", 10))
        assertFalse(WeekPattern.contains("1-10|E", 9))
        // 单周:相反
        assertTrue(WeekPattern.contains("1-10|O", 9))
        assertFalse(WeekPattern.contains("1-10|O", 10))

        // 离散周次
        assertTrue(WeekPattern.contains("12,14,16", 14))
        assertFalse(WeekPattern.contains("12,14,16", 13))
        assertTrue(WeekPattern.contains("1-5,7-11", 9))
        assertFalse(WeekPattern.contains("1-5,7-11", 6))
    }

    @Test
    fun reportsBoundsAndReadableText() {
        assertEquals(1..16, WeekPattern.bounds("1-16"))
        assertEquals(12..16, WeekPattern.bounds("12,14,16"))
        assertEquals("1~10周(双)", WeekPattern.display("1-10|E"))
        assertEquals("12,14,16周", WeekPattern.display("12,14,16"))
        assertEquals("1~16周", WeekPattern.display("1-16"))
    }

    @Test
    fun buildsCardBadge() {
        // 单/双周显示成短角标
        assertEquals("双周", WeekPattern.badge("1-10|E", 20))
        assertEquals("单周", WeekPattern.badge("1-10|O", 20))
        // 整学期每周都上 -> 不显示角标
        assertEquals("", WeekPattern.badge("1-20", 20))
        assertEquals("1~5周", WeekPattern.badge("1-5", 20))
        assertEquals("1~16周", WeekPattern.badge("1-16", 20))
        // 角标只有 ~30dp 宽,"12,14,16周"会被裁掉,退化成首末周区间(明细在详情页完整显示)
        assertEquals("12~16周", WeekPattern.badge("12,14,16", 20))
    }

    @Test
    fun unionsWeekPatternsOfSameCourse() {
        // 同一门课被教务系统拆成"第1-10双周"+"第12.14.16周"两行,并集正好是第2-16周的双周
        assertEquals("2-16|E", WeekPattern.union(listOf("1-10|E", "12,14,16")))
        assertEquals("2-16|E", WeekPattern.union(listOf("1-10|E", "12-16|E")))
        // 相邻单周并成连续区间
        assertEquals("1-3", WeekPattern.union(listOf("1", "2", "3")))
        // 只要有一条是"每周",并集就是每周
        assertEquals("", WeekPattern.union(listOf("1-10", "")))
        assertEquals("1-5,7-11", WeekPattern.union(listOf("1-5", "7-11")))
    }
}
