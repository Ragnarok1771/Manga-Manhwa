package com.mangamanhwa.app.data.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Modelos tal y como los devuelve la API de MangaDex (https://api.mangadex.org/docs).
 * Ojo: MangaDex devuelve `[]` en vez de `{}` cuando un texto traducible está vacío,
 * por eso los campos "localizados" se leen como JsonElement y se convierten a mano.
 */

@Serializable
data class MdListResponse<T>(
    val data: List<T> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
    val total: Int = 0,
)

@Serializable
data class MdEntityResponse<T>(val data: T)

@Serializable
data class MdRelationship(
    val id: String,
    val type: String,
    val attributes: JsonObject? = null,
)

@Serializable
data class MdManga(
    val id: String,
    val attributes: MdMangaAttributes,
    val relationships: List<MdRelationship> = emptyList(),
)

@Serializable
data class MdMangaAttributes(
    val title: JsonElement? = null,
    val altTitles: List<JsonElement> = emptyList(),
    val description: JsonElement? = null,
    val originalLanguage: String? = null,
    val status: String? = null,
    val year: Int? = null,
    val contentRating: String? = null,
    val tags: List<MdTag> = emptyList(),
    val lastChapter: String? = null,
    /** Enlaces a otras webs; "mal" es el número de la obra en MyAnimeList. */
    val links: JsonElement? = null,
)

@Serializable
data class MdTag(
    val id: String,
    val attributes: MdTagAttributes,
)

@Serializable
data class MdTagAttributes(
    val name: JsonElement? = null,
    val group: String? = null,
)

@Serializable
data class MdChapter(
    val id: String,
    val attributes: MdChapterAttributes,
    val relationships: List<MdRelationship> = emptyList(),
)

@Serializable
data class MdChapterAttributes(
    val volume: String? = null,
    val chapter: String? = null,
    val title: String? = null,
    val translatedLanguage: String? = null,
    val externalUrl: String? = null,
    val pages: Int = 0,
    val publishAt: String? = null,
    val readableAt: String? = null,
    val isUnavailable: Boolean = false,
)

@Serializable
data class MdAtHomeResponse(
    val baseUrl: String,
    val chapter: MdAtHomeChapter,
)

@Serializable
data class MdAtHomeChapter(
    val hash: String,
    val data: List<String> = emptyList(),
    val dataSaver: List<String> = emptyList(),
)
