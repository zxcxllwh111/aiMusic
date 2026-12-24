package com.aimusic.player.data.remote

/**
 * 歌词 / 封面搜索的音源
 */
enum class MusicSource(val label: String) {
    NETEASE("网易云"),
    QQ("QQ音乐"),
    KUWO("酷我音乐"),
    KUGOU("酷狗音乐"),
    QISHUI("汽水音乐");

    companion object {
        /**
         * 可做元数据匹配（歌词/封面）的音源。酷我无公开歌词接口，因此不在此列。
         */
        val MATCH_SOURCES = listOf(NETEASE, QQ)

        fun fromKey(key: String?): MusicSource =
            entries.firstOrNull { it.name == key } ?: NETEASE

        /** 读取设置里的匹配音源；历史遗留的酷我/酷狗一律归一为网易云 */
        fun matchSource(key: String?): MusicSource =
            fromKey(key).takeIf { it in MATCH_SOURCES } ?: NETEASE
    }
}

/**
 * 跨音源的歌曲候选（搜索结果的统一模型）
 *
 * [id] 用于歌词/封面：网易云是数字 id 的字符串形式，QQ 音乐是 songmid。
 */
data class SongCandidate(
    val source: MusicSource,
    val id: String,
    val name: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    /** 时长（毫秒），搜索源给得到就用，用于判断下载下来的到底是不是完整歌曲 */
    val durationMs: Long = 0L,
    /**
     * 歌曲发行时间（毫秒 epoch），音源确实给到且语义明确时才有值。
     *
     * 只用于「最新发布」排序；缺失/语义不明时保持 null —— 不允许用当前时间、
     * 下载时间或结果位置伪造一个"更新时间"。
     */
    val publishedAtMs: Long? = null,
) {
    /**
     * 歌名尾部的版本标注，如「花海 (DJ 阿若版)」里的「(DJ 阿若版)」。
     *
     * 四个音源都会把版本信息写进歌名（酷我的 `SONGNAME`、QQ 的 `songname`、
     * 酷狗的 `SongName`、网易云的 `name`）。这类标注**不允许被藏起来**：
     * 用户必须一眼看出自己拿的是 DJ 版、伴奏还是片段，否则就会"试听是 DJ 版"
     * 却以为拿错了。这里把它单独拆出来，界面负责原样展示。
     */
    val versionTag: String?
        get() = TRAILING_TAG.find(name)?.value?.trim()?.takeIf { it.isNotEmpty() }

    /** 去掉 [versionTag] 的曲名主体；[name] 本身保持完整，只供显示与匹配使用 */
    val baseName: String
        get() {
            val tag = versionTag ?: return name
            return name.removeSuffix(tag).trimEnd().ifBlank { name }
        }

    private companion object {
        /** 只匹配**结尾**的一个括号片段：半角/全角圆括号、方括号、全角方头括号 */
        val TRAILING_TAG = Regex("""[（(\[【][^（()）\[\]【】]*[)）\]】]\s*$""")
    }
}
