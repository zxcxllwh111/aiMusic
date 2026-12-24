package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.local.asDisplayArtist
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 封面候选（供手动匹配时展示列表选择）
 */
data class CoverCandidate(
    val id: String,
    val source: MusicSource,
    val name: String,
    val artist: String,
    val album: String,
    val picUrl: String,
) {
    /** 列表 key：不同音源可能有相同 id */
    val key: String get() = "${source.name}_$id"
}

/**
 * 封面仓库：按关键词联网搜索封面候选、下载并缓存到应用私有目录
 */
class CoverRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val settings = SettingsRepository.get(appContext)
    private val titleStore = TitleOverrideStore.get(appContext)
    private val coverDir = File(appContext.filesDir, "covers").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 已匹配封面文件（不存在返回 null） */
    fun coverFile(songId: Long): File? = File(coverDir, "$songId.jpg").takeIf { it.exists() }

    /** 删除已匹配封面 */
    fun removeCover(songId: Long) {
        File(coverDir, "$songId.jpg").delete()
    }

    /** 候选层用的音源：上次手动选过的优先，否则用设置里的默认音源 */
    suspend fun defaultSource(): MusicSource =
        MusicSource.matchSource(settings.resolvedCandidateSource())

    /** 记住这次手动选的音源，下次进候选层默认就用它 */
    suspend fun rememberSource(source: MusicSource) = settings.setCandidateSource(source.name)

    /**
     * 搜索封面候选。
     * @param keyword 为空时默认按「歌名」搜，其次「歌名 + 首位歌手」
     * @param source 指定音源，默认使用设置里的默认音源
     */
    suspend fun searchCovers(
        song: Song,
        keyword: String? = null,
        source: MusicSource? = null,
    ): List<CoverCandidate> = withContext(Dispatchers.IO) {
        try {
            val target = source ?: defaultSource()
            val keywords = if (!keyword.isNullOrBlank()) {
                listOf(keyword.trim())
            } else {
                val title = cleanTitle(titleStore.title(song.id) ?: song.title)
                // asDisplayArtist()：不要把 MediaStore 的 "<unknown>" 拼进关键词
                val artist = song.artist.asDisplayArtist().substringBefore('/').trim()
                listOfNotNull(
                    title.takeIf { it.isNotBlank() },
                    "$title $artist".takeIf { title.isNotBlank() && artist.isNotBlank() },
                )
            }
            val provider = MusicProvider.of(appContext, target)
            for (kw in keywords) {
                val songs = provider.search(kw, limit = 10, withCover = true)
                val candidates = songs.mapNotNull { candidate ->
                    val url = candidate.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    CoverCandidate(
                        id = candidate.id,
                        source = candidate.source,
                        name = candidate.name,
                        artist = candidate.artist,
                        album = candidate.album,
                        picUrl = url,
                    )
                }
                if (candidates.isNotEmpty()) return@withContext candidates
            }
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 下载指定候选封面并缓存为当前歌曲封面 */
    suspend fun downloadCover(songId: Long, picUrl: String): Boolean = withContext(Dispatchers.IO) {
        downloadCoverBlocking(songId, picUrl)
    }

    /** 同 [downloadCover]，供已在 IO 线程的解码流程直接调用 */
    fun downloadCoverBlocking(songId: Long, picUrl: String): Boolean {
        val bytes = download(picUrl) ?: return false
        // 先写临时文件再改名，避免写一半被杀留下损坏的 jpg（exists() 判断会永久生效）
        coverDir.mkdirs()
        val tmp = File(coverDir, "$songId.jpg.tmp")
        return try {
            tmp.writeBytes(bytes)
            val target = File(coverDir, "$songId.jpg")
            if (tmp.renameTo(target)) {
                true
            } else {
                target.writeBytes(bytes)
                tmp.delete()
                true
            }
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    /** 默认匹配：按歌名取首个候选封面 */
    suspend fun matchCover(
        song: Song,
        keyword: String? = null,
        source: MusicSource? = null,
    ): Boolean {
        val first = searchCovers(song, keyword, source).firstOrNull() ?: return false
        return downloadCover(song.id, first.picUrl)
    }

    /** 去掉「01_」「130.」等文件名式前缀，提高搜索命中率 */
    fun cleanTitle(raw: String): String {
        return raw.replace(Regex("""^\s*\d+\s*[-_.、]?\s*"""), "").trim()
    }

    private fun download(url: String): ByteArray? {
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.isSuccessful) response.body.bytes() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        @Volatile
        private var instance: CoverRepository? = null

        fun get(context: Context): CoverRepository =
            instance ?: synchronized(this) {
                instance ?: CoverRepository(context).also { instance = it }
            }
    }
}
