package com.aimusic.player.data.remote

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DtoSerializationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `NcmSong derives artistText from artists with ar fallback`() {
        val fromArtists = NcmSong(
            id = 1L,
            artists = listOf(NcmArtist("A"), NcmArtist("B")),
            ar = listOf(NcmArtist("C")),
        )
        assertEquals("A/B", fromArtists.artistText)

        val fromAr = NcmSong(id = 2L, ar = listOf(NcmArtist("C")))
        assertEquals("C", fromAr.artistText)
    }

    @Test
    fun `NcmSong derives albumText preferring album then al`() {
        assertEquals("X", NcmSong(id = 1L, album = NcmAlbum("X"), al = NcmAlbum("Y")).albumText)
        assertEquals("Y", NcmSong(id = 1L, al = NcmAlbum("Y")).albumText)
        assertEquals("", NcmSong(id = 1L).albumText)
    }

    @Test
    fun `NcmSong durationMs prefers duration over interval`() {
        assertEquals(1000L, NcmSong(id = 1L, duration = 1000L, interval = 99L).durationMs)
        assertEquals(90_000L, NcmSong(id = 1L, interval = 90L).durationMs)
        assertEquals(0L, NcmSong(id = 1L).durationMs)
    }

    @Test
    fun `decode search response`() {
        val payload = """
            {"result":{"songs":[{"id":10,"name":"Song","ar":[{"name":"Singer"}],"al":{"name":"Album"},"duration":120000}]}}
        """.trimIndent()
        val response = json.decodeFromString<SearchResponse>(payload)
        val song = response.result?.songs?.single()
        assertEquals(10L, song?.id)
        assertEquals("Song", song?.name)
        assertEquals("Singer", song?.artistText)
        assertEquals("Album", song?.albumText)
        assertEquals(120_000L, song?.durationMs)
    }

    @Test
    fun `decode lyric response`() {
        val payload = """{"lrc":{"lyric":"[00:01.00]a"},"tlyric":{"lyric":"[00:01.00]b"}}"""
        val response = json.decodeFromString<LyricResponse>(payload)
        assertEquals("[00:01.00]a", response.lrc?.lyric)
        assertEquals("[00:01.00]b", response.tlyric?.lyric)
    }

}
