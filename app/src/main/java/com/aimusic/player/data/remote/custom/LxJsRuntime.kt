package com.aimusic.player.data.remote.custom

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.Closeable
import kotlin.coroutines.resume

/** 脚本声明的一个音源 */
data class LxSourceInfo(
    val type: String,
    val name: String,
    val actions: List<String>,
    val qualitys: List<String>,
)

/**
 * [duringLoad] 标记这是「脚本加载/初始化」阶段失败（不是解析某一首歌失败），
 * 上层据此决定要不要丢掉脚本缓存重新加载。
 */
class LxScriptException(
    message: String,
    val duringLoad: Boolean = false,
) : Exception(message)

/**
 * 在 **WebView（V8）** 里跑 LX 自定义音源脚本。
 *
 * 为什么不用 QuickJS：Android 上的 QuickJS 绑定（app.cash.quickjs / io.github.taoweiji.quickjs）
 * 都不暴露 `JS_ExecutePendingJob`，`executeScript` 不会推进 Promise 微任务队列，
 * 而音源脚本清一色是 `request(...).then(...)` / `async-await`，实测永远收不到 `inited`。
 * WebView 自带事件循环，Promise / async / setTimeout 全部原生可用。
 *
 * 线程模型：
 * - WebView 的创建与 `evaluateJavascript` 都必须在**主线程**；
 * - 桥方法（HTTP 请求等）由 WebView 在 JavaBridge 线程回调，可以同步阻塞。
 */
class LxJsRuntime(
    private val appContext: Context,
    private val bridge: LxBridge,
) : Closeable {

    @Volatile
    private var webView: WebView? = null
    private var prelude: String? = null

    private fun prelude(): String = prelude ?: appContext.assets
        .open("lx/prelude.js")
        .bufferedReader()
        .use { it.readText() }
        .also { prelude = it }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun buildWebView(): WebView = withContext(Dispatchers.Main) {
        val view = WebView(appContext)
        try {
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.blockNetworkImage = true
            view.addJavascriptInterface(bridge, "__bridge")
            // 脚本自身的语法错误不会走 prelude 的 console，只有引擎这一层能看到
            view.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    runCatching {
                        bridge.log(
                            "console",
                            "${message.message()} @${message.sourceId()}:${message.lineNumber()}",
                        )
                    }
                    return true
                }
            }

            val loaded = CompletableDeferred<Unit>()
            view.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    loaded.complete(Unit)
                }
            }
            view.loadDataWithBaseURL(
                null,
                "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body></body></html>",
                "text/html",
                "utf-8",
                null,
            )
            runCatching { withTimeout(10_000) { loaded.await() } }
            evaluate(view, prelude())
            view
        } catch (t: Throwable) {
            // 构建失败时销毁已创建的 WebView，避免泄漏
            runCatching { view.destroy() }
            throw t
        }
    }

    private suspend fun ensureWebView(): WebView = webView ?: buildWebView().also { webView = it }

    /**
     * 每个脚本都用**全新的 WebView**。
     *
     * 音源脚本清一色在顶层用 `let` / `const` 声明全局（实测 juhe 声明 `x/A/h/U/B/D/F`，
     * ikun/qdy/huibq/幻音都声明 `EVENT_NAMES/request/on/send`…），在同一个 global 里二次
     * 执行必然 `Identifier 'x' has already been declared`；而且 `__lxInited` 不会被重置，
     * 上层会读到「上一个脚本」的 inited，表现就是换了音源却还在用旧源。
     */
    private suspend fun resetWebView(): WebView {
        discardWebView()
        val view = buildWebView()
        webView = view
        return view
    }

    private fun discardWebView() {
        val view = webView ?: return
        webView = null
        Handler(Looper.getMainLooper()).post { runCatching { view.destroy() } }
    }

    /** 加载脚本并返回它声明的音源；脚本自身校验失败（例如已过期的源）会抛 [LxScriptException]。 */
    suspend fun load(script: String): Map<String, LxSourceInfo> {
        val view = resetWebView()
        withContext(Dispatchers.Main) { evaluate(view, script) }
        val inited = awaitNonBlank(
            "globalThis.__lxInited == null ? '' : String(globalThis.__lxInited)",
            polls = INIT_POLLS,
            abortOnError = true,
        )
        if (inited.isNullOrBlank()) {
            val detail = lastJsError()
            discardWebView()
            throw LxScriptException(
                listOfNotNull("脚本未发送 inited（初始化失败）", detail?.takeIf { it.isNotBlank() })
                    .joinToString(" | "),
                duringLoad = true,
            )
        }
        return parseInited(inited)
    }

    /**
     * 解析直链。[musicInfoJson] 为该平台的原生音乐信息 JSON（必须含 `source` 字段）。
     */
    suspend fun resolveMusicUrl(
        platform: String,
        quality: String,
        musicInfoJson: String,
    ): String {
        if (webView == null) throw LxScriptException("音源脚本未加载")
        val payload = buildJsonObject {
            put("source", platform)
            put("action", "musicUrl")
            put(
                "info",
                buildJsonObject {
                    put("type", quality)
                    put("musicInfo", Json.parseToJsonElement(musicInfoJson))
                },
            )
        }.toString()

        evalVoid(
            "globalThis.__lxResult = null; globalThis.__lxError = null; globalThis.__lxLastError = null",
        )
        evalVoid("globalThis.__lxInvoke(${jsQuote(payload)})")

        // handler 是 async 的，结果要等微任务跑完，所以轮询而不是读一次
        repeat(RESULT_POLLS) {
            val error = evalString(
                "globalThis.__lxError == null ? '' : String(globalThis.__lxError)",
            )
            if (!error.isNullOrBlank()) throw LxScriptException(error)
            val result = evalString(
                "globalThis.__lxResult == null ? '' : String(globalThis.__lxResult)",
            )
            if (!result.isNullOrBlank()) return result
            val jsError = lastJsError()
            if (!jsError.isNullOrBlank()) throw LxScriptException(jsError)
            delay(RESULT_POLL_INTERVAL_MS)
        }
        throw LxScriptException(
            listOfNotNull("音源没有返回播放地址", lastJsError()?.takeIf { it.isNotBlank() })
                .joinToString(" | "),
        )
    }

    /** 轮询直到表达式返回非空字符串；[abortOnError] 时一旦脚本抛错就立刻收手 */
    private suspend fun awaitNonBlank(
        expr: String,
        polls: Int = RESULT_POLLS,
        intervalMs: Long = RESULT_POLL_INTERVAL_MS,
        abortOnError: Boolean = false,
    ): String? {
        repeat(polls) {
            evalString(expr)?.takeIf { it.isNotBlank() }?.let { return it }
            if (abortOnError && !lastJsError().isNullOrBlank()) return null
            delay(intervalMs)
        }
        return null
    }

    /** prelude 里 window.onerror / unhandledrejection 记下的脚本异常 */
    private suspend fun lastJsError(): String? = evalString(
        "globalThis.__lxLastError == null ? '' : String(globalThis.__lxLastError)",
    )?.takeIf { it.isNotBlank() }

    /** 诊断用：Promise / async / send 调用情况 */
    suspend fun debugProbe(): String {
        ensureWebView()
        evalVoid("globalThis.__pp='no'; Promise.resolve().then(function(){ globalThis.__pp='yes' })")
        val promise = evalString("String(globalThis.__pp)").orEmpty()
        evalVoid("globalThis.__aa='no'; (async function(){ globalThis.__aa='yes' })()")
        val asyncProbe = evalString("String(globalThis.__aa)").orEmpty()
        return "promise=$promise async=$asyncProbe"
    }

    private fun evaluate(view: WebView, code: String) {
        view.evaluateJavascript(code, null)
    }

    private suspend fun evalVoid(code: String) {
        val view = webView ?: throw LxScriptException("音源脚本未加载")
        withContext(Dispatchers.Main) { evaluate(view, code) }
    }

    private suspend fun evalString(code: String): String? {
        val view = webView ?: throw LxScriptException("音源脚本未加载")
        return withContext(Dispatchers.Main) {
            try {
                // renderer 崩溃时 evaluateJavascript 回调永不执行，超时兜底避免协程永久挂起
                withTimeout(EVAL_TIMEOUT_MS) {
                    suspendCancellableCoroutine<String?> { cont ->
                        view.evaluateJavascript(code) { value ->
                            if (cont.isActive) cont.resume(unwrapJsonResult(value))
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                null
            }
        }
    }

    /** `evaluateJavascript` 回传的是 JSON 字面量，字符串会带引号 */
    private fun unwrapJsonResult(value: String?): String? = when {
        value == null || value == "null" -> null
        value.length >= 2 && value.startsWith("\"") && value.endsWith("\"") ->
            runCatching { Json.decodeFromString<String>(value) }.getOrDefault(value)
        else -> value
    }

    private fun parseInited(json: String): Map<String, LxSourceInfo> {
        val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull()
            ?: throw LxScriptException("inited 不是合法 JSON")
        val sources = root["sources"]?.jsonObject ?: throw LxScriptException("inited 里没有 sources")
        return sources.entries.associate { (key, element) ->
            val obj = element.jsonObject
            key to LxSourceInfo(
                type = obj["type"]?.jsonPrimitive?.content ?: "music",
                name = obj["name"]?.jsonPrimitive?.content ?: key,
                actions = obj["actions"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList(),
                qualitys = obj["qualitys"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList(),
            )
        }
    }

    private fun jsQuote(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '"' -> sb.append("\\\"")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c == '\u2028' -> sb.append("\\u2028")
                c == '\u2029' -> sb.append("\\u2029")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append("\"").toString()
    }

    override fun close() = discardWebView()

    private companion object {
        const val TAG = "LxJsRuntime"

        /** 单次 evaluateJavascript 的兜底超时（renderer 崩溃时回调不会来） */
        const val EVAL_TIMEOUT_MS = 10_000L

        /** handler 异步完成，结果要轮询等待；窗口需覆盖桥的 20s 读超时 */
        const val RESULT_POLL_INTERVAL_MS = 100L
        const val RESULT_POLLS = 250

        /** 脚本的 inited 挂在 /init.conf 这个网络请求后面，窗口给宽一点 */
        const val INIT_POLLS = 300
    }
}

private val Json = Json { ignoreUnknownKeys = true; isLenient = true }
