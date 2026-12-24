package com.aimusic.player.data.remote.cloud

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemovedMusicTest {
    @Test
    fun `response exposes only usable pan links`() {
        val music = Json { ignoreUnknownKeys = true }.decodeFromString<RemovedMusic>(
            """{"id":1,"name":"歌名","artist":"歌手","quality":"无损","duration":"03:45",
                "describe":"描述","download":"https://pan.quark.cn/s/a",
                "download2":null,"download3":null,"extra":"ignored"}""",
        )
        assertEquals("歌名", music.name)
        assertEquals(listOf("夸克网盘"), music.panLinks.map { it.name })
        assertEquals("https://pan.quark.cn/s/a", music.panLinks.single().url)
    }

    @Test
    fun `missing optional fields fall back safely`() {
        val music = Json { ignoreUnknownKeys = true }.decodeFromString<RemovedMusic>(
            """{"name":"歌名"}""",
        )
        assertEquals("", music.artist)
        assertTrue(music.panLinks.isEmpty())
    }
}
