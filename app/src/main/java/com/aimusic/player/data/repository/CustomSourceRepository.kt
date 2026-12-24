package com.aimusic.player.data.repository

import android.content.Context
import android.util.Log
import com.aimusic.player.data.remote.custom.LxBridgeImpl
import com.aimusic.player.data.remote.custom.LxJsRuntime
import com.aimusic.player.data.remote.custom.LxScriptException
import com.aimusic.player.data.remote.custom.LxSourceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** 音源自检/加载结果 */
data class CustomSourceStatus(
    val url: String,
    val ok: Boolean,
    val message: String,
    val sources: Map<String, LxSourceInfo> = emptyMap(),
) {
    /** 支持 musicUrl 的平台，例如 tx / wy */
    val platforms: List<String> get() = sources.filterValues { "musicUrl" in it.actions }.keys.toList()
}

/**
 * 自定义音源（LX 脚本）仓库。
 *
 * - 脚本从设置的 URL 拉取，落盘缓存（默认 6 小时），支持强制刷新；
 * - 每个脚本地址各自持有一个 [LxJsRuntime]（一个脚本一个 WebView，全局变量互不干扰），
 *   最多同时留 [MAX_LOADED] 个：渠道可以各绑各的脚本，来回切换时不用每次重建 WebView；
 * - 只做 musicUrl 解析，搜索仍走网易云/QQ provider。
 */
class CustomSourceRepository private constructor(context: Context) {

    /** 一个已加载的脚本：它自己的运行时 + 它声明的音源 */
    private class Loaded(val runtime: LxJsRuntime, val sources: Map<String, LxSourceInfo>)

    private val appContext = context.applicationContext
    private val settings = SettingsRepository.get(appContext)
    private val cacheDir = File(appContext.filesDir, "lx").apply { mkdirs() }
    private val bridge = LxBridgeImpl()

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val loadLock = Mutex()

    /** 按加载先后排序（最早的在前），超出上限时淘汰最早的；只能在持有 [loadLock] 时访问 */
    private val loaded = LinkedHashMap<String, Loaded>()

    val sourceUrl: Flow<String> = settings.customSourceUrl

    suspend fun currentUrl(): String = settings.customSourceUrl.first()

    suspend fun setSourceUrl(url: String) = settings.setCustomSourceUrl(url)

    /** 校验脚本：加载并返回声明的音源 */
    suspend fun test(url: String): CustomSourceStatus = withContext(Dispatchers.IO) {
        drainRequestLog()
        try {
            val sources = ensureLoaded(url.trim(), force = true)
            CustomSourceStatus(
                url = url,
                ok = true,
                message = "加载成功，支持 ${sources.size} 个音源",
                sources = sources,
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            val detail = drainRequestLog().takeLast(3).joinToString("；")
            CustomSourceStatus(
                url = url,
                ok = false,
                message = listOfNotNull(t.message, detail.takeIf { it.isNotBlank() }).joinToString(" | "),
            )
        }
    }

    /**
     * 解析播放直链。[musicInfoJson] 是该平台的音乐信息（必须含 `source` 字段）。
     *
     * 失败信息里会带上音源脚本最近几条内部请求/日志——脚本的报错本身是看不见的
     * （`evaluateJavascript` 回调为 null、异常多半是 unhandled rejection），
     * 不带日志的话界面上永远只有一句「解析失败」，没法排查。
     */
    suspend fun resolveMusicUrl(
        platform: String,
        quality: String,
        musicInfoJson: String,
        sourceUrl: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        val url = sourceUrl?.trim()?.takeIf { it.isNotBlank() } ?: currentUrl()
        drainRequestLog()
        try {
            // 与加载/测试共用同一把锁：避免解析进行中被 test() 强制重建 WebView
            val direct = loadLock.withLock {
                ensureLoadedLocked(url, force = false)
                    .runtime.resolveMusicUrl(platform, quality, musicInfoJson)
            }
            Result.success(direct)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "resolveMusicUrl($platform) 失败: ${t.message}")
            val duringLoad = t is LxScriptException && t.duringLoad
            // 只有「脚本加载失败」才丢掉缓存；解析单曲失败（比如后端没有直链）不该重建 WebView
            if (duringLoad) loadLock.withLock { dropLoaded(url) }
            val detail = drainRequestLog().takeLast(3)
                .filter { it.isNotBlank() }
                .joinToString("；")
            Result.failure(
                LxScriptException(
                    listOfNotNull(t.message, detail.takeIf { it.isNotBlank() })
                        .joinToString(" | "),
                    duringLoad = duringLoad,
                ),
            )
        }
    }

    /** 调试/诊断：取出最近的音源内部请求记录 */
    fun drainRequestLog(): List<String> = bridge.drainRequestLog()

    private suspend fun ensureLoaded(url: String, force: Boolean): Map<String, LxSourceInfo> =
        loadLock.withLock { ensureLoadedLocked(url, force).sources }

    /** 调用方必须已持有 [loadLock] */
    private suspend fun ensureLoadedLocked(url: String, force: Boolean): Loaded {
        if (!force) loaded[url]?.takeIf { it.sources.isNotEmpty() }?.let { return it }
        if (url.isBlank()) throw LxScriptException("没有配置音源地址")
        val script = fetchScript(url, force)
        // 每个脚本一个全新的运行时：脚本在顶层用 let/const 声明全局，同一个 WebView 里二次执行必然冲突
        val runtime = LxJsRuntime(appContext, bridge)
        val sources = try {
            runtime.load(script)
        } catch (t: Throwable) {
            runCatching { runtime.close() }
            throw t
        }
        dropLoaded(url)
        loaded[url] = Loaded(runtime, sources)
        while (loaded.size > MAX_LOADED) {
            val eldest = loaded.keys.first { it != url }
            dropLoaded(eldest)
        }
        return loaded.getValue(url)
    }

    /** 丢掉一个已加载的脚本并销毁它的 WebView；调用方必须已持有 [loadLock] */
    private fun dropLoaded(url: String) {
        loaded.remove(url)?.let { runCatching { it.runtime.close() } }
    }

    private fun cacheFile(url: String) = File(cacheDir, "${url.hashCode()}.js")
    private fun cacheStamp(url: String) = File(cacheDir, "${url.hashCode()}.time")

    private fun fetchScript(url: String, force: Boolean): String {
        val file = cacheFile(url)
        val stamp = cacheStamp(url).takeIf { it.exists() }?.lastModified() ?: 0L
        val fresh = file.exists() && System.currentTimeMillis() - stamp < TTL_MS
        if (!force && fresh) {
            runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw LxScriptException("下载音源失败：HTTP ${response.code}")
            val text = response.body.string()
            if (text.isBlank()) throw LxScriptException("音源脚本为空")
            if (text.trimStart().startsWith("<")) throw LxScriptException("返回的不是脚本（可能是代理错误页）")
            runCatching { file.writeText(text) }
            return text
        }
    }

    companion object {
        private const val TAG = "CustomSource"
        private const val TTL_MS = 6 * 60 * 60 * 1000L

        /** 同时保留的已加载脚本数：默认脚本 + 几个渠道各绑一个，再多就是浪费 WebView 内存 */
        private const val MAX_LOADED = 3
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        @Volatile
        private var instance: CustomSourceRepository? = null

        fun get(context: Context): CustomSourceRepository =
            instance ?: synchronized(this) {
                instance ?: CustomSourceRepository(context).also { instance = it }
            }
    }
}
