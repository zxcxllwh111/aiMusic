package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.local.asDisplayAlbum
import com.aimusic.player.data.local.asDisplayArtist
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 元信息匹配候选（用于手动匹配列表展示与选择） */
data class MetaCandidate(
    val source: MusicSource,
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
) {
    val key: String get() = "${source.name}_$id"
}

/** 常见翻唱/伴奏/现场等版本后缀关键词，搜索时先剥掉再匹配 */
private val VERSION_KEYWORDS = listOf(
    "cover", "翻唱", "翻自", "伴奏", "纯音乐", "instrumental", "off vocal",
    "live", "现场", "remix", "dj", "抖音", "完整版", "男声", "女声", "高音质", "feat", "ft.",
)

/**
 * 歌手/专辑元信息匹配：歌名 + 歌手 + 专辑 + 时长四路打分，兼顾翻唱（时长/专辑参与排序）。
 *
 * 只做「展示层」补全，不改动源文件；结果写入 [MetadataOverrideStore]。
 */
class MetadataMatchRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val settings = SettingsRepository.get(appContext)
    private val metaStore = MetadataOverrideStore.get(appContext)
    private val titleStore = TitleOverrideStore.get(appContext)

    /** 候选层用的音源：上次手动选过的优先，否则用设置里的默认音源 */
    suspend fun defaultSource(): MusicSource =
        MusicSource.matchSource(settings.resolvedCandidateSource())

    /** 按用户输入搜索候选，按匹配分从高到低 */
    suspend fun search(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        source: MusicSource? = null,
    ): List<MetaCandidate> =
        ranked(title, artist, album, durationMs, source).map { it.first }

    /**
     * 自动补全：仅在歌手或专辑缺失时联网，取分最高且达到阈值的候选补上缺口。
     * 返回本次写入的覆盖值（未写入则为 null）。
     */
    suspend fun autoMatch(song: Song): MetadataOverride? = withContext(Dispatchers.IO) {
        val artist = song.artist.asDisplayArtist()
        val album = song.album.asDisplayAlbum()
        if (artist.isNotBlank() && album.isNotBlank()) return@withContext null
        val title = titleStore.title(song.id) ?: song.title
        val best = ranked(title, artist, album, song.durationMs, null).firstOrNull()
            ?: return@withContext null
        if (best.second < MIN_SCORE) return@withContext null
        val candidate = best.first
        val resolved = MetadataOverride(
            artist = artist.ifBlank { candidate.artist.trim() },
            album = album.ifBlank { candidate.album.trim() },
        )
        if (resolved.isEmpty) return@withContext null
        metaStore.setMeta(song.id, resolved.artist, resolved.album)
        resolved
    }

    private suspend fun ranked(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        source: MusicSource?,
    ): List<Pair<MetaCandidate, Int>> = withContext(Dispatchers.IO) {
        val titleText = cleanSearchTitle(title)
        if (titleText.isBlank()) return@withContext emptyList()
        val target = source ?: defaultSource()
        val keywords = buildList {
            add(listOf(titleText, artist).filter { it.isNotBlank() }.joinToString(" "))
            if (artist.isNotBlank()) add(titleText)
        }
        val provider = MusicProvider.of(appContext, target)
        for (keyword in keywords) {
            val result = runCatching { provider.search(keyword, limit = 10) }.getOrDefault(emptyList())
            if (result.isEmpty()) continue
            val scored = result.map { candidate ->
                val meta = MetaCandidate(
                    source = target,
                    id = candidate.id,
                    name = candidate.name,
                    artist = candidate.artist,
                    album = candidate.album,
                    durationMs = candidate.durationMs,
                )
                meta to metaMatchScore(meta, titleText, artist, album, durationMs)
            }
            val matched = scored.filter { it.second > 0 }.sortedByDescending { it.second }
            if (matched.isNotEmpty()) return@withContext matched
        }
        emptyList()
    }

    companion object {
        /** 自动补全的最低分：歌名包含(2) + 时长接近(2) 即达标 */
        private const val MIN_SCORE = 4

        @Volatile
        private var instance: MetadataMatchRepository? = null

        fun get(context: Context): MetadataMatchRepository =
            instance ?: synchronized(this) {
                instance ?: MetadataMatchRepository(context).also { instance = it }
            }
    }
}

/** 归一化：只保留字母、数字与汉字，忽略大小写与标点 */
internal fun normalizeMetaText(value: String): String =
    value.lowercase().filter { it.isLetterOrDigit() }

/** 去掉文件名式前缀（如「01_」「130.」）与翻唱/伴奏等版本后缀，便于命中正式曲名 */
internal fun cleanSearchTitle(raw: String): String =
    collapseSpaces(stripVersionSuffix(stripFilePrefix(raw.trim())))

internal fun metaMatchScore(
    candidate: MetaCandidate,
    title: String,
    artist: String,
    album: String,
    durationMs: Long,
): Int {
    val name = normalizeMetaText(candidate.name)
    val titleKey = normalizeMetaText(title)
    if (name.isEmpty() || titleKey.isEmpty()) return 0
    var score = when {
        name == titleKey -> 4
        titleKey.contains(name) && name.length >= 2 -> 3
        name.contains(titleKey) && titleKey.length >= 2 -> 2
        else -> 0
    }
    if (score == 0) return 0
    if (artist.isNotBlank() && candidate.artist.isNotBlank() &&
        (candidate.artist.contains(artist, ignoreCase = true) ||
            artist.contains(candidate.artist, ignoreCase = true))
    ) {
        score += 3
    }
    if (album.isNotBlank() && candidate.album.isNotBlank() &&
        (candidate.album.contains(album, ignoreCase = true) ||
            album.contains(candidate.album, ignoreCase = true))
    ) {
        score += 2
    }
    if (durationMs > 0 && candidate.durationMs > 0) {
        val diff = abs(durationMs - candidate.durationMs)
        if (diff <= 3_000) score += 2 else if (diff <= 8_000) score += 1
    }
    return score
}

/** 剥离开头的数字编号，如「01_」「130. 」 */
private fun stripFilePrefix(raw: String): String {
    var digits = 0
    while (digits < raw.length && raw[digits].isDigit()) digits++
    if (digits == 0 || digits == raw.length) return raw
    var end = digits
    while (end < raw.length && (raw[end].isWhitespace() || raw[end] in "-_.、")) end++
    return if (end > digits) raw.substring(end) else raw
}

/** 移除含版本关键词的括号片段，如「(Cover)」「【翻唱】」「[Live]」 */
private fun stripVersionSuffix(raw: String): String {
    var text = raw
    var changed = true
    while (changed) {
        changed = false
        for (index in text.indices) {
            val closer = when (text[index]) {
                '(' -> ')'
                '（' -> '）'
                '[' -> ']'
                '【' -> '】'
                else -> continue
            }
            val end = text.indexOf(closer, index + 1)
            if (end < 0) continue
            val inner = text.substring(index + 1, end).lowercase()
            if (VERSION_KEYWORDS.any { inner.contains(it) }) {
                text = text.substring(0, index) + text.substring(end + 1)
                changed = true
                break
            }
        }
    }
    return text
}

private fun collapseSpaces(text: String): String {
    val builder = StringBuilder(text.length)
    var lastWasSpace = false
    for (ch in text) {
        if (ch.isWhitespace()) {
            if (!lastWasSpace && builder.isNotEmpty()) builder.append(' ')
            lastWasSpace = true
        } else {
            builder.append(ch)
            lastWasSpace = false
        }
    }
    return builder.toString().trim()
}
