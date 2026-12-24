package com.aimusic.player.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 音源库 / 渠道绑定的纯逻辑：导入是「追加」而不是覆盖，这条契约必须钉死 */
class SourceLibraryTest {

    private fun entry(id: String, url: String, platforms: List<String> = emptyList(), name: String = id) =
        SourceEntry(id = id, name = name, url = url, platforms = platforms)

    @Test
    fun `merge appends new entries and keeps every local one`() {
        val local = listOf(entry("a", "https://x.com/a.js"))
        val merged = SourceLibrary.merge(local, listOf(entry("b", "https://x.com/b.js")))
        assertEquals(listOf("a", "b"), merged.library.map { it.id })
        assertEquals("b", merged.idRemap["b"])
    }

    @Test
    fun `merge never overwrites a local entry with the same url`() {
        val local = listOf(entry("a", "https://x.com/a.js", name = "我的命名"))
        val merged = SourceLibrary.merge(local, listOf(entry("zzz", "https://x.com/a.js", name = "别人的命名")))
        assertEquals(1, merged.library.size)
        assertEquals("我的命名", merged.library.single().name)
        // 文件里的 id 要映射到本机那条，绑定才能接上
        assertEquals("a", merged.idRemap["zzz"])
    }

    @Test
    fun `merge fills platforms only when local does not know them`() {
        val local = listOf(entry("a", "https://x.com/a.js"))
        val merged = SourceLibrary.merge(local, listOf(entry("a", "https://x.com/a.js", listOf("tx", "wy"))))
        assertEquals(listOf("tx", "wy"), merged.library.single().platforms)

        val known = listOf(entry("a", "https://x.com/a.js", listOf("tx")))
        val again = SourceLibrary.merge(known, listOf(entry("a", "https://x.com/a.js", listOf("tx", "wy"))))
        assertEquals(listOf("tx"), again.library.single().platforms)
    }

    @Test
    fun `merge gives a new id when ids collide but urls differ`() {
        val local = listOf(entry("a", "https://x.com/a.js"))
        val merged = SourceLibrary.merge(local, listOf(entry("a", "https://y.com/other.js")))
        assertEquals(2, merged.library.size)
        val added = merged.library.last()
        assertEquals("https://y.com/other.js", added.url)
        assertFalse(added.id == "a")
        assertEquals(added.id, merged.idRemap["a"])
    }

    @Test
    fun `merge drops invalid urls`() {
        val merged = SourceLibrary.merge(emptyList(), listOf(entry("a", "not a url"), entry("b", "ftp://x.com/a.js")))
        assertTrue(merged.library.isEmpty())
    }

    @Test
    fun `decode tolerates garbage and blank`() {
        assertTrue(SourceLibrary.decode(null).isEmpty())
        assertTrue(SourceLibrary.decode("").isEmpty())
        assertTrue(SourceLibrary.decode("not json").isEmpty())
    }

    @Test
    fun `encode then decode round trips`() {
        val list = listOf(entry("a", "https://x.com/a.js", listOf("tx", "kw"), "A"))
        assertEquals(list, SourceLibrary.decode(SourceLibrary.encode(list)))
    }

    @Test
    fun `supports treats unknown platforms as possible`() {
        assertTrue(entry("a", "https://x.com/a.js").supports("tx"))
        assertTrue(entry("a", "https://x.com/a.js", listOf("tx")).supports("tx"))
        assertFalse(entry("a", "https://x.com/a.js", listOf("tx")).supports("wy"))
    }

    @Test
    fun `default name picks the meaningful path segment`() {
        assertEquals("huibq", SourceLibrary.defaultName("https://raw.example.com/lx/huibq/latest.js"))
        assertEquals("raw.example.com", SourceLibrary.defaultName("https://raw.example.com/"))
    }

    @Test
    fun `binding helpers`() {
        assertNull(SourceBinding.libraryId(SourceBinding.AUTO))
        assertNull(SourceBinding.libraryId(SourceBinding.GATEWAY))
        assertNull(SourceBinding.libraryId("lib:"))
        assertEquals("abc", SourceBinding.libraryId(SourceBinding.library("abc")))
        assertEquals(BuiltInSource.NIANXIN, SourceBinding.builtInOf(SourceBinding.NIANXIN))
        assertEquals(BuiltInSource.QINGTING, SourceBinding.builtInOf(SourceBinding.GATEWAY))
    }

    @Test
    fun `pool assemble respects saved order, disabled ids and deduplicates default script`() {
        val lib = listOf(entry("a1", "https://x.com/default.js", listOf("tx"), "默认脚本"))
        val pool = SourcePool.assemble(
            library = lib,
            defaultScriptUrl = "https://x.com/default.js",
            savedOrder = listOf(SourceBinding.GATEWAY, SourceBinding.library("a1"), SourceBinding.NIANXIN),
            disabledIds = setOf(SourceBinding.AYA),
        )
        // 默认脚本 URL 已在库里，不重复出现 default_script
        assertTrue(pool.none { it.id == SourceBinding.DEFAULT_SCRIPT })
        assertEquals(listOf(SourceBinding.GATEWAY, "lib:a1", SourceBinding.NIANXIN), pool.take(3).map { it.id })
        assertFalse(pool.first { it.id == SourceBinding.AYA }.enabled)
        assertTrue(pool.first { it.id == SourceBinding.NIANXIN }.enabled)
    }
}
