package com.aimusic.player.data.repository

import com.aimusic.player.data.remote.MusicSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataMatchTest {

    private fun candidate(
        name: String,
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        id: String = "1",
    ) = MetaCandidate(
        source = MusicSource.QQ,
        id = id,
        name = name,
        artist = artist,
        album = album,
        durationMs = durationMs,
    )

    @Test
    fun `normalize keeps only letters digits and cjk`() {
        assertEquals("duirenyu", normalizeMetaText("Dui-Ren-Yu!"))
        assertEquals(
            "远航星的告别鸣潮先约电台jixwang",
            normalizeMetaText("远航星的告别-鸣潮先约电台,jixwang"),
        )
    }

    @Test
    fun `clean title strips file prefix and version suffix`() {
        assertEquals("远航星的告别", cleanSearchTitle("01_远航星的告别"))
        assertEquals("遥远的她", cleanSearchTitle("遥远的她 (Live)"))
        assertEquals("遥远的她", cleanSearchTitle("【翻唱】遥远的她"))
        assertEquals("Shape of You", cleanSearchTitle("Shape of You (Cover)"))
    }

    @Test
    fun `exact title with artist album and close duration scores highest`() {
        val score = metaMatchScore(
            candidate("遥远的她", "张学友", "遥远的她", 245_000),
            title = "遥远的她",
            artist = "张学友",
            album = "遥远的她",
            durationMs = 245_500,
        )
        assertEquals(4 + 3 + 2 + 2, score)
    }

    @Test
    fun `different song never matches`() {
        val score = metaMatchScore(
            candidate("你不知道的事", "王力宏", "十八般武艺", 260_000),
            title = "远航星的告别",
            artist = "",
            album = "元力音乐",
            durationMs = 225_000,
        )
        assertEquals(0, score)
    }

    @Test
    fun `dirty title with artist list still matches by containment`() {
        val score = metaMatchScore(
            candidate("远航星的告别", "鸣潮先约电台", "元力音乐", 225_000),
            title = "远航星的告别-鸣潮先约电台,jixwang,Tarokiki,Emi Evans",
            artist = "",
            album = "",
            durationMs = 225_024,
        )
        assertTrue(score >= 4)
    }

    @Test
    fun `blank candidate name never matches`() {
        assertEquals(
            0,
            metaMatchScore(candidate(""), title = "遥远的她", artist = "", album = "", durationMs = 0L),
        )
    }
}
