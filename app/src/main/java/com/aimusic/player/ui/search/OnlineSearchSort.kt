package com.aimusic.player.ui.search

import com.aimusic.player.data.remote.SongCandidate

/**
 * 在线搜索结果排序。
 *
 * 三个档位：
 * - [MATCH] 关键字匹配优先（默认）
 * - [LATEST] 最新发布优先（按音源给出的发行日期，新→旧）
 * - [DEFAULT] 音源默认顺序（原样返回）
 */
enum class OnlineSearchSort(val label: String) {
    MATCH("关键字匹配"),
    LATEST("最新发布"),
    DEFAULT("音源默认");

    companion object {
        fun fromKey(key: String): OnlineSearchSort =
            entries.firstOrNull { it.name == key } ?: MATCH
    }
}

/**
 * 对在线搜索结果排序（只排已加载的那些，纯函数，不产生副作用）。
 *
 * MATCH 的匹配等级（数字越小越靠前，相同等级保持输入顺序）：
 * 0 歌名完全等于关键字
 * 1 歌名以关键字开头
 * 2 歌名包含关键字
 * 3 歌手包含关键字
 * 4 其余
 *
 * 匹配用的是去掉版本标注的主体名（[SongCandidate.baseName]）：搜「花海」时
 * 「花海 (DJ 阿若版)」应该按「花海」算，不能因为多了后缀就掉到「其余」。
 * 同一匹配等级里**没有版本标注的（原版）排在带标注的（DJ/伴奏/片段…）前面**。
 *
 * LATEST：有日期的排前面、新的在前；无日期的排在最后；同日期保持输入顺序。
 *
 * 排序依据是 [query]（已提交的搜索关键字），不是输入框里还没提交的内容。
 */
fun sortOnlineResults(
    items: List<SongCandidate>,
    query: String,
    sort: OnlineSearchSort,
): List<SongCandidate> = when (sort) {
    OnlineSearchSort.DEFAULT -> items
    // sortedWith 是稳定排序 → 同等级同版本状态保持音源给的原始顺序
    OnlineSearchSort.MATCH -> items.sortedWith(
        compareBy<SongCandidate>({ matchRank(it, query.trim()) }, { versionRank(it) }),
    )
    OnlineSearchSort.LATEST -> items.sortedBy { publishedRank(it) }
}

/** 匹配等级：数字越小越靠前 */
private fun matchRank(candidate: SongCandidate, keyword: String): Int {
    if (keyword.isBlank()) return MATCH_RANK_OTHER
    val name = candidate.baseName.trim()
    return when {
        name.equals(keyword, ignoreCase = true) -> 0
        name.startsWith(keyword, ignoreCase = true) -> 1
        name.contains(keyword, ignoreCase = true) -> 2
        candidate.artist.contains(keyword, ignoreCase = true) -> 3
        else -> MATCH_RANK_OTHER
    }
}

/** 同匹配等级下原版（无版本标注）优先，带标注的（DJ 版/伴奏/片段）排后面 */
private fun versionRank(candidate: SongCandidate): Int =
    if (candidate.versionTag == null) 0 else 1

/** 最新发布排序键：有日期的返回 -时间戳（新的在前），无日期的排最后 */
private fun publishedRank(candidate: SongCandidate): Long =
    if (candidate.publishedAtMs != null) -candidate.publishedAtMs else Long.MAX_VALUE

/** 只有 keyword 本身为空时才用到 */
private const val MATCH_RANK_OTHER = 4
