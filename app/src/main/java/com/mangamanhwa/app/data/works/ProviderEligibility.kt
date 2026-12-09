package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.WorkFormat

/**
 * Lo que se sabe de una fuente candidata antes de comparar su cobertura (auditoría v1.0.62, P0):
 * su formato comprobado (null = aún no se sabe), su número de MyAnimeList si la fuente lo da, si ya
 * es una referencia de esta obra y si se está comprobando ahora.
 */
data class CandidateFacts(
    val format: WorkFormat? = null,
    val malId: Int? = null,
    val linked: Boolean = false,
    val checking: Boolean = false,
)

/** Hasta qué punto una candidata es la misma obra (y la misma adaptación) que la que se lee. */
enum class MatchLevel {
    /** Misma obra con pruebas: ya vinculada, mismo número de MyAnimeList, o mismo título, formato y edición. */
    CONFIRMED,

    /** Puede serlo, pero falta alguna prueba: se muestra como «pendiente de confirmar» y no se recomienda. */
    UNCERTAIN,

    /** No sirve como fuente de esta obra: novela, cómic occidental, otra obra en MyAnimeList… */
    INCOMPATIBLE,
}

data class Eligibility(val level: MatchLevel, val reason: String) {
    val recommendable: Boolean get() = level == MatchLevel.CONFIRMED
    val usable: Boolean get() = level != MatchLevel.INCOMPATIBLE
}

/**
 * Decide si una candidata puede compararse y recomendarse como fuente de una obra. Va antes de mirar
 * cuántos capítulos tiene: una novela con 211 capítulos no es fuente de su adaptación a manhwa, y el
 * título por sí solo no prueba que sea la misma obra. Reglas, por orden:
 * 1. Formato incompatible comprobado (novela, novela ligera, web novel, cómic occidental): incompatible.
 * 2. El título dice que es la novela («(Novela)», «Light Novel»…) y la obra no lo es: incompatible.
 * 3. Número de MyAnimeList distinto del de la obra: otra obra (incompatible).
 * 4. Ya es una referencia de esta obra o tiene su mismo número de MyAnimeList: confirmada.
 * 5. Otra edición (color, remasterizada), otro título o formato sin comprobar: pendiente de confirmar.
 * 6. Formato comprobado distinto del de la obra (p. ej. manga frente a manhwa): pendiente de confirmar.
 * 7. Mismo título, formato compatible comprobado y misma edición: confirmada.
 */
object ProviderEligibility {
    fun judge(
        title: String,
        exactTitle: Boolean,
        facts: CandidateFacts?,
        workTitle: String,
        workFormat: WorkFormat?,
        workMalId: Int?,
    ): Eligibility {
        val f = facts ?: CandidateFacts()
        if (f.format == WorkFormat.INCOMPATIBLE) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Formato incompatible (novela o cómic occidental)")
        }
        if (Editions.isNovel(title) && !Editions.isNovel(workTitle)) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Es la novela, no la adaptación ilustrada")
        }
        if (workMalId != null && f.malId != null && f.malId != workMalId) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Otra obra según MyAnimeList")
        }
        if (f.linked) return Eligibility(MatchLevel.CONFIRMED, "Ya es una fuente de esta obra")
        if (workMalId != null && f.malId == workMalId) return Eligibility(MatchLevel.CONFIRMED, "Mismo número de MyAnimeList")
        if (Editions.differ(title, workTitle)) {
            return Eligibility(MatchLevel.UNCERTAIN, "Otra edición (${Editions.of(title) ?: Editions.of(workTitle)}): pendiente de confirmar")
        }
        if (!exactTitle) return Eligibility(MatchLevel.UNCERTAIN, "Otro título: pendiente de confirmar que es la misma obra")
        val format = f.format
        if (format == null || !format.known) {
            return Eligibility(
                MatchLevel.UNCERTAIN,
                if (f.checking) "Comprobando el formato…" else "Formato sin comprobar: pendiente de confirmar",
            )
        }
        if (workFormat != null && workFormat.compatible && format != workFormat) {
            return Eligibility(MatchLevel.UNCERTAIN, "Formato distinto (${format.label}; la obra es ${workFormat.label}): pendiente de confirmar")
        }
        return Eligibility(MatchLevel.CONFIRMED, "Mismo título, formato (${format.label}) y edición")
    }
}
