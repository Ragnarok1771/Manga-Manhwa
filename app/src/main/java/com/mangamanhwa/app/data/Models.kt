package com.mangamanhwa.app.data

/** Obra tal y como la usa la app (independiente de la fuente). */
data class Manga(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val description: String,
    val status: String?,
    val year: Int?,
    val originalLanguage: String?,
    val genres: List<String>,
    val authors: List<String>,
) {
    /** Manga (japonés), Manhwa (coreano) o Manhua (chino). */
    val kind: String
        get() = kindOf(originalLanguage)

    /** Los manhwa/manhua suelen ser tiras verticales; el manga se lee de derecha a izquierda. */
    val prefersVertical: Boolean
        get() = isVerticalLanguage(originalLanguage)
}

fun kindOf(originalLanguage: String?): String = when (originalLanguage) {
    "ja" -> "Manga"
    "ko" -> "Manhwa"
    "zh", "zh-hk" -> "Manhua"
    else -> "Cómic"
}

fun isVerticalLanguage(originalLanguage: String?): Boolean =
    originalLanguage == "ko" || originalLanguage == "zh" || originalLanguage == "zh-hk"

data class Chapter(
    val id: String,
    val mangaId: String,
    val number: String?,
    val volume: String?,
    val title: String?,
    val language: String,
    val groups: List<String>,
    val pages: Int,
    val publishedAt: String?,
) {
    val numberValue: Double? get() = number?.toDoubleOrNull()

    val displayName: String
        get() = buildString {
            append(if (number != null) "Capítulo $number" else "Oneshot")
            if (!title.isNullOrBlank()) append(" · ").append(title)
        }

    val languageLabel: String
        get() = if (language == "es-la") "ES-LA" else "ES"
}

enum class ReadingStatus(val label: String) {
    READING("Leyendo"),
    PLANNED("Plan para leer"),
    COMPLETED("Terminado"),
    PAUSED("Pausado"),
    DROPPED("Abandonado");

    companion object {
        fun from(name: String?): ReadingStatus =
            entries.firstOrNull { it.name == name } ?: PLANNED
    }
}

enum class ReaderMode(val label: String) {
    AUTO("Automático"),
    PAGED_RTL("Páginas (derecha a izquierda)"),
    PAGED_LTR("Páginas (izquierda a derecha)"),
    VERTICAL("Scroll vertical");

    companion object {
        fun from(name: String?): ReaderMode = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class SortOrder(val label: String, val param: String) {
    POPULAR("Populares", "followedCount"),
    LATEST("Actualizados", "latestUploadedChapter"),
    RATING("Mejor valorados", "rating"),
    NEWEST("Nuevos", "createdAt"),
}

enum class ComicKind(val label: String, val languages: List<String>) {
    ALL("Todos", emptyList()),
    MANGA("Manga", listOf("ja")),
    MANHWA("Manhwa", listOf("ko")),
    MANHUA("Manhua", listOf("zh", "zh-hk")),
}

data class Genre(val id: String, val name: String)

data class MangaPage(val items: List<Manga>, val total: Int, val offset: Int) {
    val hasMore: Boolean get() = offset + items.size < total
}
