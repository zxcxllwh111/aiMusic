package com.aimusic.player.data.local

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/**
 * MediaStore 音频扫描器：
 * 过滤时长 >= 30 秒且 MIME 类型为 audio 的文件。
 *
 * [scan] 支持按目录白名单过滤（相对路径，如 `Music/爱音乐`）；
 * 传空集表示不限制，也就是「全盘扫描」。
 */
object MediaStoreScanner {

    private const val MIN_DURATION_MS = 30_000L

    fun scan(context: Context, folders: Set<String> = emptySet()): List<Song> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.MIME_TYPE,
        )

        val conditions = mutableListOf(
            "${MediaStore.Audio.Media.DURATION} >= ?",
            "${MediaStore.Audio.Media.MIME_TYPE} LIKE ?",
        )
        val selectionArgs = mutableListOf(MIN_DURATION_MS.toString(), "audio/%")
        if (folders.isNotEmpty()) {
            val column = folderColumn()
            val wanted = folders.sorted()
            conditions += wanted.joinToString(" OR ", prefix = "(", postfix = ")") { "$column LIKE ?" }
            wanted.forEach { selectionArgs += folderPattern(it) }
        }
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val songs = mutableListOf<Song>()
        context.contentResolver.query(
            collection,
            projection,
            conditions.joinToString(" AND "),
            selectionArgs.toTypedArray(),
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                songs += Song(
                    id = id,
                    title = cursor.getString(titleCol) ?: "",
                    artist = cursor.getString(artistCol).asDisplayArtist(),
                    album = cursor.getString(albumCol)?.takeIf { !it.isUnknownMediaText() }.orEmpty(),
                    durationMs = cursor.getLong(durationCol),
                    uri = ContentUris.withAppendedId(collection, id),
                    dateAdded = cursor.getLong(dateAddedCol),
                )
            }
        }
        return songs
    }

    /** 曲库里出现过的所有目录（相对路径），用于设置页多选 */
    fun availableFolders(context: Context): List<String> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val column = folderColumn()
        val folders = mutableSetOf<String>()
        context.contentResolver.query(
            collection,
            arrayOf(column),
            "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.MIME_TYPE} LIKE ?",
            arrayOf(MIN_DURATION_MS.toString(), "audio/%"),
            null,
        )?.use { cursor ->
            val col = cursor.getColumnIndexOrThrow(column)
            while (cursor.moveToNext()) {
                folderOf(cursor.getString(col), context)?.takeIf { it.isNotBlank() }?.let { folders += it }
            }
        }
        return folders.sorted()
    }

    /** API 29 起用 RELATIVE_PATH（本身就是相对路径），老版本只有 DATA 绝对路径 */
    private fun folderColumn(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Audio.Media.DATA
        }

    private fun folderPattern(folder: String): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "$folder/%" else "%/$folder/%"

    private fun folderOf(raw: String?, context: Context): String? {
        val path = raw ?: return null
        val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            path
        } else {
            val absolute = path.substringBeforeLast('/')
            storageRoots(context).firstNotNullOfOrNull { root ->
                when {
                    absolute == root -> ""
                    absolute.startsWith("$root/") -> absolute.removePrefix("$root/")
                    else -> null
                }
            } ?: return null
        }
        return dir.trim('/').takeIf { it.isNotBlank() }
    }

    /** 各存储卷的根目录（内部存储 / SD 卡 / U 盘），用应用私有目录反推 */
    private fun storageRoots(context: Context): List<String> {
        val roots = mutableListOf<String>()
        @Suppress("DEPRECATION")
        roots += Environment.getExternalStorageDirectory().absolutePath
        roots += "/sdcard"
        context.getExternalFilesDirs(null).forEach { file ->
            file?.absolutePath?.substringBefore("/Android/data/")
                ?.takeIf { it.isNotBlank() }
                ?.let { roots += it }
        }
        return roots.distinct().sortedByDescending { it.length }
    }

    /** 按 MediaStore id 查询单首歌曲 */
    fun queryById(context: Context, id: Long): Song? {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.Audio.Media._ID} = ?",
            arrayOf(id.toString()),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                return Song(
                    id = cursor.getLong(idCol),
                    title = cursor.getString(titleCol) ?: "",
                    artist = cursor.getString(artistCol).asDisplayArtist(),
                    album = cursor.getString(albumCol)?.takeIf { !it.isUnknownMediaText() }.orEmpty(),
                    durationMs = cursor.getLong(durationCol),
                    uri = ContentUris.withAppendedId(collection, id),
                    dateAdded = cursor.getLong(dateAddedCol),
                )
            }
        }
        return null
    }
}
