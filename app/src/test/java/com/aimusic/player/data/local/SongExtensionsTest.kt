package com.aimusic.player.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongExtensionsTest {

    @Test
    fun `blank and unknown values are unknown`() {
        assertTrue((null as CharSequence?).isUnknownMediaText())
        assertTrue("".isUnknownMediaText())
        assertTrue("   ".isUnknownMediaText())
        assertTrue("unknown".isUnknownMediaText())
        assertTrue("Unknown".isUnknownMediaText())
        assertTrue("unknow".isUnknownMediaText())
        assertTrue("未知".isUnknownMediaText())
        assertTrue("未知艺术家".isUnknownMediaText())
        assertTrue("未知歌手".isUnknownMediaText())
    }

    @Test
    fun `angle bracket wrappers are stripped`() {
        assertTrue("<unknown>".isUnknownMediaText())
        assertTrue("<未知>".isUnknownMediaText())
        assertFalse("<周杰伦>".isUnknownMediaText())
    }

    @Test
    fun `real values are not unknown`() {
        assertFalse("周杰伦".isUnknownMediaText())
        assertFalse("Jay Chou".isUnknownMediaText())
    }

    @Test
    fun `asDisplayArtist hides unknown and trims known`() {
        assertEquals("", (null as CharSequence?).asDisplayArtist())
        assertEquals("", "unknown".asDisplayArtist())
        assertEquals("", "未知".asDisplayArtist())
        assertEquals("周杰伦", "  周杰伦  ".asDisplayArtist())
    }
}
