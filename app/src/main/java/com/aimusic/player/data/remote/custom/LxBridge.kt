package com.aimusic.player.data.remote.custom

import android.webkit.JavascriptInterface

/**
 * 暴露给 JS 的原生桥（`window.__bridge`）。
 *
 * 走 WebView 的 `addJavascriptInterface`，所以：
 * - 所有参数/返回值只用 String，避免类型映射的坑；
 * - 方法必须标 `@JavascriptInterface`；
 * - 调用发生在 WebView 的 JavaBridge 线程（不是主线程，也不是 UI 线程），可以同步阻塞。
 */
interface LxBridge {

    /** 同步 HTTP 请求，返回 `{"ok":bool,"status":int,"headers":{},"body":"..."}` 或 `{"ok":false,"error":"..."}` */
    @JavascriptInterface
    fun request(url: String, optionsJson: String): String

    /** 脚本 console.* 输出 */
    @JavascriptInterface
    fun log(level: String, message: String): String

    @JavascriptInterface
    fun md5(text: String): String

    /** 生成 size 个随机字节的 hex 字符串（size 用字符串传，避免类型映射） */
    @JavascriptInterface
    fun randomBytes(size: String): String

    /** AES 加密，输入输出均为 base64 */
    @JavascriptInterface
    fun aesEncrypt(dataB64: String, mode: String, key: String, iv: String): String

    /** RSA 加密，输入为 base64，key 为 PEM 文本，输出 base64 */
    @JavascriptInterface
    fun rsaEncrypt(dataB64: String, key: String): String

    /** zlib 解压，输入输出均为 base64 */
    @JavascriptInterface
    fun zlibInflate(dataB64: String): String

    /** zlib 压缩，输入输出均为 base64 */
    @JavascriptInterface
    fun zlibDeflate(dataB64: String): String
}
