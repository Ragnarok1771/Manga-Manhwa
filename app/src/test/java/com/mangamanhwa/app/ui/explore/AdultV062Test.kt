package com.mangamanhwa.app.ui.explore

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.AdultFilter
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.PublicationStatus
import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMeta
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Auditoría v1.0.62 §11: «Adulto», «+18» o «+19» por sí solos no hacen +18 una obra violenta o de temas
 * duros (Berserk, Vagabond); las etiquetas explícitas sí; los tres modos dan conjuntos coherentes; y el
 * selector queda a la altura de los demás filtros.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class AdultV062Test {
    @get:Rule val rule = createComposeRule()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    // Etiquetas como las ponen algunas fuentes en español (sin consultar ninguna: casos representativos).
    private val berserkLike = listOf("Acción", "Aventura", "Drama", "Fantasía", "Gore", "Seinen", "Adulto")
    private val vagabondLike = listOf("Acción", "Artes Marciales", "Histórico", "Seinen", "+18")
    private val explicit = listOf("Romance", "Hentai")
    private val genericSexual = listOf("Romance", "Sexo", "Adulto")

    /** Auditoría v1.0.74 §5: ecchi o desnudos con «Adulto» no prueban contenido sexual explícito. */
    private val ecchiAdult = listOf("Romance", "Ecchi", "Adulto")
    private val genericAlone = listOf("+19")

    @Test fun genericLabelsNeedContextOrMangaDex() {
        // Violencia o temas duros con «Adulto»/«+18»: sin clasificar (se pregunta a MangaDex).
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, berserkLike))
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, vagabondLike))
        assertTrue(AdultRating.onlyGeneric(berserkLike))
        // MangaDex manda sobre una etiqueta genérica.
        assertEquals(AdultRating.NO, AdultRating.of("suggestive", berserkLike))
        assertEquals(AdultRating.NO, AdultRating.of("safe", vagabondLike))
        assertEquals(AdultRating.YES, AdultRating.of("erotica", berserkLike))
        // Explícitas: +18 siempre, diga lo que diga MangaDex.
        assertEquals(AdultRating.YES, AdultRating.of(null, explicit))
        assertEquals(AdultRating.YES, AdultRating.of("safe", explicit))
        assertFalse(AdultRating.onlyGeneric(explicit))
        // Genérica con indicios sexuales, o sin ningún contexto: +18 por prudencia (salvo MangaDex).
        assertEquals(AdultRating.YES, AdultRating.of(null, genericSexual))
        assertEquals(AdultRating.YES, AdultRating.of(null, genericAlone))
        assertEquals(AdultRating.NO, AdultRating.of("suggestive", genericSexual))
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, ecchiAdult))
        // Advertencias que no son etiquetas de adultos: nada.
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, listOf("Gore", "Violencia sexual", "Psicológico")))
        assertEquals(AdultRating.NO, AdultRating.of("safe", listOf("Gore")))
    }

    private fun ext(id: String) = Manga("ext:7:/$id", id, null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
    private fun meta(genres: List<String>, md: String?) =
        ExtMeta(false, "ja", genres, null, AdultRating.of(md, genres), mdOrigin = "ja", mdChecked = true)

    private fun keep(m: Manga, meta: ExtMeta, filter: AdultFilter, strict: Boolean = false) = LocalFilters.keep(
        m, meta, ComicKind.ALL, emptyList(), PublicationStatus.ANY,
        adultNow = filter != AdultFilter.EXCLUDE, strict = strict, onlyAdult = filter == AdultFilter.ONLY,
    )

    @Test fun theThreeModesGiveCoherentSets() {
        val works = mapOf(
            "berserk-md" to meta(berserkLike, "suggestive"),
            "berserk-sin-md" to meta(berserkLike, null),
            "vagabond" to meta(vagabondLike, "safe"),
            "hentai" to meta(explicit, null),
            "sexo-adulto" to meta(genericSexual, null),
            "normal" to meta(listOf("Acción"), "safe"),
        )
        fun shown(filter: AdultFilter, strict: Boolean = false) =
            works.filter { (id, m) -> keep(ext(id), m, filter, strict) }.keys
        val all = shown(AdultFilter.ALL)
        val exclude = shown(AdultFilter.EXCLUDE)
        val only = shown(AdultFilter.ONLY)
        assertEquals(works.keys, all)
        // Excluir +18 y Solo +18 se reparten todas, sin repetir ninguna.
        assertEquals(all, exclude + only)
        assertTrue((exclude intersect only).isEmpty())
        assertEquals(setOf("hentai", "sexo-adulto"), only)
        assertTrue("berserk-md" in exclude && "vagabond" in exclude && "berserk-sin-md" in exclude)
        // El modo estricto oculta además las no clasificadas (Berserk sin MangaDex), nunca las clasificadas.
        assertEquals(setOf("berserk-md", "vagabond", "normal"), shown(AdultFilter.EXCLUDE, strict = true))
    }

    @Test fun selectorIsAlignedWithTheOtherFilters() {
        rule.setContent {
            MaterialTheme {
                Surface {
                    // Como la fila de Explorar, pero alineada arriba: el selector debe centrarse por sí mismo.
                    LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { AdultFilterSelector(AdultFilter.EXCLUDE, onSelect = {}) }
                        item { FilterChip(selected = false, onClick = {}, label = { Text("Todas las fuentes") }, modifier = Modifier.testTag("chip")) }
                    }
                }
            }
        }
        val selector = rule.onNodeWithTag(ADULT_SELECTOR_TAG).getBoundsInRoot()
        val chip = rule.onNodeWithTag("chip").getBoundsInRoot()
        val selectorCenter = (selector.top + selector.bottom) / 2
        val chipCenter = (chip.top + chip.bottom) / 2
        assertEquals(chipCenter.value, selectorCenter.value, 0.5f)
        assertEquals(32f, (selector.bottom - selector.top).value, 0.5f)
        outDir?.let { dir ->
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(dir, "cc8_selector_18_alineado.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
