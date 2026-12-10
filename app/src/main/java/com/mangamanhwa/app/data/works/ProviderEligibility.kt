package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.WorkFormat

/**
 * Lo que se sabe de una fuente candidata antes de comparar su cobertura (auditoría v1.0.62 P0 y
 * v1.0.74 §2). Todo es **de la propia fuente**, nunca heredado de la identidad de la obra:
 * - [format]: el formato que se deduce de lo que dice la fuente (sus etiquetas, el país de MangaDex,
 *   el tipo en MyAnimeList de su propio número o una corrección del usuario hecha en ella); null = no lo dice.
 * - [malId] y [malType]: su número de MyAnimeList (si lo da) y el tipo de esa entrada (manga, novel…).
 * - [ownTitle]: su propio título (null = aún no se sabe).
 * - [textChapters] / [storyChapters] / [storyLast]: lo contado de sus capítulos (null = sin contar).
 * - [userVerdict]: el usuario dijo que sí es (CONFIRMED) o que no es (INCOMPATIBLE) esta obra.
 */
data class CandidateFacts(
    val format: WorkFormat? = null,
    val malId: Int? = null,
    val linked: Boolean = false,
    val checking: Boolean = false,
    val ownTitle: String? = null,
    val malType: String? = null,
    val textChapters: Int = 0,
    val storyChapters: Int? = null,
    val storyLast: Double? = null,
    val active: Boolean = false,
    val userVerdict: MatchLevel? = null,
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
 * cuántos capítulos tiene: una novela con 211 capítulos no es fuente de su adaptación a manhwa, y ni el
 * título ni una vinculación antigua prueban que sea el cómic (auditoría v1.0.74 §2). Reglas, por orden:
 * 0. Lo que dijo el usuario en esta fuente («Sí es esta obra» / «No es esta obra») manda.
 * 1. Formato incompatible según la propia fuente o el tipo de su número de MyAnimeList (novela, novela
 *    ligera, cómic occidental): incompatible.
 * 2. Su propio título dice que es la novela («(Novela)», «Light Novel»…) y la obra no lo es: incompatible.
 * 3. Número de MyAnimeList distinto del de la obra: otra obra (incompatible).
 * 4. Solo tiene capítulos de novela (texto): incompatible. Catálogo mixto (texto e ilustrado): pendiente.
 * 5. Su propio número de MyAnimeList es el de la obra: confirmada.
 * 6. Muchos más capítulos que la fuente que se lee o que MyAnimeList ([reference]): pendiente de
 *    confirmar (puede ser la novela u otra versión), aunque esté vinculada.
 * 7. Otra edición (color, remasterizada): pendiente de confirmar.
 * 8. Sin vincular y con otro título: pendiente de confirmar.
 * 9. Formato sin comprobar en la propia fuente: pendiente de confirmar, aunque esté vinculada (salvo
 *    la fuente que se está leyendo, si nada dice lo contrario).
 * 10. Formato comprobado distinto del de la obra (p. ej. manga frente a manhwa): pendiente de confirmar.
 * 11. Si no: confirmada.
 * Lo que falta se queda «pendiente de confirmar», nunca «compatible».
 */
object ProviderEligibility {
    /** Cuántos capítulos de más se aceptan sin dudar: un 25 % y 5 más que la referencia. */
    fun tooMany(last: Double, reference: Double): Boolean = reference > 0 && last > reference * 1.25 + 5

    fun judge(
        title: String,
        exactTitle: Boolean,
        facts: CandidateFacts?,
        workTitle: String,
        workFormat: WorkFormat?,
        workMalId: Int?,
        reference: Double? = null,
    ): Eligibility {
        val f = facts ?: CandidateFacts()
        when (f.userVerdict) {
            MatchLevel.CONFIRMED -> return Eligibility(MatchLevel.CONFIRMED, "Confirmada por ti")
            MatchLevel.INCOMPATIBLE -> return Eligibility(MatchLevel.INCOMPATIBLE, "Marcada por ti como otra obra o versión")
            else -> Unit
        }
        if (WorkFormat.fromMalType(f.malType) == WorkFormat.INCOMPATIBLE) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Es una novela según MyAnimeList")
        }
        if (f.format == WorkFormat.INCOMPATIBLE) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Formato incompatible (novela o cómic occidental)")
        }
        val own = f.ownTitle ?: title
        if (Editions.isNovel(own) && !Editions.isNovel(workTitle)) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Es la novela, no la adaptación ilustrada")
        }
        if (workMalId != null && f.malId != null && f.malId != workMalId) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Otra obra según MyAnimeList")
        }
        if (f.textChapters > 0 && f.storyChapters == 0) {
            return Eligibility(MatchLevel.INCOMPATIBLE, "Sus capítulos son de la novela (texto)")
        }
        if (f.textChapters > 0) {
            return Eligibility(MatchLevel.UNCERTAIN, "Catálogo mixto (${f.textChapters} capítulos de novela, que no cuentan): pendiente de confirmar")
        }
        if (workMalId != null && f.malId == workMalId) return Eligibility(MatchLevel.CONFIRMED, "Mismo número de MyAnimeList")
        if (!f.active && f.storyLast != null && reference != null && tooMany(f.storyLast, reference)) {
            return Eligibility(
                MatchLevel.UNCERTAIN,
                "Tiene muchos más capítulos (${num(f.storyLast)}) que la referencia (${num(reference)}): puede ser la novela u otra versión, pendiente de confirmar",
            )
        }
        if (Editions.differ(own, workTitle)) {
            return Eligibility(MatchLevel.UNCERTAIN, "Otra edición (${Editions.of(own) ?: Editions.of(workTitle)}): pendiente de confirmar")
        }
        if (!exactTitle && !f.linked) return Eligibility(MatchLevel.UNCERTAIN, "Otro título: pendiente de confirmar que es la misma obra")
        val format = f.format
        if (format == null || !format.known) {
            if (f.active) return Eligibility(MatchLevel.CONFIRMED, "La fuente que estás leyendo")
            return Eligibility(
                MatchLevel.UNCERTAIN,
                when {
                    f.checking -> "Comprobando el formato…"
                    f.linked -> "Vinculada, pero la fuente no dice su formato: pendiente de confirmar"
                    else -> "Formato sin comprobar: pendiente de confirmar"
                },
            )
        }
        if (workFormat != null && workFormat.compatible && format != workFormat) {
            return Eligibility(MatchLevel.UNCERTAIN, "Formato distinto (${format.label}; la obra es ${workFormat.label}): pendiente de confirmar")
        }
        return Eligibility(
            MatchLevel.CONFIRMED,
            if (f.linked) "Fuente de esta obra con formato comprobado (${format.label})" else "Mismo título, formato (${format.label}) y edición",
        )
    }

    /**
     * La fuente [ref] juzgada con lo que dice ella misma y con lo último que se contó de sus capítulos
     * ([coverage]); [reference] es el último capítulo de la fuente que se lee.
     */
    fun withCoverage(facts: CandidateFacts?, state: CoverageState?): CandidateFacts {
        val f = facts ?: CandidateFacts()
        val c = (state as? CoverageState.Counted)?.coverage ?: return f
        return f.copy(textChapters = c.textChapters, storyChapters = c.narrative, storyLast = c.last)
    }

    private fun num(n: Double): String = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString()
}
