package com.aimusic.player.data.room

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 数据库迁移自测（Robolectric，纯 JVM，不用真机/模拟器）。
 *
 * **为什么必须有这个测试**：迁移只在「老库」上执行，全新安装是直接按当前 schema 建库、
 * `migrate()` 一行都不会跑——所以「编译通过」「新装机正常」都证明不了迁移是对的。
 * 真机上暴露的方式是**一启动就崩**（`Migration didn't properly handle: xxx`）。
 *
 * 做法（刻意不用 Room 的 `MigrationTestHelper`：它在 Room 2.8 + Robolectric 下会因为
 * 驱动只认数据库名、不认绝对路径而抛 `IllegalArgumentException`）：
 * 1. 按 `app/schemas` 里导出的旧版本 JSON（**直接读文件，不手写 DDL，不会漂移**）
 *    用 `FrameworkSQLiteOpenHelper` 造一个真实的 v1 / v2 库，塞几行老数据；
 * 2. 用 **Room 本体**（同一个 `MusicDatabase` + 同一组 `Migration`）去打开这个老库，
 *    于是迁移和 Room 自己的 `onValidateSchema` 校验都会真的跑起来；
 * 3. 断言老数据还在 + 新表可用 + 「迁移出来的结构」和「全新安装的结构」逐表一致。
 */
@RunWith(RobolectricTestRunner::class)
// 固定在 SDK 34：迁移只关心 SQLite/Room 行为，钉一个版本可避开 Robolectric 对新 SDK 的支持差异
@Config(sdk = [34])
class MusicDatabaseMigrationTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @After
    fun tearDown() {
        listOf(V1_DB, V2_DB, FRESH_DB).forEach { context.deleteDatabase(it) }
    }

    @Test
    fun 从v2迁移到v3_老数据保留并建出两张新表() {
        createLegacyDatabase(V2_DB, 2) { db ->
            db.execSQL(
                "INSERT INTO songs (mediaId, title, artist, album, durationMs) " +
                    "VALUES (100, '晴天', '周杰伦', '叶惠美', 269000)",
            )
            db.execSQL("INSERT INTO categories (id, name, createdAt) VALUES (1, '通勤', 1000)")
            db.execSQL(
                "INSERT INTO category_song_cross_ref (categoryId, mediaId, sortOrder) " +
                    "VALUES (1, 100, 5)",
            )
        }

        val room = openWithRoom(V2_DB)
        try {
            // 迁移 + Room 的结构校验都在这一行里发生，结构不对会直接抛
            val db = room.openHelper.writableDatabase
            assertEquals(3, db.version)

            // 老数据还在，而且分类内的自定义顺序没被打乱
            assertEquals("晴天", db.string("SELECT title FROM songs WHERE mediaId = 100"))
            assertEquals("通勤", db.string("SELECT name FROM categories WHERE id = 1"))
            assertEquals(5L, db.long("SELECT sortOrder FROM category_song_cross_ref WHERE mediaId = 100"))

            // 新增的两张表可用；主键是 mediaId，所以同一首歌反复写只留一条
            db.execSQL("INSERT INTO play_history (mediaId, playedAt) VALUES (100, 1234)")
            db.execSQL("INSERT OR REPLACE INTO play_history (mediaId, playedAt) VALUES (100, 5678)")
            db.execSQL("INSERT INTO liked_songs (mediaId, likedAt) VALUES (100, 999)")
            assertEquals(1L, db.long("SELECT COUNT(*) FROM play_history"))
            assertEquals(5678L, db.long("SELECT playedAt FROM play_history WHERE mediaId = 100"))
            assertEquals(999L, db.long("SELECT likedAt FROM liked_songs WHERE mediaId = 100"))
        } finally {
            room.close()
        }
    }

    @Test
    fun 从v1直升v3_两条迁移连着跑且分类顺序按插入顺序兜底() {
        createLegacyDatabase(V1_DB, 1) { db ->
            db.execSQL("INSERT INTO categories (id, name, createdAt) VALUES (1, '跑步', 2000)")
            listOf(101L, 102L, 103L).forEachIndexed { index, mediaId ->
                db.execSQL(
                    "INSERT INTO songs (mediaId, title, artist, album, durationMs) " +
                        "VALUES ($mediaId, '歌$index', '歌手', '专辑', 1000)",
                )
                // v1 的分类关联表还没有 sortOrder 这一列
                db.execSQL(
                    "INSERT INTO category_song_cross_ref (categoryId, mediaId) VALUES (1, $mediaId)",
                )
            }
        }

        val room = openWithRoom(V1_DB)
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(3, db.version)
            assertEquals("跑步", db.string("SELECT name FROM categories WHERE id = 1"))
            assertEquals(
                "v1 没有 sortOrder，迁移要用 rowid（插入顺序）兜底，否则展示顺序会乱",
                listOf(101L, 102L, 103L),
                db.longs("SELECT mediaId FROM category_song_cross_ref ORDER BY sortOrder"),
            )
            db.execSQL("INSERT INTO play_history (mediaId, playedAt) VALUES (101, 1)")
            assertEquals(1L, db.long("SELECT COUNT(*) FROM play_history"))
        } finally {
            room.close()
        }
    }

    @Test
    fun 全新安装与迁移出来的表结构一致() {
        createLegacyDatabase(V2_DB, 2) { /* 只要库是 v2 的，里面可以没有数据 */ }
        val migratedRoom = openWithRoom(V2_DB)
        // 对照组：全新安装（Room 直接按当前 schema 建库，不走任何迁移）
        val freshRoom = Room.databaseBuilder(context, MusicDatabase::class.java, FRESH_DB)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            val fresh = freshRoom.openHelper.writableDatabase
            assertEquals(3, fresh.version)
            TABLES.forEach { table ->
                assertEquals(
                    "表 $table 的列结构在「迁移」与「全新安装」下必须完全一致",
                    tableInfo(fresh, table),
                    tableInfo(migrated, table),
                )
                assertEquals(
                    "表 $table 的索引在「迁移」与「全新安装」下必须完全一致",
                    indexNames(fresh, table),
                    indexNames(migrated, table),
                )
            }
            assertTrue(tableInfo(migrated, "play_history").isNotEmpty())
        } finally {
            migratedRoom.close()
            freshRoom.close()
        }
    }

    /**
     * 造一个「老版本」的库：建表语句与索引全部取自 `app/schemas/<类名>/<version>.json`，
     * 也就是 Room 自己导出的那份 schema——不在这里手写 DDL，避免测试和真实 schema 各自漂移。
     */
    private fun createLegacyDatabase(
        name: String,
        version: Int,
        seed: (SupportSQLiteDatabase) -> Unit,
    ) {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            schemaStatements(version).forEach { db.execSQL(it) }
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
        helper.use { open ->
            seed(open.writableDatabase)
        }
    }

    /** 用 Room 打开（触发 onUpgrade → 跑迁移 → Room 校验结构） */
    private fun openWithRoom(name: String): MusicDatabase =
        Room.databaseBuilder(context, MusicDatabase::class.java, name)
            .addMigrations(MusicDatabase.MIGRATION_1_2, MusicDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

    /**
     * 从导出的 schema JSON 里拼出「这个老版本应有的全部 SQL」：
     * 每张表的 createSql + 每张表的索引 createSql + `database.setupQueries`
     * （setupQueries 里是 Room 自己建 `room_master_table` 并写入该版本 identity hash 的语句，
     * 带上它，迁移后的「data integrity」校验才算真的被验过）。
     */
    private fun schemaStatements(version: Int): List<String> {
        val dir = requireNotNull(System.getProperty("room.schemaLocation")) {
            "缺少 room.schemaLocation 系统属性（在 app/build.gradle.kts 的 testOptions 里设置）"
        }
        val file = File(dir, "$DATABASE_CLASS_PATH/$version.json")
        require(file.exists()) { "找不到导出的 schema 文件：$file" }

        val database = Json.parseToJsonElement(file.readText())
            .jsonObject.getValue("database")
            .jsonObject
        val statements = mutableListOf<String>()
        database.getValue("entities").jsonArray.forEach { element ->
            val entity = element.jsonObject
            val table = entity.getValue("tableName").jsonPrimitive.content
            statements += entity.getValue("createSql").jsonPrimitive.content.resolve(table)
            entity["indices"]?.jsonArray?.forEach { index ->
                statements += index.jsonObject.getValue("createSql").jsonPrimitive.content
                    .resolve(table)
            }
        }
        database["setupQueries"]?.jsonArray?.forEach {
            statements += it.jsonPrimitive.content
        }
        return statements
    }

    private fun String.resolve(table: String): String = replace("\${TABLE_NAME}", table)

    private fun tableInfo(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    // cid | name | type | notnull | dflt_value | pk
                    add(
                        listOf(
                            cursor.getInt(0).toString(),
                            cursor.getString(1),
                            cursor.getString(2),
                            cursor.getInt(3).toString(),
                            cursor.getString(4).orEmpty(),
                            cursor.getInt(5).toString(),
                        ).joinToString("|"),
                    )
                }
            }
        }

    private fun indexNames(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA index_list(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    // seq | name | unique | origin | partial
                    add("${cursor.getString(1)}|${cursor.getInt(2)}")
                }
            }.sorted()
        }

    private fun SupportSQLiteDatabase.string(sql: String): String =
        query(sql).use {
            it.moveToFirst()
            it.getString(0)
        }

    private fun SupportSQLiteDatabase.long(sql: String): Long =
        query(sql).use {
            it.moveToFirst()
            it.getLong(0)
        }

    private fun SupportSQLiteDatabase.longs(sql: String): List<Long> =
        query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getLong(0))
            }
        }

    private companion object {
        const val V1_DB = "migration-test-v1.db"
        const val V2_DB = "migration-test-v2.db"
        const val FRESH_DB = "migration-test-fresh.db"

        /** Room 导出 schema 用的目录名就是数据库类的全限定名 */
        const val DATABASE_CLASS_PATH = "com.aimusic.player.data.room.MusicDatabase"

        val TABLES = listOf(
            "songs",
            "categories",
            "category_song_cross_ref",
            "lyric_cache",
            "play_history",
            "liked_songs",
        )
    }
}
