package com.mine.minechat.core.tools.local

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

// Hanime1 页面解析（移植自 Python 版 HanimeScraperAPI：BeautifulSoup 选择器 → jsoup 1:1）。
// 只负责 HTML → 数据类，不做网络与排版（网络/排版在 HanimeTools.kt）。

internal const val HANIME_BASE_URL = "https://hanime1.me"

/** 搜索列表卡片（对应 py _parse_search_page 的单条 video_list 项）。 */
internal data class HanimeVideo(
    val vid: String,
    val title: String,
    val url: String,
    val duration: String,
    val rating: String,
    val views: String,
    val author: String,
    val publishDate: String,
    val thumbnail: String,
)

/** 视频直链源（分辨率 + MP4 地址）。 */
internal data class HanimeSource(val resolution: String, val url: String)

/** 系列清单条目。 */
internal data class HanimePlaylistVideo(
    val vid: String,
    val title: String,
    val url: String,
    val duration: String,
    val isCurrent: Boolean,
)

/** 详情页解析结果（对应 py _parse_watch_page 返回体）。 */
internal data class HanimeDetails(
    val vid: String,
    val watchUrl: String,
    val title: String,
    val author: String,
    val description: String,
    val sources: List<HanimeSource>,
    val tags: List<String>,
    val playlistTitle: String?,
    val playlistVideos: List<HanimePlaylistVideo>,
)

/** 提取视频 ID：纯数字直通；链接取 v=(\d+)；都取不到原样返回（对应 py _extract_vid）。 */
internal fun extractVid(target: String): String {
    val t = target.trim()
    if (t.isNotEmpty() && t.all { it.isDigit() }) return t
    return Regex("v=(\\d+)").find(t)?.groupValues?.get(1) ?: t
}

/** urljoin(BASE_URL, href) 的等价实现（绝对地址直通 / 协议相对补 https / 根相对补站点）。 */
private fun resolveUrl(href: String): String = when {
    href.startsWith("http://") || href.startsWith("https://") -> href
    href.startsWith("//") -> "https:$href"
    href.startsWith("/") -> HANIME_BASE_URL + href
    else -> "$HANIME_BASE_URL/$href"
}

/** img 取 src（懒加载回退 data-src）后解析成绝对地址。 */
private fun Element.imgSrc(): String {
    val src = attr("src").ifBlank { attr("data-src") }
    return if (src.isBlank()) "" else resolveUrl(src)
}

/** 解析搜索页 HTML → 视频卡片列表（对应 py _parse_search_page）。 */
internal fun parseSearchPage(html: String): List<HanimeVideo> {
    val doc = Jsoup.parse(html, HANIME_BASE_URL)
    return doc.select(".video-item-container").mapNotNull { card ->
        val link = card.selectFirst("a.video-link") ?: return@mapNotNull null
        val rawHref = link.attr("href")
        if (!rawHref.contains("watch") || rawHref.contains("erodalabs")) return@mapNotNull null
        val videoUrl = resolveUrl(rawHref)

        var rating = ""
        var views = ""
        for (stat in card.select(".stats-container .stat-item")) {
            val text = stat.text()
            when {
                text.contains("%") -> rating = text
                text.contains("次") -> views = text
            }
        }

        var author = ""
        var publishDate = ""
        card.selectFirst(".subtitle")?.let { sub: Element ->
            author = sub.selectFirst("a")?.text() ?: ""
            sub.selectFirst(".subtitle-time")?.let { time: Element ->
                publishDate = time.text().replace(Regex("^[•·\\s]+"), "")
            }
        }

        val thumb = card.selectFirst(".thumb-container img.main-thumb")
            ?: card.selectFirst(".thumb-container img")

        HanimeVideo(
            vid = extractVid(videoUrl),
            title = card.selectFirst(".title")?.text()?.ifBlank { null } ?: card.attr("title"),
            url = videoUrl,
            duration = card.selectFirst(".duration")?.text() ?: "",
            rating = rating,
            views = views,
            author = author,
            publishDate = publishDate,
            thumbnail = thumb?.imgSrc() ?: "",
        )
    }
}

/** 解析详情页（watch 页）HTML → 结构化详情（对应 py _parse_watch_page）。 */
internal fun parseWatchPage(html: String, vid: String): HanimeDetails {
    val doc = Jsoup.parse(html, HANIME_BASE_URL)

    val title = doc.selectFirst("#shareBtn-title")?.text()?.ifBlank { null } ?: doc.title()

    // 视频直链源（video#player 下所有 source，size 属性 = 分辨率）
    val sources = doc.selectFirst("video#player")?.select("source")?.mapNotNull { src ->
        val url = src.attr("src")
        if (url.isBlank()) return@mapNotNull null
        val size = src.attr("size")
        HanimeSource(resolution = if (size.isNotBlank()) "${size}P" else "默认", url = url)
    } ?: emptyList()

    val description = doc.selectFirst(".video-caption-text")?.text()?.ifBlank { null } ?: "无简介"

    // 标签：去掉尾部计数（"纯爱 (9)" → "纯爱"），剔除 add/remove 功能项
    val tags = doc.select(".single-video-tag a")
        .map { it.text().replace(Regex("\\s*\\(\\d+\\)$"), "") }
        .filter { it.isNotBlank() && it != "add" && it != "remove" }

    val author = doc.selectFirst("#video-artist-name")?.text() ?: ""

    // 系列播放清单（限定 #playlist-scroll 避免移动端/桌面端重复，vid 去重）
    var playlistTitle: String? = null
    var playlistVideos: List<HanimePlaylistVideo> = emptyList()
    doc.selectFirst(".video-playlist-wrapper")?.let { box: Element ->
        playlistTitle = box.selectFirst("#playlist-top-block a")?.text() ?: "未命名清单"
        val scrollArea = box.selectFirst("#playlist-scroll") ?: box
        val seen = mutableSetOf<String>()
        playlistVideos = scrollArea.select(".playlist-hover-wrap").mapNotNull { item ->
            val titleEl = item.selectFirst(".video-title a") ?: item.selectFirst(".video-title")
            val href = item.attr("data-href").ifBlank { titleEl?.attr("href") ?: "" }
            if (href.isBlank()) return@mapNotNull null
            val itemUrl = resolveUrl(href)
            val itemVid = extractVid(itemUrl)
            if (itemVid.isBlank() || !seen.add(itemVid)) return@mapNotNull null
            HanimePlaylistVideo(
                vid = itemVid,
                title = titleEl?.text() ?: "",
                url = itemUrl,
                duration = item.selectFirst(".duration")?.text() ?: "",
                isCurrent = itemVid == vid,
            )
        }
    }

    return HanimeDetails(
        vid = vid,
        watchUrl = "$HANIME_BASE_URL/watch?v=$vid",
        title = title,
        author = author,
        description = description,
        sources = sources,
        tags = tags,
        playlistTitle = playlistTitle,
        playlistVideos = playlistVideos,
    )
}
