package com.aimusic.player.data.room

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** 分类 + 该分类下的歌曲（已按自定义顺序排好） */
data class CategoryWithSongs(
    val category: CategoryEntity,
    val songs: List<SongEntity>,
)

data class CategorySongCount(
    val categoryId: Long,
    val count: Int,
)

/** 分类封面拼贴用：分类内某一首歌（categoryId 用于在内存里分组） */
data class CategoryCoverRef(
    val categoryId: Long,
    @Embedded val song: SongEntity,
)

@Dao
interface MusicDao {

    // ---------- 歌曲 ----------
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSong(song: SongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSongs(songs: List<SongEntity>)

    @Query("SELECT * FROM songs WHERE mediaId = :mediaId")
    suspend fun songById(mediaId: Long): SongEntity?

    // ---------- 分类 ----------
    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Query("UPDATE categories SET name = :name WHERE id = :id")
    suspend fun renameCategory(id: Long, name: String)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategory(id: Long)

    @Query("DELETE FROM category_song_cross_ref WHERE categoryId = :id")
    suspend fun deleteCategoryRefs(id: Long)

    @Query("SELECT * FROM categories ORDER BY createdAt ASC")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT categoryId, COUNT(*) AS count FROM category_song_cross_ref GROUP BY categoryId")
    fun observeCategoryCounts(): Flow<List<CategorySongCount>>

    // ---------- 多对多 ----------
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addSongToCategory(ref: CategorySongCrossRef)

    @Query("DELETE FROM category_song_cross_ref WHERE categoryId = :categoryId AND mediaId = :mediaId")
    suspend fun removeSongFromCategory(categoryId: Long, mediaId: Long)

    /** 分类内当前最靠前的顺序号；空分类返回 null（新歌从这里往前排） */
    @Query(
        "SELECT MIN(sortOrder) FROM category_song_cross_ref WHERE categoryId = :categoryId",
    )
    suspend fun minSortOrder(categoryId: Long): Int?

    /**
     * 加入分类：新歌排到**最前面**（默认顺序 = 添加时间倒序，新添加的在上面）。
     *
     * 取比 MIN 更小的号，不改动已有行的顺序号，所以绝不会和现有行撞号，
     * 也不会打乱用户手动排好的顺序。
     */
    @Transaction
    suspend fun prependSongToCategory(categoryId: Long, song: SongEntity) {
        upsertSong(song)
        addSongToCategory(
            CategorySongCrossRef(
                categoryId = categoryId,
                mediaId = song.mediaId,
                sortOrder = (minSortOrder(categoryId) ?: 1) - 1,
            ),
        )
    }

    /**
     * 批量加入同一分类：整批占 [MIN - size, MIN - 1]，全部排在已有歌曲之前，
     * 批内保持传入顺序（第一条在最上面）。
     *
     * 事务内一次算出基准号，避免多首各自读 MIN 后拿到同一区间把顺序搅乱。
     */
    @Transaction
    suspend fun prependSongsToCategory(categoryId: Long, songs: List<SongEntity>) {
        if (songs.isEmpty()) return
        val min = minSortOrder(categoryId)
        val base = if (min == null) 0 else min - songs.size
        songs.forEachIndexed { index, song ->
            upsertSong(song)
            addSongToCategory(
                CategorySongCrossRef(
                    categoryId = categoryId,
                    mediaId = song.mediaId,
                    sortOrder = base + index,
                ),
            )
        }
    }

    @Query(
        "UPDATE category_song_cross_ref SET sortOrder = :sortOrder " +
            "WHERE categoryId = :categoryId AND mediaId = :mediaId",
    )
    suspend fun updateSortOrder(categoryId: Long, mediaId: Long, sortOrder: Int)

    /** 按传入的 mediaId 顺序重写整个分类的播放顺序 */
    @Transaction
    suspend fun reorderCategorySongs(categoryId: Long, orderedMediaIds: List<Long>) {
        orderedMediaIds.forEachIndexed { index, mediaId ->
            updateSortOrder(categoryId, mediaId, index)
        }
    }

    @Query("SELECT * FROM categories WHERE id = :categoryId")
    fun observeCategory(categoryId: Long): Flow<CategoryEntity?>

    /**
     * 分类内歌曲，按播放顺序升序。
     *
     * 新歌用比 MIN 更小的顺序号插入，所以默认表现就是「添加时间倒序、新添加的在上面」，
     * 直到用户进排序模式手动调整（那时会被重写成 0..n-1）。
     */
    @Query(
        """
        SELECT songs.* FROM songs
        INNER JOIN category_song_cross_ref ON songs.mediaId = category_song_cross_ref.mediaId
        WHERE category_song_cross_ref.categoryId = :categoryId
        ORDER BY category_song_cross_ref.sortOrder ASC, songs.mediaId ASC
        """,
    )
    fun observeCategorySongs(categoryId: Long): Flow<List<SongEntity>>

    /** 分类内全部歌曲（一次性取，供列表页「直接播放整个分类」当播放队列用） */
    @Query(
        """
        SELECT songs.* FROM songs
        INNER JOIN category_song_cross_ref ON songs.mediaId = category_song_cross_ref.mediaId
        WHERE category_song_cross_ref.categoryId = :categoryId
        ORDER BY category_song_cross_ref.sortOrder ASC, songs.mediaId ASC
        """,
    )
    suspend fun categorySongs(categoryId: Long): List<SongEntity>

    /**
     * 所有分类的全部成员（按分类内顺序），供分类封面拼贴取前几张。
     *
     * 不用 `LIMIT 4` 分组查：minSdk 26 的 SQLite 没有窗口函数（3.25+ 才有），
     * 每分类单查又会变成 N 次查询，所以一次取回在内存里分组 + take(4)。
     */
    @Query(
        """
        SELECT category_song_cross_ref.categoryId AS categoryId, songs.* FROM category_song_cross_ref
        INNER JOIN songs ON songs.mediaId = category_song_cross_ref.mediaId
        ORDER BY category_song_cross_ref.categoryId ASC, category_song_cross_ref.sortOrder ASC
        """,
    )
    fun observeCategoryCoverRefs(): Flow<List<CategoryCoverRef>>

    @Query(
        """
        SELECT categories.* FROM categories
        INNER JOIN category_song_cross_ref ON categories.id = category_song_cross_ref.categoryId
        WHERE category_song_cross_ref.mediaId = :mediaId
        """,
    )
    fun observeCategoriesOfSong(mediaId: Long): Flow<List<CategoryEntity>>

    // ---------- 播放历史 ----------
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: PlayHistoryEntity)

    /** 记一次播放：同时把歌曲元数据写进 songs，否则历史列表按 mediaId 关联不到标题 */
    @Transaction
    suspend fun recordPlay(song: SongEntity) {
        upsertSong(song)
        upsertHistory(PlayHistoryEntity(song.mediaId))
    }

    @Query(
        """
        SELECT songs.* FROM songs
        INNER JOIN play_history ON songs.mediaId = play_history.mediaId
        ORDER BY play_history.playedAt DESC
        LIMIT :limit
        """,
    )
    fun observeRecentSongs(limit: Int): Flow<List<SongEntity>>

    @Query("SELECT COUNT(*) FROM play_history")
    fun observeHistoryCount(): Flow<Int>

    @Query("DELETE FROM play_history")
    suspend fun clearHistory()

    // ---------- 我喜欢的音乐 ----------
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLiked(entry: LikedSongEntity)

    @Transaction
    suspend fun likeSong(song: SongEntity) {
        upsertSong(song)
        upsertLiked(LikedSongEntity(song.mediaId))
    }

    @Query("DELETE FROM liked_songs WHERE mediaId = :mediaId")
    suspend fun unlikeSong(mediaId: Long)

    @Query("SELECT mediaId FROM liked_songs")
    fun observeLikedIds(): Flow<List<Long>>

    @Query("SELECT COUNT(*) FROM liked_songs WHERE mediaId = :mediaId")
    suspend fun likedCount(mediaId: Long): Int

    @Query(
        """
        SELECT songs.* FROM songs
        INNER JOIN liked_songs ON songs.mediaId = liked_songs.mediaId
        ORDER BY liked_songs.likedAt DESC
        """,
    )
    fun observeLikedSongs(): Flow<List<SongEntity>>

    // ---------- 歌词缓存 ----------
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cacheLyric(cache: LyricCacheEntity)

    @Query("SELECT * FROM lyric_cache WHERE mediaId = :mediaId")
    suspend fun lyricCache(mediaId: Long): LyricCacheEntity?

    @Query("DELETE FROM lyric_cache WHERE mediaId = :mediaId")
    suspend fun deleteLyricCache(mediaId: Long)

    /** 清掉过期歌词缓存，避免 DB 无限膨胀、旧匹配结果永久占位 */
    @Query("DELETE FROM lyric_cache WHERE cachedAt < :threshold")
    suspend fun pruneLyricCache(threshold: Long)

    // ---------- 备份 / 恢复（数据导出导入用） ----------
    @Query("SELECT * FROM songs")
    suspend fun allSongs(): List<SongEntity>

    @Query("SELECT * FROM categories")
    suspend fun allCategories(): List<CategoryEntity>

    @Query("SELECT * FROM category_song_cross_ref")
    suspend fun allCategoryRefs(): List<CategorySongCrossRef>

    @Query("SELECT * FROM liked_songs")
    suspend fun allLiked(): List<LikedSongEntity>

    /** 恢复：按主键覆盖，不动库里已有的其它数据（合并语义，导入不会误删） */
    @Transaction
    suspend fun restore(
        songs: List<SongEntity>,
        categories: List<CategoryEntity>,
        refs: List<CategorySongCrossRef>,
        liked: List<LikedSongEntity>,
    ) {
        upsertSongs(songs)
        categories.forEach { insertCategoryWithId(it) }
        refs.forEach { addSongToCategory(it) }
        liked.forEach { upsertLiked(it) }
    }

    /** 指定 id 插入分类（备份恢复要保持原 id，否则关联关系会错位） */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategoryWithId(category: CategoryEntity)
}
