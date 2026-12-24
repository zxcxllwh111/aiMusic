package com.aimusic.player.data.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parse basic time tag`() {
        val lines = LrcParser.parse("[00:01.50]Hello")
        assertEquals(1, lines.size)
        assertEquals(1500L, lines[0].timeMs)
        assertEquals("Hello", lines[0].text)
    }

    @Test
    fun `fraction digit lengths are scaled`() {
        assertEquals(1500L, LrcParser.parse("[00:01.5]a")[0].timeMs)
        assertEquals(1500L, LrcParser.parse("[00:01.50]a")[0].timeMs)
        assertEquals(1500L, LrcParser.parse("[00:01.500]a")[0].timeMs)
        assertEquals(1000L, LrcParser.parse("[00:01]a")[0].timeMs)
    }

    @Test
    fun `minutes and seconds combine correctly`() {
        assertEquals(62_250L, LrcParser.parse("[01:02.25]a")[0].timeMs)
    }

    @Test
    fun `line with multiple tags emits one line per tag with text after last tag`() {
        val lines = LrcParser.parse("[00:01.00][00:05.00]Word")
        assertEquals(2, lines.size)
        assertEquals(listOf(1000L, 5000L), lines.map { it.timeMs })
        assertTrue(lines.all { it.text == "Word" })
    }

    @Test
    fun `lines without tags or with empty text are skipped`() {
        assertTrue(LrcParser.parse("no tag here").isEmpty())
        assertTrue(LrcParser.parse("[00:01.00]").isEmpty())
        assertTrue(LrcParser.parse("[00:01.00]   ").isEmpty())
    }

    @Test
    fun `result is sorted by time`() {
        val lines = LrcParser.parse("[00:05.00]b\n[00:01.00]a")
        assertEquals("a", lines[0].text)
        assertEquals("b", lines[1].text)
    }

    @Test
    fun `translation is aligned by exact timestamp`() {
        val lines = LrcParser.parse("[00:01.50]Hello\n[00:03.00]World", "[00:01.50]你好")
        assertEquals("你好", lines[0].translation)
        assertEquals(null, lines[1].translation)
    }

    @Test
    fun `findCurrentIndex returns -1 for empty or leading position`() {
        assertEquals(-1, LrcParser.findCurrentIndex(emptyList(), 0L))
        val lines = LrcParser.parse("[00:01.00]a\n[00:02.00]b")
        assertEquals(-1, LrcParser.findCurrentIndex(lines, 500L))
    }

    @Test
    fun `findCurrentIndex picks the latest line at or before position`() {
        val lines = LrcParser.parse("[00:01.00]a\n[00:02.00]b\n[00:03.00]c")
        assertEquals(0, LrcParser.findCurrentIndex(lines, 1000L))
        assertEquals(0, LrcParser.findCurrentIndex(lines, 1999L))
        assertEquals(1, LrcParser.findCurrentIndex(lines, 2000L))
        assertEquals(2, LrcParser.findCurrentIndex(lines, 9999L))
    }
}
