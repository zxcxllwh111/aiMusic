package com.aimusic.player.ui.category

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.room.CategoryEntity
import com.aimusic.player.data.room.CategoryWithSongs
import com.aimusic.player.data.room.MusicDatabase
import com.aimusic.player.data.room.SongEntity
import com.aimusic.player.data.room.toSong
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 分类 + 歌曲数量 + 封面拼贴用的前几首歌 */
data class CategoryWithCount(
    val category: CategoryEntity,
    val songCount: Int,
    /** 分类内最靠前的几首（最多 [COVER_SONG_COUNT] 首），用来拼分类封面 */
    val coverSongs: List<Song> = emptyList(),
    /**
     * 分类内**全部**歌曲 id（同一次查询顺带拿到）。
     * 用来判断"正在播放的歌在不在这张分类里"，只比前 4 首会漏判第 5 首之后的歌。
     */
    val songIds: Set<Long> = emptySet(),
) {
    companion object {
        /** 封面拼贴用的歌曲数：2×2 四宫格 */
        const val COVER_SONG_COUNT = 4
    }
}

/**
 * 分类管理 ViewModel：CRUD + 多对多歌曲关联
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoryViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = MusicDatabase.get(app).musicDao()

    val categories: StateFlow<List<CategoryEntity>> = dao.observeCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 分类列表（含歌曲数量与封面拼贴素材），供「分类」Tab 展示 */
    val categoriesWithCount: StateFlow<List<CategoryWithCount>> =
        combine(
            dao.observeCategories(),
            dao.observeCategoryCounts(),
            dao.observeCategoryCoverRefs(),
        ) { cats, counts, coverRefs ->
            val countMap = counts.associate { it.categoryId to it.count }
            val coverMap = coverRefs.groupBy { it.categoryId }
            cats.map { category ->
                val refs = coverMap[category.id].orEmpty()
                CategoryWithCount(
                    category = category,
                    songCount = countMap[category.id] ?: 0,
                    coverSongs = refs.take(CategoryWithCount.COVER_SONG_COUNT).map { it.song.toSong() },
                    songIds = refs.mapTo(HashSet()) { it.song.mediaId },
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val detailCategoryId = MutableStateFlow<Long?>(null)

    val detail: StateFlow<CategoryWithSongs?> = detailCategoryId
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(null)
            } else {
                combine(
                    dao.observeCategory(id),
                    dao.observeCategorySongs(id),
                ) { category, songs ->
                    category?.let { CategoryWithSongs(it, songs) }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun createCategory(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            dao.insertCategory(CategoryEntity(name = name.trim()))
        }
    }

    fun renameCategory(id: Long, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            dao.renameCategory(id, name.trim())
        }
    }

    fun deleteCategory(id: Long) {
        viewModelScope.launch {
            dao.deleteCategoryRefs(id)
            dao.deleteCategory(id)
        }
    }

    fun openDetail(categoryId: Long) {
        detailCategoryId.value = categoryId
    }

    /**
     * 加入分类：歌曲信息先落库（songs 表），再写多对多关联，
     * 否则分类详情按 mediaId 关联查询不到歌曲。
     * 顺序上排到最前面（默认 = 添加时间倒序）。
     */
    fun addSongToCategory(categoryId: Long, song: Song) {
        viewModelScope.launch {
            dao.prependSongToCategory(
                categoryId = categoryId,
                song = SongEntity(
                    mediaId = song.id,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    durationMs = song.durationMs,
                ),
            )
        }
    }

    /** 批量加入多个分类：分类内整批插到最前面（批内按传入顺序），整体串行执行 */
    fun addSongsToCategories(categoryIds: List<Long>, songs: List<Song>) {
        if (songs.isEmpty() || categoryIds.isEmpty()) return
        viewModelScope.launch {
            val entities = songs.map {
                SongEntity(
                    mediaId = it.id,
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    durationMs = it.durationMs,
                )
            }
            categoryIds.forEach { categoryId ->
                dao.prependSongsToCategory(categoryId, entities)
            }
        }
    }

    /** 分类内全部歌曲（按分类内顺序），供列表页「播放整个分类」当播放队列 */
    suspend fun categoryQueue(categoryId: Long): List<Song> =
        dao.categorySongs(categoryId).map { it.toSong() }

    /** 保存手动拖拽后的播放顺序 */
    fun saveSongOrder(categoryId: Long, orderedMediaIds: List<Long>) {
        viewModelScope.launch {
            dao.reorderCategorySongs(categoryId, orderedMediaIds)
        }
    }

    fun removeSongFromCategory(categoryId: Long, mediaId: Long) {
        viewModelScope.launch {
            dao.removeSongFromCategory(categoryId, mediaId)
        }
    }
}
