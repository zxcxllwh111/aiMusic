package com.aimusic.player.data.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SongEntity::class,
        CategoryEntity::class,
        CategorySongCrossRef::class,
        LyricCacheEntity::class,
        PlayHistoryEntity::class,
        LikedSongEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class MusicDatabase : RoomDatabase() {

    abstract fun musicDao(): MusicDao

    companion object {
        @Volatile
        private var instance: MusicDatabase? = null

        /** v2：分类内歌曲支持自定义播放顺序。（internal：迁移自测要直接引用它） */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE category_song_cross_ref " +
                        "ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0",
                )
                // 老数据没有顺序，用 rowid（插入顺序）兜底，保证展示顺序不变
                db.execSQL("UPDATE category_song_cross_ref SET sortOrder = rowid")
            }
        }

        /**
         * v3：新增「播放历史」与「我喜欢的音乐」两张表。
         * 两张表都只存 mediaId + 时间戳，歌曲的标题/歌手仍然由 songs 表提供
         * （写关联时顺手 upsert 一次 songs，和分类的做法一致）。
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS play_history (" +
                        "mediaId INTEGER NOT NULL, playedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(mediaId))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS liked_songs (" +
                        "mediaId INTEGER NOT NULL, likedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(mediaId))",
                )
            }
        }

        fun get(context: Context): MusicDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MusicDatabase::class.java,
                    "ai-music.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build().also { instance = it }
            }
    }
}
