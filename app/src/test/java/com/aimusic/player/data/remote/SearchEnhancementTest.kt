package com.aimusic.player.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索增强核心纯函数与签名算法的 JVM 单元测试：
 * - QQ 音乐 `zzc` 签名算法与 Desktop / Mobile 请求体构造
 * - 酷我单引号 JSON 规整器
 * - 搜索高亮标签与 HTML 实体清洗
 * - 歌词摘要截取
 * - 聚合搜索多源轮询交错合并与去重
 */
class SearchEnhancementTest {

    private val json = Json { ignoreUnknownKeys = true }

    // ---------- QqSearchSign ----------

    @Test
    fun `qq sign is deterministic lowercase alphanumeric prefixed with zzc`() {
        val body = """{"comm":{"ct":"19"},"req":{"query":"晴天"}}"""
        val sign1 = QqSearchSign.createSign(body)
        val sign2 = QqSearchSign.createSign(body)
        assertEquals(sign1, sign2)
        assertTrue("sign should start with zzc: $sign1", sign1.startsWith("zzc"))
        assertEquals(sign1.lowercase(), sign1)
        assertFalse(sign1.contains('/'))
        assertFalse(sign1.contains('+'))
        assertFalse(sign1.contains('='))
        // part1(7 有效下标: 40 超出 40 位 hex 索引上限) + b64(20..27) + part2(8) + "zzc"(3) => 长度在 35..50 区间
        assertTrue("unexpected sign length ${sign1.length}: $sign1", sign1.length in 35..50)
    }

    @Test
    fun `qq sign changes when body changes`() {
        val s1 = QqSearchSign.createSign("""{"query":"晴天"}""")
        val s2 = QqSearchSign.createSign("""{"query":"稻香"}""")
        assertNotEquals(s1, s2)
    }

    @Test
    fun `qq desktop and mobile search bodies encode page_num as 1-based`() {
        val desktop = json.parseToJsonElement(
            QqSearchSign.buildDesktopSearchBody(query = "周杰伦", searchType = 7, limit = 20, page = 0),
        ).jsonObject
        val desktopSvc = desktop["music.search.SearchCgiService"]!!.jsonObject
        assertEquals("DoSearchForQQMusicDesktop", desktopSvc["method"]!!.jsonPrimitive.content)
        val dParam = desktopSvc["param"]!!.jsonObject
        assertEquals("周杰伦", dParam["query"]!!.jsonPrimitive.content)
        assertEquals(7, dParam["search_type"]!!.jsonPrimitive.int)
        assertEquals(20, dParam["num_per_page"]!!.jsonPrimitive.int)
        assertEquals(1, dParam["page_num"]!!.jsonPrimitive.int)

        val mobile = json.parseToJsonElement(
            QqSearchSign.buildMobileSearchBody(query = "七里香", searchType = 2, limit = 15, page = 2),
        ).jsonObject
        val mReq = mobile["req_0"]!!.jsonObject
        assertEquals("DoSearchForQQMusicMobile", mReq["method"]!!.jsonPrimitive.content)
        val mParam = mReq["param"]!!.jsonObject
        assertEquals("七里香", mParam["query"]!!.jsonPrimitive.content)
        assertEquals(2, mParam["search_type"]!!.jsonPrimitive.int)
        assertEquals(15, mParam["num_per_page"]!!.jsonPrimitive.int)
        assertEquals(3, mParam["page_num"]!!.jsonPrimitive.int)
    }

    // ---------- normalizeSingleQuotedJson ----------

    @Test
    fun `normalizeSingleQuotedJson parses kuwo single-quoted object with apostrophes and quotes`() {
        val raw = "{'TOTAL':'2','abslist':[{'NAME':'Don\\'t \"Stop\"','ARTIST':'A&B','DESC':'line1\nline2'}]}"
        val normalized = normalizeSingleQuotedJson(raw)
        val parsed = json.parseToJsonElement(normalized).jsonObject
        assertEquals("2", parsed["TOTAL"]!!.jsonPrimitive.content)
        val first = parsed["abslist"]!!.toString()
        assertTrue(first.contains("""Don't \"Stop\""""))
        assertTrue(first.contains("""line1\nline2"""))
    }

    // ---------- cleanSearchText ----------

    @Test
    fun `cleanSearchText strips highlight tags and decodes html entities`() {
        val raw = "  <em>晴天</em> &amp; <SPAN class=\"hl\">Don&#39;t</SPAN> &quot;Cry&quot;&nbsp;&lt;Live&gt;  "
        assertEquals("""晴天 & Don't "Cry" <Live>""", cleanSearchText(raw))
    }

    @Test
    fun `cleanSearchText does not double decode amp entities`() {
        assertEquals("&lt;tag&gt;", cleanSearchText("&amp;lt;tag&amp;gt;"))
    }

    // ---------- extractLyricSnippet ----------

    @Test
    fun `extractLyricSnippet strips lrc timestamps and centers around matched line`() {
        val lrc = "[00:01.00]故事的小黄花\\n[00:04.20]从出生那年就飘着\\n[00:08.50]童年的荡秋千\\n[00:12.00]随记忆一直晃到现在"
        val snippet = extractLyricSnippet(lrc, keyword = "荡秋千", maxLines = 3)
        assertEquals(
            listOf("从出生那年就飘着", "童年的荡秋千", "随记忆一直晃到现在"),
            snippet,
        )
    }

    @Test
    fun `extractLyricSnippet falls back to leading lines when keyword misses`() {
        val lrc = "[00:01.00]第一行\n[00:02.00]第二行\n[00:03.00]第三行\n[00:04.00]第四行"
        assertEquals(listOf("第一行", "第二行"), extractLyricSnippet(lrc, keyword = "不存在", maxLines = 2))
        assertTrue(extractLyricSnippet("   ", keyword = "a").isEmpty())
    }

    // ---------- interleaveMerge ----------

    @Test
    fun `interleaveMerge interleaves uneven lists deduplicates and honors limit`() {
        val qq = listOf("a", "b", "c")
        val netease = listOf("b", "d")
        val kuwo = listOf("e", "a", "f", "g")

        val merged = interleaveMerge(
            lists = listOf(qq, netease, kuwo),
            keyOf = { it },
        )
        // 第 0 轮: a, b, e -> 第 1 轮: (b 重复跳过), d, (a 重复跳过) -> 第 2 轮: c, f -> 第 3 轮: g
        assertEquals(listOf("a", "b", "e", "d", "c", "f", "g"), merged)

        val limited = interleaveMerge(
            lists = listOf(qq, netease, kuwo),
            keyOf = { it },
            limit = 4,
        )
        assertEquals(listOf("a", "b", "e", "d"), limited)
        assertTrue(interleaveMerge(emptyList<List<String>>(), keyOf = { it }).isEmpty())
    }

    // ---------- SearchSourceFilter ----------

    @Test
    fun `source filter maps ALL to null and concrete sources to MusicSource`() {
        assertNull(SearchSourceFilter.ALL.musicSource)
        assertEquals(MusicSource.NETEASE, SearchSourceFilter.NETEASE.musicSource)
        assertEquals(MusicSource.QQ, SearchSourceFilter.QQ.musicSource)
        assertEquals(MusicSource.KUWO, SearchSourceFilter.KUWO.musicSource)
        assertEquals(MusicSource.KUGOU, SearchSourceFilter.KUGOU.musicSource)
        assertEquals(MusicSource.QISHUI, SearchSourceFilter.QISHUI.musicSource)
        assertEquals(SearchSourceFilter.QQ, SearchSourceFilter.fromMusicSource(MusicSource.QQ))
        assertFalse(MusicSource.QISHUI in SearchSourceFilter.AGGREGATE_SOURCES)
    }
}
