package com.example.myplayer

/**
 * Pure media-library rules shared by the File page and direct Category pages.
 * Keep these rules independent from Compose so they can be covered by JVM tests.
 */
internal const val SORT_TITLE = "标题"
internal const val SORT_DATE = "日期"
internal const val SORT_LENGTH = "长度"

private val episodePattern = Regex(
    "(?i)(S\\d{1,2}E\\d{1,2}|\\bE\\d{1,3}\\b|第\\s*\\d+\\s*集|全\\s*\\d+\\s*集)"
)
private const val MOVIE_MIN_DURATION_MS = 4_200_000L // Preserve the existing 70-minute threshold.

internal fun classifyMedia(item: LibraryMedia): String {
    if (!item.mime.startsWith("video/")) return "其他"
    if (episodePattern.containsMatchIn(item.name)) return "电视剧"
    return if (item.duration >= MOVIE_MIN_DURATION_MS) "电影" else "电视剧"
}

internal fun defaultSortAscending(mode: String): Boolean = mode == SORT_TITLE

internal fun sortMediaItems(
    items: List<LibraryMedia>,
    mode: String,
    ascending: Boolean
): List<LibraryMedia> = when (mode) {
    SORT_DATE -> if (ascending) {
        items.sortedWith(compareBy<LibraryMedia> { it.modified }.thenBy { it.name.lowercase() })
    } else {
        items.sortedWith(compareByDescending<LibraryMedia> { it.modified }.thenBy { it.name.lowercase() })
    }
    SORT_LENGTH -> if (ascending) {
        items.sortedWith(compareBy<LibraryMedia> { it.duration }.thenBy { it.name.lowercase() })
    } else {
        items.sortedWith(compareByDescending<LibraryMedia> { it.duration }.thenBy { it.name.lowercase() })
    }
    else -> if (ascending) items.sortedBy { it.name.lowercase() }
        else items.sortedByDescending { it.name.lowercase() }
}
