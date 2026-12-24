package com.aimusic.player.data.repository

import android.content.Context
import com.aimusic.player.data.room.CategoryEntity
import com.aimusic.player.data.room.CategorySongCrossRef
import com.aimusic.player.data.room.LikedSongEntity
import com.aimusic.player.data.room.MusicDatabase
import com.aimusic.player.data.room.SongEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val APP_TAG = "ai-music"
private const val FORMAT_VERSION = 1

/** 导入结果统计，用来给用户一句明确的反馈 */
data class BackupResult(
    val categories: Int = 0,
    val songs: Int = 0,
    val titles: Int = 0,
    val liked: Int = 0,
    val settings: Int = 0,
)

/**
 * 数据导出 / 导入（JSON）。
 *
 * 这个 App 纯本地、无账号，**卸载即全没**：分类、自定义显示名、匹配到的音源 id、
 * 歌手/专辑覆盖、设置全都在本机，所以给一个离线备份出口是最实际的兜底。
 *
 * 导入是**合并**语义（同一 id 覆盖，其余保留），不做清库——避免用户手滑点了导入就把
 * 现有分类全清掉。封面图片（filesDir/covers）不打包进来：体积大且可以重新匹配。
 */
@Serializable
private data class BackupSong(
    val mediaId: Long,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
)

@Serializable
private data class BackupCategory(val id: Long, val name: String, val createdAt: Long = 0L)

@Serializable
private data class BackupRef(val categoryId: Long, val mediaId: Long, val sortOrder: Int = 0)

@Serializable
private data class BackupLiked(val mediaId: Long, val likedAt: Long = 0L)

@Serializable
private data class BackupFile(
    val app: String = APP_TAG,
    val version: Int = FORMAT_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val settings: Map<String, String> = emptyMap(),
    val titleOverrides: Map<String, String> = emptyMap(),
    val metadataOverrides: Map<String, MetadataOverride> = emptyMap(),
    val sourceIds: Map<String, String> = emptyMap(),
    val songs: List<BackupSong> = emptyList(),
    val categories: List<BackupCategory> = emptyList(),
    val categorySongs: List<BackupRef> = emptyList(),
    val liked: List<BackupLiked> = emptyList(),
)

class BackupRepository private constructor(context: Context) {

    private val dao = MusicDatabase.get(context.applicationContext).musicDao()
    private val settings = SettingsRepository.get(context.applicationContext)
    private val titleStore = TitleOverrideStore.get(context.applicationContext)
    private val metaStore = MetadataOverrideStore.get(context.applicationContext)
    private val sourceIdStore = SourceIdStore.get(context.applicationContext)

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** 导出为 JSON 文本 */
    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val file = BackupFile(
            settings = settings.snapshot(),
            titleOverrides = titleStore.snapshot().mapKeys { it.key.toString() },
            metadataOverrides = metaStore.snapshot().mapKeys { it.key.toString() },
            sourceIds = sourceIdStore.snapshot(),
            songs = dao.allSongs().map {
                BackupSong(it.mediaId, it.title, it.artist, it.album, it.durationMs)
            },
            categories = dao.allCategories().map {
                BackupCategory(it.id, it.name, it.createdAt)
            },
            categorySongs = dao.allCategoryRefs().map {
                BackupRef(it.categoryId, it.mediaId, it.sortOrder)
            },
            liked = dao.allLiked().map { BackupLiked(it.mediaId, it.likedAt) },
        )
        json.encodeToString(file)
    }

    /**
     * 从 JSON 文本恢复。解析失败抛异常（调用方负责提示），
     * 内容为空或不是本 App 的备份也会拒绝。
     */
    suspend fun importJson(text: String): BackupResult = withContext(Dispatchers.IO) {
        val file = json.decodeFromString<BackupFile>(text)
        require(file.app == APP_TAG) { "不是「爱音乐」导出的备份文件" }

        val titles = file.titleOverrides.mapNotNull { (key, value) ->
            key.toLongOrNull()?.let { it to value }
        }.toMap()
        val metas = file.metadataOverrides.mapNotNull { (key, value) ->
            key.toLongOrNull()?.let { it to value }
        }.toMap()

        dao.restore(
            songs = file.songs.map {
                SongEntity(it.mediaId, it.title, it.artist, it.album, it.durationMs)
            },
            categories = file.categories.map { CategoryEntity(it.id, it.name, it.createdAt) },
            refs = file.categorySongs.map {
                CategorySongCrossRef(it.categoryId, it.mediaId, it.sortOrder)
            },
            liked = file.liked.map { LikedSongEntity(it.mediaId, it.likedAt) },
        )
        titleStore.restore(titles)
        metaStore.restore(metas)
        sourceIdStore.restore(file.sourceIds)
        settings.restore(file.settings)

        BackupResult(
            categories = file.categories.size,
            songs = file.songs.size,
            titles = titles.size,
            liked = file.liked.size,
            settings = file.settings.size,
        )
    }

    companion object {
        /** 建议的文件名 */
        fun defaultFileName(): String {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                .format(java.util.Date())
            return "aimusic-backup-$stamp.json"
        }

        @Volatile
        private var instance: BackupRepository? = null

        fun get(context: Context): BackupRepository =
            instance ?: synchronized(this) {
                instance ?: BackupRepository(context).also { instance = it }
            }
    }
}
