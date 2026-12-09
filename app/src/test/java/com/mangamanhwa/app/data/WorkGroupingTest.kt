package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.works.ResultGroups
import com.mangamanhwa.app.data.works.WorkGrouper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa C.1 §6 y §11: una tarjeta por obra equivalente, sin juntar obras distintas por el título. */
class WorkGroupingTest {
    private fun m(
        id: String,
        title: String,
        alt: List<String> = emptyList(),
        origin: String? = null,
        authors: List<String> = emptyList(),
        malId: Int? = null,
    ) = Manga(id, title, null, "", null, null, origin, emptyList(), authors, altTitles = alt, malId = malId)

    private fun group(vararg items: Pair<Manga, String>, identity: Map<String, String> = emptyMap(), aliases: List<List<String>> = emptyList()) =
        WorkGrouper({ identity[it] }, aliases).also { g -> items.forEach { (manga, src) -> g.add(manga, src) } }.groups()

    @Test fun sameWorkInSeveralProvidersIsOneCardWithItsCount() {
        val groups = group(
            m("md1", "The Legend of the Northern Blade", origin = "ko", authors = listOf("Woo-Gak")) to "MangaDex",
            m("ext:1:/a", "The Legend of the Northern Blade", origin = "ko") to "Fuente A",
            m("ext:2:/b", "the legend of the northern blade!", origin = "ko") to "Fuente B",
        )
        assertEquals(1, groups.size)
        assertEquals(listOf("MangaDex", "Fuente A", "Fuente B"), groups.single().sources)
        // No se pierde ninguna entrada.
        assertEquals(3, groups.single().members.size)
        assertEquals("md1", groups.single().shown.id)
    }

    /** 86 y su spin-off no se juntan; las dos fichas del spin-off en distintas fuentes, sí. */
    @Test fun spinOffsStayApartFromTheMainWork() {
        val groups = group(
            m("md86", "86 -Eighty Six-", alt = listOf("86"), origin = "ja") to "MangaDex",
            m("ext:1:/86", "86") to "Fuente A",
            m("ext:1:/ohs", "86: Operation High School", origin = "ja") to "Fuente A",
            m("ext:2:/ohs", "86 Operation High School", origin = "ja") to "Fuente B",
        )
        val ohs = groups.single { it.members.any { m -> m.manga.id == "ext:1:/ohs" } }
        assertEquals(setOf("ext:1:/ohs", "ext:2:/ohs"), ohs.members.map { it.manga.id }.toSet())
        assertTrue(groups.none { g -> g.members.any { it.manga.id == "md86" } && g.members.any { it.manga.id.endsWith("ohs") } })
        // «86» es un título corto: sin otra prueba, la entrada de la Fuente A queda aparte (no se adivina).
        assertEquals(3, groups.size)
    }

    @Test fun shortTitlesNeedMoreEvidence() {
        // Dos obras distintas pueden llamarse «The Horizon»: sin autores ni identificadores, quedan separadas.
        assertEquals(2, group(m("ext:1:/h", "The Horizon") to "A", m("ext:2:/h", "The Horizon") to "B").size)
        // Con un autor en común, es la misma.
        assertEquals(
            1,
            group(m("ext:1:/h", "The Horizon", authors = listOf("Jung Ji-Hoon")) to "A", m("ext:2:/h", "The Horizon", authors = listOf("Ji-Hoon Jung")) to "B").size,
        )
        // Con autores distintos, son obras distintas.
        assertEquals(2, group(m("ext:1:/h", "The Horizon", authors = listOf("Uno")) to "A", m("ext:2:/h", "The Horizon", authors = listOf("Otro")) to "B").size)
    }

    @Test fun contradictionsKeepWorksApart() {
        // Mismo título largo pero distinto país de origen.
        assertEquals(2, group(m("a", "I Killed the Main Player", origin = "ko") to "A", m("b", "I Killed the Main Player", origin = "ja") to "B").size)
        // Distintos números de MyAnimeList.
        assertEquals(2, group(m("a", "Latna Saga Survival of a Sword King", malId = 1) to "A", m("b", "Latna Saga Survival of a Sword King", malId = 2) to "B").size)
        // Ya vinculadas a obras distintas de Shiori: se respetan.
        assertEquals(2, group(m("a", "The Novel's Extra Remake") to "A", m("b", "The Novel's Extra Remake") to "B", identity = mapOf("a" to "w:1", "b" to "w:2")).size)
    }

    @Test fun reliableIdsGroupEvenWithDifferentTitles() {
        // El mismo número de MyAnimeList (en español y en inglés).
        assertEquals(1, group(m("a", "Campo de Batalla Superhumano", malId = 9) to "A", m("b", "Superhuman Battlefield", malId = 9) to "B").size)
        // La misma obra de Shiori (vinculada antes por el usuario).
        assertEquals(1, group(m("a", "Houseki no Kuni") to "A", m("b", "Land of the Lustrous") to "B", identity = mapOf("a" to "w:1", "b" to "w:1")).size)
    }

    /** Los títulos de MangaDex en varios idiomas sirven de puente entre fuentes en español y en inglés. */
    @Test fun mangaDexAliasesBridgeLanguages() {
        val aliases = listOf(listOf("Land of the Lustrous", "Houseki no Kuni", "La tierra de las gemas"))
        val groups = group(m("ext:1:/a", "La tierra de las gemas", origin = "ja") to "A", m("ext:2:/b", "Land of the Lustrous", origin = "ja") to "B", aliases = aliases)
        assertEquals(1, groups.size)
    }

    @Test fun resultGroupsRememberTheOtherProviders() {
        val groups = group(
            m("ext:1:/x", "Una obra con nombre largo", origin = "ko") to "A",
            m("ext:2:/y", "Una obra con nombre largo", origin = "ko") to "B",
        )
        ResultGroups.remember(groups)
        assertEquals(listOf("ext:2:/y"), ResultGroups.othersOf("ext:1:/x").map { it.manga.id })
        assertEquals(listOf("B"), ResultGroups.othersOf("ext:1:/x").map { it.source })
    }

    @Test fun distinctiveTitles() {
        assertTrue(WorkGrouper.distinctive("solo leveling ragnarok"))
        assertTrue(!WorkGrouper.distinctive("86"))
        assertTrue(!WorkGrouper.distinctive("the horizon"))
        assertTrue(!WorkGrouper.distinctive("berserkberserk"))
    }

    /** §11: las mismas consultas en la búsqueda de una obra y en la masiva; los títulos numéricos valen. */
    @Test fun titleQueryPlanCoversTheRegressionCases() {
        val plan = com.mangamanhwa.app.data.works.TitleQueries::plan
        assertEquals(listOf("86"), plan(listOf("86"), 3, 2))
        // «86 -Eighty Six-» y «86 Eighty Six» son la misma consulta (sin signos): se pide una vez.
        assertEquals(listOf("86", "86 -Eighty Six-"), plan(listOf("86", "86 -Eighty Six-"), 3, 2))
        assertEquals(listOf("The Novel's Extra", "The Novels Extra"), plan(listOf("The Novel's Extra"), 3, 2))
        assertEquals(listOf("Latna Saga (Survival of a Sword King)", "Latna Saga"), plan(listOf("Latna Saga (Survival of a Sword King)"), 2, 2))
        // En español primero (lo que dan las webs en español), luego el internacional; sin repetir.
        assertEquals(
            listOf("Campo de Batalla Superhumano", "Superhuman Battlefield", "I Killed the Main Player"),
            plan(listOf("Campo de Batalla Superhumano", "campo de batalla superhumano!", "Superhuman Battlefield", "I Killed the Main Player"), 3, 2),
        )
        assertEquals(listOf("The Legend of the Northern Blade", "Land of the Lustrous", "Houseki no Kuni"),
            plan(listOf("The Legend of the Northern Blade", "Land of the Lustrous", "Houseki no Kuni", "The Horizon"), 3, 1))
    }

    /** §13: la corrección manual de formato de cualquier fuente del grupo vale para su tarjeta. */
    @Test fun manualFormatOfAnyMemberWins() {
        val manual = mapOf("ext:2:/b" to WorkFormat.MANHUA)
        assertEquals(WorkFormat.MANHUA, com.mangamanhwa.app.data.FormatStore.resolveAny(listOf("ext:1:/a", "ext:2:/b"), WorkFormat.MANHWA, manual, emptyMap()))
        // La guardada en la identidad como manual también; la automática solo si no hay nada mejor.
        val saved = mapOf("ext:2:/b" to (WorkFormat.MANGA to true))
        assertEquals(WorkFormat.MANGA, com.mangamanhwa.app.data.FormatStore.resolveAny(listOf("ext:1:/a", "ext:2:/b"), WorkFormat.MANHWA, emptyMap(), saved))
        assertEquals(WorkFormat.MANHWA, com.mangamanhwa.app.data.FormatStore.resolveAny(listOf("ext:1:/a"), WorkFormat.MANHWA, emptyMap(), emptyMap()))
    }

    /** Auditoría v1.0.62 §6: un título largo igual no basta; la novela, las ediciones, los remakes y los spin-offs van aparte. */
    @Test fun longTitleAloneIsNotEnough() {
        // Sin país, autores, año ni formato: aunque el título sea largo, quedan separadas (con la duda, no se junta).
        assertEquals(2, group(m("ext:1:/a", "The Legend of the Northern Blade") to "A", m("ext:2:/b", "The Legend of the Northern Blade") to "B").size)
        // El mismo año lo corrobora.
        val y = { id: String -> Manga(id, "The Legend of the Northern Blade", null, "", null, 2019, null, emptyList(), emptyList()) }
        assertEquals(1, group(y("ext:1:/a") to "A", y("ext:2:/b") to "B").size)
        // El mismo formato comprobado lo corrobora; formatos distintos las separan.
        val f1 = WorkGrouper(formatOf = { WorkFormat.MANHWA })
        f1.add(m("ext:1:/a", "The Legend of the Northern Blade"), "A"); f1.add(m("ext:2:/b", "The Legend of the Northern Blade"), "B")
        assertEquals(1, f1.groups().size)
        val f2 = WorkGrouper(formatOf = { if (it == "ext:1:/a") WorkFormat.MANHWA else WorkFormat.MANGA })
        f2.add(m("ext:1:/a", "The Legend of the Northern Blade", origin = "ko"), "A"); f2.add(m("ext:2:/b", "The Legend of the Northern Blade", origin = "ko"), "B")
        assertEquals(2, f2.groups().size)
    }

    @Test fun novelsEditionsRemakesAndSpinOffsStayApart() {
        fun pair(a: String, b: String) = group(m("ext:1:/a", a, origin = "ko", authors = listOf("Autor")) to "A", m("ext:2:/b", b, origin = "ko", authors = listOf("Autor")) to "B").size
        assertEquals(2, pair("El mejor de la academia", "El mejor de la academia (Novela)"))
        assertEquals(2, pair("Solo Leveling", "Solo Leveling [Full Color]"))
        assertEquals(2, pair("The Novel's Extra", "The Novel's Extra (Remake)"))
        assertEquals(2, pair("Omniscient Reader", "Omniscient Reader: Side Story"))
        assertEquals(1, pair("Solo Leveling", "Solo Leveling"))
    }

    @Test fun groupCardShowsBestCheckedCoverage() {
        fun counted(last: Int) = com.mangamanhwa.app.data.works.CoverageState.Counted(
            com.mangamanhwa.app.data.works.Coverage.of((1..last).map { Chapter("c$it", "s", "$it", null, null, "es", listOf("g"), 0, null) }), 0L,
        )
        val note = { s: List<com.mangamanhwa.app.data.works.CoverageState?> -> com.mangamanhwa.app.data.works.groupCoverageNote(s) }
        assertEquals("hasta 120", note(listOf(counted(80), counted(120))))
        assertEquals("hasta 120 · incompleta", note(listOf(counted(120), null)))
        assertEquals("hasta 120 · incompleta", note(listOf(counted(120), com.mangamanhwa.app.data.works.CoverageState.TimedOut(0L))))
        assertEquals(null, note(listOf(null, null)))
    }
}
