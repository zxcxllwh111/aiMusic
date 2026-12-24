package com.aimusic.player.data.room

import android.content.ContentUris
import android.provider.MediaStore
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aimusic.player.data.local.Song
import com.aimusic.player.data.local.asDisplayAlbum
import com.aimusic.player.data.local.asDisplayArtist

/**
 * 歌曲入库记录（用于分类多对多关联与歌词缓存键）
 */
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val mediaId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
)

/**
 * 还原成可播放 / 可解码封面的 [Song]。
 *
 * uri 由 mediaId 反推：songs 表里不存 uri（MediaStore 重建后 id 不变，存了反而会过期）。
 */
fun SongEntity.toSong(): Song = Song(
    id = mediaId,
    title = title,
    artist = artist.asDisplayArtist(),
    album = album.asDisplayAlbum(),
    durationMs = durationMs,
    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId),
    dateAdded = 0L,
)

/**
 * 自定义分类
 */
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * 分类-歌曲 多对多关联表
 *
 * [sortOrder] 为该歌曲在此分类中的播放顺序（升序，值不必从 0 开始）。
 * 新加入的歌取「当前最小值 - 1」，所以默认顺序是**添加时间倒序、新添加的在上面**；
 * 进排序模式手动调整时会被重写成连续的 0..n-1。
 * 默认值 "0" 必须显式声明，迁移脚本里加的列才能通过 Room 的 schema 校验。
 */
@Entity(
    tableName = "category_song_cross_ref",
    primaryKeys = ["categoryId", "mediaId"],
    indices = [Index("mediaId")],
)
data class CategorySongCrossRef(
    val categoryId: Long,
    val mediaId: Long,
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
)

/**
 * 歌曲元数据 → 入库实体（分类、播放历史、我喜欢 三处都要写 songs 表：
 * 只存关联 id 的话，读的时候按 mediaId 关联不到标题与歌手）
 */
fun Song.toSongEntity(): SongEntity = SongEntity(
    mediaId = id,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
)

/**
 * 播放历史：每个 mediaId 只留一条（记最后一次播放时间），
 * 「最近播放」就是按 [playedAt] 倒序。同一首歌反复播不会撑大表。
 */
@Entity(tableName = "play_history")
data class PlayHistoryEntity(
    @PrimaryKey val mediaId: Long,
    val playedAt: Long = System.currentTimeMillis(),
)

/**
 * 「我喜欢的音乐」：每个 mediaId 一条，[likedAt] 用于列表倒序
 */
@Entity(tableName = "liked_songs")
data class LikedSongEntity(
    @PrimaryKey val mediaId: Long,
    val likedAt: Long = System.currentTimeMillis(),
)

/**
 * 歌词缓存：按歌曲键缓存原文与翻译 LRC
 */
@Entity(tableName = "lyric_cache")
data class LyricCacheEntity(
    @PrimaryKey val mediaId: Long,
    val lrc: String,
    val tlyric: String?,
    val cachedAt: Long = System.currentTimeMillis(),
)
