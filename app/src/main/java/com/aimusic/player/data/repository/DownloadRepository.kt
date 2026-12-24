package com.aimusic.player.data.repository

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.aimusic.player.data.remote.BuiltInAudioGateways
import com.aimusic.player.data.remote.MusicProvider
import com.aimusic.player.data.remote.MusicSource
import com.aimusic.player.data.remote.QingTingGateway
import com.aimusic.player.data.remote.SongCandidate
import com.aimusic.player.data.remote.custom.LxScriptException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadState { RESOLVING, DOWNLOADING, DONE, FAILED }

data class DownloadTask(
    val key: String,
    val title: String,
    val artist: String,
    val state: DownloadState,
    val bytes: Long = 0L,
    val total: Long = -1L,
    val message: String? = null,
    /** 原始候选：失败重试要拿它重新解析直链（任务本身只存展示用的标题歌手） */
    val candidate: SongCandidate? = null,
) {
    /** 0..100，未知总长时为 -1 */
    val percent: Int
        get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else -1

    /** 下载管理页用来分组 */
    val isActive: Boolean
        get() = state == DownloadState.RESOLVING || state == DownloadState.DOWNLOADING
}

/**
 * 在线下载：用自定义音源把歌曲解析成直链，再下载并写入 MediaStore。
 *
 * 流程：
 * 1. 用候选自身音源对应的平台解析（QQ→tx / 网易云→wy / 酷我→kw / 酷狗→kg），失败再退回 QQ（tx）；
 * 2. 交给自定义音源解析直链（juhe 的后端会返回 303 让客户端再请求一次）；
 * 3. 流式下载并写进 MediaStore（API 29+ 用 RELATIVE_PATH，无需存储权限）。
 *
 * 任务状态放在 StateFlow 里，页面退出后下载继续（进程存活期间）。
 */
class DownloadRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val customSource = CustomSourceRepository.get(appContext)
    private val settings = SettingsRepository.get(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTask>> = _tasks.asStateFlow()

    /** 每成功下载一首 +1，供曲库刷新用 */
    private val _completedCount = MutableStateFlow(0)
    val completedCount: StateFlow<Int> = _completedCount.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()

    fun keyOf(candidate: SongCandidate): String = "${candidate.source.name}_${candidate.id}"

    fun enqueue(candidate: SongCandidate) {
        // 汽水音乐音频是 CENC(AES-CTR) 加密的，本端无解密器：不做在线下载，交由「青听」App 处理
        if (candidate.source == MusicSource.QISHUI) {
            update(
                DownloadTask(
                    key = keyOf(candidate),
                    title = candidate.name,
                    artist = candidate.artist,
                    state = DownloadState.FAILED,
                    message = "汽水音乐暂不支持在线下载，请用「青听」App 下载",
                    candidate = candidate,
                ),
            )
            return
        }
        val key = keyOf(candidate)
        if (jobs[key]?.isActive == true) return
        if (_tasks.value[key]?.state == DownloadState.DONE) return

        update(
            DownloadTask(
                key = key,
                title = candidate.name,
                artist = candidate.artist,
                state = DownloadState.RESOLVING,
                candidate = candidate,
            ),
        )
        jobs[key] = scope.launch {
            try {
                if (mediaFileExists(candidate)) {
                    updateIfPresent(key) { it.copy(state = DownloadState.DONE, message = "已存在同名文件，跳过下载") }
                    DownloadNotifier.notifyDone(appContext, candidate)
                    return@launch
                }
                val url = resolveDirectUrl(candidate, QualityPurpose.DOWNLOAD)
                val written = downloadToMediaStore(key, candidate, url)
                updateIfPresent(key) {
                    it.copy(state = DownloadState.DONE, message = clipHint(candidate, written))
                }
                DownloadNotifier.notifyDone(appContext, candidate)
                _completedCount.update { it + 1 }
            } catch (t: CancellationException) {
                remove(key)
                throw t
            } catch (t: Throwable) {
                Log.w(TAG, "下载失败 ${candidate.name}: ${t.message}")
                updateIfPresent(key) {
                    it.copy(
                        state = DownloadState.FAILED,
                        message = t.message ?: t.javaClass.simpleName,
                    )
                }
            } finally {
                jobs.remove(key)
            }
        }
    }

    fun cancel(key: String) {
        jobs.remove(key)?.cancel()
        remove(key)
    }

    fun dismiss(key: String) {
        if (jobs[key]?.isActive != true) {
            remove(key)
        }
    }

    /** 失败重试：拿任务里存着的候选重新走一遍解析 + 下载 */
    fun retry(key: String) {
        val candidate = _tasks.value[key]?.candidate ?: return
        if (jobs[key]?.isActive == true) return
        enqueue(candidate)
    }

    /** 清掉所有已结束（完成/失败）的任务记录 */
    fun clearFinished() {
        _tasks.update { map ->
            map.filterValues { task -> jobs[task.key]?.isActive == true }
        }
    }

    private fun update(task: DownloadTask) {
        _tasks.update { it + (task.key to task) }
    }

    /** 仅在任务仍存在时更新，避免被取消/移除的任务“复活” */
    private fun updateIfPresent(key: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { map ->
            val existing = map[key]
            if (existing == null) map else map + (key to transform(existing))
        }
    }

    private fun remove(key: String) {
        _tasks.update { it - key }
    }

    /** 试听与下载共用同一条解析链路，但各吃各的音质档位（见 [QualityPurpose]） */
    suspend fun resolvePreviewUrl(candidate: SongCandidate): String {
        // 汽水音乐本端解不开（CENC 加密），不支持在线试听
        if (candidate.source == MusicSource.QISHUI) {
            throw LxScriptException("汽水音乐暂不支持在线试听，请用「青听」App 下载")
        }
        return resolveDirectUrl(candidate, QualityPurpose.PREVIEW)
    }

    /**
     * 解析直链：
     * 1. 优先用候选自身音源对应的平台（QQ→tx / 网易云→wy / 酷我→kw / 酷狗→kg）；
     * 2. 失败再退回 QQ（tx）——非 QQ 候选按「歌名+歌手」重新搜一次拿 songmid。
     * 音质从高到低试。
     */
    private suspend fun resolveDirectUrl(
        candidate: SongCandidate,
        purpose: QualityPurpose,
    ): String {
        val primary = resolveWith(candidate.source, candidate.id, candidate, purpose = purpose)
        primary.onSuccess { return it }
        var lastError: Throwable? = primary.exceptionOrNull()

        val primaryError = primary.exceptionOrNull()
        // 这个渠道单独选了音源就是「严格」：失败直接报错，不再悄悄换 QQ 兜底
        val strict = runCatching { settings.platformSourceOf(platformOf(candidate.source)) }
            .getOrDefault(SourceBinding.AUTO) != SourceBinding.AUTO
        if (strict) {
            throw LxScriptException(
                primaryError?.message ?: "解析播放地址失败（没有返回可用直链）",
            )
        }
        if (candidate.source != MusicSource.QQ) {
            val songMid = runCatching { findQqSongMid(candidate) }.getOrNull()
            if (!songMid.isNullOrBlank()) {
                val fallback = resolveWith(MusicSource.QQ, songMid, candidate, purpose = purpose)
                fallback.onSuccess { return it }
                lastError = fallback.exceptionOrNull() ?: lastError
            }
        }
        // 把两次尝试的原因都带上：界面上只显示一句"解析失败"是排查不动的
        throw LxScriptException(
            listOfNotNull(
                primaryError?.message?.let { "${candidate.source.label}：$it" },
                lastError?.message
                    ?.takeIf { it != primaryError?.message }
                    ?.let { "QQ 回退：$it" },
            ).distinct().joinToString("；")
                .ifBlank { "解析播放地址失败（没有返回可用直链）" },
        )
    }

    /**
     * 音源检测用：拿「正在输入、还没保存」的地址也能真解析一次。
     *
     * 走的是和下载完全一样的解析路径（同平台标识、同音质档位回退），
     * 所以「检测通过」= 这个平台真的能拿到直链，不是只看脚本声明。
     */
    suspend fun resolveForCheck(
        source: MusicSource,
        candidate: SongCandidate,
        sourceUrl: String?,
    ): Result<String> = resolveWith(source, candidate.id, candidate, sourceUrl)

    /**
     * 检测这个渠道**当前绑定的音源**：和真实下载走完全一样的分流（含严格模式），
     * 返回 `(命中的音源名, 直链)`，界面可直接展示到底是谁解析出来的。
     */
    suspend fun resolveBoundWithOrigin(source: MusicSource, candidate: SongCandidate): Result<Pair<String, String>> =
        resolveWithOrigin(source, candidate.id, candidate)

    /** 兼容旧调用点：只拿直链 */
    suspend fun resolveBound(source: MusicSource, candidate: SongCandidate): Result<String> =
        resolveBoundWithOrigin(source, candidate).map { it.second }

    /** 单源检测：指定音源池里某一条进行真实解析 */
    suspend fun resolveSingleItem(
        item: SourcePoolItem,
        source: MusicSource,
        candidate: SongCandidate,
    ): Result<String> = executePoolItem(item, source, candidate.id, candidate, QualityPurpose.DOWNLOAD)

    /**
     * 直链解析总入口（ResolveChain）：
     * - 指定外部 [sourceUrl] 时：仅测该 LX 脚本；
     * - 渠道单独锁定了某个音源（内置源 / 脚本）：**严格**只用它，失败直接报错；
     * - 渠道为「自动」：按统一音源池（[SettingsRepository.sourcePool]）的顺序，依次尝试所有
     *   「已开启且支持该平台」的音源，拿到第一个有效直链即返回。
     */
    private suspend fun resolveWith(
        source: MusicSource,
        songId: String,
        candidate: SongCandidate,
        sourceUrl: String? = null,
        purpose: QualityPurpose = QualityPurpose.DOWNLOAD,
    ): Result<String> = resolveWithOrigin(source, songId, candidate, sourceUrl, purpose).map { it.second }

    private suspend fun resolveWithOrigin(
        source: MusicSource,
        songId: String,
        candidate: SongCandidate,
        sourceUrl: String? = null,
        purpose: QualityPurpose = QualityPurpose.DOWNLOAD,
    ): Result<Pair<String, String>> {
        if (sourceUrl != null) {
            return resolvePrimary(source, songId, candidate, sourceUrl, purpose)
                .map { SourceLibrary.defaultName(sourceUrl) to it }
        }

        val platform = platformOf(source)
        val pool = runCatching { settings.sourcePool.first() }.getOrDefault(emptyList())
        val binding = runCatching { settings.platformSourceOf(platform) }.getOrDefault(SourceBinding.AUTO)

        // 严格单选模式：锁死了某一个具体音源
        if (binding != SourceBinding.AUTO) {
            val targetItem = pool.firstOrNull { it.id == binding }
                ?: return Result.failure(
                    LxScriptException("${source.label}锁定的音源已不存在，请到「音源管理」重新选择"),
                )
            return strictResult(
                label = targetItem.name,
                result = executePoolItem(targetItem, source, songId, candidate, purpose),
            ).map { targetItem.name to it }
        }

        // 自动模式：按统一音源池顺序依次尝试已开启且支持该平台的音源
        val enabled = pool.filter { it.enabled && it.supports(platform) }.toMutableList()
        // 汽水（qs）仅青听网关支持：即便用户关了青听也强制放首位兜底，避免必失败
        if (source == MusicSource.QISHUI && enabled.none { it.builtIn == BuiltInSource.QINGTING }) {
            pool.firstOrNull { it.builtIn == BuiltInSource.QINGTING }?.let { enabled.add(0, it) }
        }
        if (enabled.isEmpty()) {
            return Result.failure(
                LxScriptException("没有已开启且支持${source.label}的音源，请到「音源管理」开启至少一个"),
            )
        }

        val failures = mutableListOf<String>()
        for (item in enabled) {
            val result = executePoolItem(item, source, songId, candidate, purpose)
            result.onSuccess { direct -> return Result.success(item.name to direct) }
            result.exceptionOrNull()?.message?.let { failures += "${item.name}：$it" }
        }
        return Result.failure(
            LxScriptException(
                failures.distinct().joinToString("；").ifBlank { "解析播放地址失败（没有返回可用直链）" },
            ),
        )
    }

    /** 执行单个音源池条目（内置网关或自定义 LX 脚本） */
    private suspend fun executePoolItem(
        item: SourcePoolItem,
        source: MusicSource,
        songId: String,
        candidate: SongCandidate,
        purpose: QualityPurpose,
    ): Result<String> {
        val platform = platformOf(source)
        val qualities = settings.qualitiesFor(platform, purpose)
        return when (item.builtIn) {
            BuiltInSource.NIANXIN -> BuiltInAudioGateways.resolveNianxin(platform, songId, qualities)
            BuiltInSource.KUWO_OFFICIAL -> BuiltInAudioGateways.resolveKuwoOfficial(platform, songId, qualities)
            BuiltInSource.QINGTING -> resolveViaGateway(source, songId, purpose)
            BuiltInSource.AYA -> BuiltInAudioGateways.resolveAya(platform, songId, qualities)
            BuiltInSource.XINGHAI -> BuiltInAudioGateways.resolveXinghai(appContext, platform, songId, candidate, qualities)
            null -> resolvePrimary(source, songId, candidate, item.scriptUrl, purpose)
        }
    }

    /** 严格模式的结果：成功原样返回，失败时写明是**哪个音源**没成，方便用户去换 */
    private fun strictResult(label: String, result: Result<String>): Result<String> {
        if (result.isSuccess) return result
        val reason = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "没有返回直链"
        return Result.failure(LxScriptException("$label：$reason"))
    }

    /** 自建路径：走 LX 脚本；[sourceUrl] 为空就用默认脚本 */
    private suspend fun resolvePrimary(
        source: MusicSource,
        songId: String,
        candidate: SongCandidate,
        sourceUrl: String?,
        purpose: QualityPurpose = QualityPurpose.DOWNLOAD,
    ): Result<String> {
        if (songId.isBlank()) {
            return Result.failure(LxScriptException("缺少${source.label}的歌曲 id"))
        }

        // 音质档位来自设置：AUTO 会从高到低试，指定档位就只试那一档；
        // 「按平台音质」里给这个平台单独选过的话，优先用那个平台的档位；
        // 试听另有一个全局档位（设置了就压过按平台）
        val platform = platformOf(source)
        val qualities = settings.qualitiesFor(platform, purpose)

        val musicInfo = buildJsonObject {
            put("source", platform)
            when (source) {
                MusicSource.QQ -> put("songmid", songId)
                // juhe 后端的 kw 也读 songmid（实测）
                MusicSource.KUWO -> put("songmid", songId)
                MusicSource.KUGOU -> {
                    put("songmid", songId)
                    put("hash", songId)
                }
                MusicSource.NETEASE -> put("id", songId)
                // 汽水默认走青听网关（见 resolveWith），这里留 id 为脚本路径兜底
                MusicSource.QISHUI -> put("id", songId)
            }
            put("name", candidate.name)
            put("singer", candidate.artist)
            put("albumName", candidate.album)
        }.toString()

        var lastError: Throwable? = null

        for (quality in qualities) {
            val result = customSource.resolveMusicUrl(platform, quality, musicInfo, sourceUrl)
            result.onSuccess { url ->
                return Result.success(url.replace("^http://".toRegex(), "https://"))
            }
            lastError = result.exceptionOrNull()
        }
        val detail = qualities.joinToString("/")
        return Result.failure(
            LxScriptException(
                lastError?.message
                    ?: "音源没有返回 $detail 的播放地址（可能无版权、只提供试听或该曲目 VIP 限制）",
            ),
        )
    }

    /**
     * 青听网关：六平台官方直链由它的自建服务统一转发。
     *
     * 默认（自动）只在自建路径全失败后才走这里，且受设置开关控制；
     * 渠道单独选了「青听网关」时则只走它。
     */
    private suspend fun resolveViaGateway(
        source: MusicSource,
        songId: String,
        purpose: QualityPurpose,
    ): Result<String> {
        val platform = platformOf(source)
        val qualities = settings.qualitiesFor(platform, purpose)
        var lastError: Throwable? = null
        var lastLevel: String? = null
        for (quality in qualities) {
            val level = QingTingGateway.levelFor(quality)
            // 多档可能映射到同一个 level（flac/lossless 都是 lossless），重复问没意义
            if (level == lastLevel) continue
            lastLevel = level
            val result = QingTingGateway.resolve(appContext, platform, songId, level)
            result.onSuccess { audio -> return Result.success(audio.url) }
            lastError = result.exceptionOrNull() ?: lastError
        }
        return Result.failure(lastError ?: LxScriptException("青听网关没有返回直链"))
    }

    /** LX 平台标识：QQ→tx / 网易云→wy / 酷我→kw / 酷狗→kg / 汽水→qs */
    fun platformOf(source: MusicSource): String = when (source) {
        MusicSource.QQ -> "tx"
        MusicSource.NETEASE -> "wy"
        MusicSource.KUWO -> "kw"
        MusicSource.KUGOU -> "kg"
        MusicSource.QISHUI -> "qs"
    }

    /** 非 QQ 来源（比如网易云搜到的）也要拿到 QQ 的 songmid 才能解析直链 */
    private suspend fun findQqSongMid(candidate: SongCandidate): String {
        val provider = MusicProvider.of(appContext, MusicSource.QQ)
        val matches = provider.search("${candidate.name} ${candidate.artist}", limit = 5)
        // 按主体名比对：两个音源的版本标注写法不一定一致（「(Live)」vs「（Live版）」），
        // 拿完整歌名做全等匹配会白白漏掉
        val best = matches.firstOrNull { it.baseName.equals(candidate.baseName, ignoreCase = true) }
            ?: matches.firstOrNull()
        return best?.id?.takeIf { it.isNotBlank() }
            ?: throw LxScriptException("QQ 音乐里没有找到这首歌")
    }

    /**
     * 下载完成后的提示。
     *
     * 实测：QQ 音乐 VIP/付费歌，音源后端只会给 ~0.92MB 的试听片段；
     * 免费歌才会给完整文件（320k 约为 时长×40KB）。这里按大小粗判一下。
     */
    private fun clipHint(candidate: SongCandidate, bytes: Long): String? {
        val expected = candidate.durationMs / 1000.0 * 40_000 // 320k 估算
        return if (candidate.durationMs > 0 && expected > 1_500_000 && bytes < expected * 0.5) {
            "已下载，但只有 ${bytes / 1024}KB —— 该曲目可能只提供试听片段（VIP 歌曲）"
        } else {
            null
        }
    }

    private suspend fun downloadToMediaStore(key: String, candidate: SongCandidate, url: String): Long {
        val fileName = fileNameOf(candidate, url)
        val resolver = appContext.contentResolver
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeOf(extOf(url)))
            put(MediaStore.Audio.Media.TITLE, candidate.name)
            put(MediaStore.Audio.Media.ARTIST, candidate.artist)
            put(MediaStore.Audio.Media.ALBUM, candidate.album)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/$FOLDER",
                )
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    FOLDER,
                ).apply { mkdirs() }
                put(MediaStore.Audio.Media.DATA, File(dir, fileName).absolutePath)
            }
        }

        val uri = resolver.insert(collection, values)
            ?: throw IOException("无法创建媒体记录（存储权限？）")

        var written = 0L
        try {
            client.newCall(
                Request.Builder()
                    .url(url)
                    .build(),
            ).execute().use { response ->
                if (!response.isSuccessful) throw IOException("下载失败：HTTP ${response.code}")
                val total = response.body.contentLength()
                response.body.byteStream().use { input ->
                    val output = resolver.openOutputStream(uri)
                        ?: throw IOException("无法写入媒体文件")
                    output.use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            written += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= PROGRESS_INTERVAL_MS) {
                                lastEmit = now
                                updateIfPresent(key) {
                                    it.copy(
                                        state = DownloadState.DOWNLOADING,
                                        bytes = written,
                                        total = total,
                                    )
                                }
                            }
                        }
                        out.flush()
                    }
                }
                if (written <= 0L) throw IOException("下载内容为空")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
                // 取消 pending 后扫描器可能按文件内容重写元数据（无 ID3 会变 <unknown>），再补一次
                val meta = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, candidate.name)
                    put(MediaStore.Audio.Media.ARTIST, candidate.artist)
                    put(MediaStore.Audio.Media.ALBUM, candidate.album.ifBlank { FOLDER })
                }
                resolver.update(uri, meta, null, null)
            }
            return written
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun fileNameOf(candidate: SongCandidate, url: String): String =
        "${sanitizeFileName("${candidate.name} - ${candidate.artist}")}.${extOf(url)}"

    /**
     * 按直链后缀决定扩展名。
     *
     * 音源可能返回 flac/ogg/aac，统一写成 .mp3 会让播放器和扫描器按 MP3 解析，
     * 轻则时长/码率识别错误，重则直接播不了。
     */
    private fun extOf(url: String): String = when {
        url.contains(".flac", ignoreCase = true) -> "flac"
        url.contains("q=flac", ignoreCase = true) -> "flac"
        url.contains("level=lossless", ignoreCase = true) -> "flac"
        url.contains(".m4a", ignoreCase = true) -> "m4a"
        url.contains(".aac", ignoreCase = true) -> "aac"
        url.contains(".ogg", ignoreCase = true) -> "ogg"
        // 汽水直链是 audio_mp4（mime_type=audio_mp4），按 m4a 处理
        url.contains("mime_type=audio_mp4", ignoreCase = true) -> "m4a"
        url.contains("audio-mp4", ignoreCase = true) -> "m4a"
        else -> "mp3"
    }

    private fun mimeOf(ext: String): String = when (ext) {
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        else -> "audio/mpeg"
    }

    /**
     * 目标目录里已存在同名文件时跳过，避免进程重启后重复下载。
     *
     * 扩展名要跟着直链变（可能是 .flac），所以按所有支持的扩展名一起查。
     */
    private fun mediaFileExists(candidate: SongCandidate): Boolean {
        val base = sanitizeFileName("${candidate.name} - ${candidate.artist}")
        val names = AUDIO_EXTS.map { "$base.$it" }
        appContext.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID),
            "${MediaStore.Audio.Media.DISPLAY_NAME} IN (${names.joinToString(",") { "?" }})",
            names.toTypedArray(),
            null,
        )?.use { cursor -> return cursor.moveToFirst() }
        return false
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_")
            .trim()
            .take(80)
            .ifBlank { "audio_${System.currentTimeMillis()}" }

    companion object {
        private const val TAG = "Download"
        private const val FOLDER = "爱音乐"

        /** 下载可能落成的扩展名，用于「同名文件已存在」判断 */
        private val AUDIO_EXTS = listOf("mp3", "flac", "m4a", "aac", "ogg")

        /** 下载进度 StateFlow 的最小刷新间隔，避免每 64KB 都驱动一次重组 */
        private const val PROGRESS_INTERVAL_MS = 200L

        @Volatile
        private var instance: DownloadRepository? = null

        fun get(context: Context): DownloadRepository =
            instance ?: synchronized(this) {
                instance ?: DownloadRepository(context).also { instance = it }
            }
    }
}
