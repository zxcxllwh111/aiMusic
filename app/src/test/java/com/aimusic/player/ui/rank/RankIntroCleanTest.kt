package com.aimusic.player.ui.rank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RankingScreen 里榜单简介清洗纯函数的行为钉子：
 * 编号 + 前缀剥离、榜名行过滤、HTML 标签/实体清洗、多行合并。
 */
class RankIntroCleanTest {

    // ---------- cleanRankIntro：空值边界 ----------

    @Test
    fun `null and blank raw yield null`() {
        assertNull(cleanRankIntro(null))
        assertNull(cleanRankIntro(""))
        assertNull(cleanRankIntro("   "))
        // 只有标签与空白，清洗后同样是空
        assertNull(cleanRankIntro("<br/> &nbsp; <p></p>"))
    }

    @Test
    fun `plain text passes through untouched`() {
        assertEquals("本周上涨最快的十首歌", cleanRankIntro("本周上涨最快的十首歌"))
    }

    // ---------- 编号 + 前缀剥离 ----------

    @Test
    fun `numbering and known prefixes are stripped`() {
        assertEquals("华语乐坛新声力量集散地", cleanRankIntro("1. 榜单简介：华语乐坛新声力量集散地"))
        assertEquals("每周四更新", cleanRankIntro("2、简介：每周四更新"))
        assertEquals("回温经典老歌", cleanRankIntro("3）介绍：回温经典老歌"))
        assertEquals("每日更新的新歌速递", cleanRankIntro("4:榜单介绍：每日更新的新歌速递"))
        // 半角冒号与前缀表一致
        assertEquals("每周一更新", cleanRankIntro("简介: 每周一更新"))
    }

    @Test
    fun `numbering with label not in prefix table keeps the label`() {
        // 「榜单定义：」「更新时间：」不在前缀表里——只剥编号，标签保留
        assertEquals("榜单定义：华语金曲", cleanRankIntro("1. 榜单定义：华语金曲"))
        assertEquals("更新时间：每周一", cleanRankIntro("2. 更新时间：每周一"))
    }

    @Test
    fun `stacked prefix and numbering strip to stable`() {
        assertEquals("真正内容", cleanRankIntro("简介：1. 真正内容"))
        assertEquals("内容", cleanRankIntro("1. 2、3) 榜单简介：内容"))
    }

    // ---------- HTML 标签与实体 ----------

    @Test
    fun `html tags become line breaks and entities are decoded`() {
        // &amp; 在实体表最后替换，避免二次解码；&nbsp; 只在 & 前留下一个空格
        assertEquals("前言 &\"引号\"后记", cleanRankIntro("前言&nbsp;&amp;&quot;引号&quot;后记"))
        // 实体反转义忽略大小写
        assertEquals("a & b", cleanRankIntro("a &AMP; b"))
    }

    @Test
    fun `multiple lines are merged with single spaces`() {
        assertEquals(
            "榜单定义：华语金曲 更新时间：每周一",
            cleanRankIntro("1. 榜单定义：华语金曲<br>2. 更新时间：每周一"),
        )
    }

    @Test
    fun `whitespace inside lines is collapsed`() {
        assertEquals("a b c d", cleanRankIntro("a   b\tc\u3000d"))
    }

    // ---------- 榜名行过滤 ----------

    @Test
    fun `title-duplicated lines are dropped`() {
        assertEquals(
            listOf("本周上涨最快的歌"),
            cleanRankIntroLines("飙升榜\n本周上涨最快的歌", title = "飙升榜"),
        )
    }

    @Test
    fun `title match ignores case`() {
        assertEquals(listOf("描述文本"), cleanRankIntroLines("NEW SONG\n描述文本", title = "new song"))
    }

    @Test
    fun `null title keeps all lines`() {
        assertEquals(
            listOf("飙升榜", "本周上涨最快的歌"),
            cleanRankIntroLines("飙升榜\n本周上涨最快的歌", title = null),
        )
    }

    // ---------- cleanRankIntroLines：分行与截行 ----------

    @Test
    fun `lines keep structure and respect maxLines`() {
        val raw = "1. 榜单简介：第一行<br>2. 简介第二行<br>3. 第三行<br>4. 第四行"
        // 默认 maxLines=2：多行摘要只取前两行
        assertEquals(listOf("第一行", "简介第二行"), cleanRankIntroLines(raw))
        assertEquals(listOf("第一行"), cleanRankIntroLines(raw, maxLines = 1))
        // 传入足够大的 maxLines 才能看到全部分行
        assertEquals(
            listOf("第一行", "简介第二行", "第三行", "第四行"),
            cleanRankIntroLines(raw, maxLines = 4),
        )
    }

    @Test
    fun `maxLines zero or negative returns empty`() {
        assertTrue(cleanRankIntroLines("内容", maxLines = 0).isEmpty())
        assertTrue(cleanRankIntroLines("内容", maxLines = -1).isEmpty())
        assertTrue(cleanRankIntroLines(null, maxLines = 2).isEmpty())
    }

    @Test
    fun `blank and duplicate-title lines are dropped before maxLines cut`() {
        // 只有榜名行 + 空行 → 空结果
        assertTrue(cleanRankIntroLines("飙升榜\n   \n<br>", title = "飙升榜").isEmpty())
        assertNull(cleanRankIntro("飙升榜\n   ", title = "飙升榜"))
    }
}
