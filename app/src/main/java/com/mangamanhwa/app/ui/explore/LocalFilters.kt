package com.mangamanhwa.app.ui.explore

import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.PublicationStatus
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.data.remote.GenreNames
import com.mangamanhwa.app.data.FormatClassifier
import com.mangamanhwa.app.data.QualityFilters
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.accepts
import com.mangamanhwa.app.data.extensions.AdultRating

/**
 * Los filtros de Explorar aplicados en el móvil a cada obra, con lo que se sabe de ella. MangaDex ya
 * filtra en su servidor (tipo, estado, géneros y clasificación); las extensiones no, así que sus obras
 * se comprueban aquí una a una con los datos que da cada fuente ([ExtMeta]).
 */
object LocalFilters {
    /**
     * Si la obra se muestra. [meta]: lo comprobado de una obra de extensión (null = aún no se ha
     * comprobado: se muestra hasta que se compruebe, que es en cuanto aparece en pantalla).
     * [genreNames]: nombres en español de los géneros elegidos.
     */
    fun keep(
        manga: Manga,
        meta: ExtMeta?,
        kind: ComicKind,
        genreNames: List<String>,
        status: PublicationStatus,
        adultNow: Boolean,
        /** Formato ya resuelto (con las correcciones del usuario); null = el automático. */
        format: WorkFormat? = null,
        /** Modo estricto: con el botón +18 apagado, también se ocultan las obras sin clasificar. */
        strict: Boolean = false,
        quality: QualityFilters = QualityFilters(hideZeroChapters = false),
        /** Capítulos comprobados (null = sin comprobar o la consulta falló: no es "0"). */
        chapters: Int? = null,
        /** No tiene portada (ni la de la fuente ni otra de MangaDex) o no carga. */
        coverMissing: Boolean = false,
    ): Boolean {
        val resolved = format ?: autoFormat(manga, meta)
        // Solo manga, manhwa y manhua: los cómics occidentales y las novelas nunca (tampoco con +18).
        if (resolved == WorkFormat.INCOMPATIBLE) return false
        if (quality.hideUnknownFormat && resolved == WorkFormat.UNKNOWN) return false
        // Tipo (Manga/Manhwa/Manhua): las de formato desconocido no se quitan (lo explica el aviso).
        if (kind != ComicKind.ALL && resolved.compatible && !kind.accepts(resolved)) return false
        if (quality.hideZeroChapters && chapters == 0) return false
        if (quality.hideUnchecked && chapters == null) return false
        if (quality.hideNoCover && coverMissing) return false
        if (!ExtIds.isExt(manga.id)) return true
        // +18: las clasificadas como adultas con seguridad se ocultan; las desconocidas, solo en modo estricto.
        if (!adultNow) {
            val rating = meta?.rating ?: AdultRating.UNKNOWN
            if (rating == AdultRating.YES) return false
            if (strict && rating == AdultRating.UNKNOWN) return false
        }
        // El estado de publicación no lo dan las fuentes en sus listados: con ese filtro solo sale MangaDex.
        if (status != PublicationStatus.ANY && !sameStatus(manga.status, status)) return false
        if (genreNames.isNotEmpty() && meta != null) {
            // Sin géneros conocidos no se puede saber si encaja: no se muestra (lo explica el aviso).
            val keys = meta.genres.mapTo(HashSet(), ::key)
            if (keys.isEmpty()) return false
            if (!genreNames.all { name -> key(name) in keys || GenreNames.englishOf(name)?.let(::key) in keys }) return false
        }
        return true
    }

    /**
     * Formato automático: el de MangaDex por su idioma original (fiable); el de las obras de extensiones
     * por lo comprobado ([ExtMeta]) o, mientras tanto, por las etiquetas de la fuente.
     */
    fun autoFormat(manga: Manga, meta: ExtMeta?): WorkFormat = when {
        ExtIds.isExt(manga.id) -> meta?.format ?: FormatClassifier.classify(null, manga.genres)
        else -> WorkFormat.ofOrigin(manga.originalLanguage) ?: WorkFormat.UNKNOWN
    }

    private fun sameStatus(raw: String?, wanted: PublicationStatus): Boolean {
        val s = raw?.let(::key) ?: return false
        return when (wanted) {
            PublicationStatus.ONGOING -> s in setOf("ongoing", "enemision", "enpublicacion", "publicandose", "activo")
            PublicationStatus.COMPLETED -> s in setOf("completed", "completado", "finalizado", "terminado")
            PublicationStatus.HIATUS -> s in setOf("hiatus", "enpausa", "pausado")
            PublicationStatus.CANCELLED -> s in setOf("cancelled", "cancelado")
            PublicationStatus.ANY -> true
        }
    }

    private fun key(text: String) = normalizeTitle(text)

    /**
     * Aviso de lo que no se puede filtrar en las extensiones (null si no hace falta): se muestra al
     * mezclar todas las fuentes con filtros de MangaDex puestos.
     */
    fun note(hasExtensions: Boolean, kind: ComicKind, genres: Boolean, status: PublicationStatus): String? {
        if (!hasExtensions || (kind == ComicKind.ALL && !genres && status == PublicationStatus.ANY)) return null
        return buildList {
            if (kind != ComicKind.ALL || genres) {
                add("En tus extensiones, el tipo y los géneros se comprueban obra a obra con lo que indica cada fuente; las que no los indican no se filtran por tipo ni salen con géneros elegidos.")
            }
            if (status != PublicationStatus.ANY) {
                add("El estado de publicación solo lo indica MangaDex: con ese filtro, de tus extensiones solo salen las obras que dicen su estado.")
            }
        }.joinToString(" ")
    }
}
