package com.aimusic.player.data.remote.custom

/**
 * 设置页里的预置音源。
 *
 * 全部来自 https://github.com/pdone/lx-music-source ，
 * 默认拼 `ghproxy.net` 前缀——因为国内直连 raw.githubusercontent.com 基本解析不了。
 * URL 允许用户自行改写（换镜像、换自己的 fork）。
 */
data class CustomSourcePreset(
    val id: String,
    val name: String,
    val url: String,
    /** 支持的平台，仅作展示（真实能力以脚本 inited 声明为准） */
    val platforms: String,
    val note: String = "",
)

object CustomSourcePresets {

    const val RAW_PREFIX = "https://raw.githubusercontent.com/pdone/lx-music-source/main/"
    const val PROXY_HOST = "https://ghproxy.net/"

    fun raw(path: String): String = RAW_PREFIX + path

    /** ghproxy 的写法是「域名前缀 + 目标路径」，不再重复带 scheme */
    fun proxied(path: String): String =
        PROXY_HOST + RAW_PREFIX.removePrefix("https://") + path

    /** 已验证可解析直链的源 */
    const val DEFAULT_ID = "juhe"

    val all: List<CustomSourcePreset> = listOf(
        CustomSourcePreset(
            id = "juhe",
            name = "聚合API（lerd）",
            url = proxied("juhe/latest.js"),
            platforms = "tx/wy/kw/kg/mg",
            note = "已实测可解析 tx(QQ) 直链；后端 api.music.lerd.dpdns.org 当前可达",
        ),
        CustomSourcePreset(
            id = "huibq",
            name = "Huibq",
            url = proxied("huibq/latest.js"),
            platforms = "kw/kg/tx/wy/mg",
            note = "明文源；后端 onrender 免费实例可能休眠",
        ),
        CustomSourcePreset(
            id = "huanyin",
            name = "幻音",
            url = proxied("huanyin/latest.js"),
            platforms = "tx/kw/wy + mg 搜索",
            note = "mg 源额外支持 search",
        ),
        CustomSourcePreset(
            id = "qdy",
            name = "全豆要聚合",
            url = proxied("qdy/latest.js"),
            platforms = "wy/tx/kw/kg/mg + qsvip",
            note = "qsvip 支持 musicSearch / lyric",
        ),
        CustomSourcePreset(
            id = "ikun",
            name = "ikun",
            url = proxied("ikun/latest.js"),
            platforms = "kw/wy/git",
            note = "明文源；后端 api.ikunshare.com",
        ),
        CustomSourcePreset(
            id = "lx",
            name = "LX",
            url = proxied("lx/latest.js"),
            platforms = "",
            note = "用到 utils.crypto.md5",
        ),
        CustomSourcePreset(
            id = "changqing",
            name = "ChangQing",
            url = proxied("changqing/latest.js"),
            platforms = "",
            note = "",
        ),
        CustomSourcePreset(
            id = "flower",
            name = "Flower",
            url = proxied("flower/latest.js"),
            platforms = "",
            note = "启动时会去 npm registry 查更新",
        ),
        CustomSourcePreset(
            id = "grass",
            name = "Grass",
            url = proxied("grass/latest.js"),
            platforms = "",
            note = "启动时会去 npm registry 查更新",
        ),
        CustomSourcePreset(
            id = "sixyin",
            name = "SixYin（已失效）",
            url = proxied("sixyin/latest.js"),
            platforms = "",
            note = "脚本自带失效校验，加载会直接报错",
        ),
    )

    fun byId(id: String): CustomSourcePreset? = all.firstOrNull { it.id == id }

    fun byUrl(url: String): CustomSourcePreset? = all.firstOrNull { it.url == url }

    val defaultUrl: String = byId(DEFAULT_ID)?.url ?: all.first().url
}
