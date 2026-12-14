package com.mangamanhwa.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Servidor simulado para las capturas públicas (README y tutoriales): responde como la API de MangaDex
 * con obras **inventadas** (títulos, autores, grupos, portadas y páginas dibujadas aquí mismo) y como un
 * repositorio de extensiones de ejemplo. Nada sale a la red: lo demás responde 404.
 */
class DemoServer(private val today: LocalDate = LocalDate.now(ZoneId.systemDefault())) : Interceptor {

    class Work(
        val index: Int,
        val title: String,
        val lang: String,
        val tags: List<String>,
        val description: String,
        val author: String,
        /** Colores de la portada y de las páginas. */
        val colors: Pair<Int, Int>,
        val chapters: Int,
        /** Días desde la última publicación (fija el día de la semana en el Calendario). */
        val lastDaysAgo: Int,
        val year: Int,
        val status: String = "ongoing",
    ) {
        val id: String = uuid("obra-$index")
        fun chapterId(n: Int) = uuid("obra-$index-cap-$n")
    }

    val works = listOf(
        Work(0, "La Biblioteca de los Mil Inviernos", "ko", listOf("Fantasy", "Adventure", "Mystery"),
            "Una aprendiz de archivista descubre que cada libro de la biblioteca guarda un invierno entero. Para salvar su ciudad tendrá que leerlos todos antes del deshielo.",
            "Estudio Nevada", 0xFF3A6EA5.toInt() to 0xFF0E1A33.toInt(), 24, 0, 2022),
        Work(1, "Espadas de Ceniza", "ko", listOf("Action", "Fantasy", "Drama"),
            "El último aprendiz de una escuela de esgrima destruida busca a quienes la quemaron, con una espada que solo corta cuando dice la verdad.",
            "Taller Brasa", 0xFFE0603A.toInt() to 0xFF2A0F14.toInt(), 30, 2, 2021),
        Work(2, "Café a Medianoche", "ja", listOf("Romance", "Slice of Life", "Comedy"),
            "Un café que solo abre de doce a cuatro, una camarera que no recuerda su pasado y clientes que llegan con historias que no caben de día.",
            "Mika Sorano", 0xFFB05A8C.toInt() to 0xFF2B1530.toInt(), 18, 5, 2023),
        Work(3, "El Último Guardián del Faro", "ja", listOf("Adventure", "Mystery", "Drama"),
            "En una isla donde los barcos ya no llegan, un niño mantiene encendido el faro esperando una carta que su abuelo prometió enviar.",
            "Kaito Mareda", 0xFF2F8F9D.toInt() to 0xFF0B2228.toInt(), 22, 3, 2020),
        Work(4, "Ruta de las Estrellas", "zh", listOf("Fantasy", "Adventure", "Action"),
            "Una caravana cruza el desierto guiándose por constelaciones que cambian cada noche. Su cartógrafa es la única que sabe leerlas.",
            "Estudio Lianhua", 0xFFE3B341.toInt() to 0xFF3A1E0C.toInt(), 40, 1, 2019),
        Work(5, "Academia Kirin", "ko", listOf("School Life", "Comedy", "Supernatural"),
            "En la academia donde se forman los guardianes de los espíritus, el peor alumno de la clase tiene como compañero a un kirin muy perezoso.",
            "Estudio Saebyeok", 0xFF7A5CC8.toInt() to 0xFF1C1238.toInt(), 26, 4, 2022),
        Work(6, "Jardín de Tinta", "ja", listOf("Slice of Life", "Drama", "Romance"),
            "Una calígrafa se muda a un pueblo de montaña y abre un taller en un invernadero abandonado.",
            "Yui Kanade", 0xFF4F9A5E.toInt() to 0xFF10241A.toInt(), 15, 6, 2024),
        Work(7, "Cazadores del Alba", "ko", listOf("Action", "Supernatural", "Mystery"),
            "Cuando cae la noche aparecen puertas a otros mundos. Un equipo de cazadores novatos tiene hasta el amanecer para cerrarlas.",
            "Taller Dong", 0xFFD9475B.toInt() to 0xFF1E0B12.toInt(), 35, 0, 2021),
        Work(8, "El Gato que Leía Mapas", "ja", listOf("Comedy", "Adventure", "Slice of Life"),
            "Un gato callejero que entiende los mapas guía a una repartidora perdida por los callejones de una ciudad que cambia de forma.",
            "Nao Hoshino", 0xFFE88A3A.toInt() to 0xFF2C1608.toInt(), 12, 2, 2024),
        Work(9, "Crónicas del Dragón de Jade", "zh", listOf("Fantasy", "Action", "Historical"),
            "Una médica de la corte descubre que el emperador lleva cien años dormido y que el dragón de jade del palacio respira.",
            "Estudio Yuyan", 0xFF2E9E7E.toInt() to 0xFF0A1F1A.toInt(), 48, 3, 2018),
        Work(10, "Puerto Lumen", "ko", listOf("Sci-Fi", "Drama", "Mystery"),
            "En una ciudad portuaria iluminada por medusas mecánicas, una mecánica repara recuerdos ajenos.",
            "Estudio Haneul", 0xFF3C8CE0.toInt() to 0xFF0A1630.toInt(), 20, 5, 2023),
        Work(11, "Cartas al Mar", "ja", listOf("Romance", "Drama", "Slice of Life"),
            "Dos desconocidos se escriben a través de botellas que el mar lleva de una costa a otra.",
            "Rin Asakura", 0xFF5FA8D3.toInt() to 0xFF13263A.toInt(), 10, 6, 2025, status = "completed"),
    )

    private val byId = works.associateBy { it.id }
    private val chapterIndex = HashMap<String, Pair<Work, Int>>().apply {
        works.forEach { w -> (1..w.chapters).forEach { n -> put(w.chapterId(n), w to n) } }
    }
    private val tagIds = (works.flatMap { it.tags } + listOf("Isekai", "Horror", "Sports")).distinct()
        .associateWith { uuid("tag-$it") }
    private val images = ConcurrentHashMap<String, ByteArray>()

    /** Peticiones que nadie atiende (para ver si falta algo). */
    val unknown = java.util.Collections.synchronizedList(mutableListOf<String>())

    /** Fecha (mediodía UTC) del capítulo [n] de [w]: semanal, el último hace [Work.lastDaysAgo] días. */
    fun releaseOf(w: Work, n: Int): LocalDate = today.minusDays(w.lastDaysAgo.toLong() + 7L * (w.chapters - n))

    private fun iso(date: LocalDate) = date.atTime(12, 0).atOffset(java.time.ZoneOffset.UTC)
        .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val path = url.encodedPath
        fun json(body: String, code: Int = 200) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message(if (code == 200) "OK" else "Not Found").body(body.toResponseBody("application/json".toMediaType())).build()
        fun png(bytes: ByteArray) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(bytes.toResponseBody("image/png".toMediaType())).build()
        val segments = url.pathSegments
        return when (url.host) {
            "api.mangadex.org" -> when {
                path == "/manga" -> json(mangaList(url))
                path == "/manga/tag" -> json(tags())
                segments.size == 2 && segments[0] == "manga" -> byId[segments[1]]?.let { json(entity(it)) } ?: json("{}", 404)
                segments.size == 3 && segments[2] == "feed" -> byId[segments[1]]?.let { json(feed(it, url)) } ?: json("{}", 404)
                segments.size == 3 && segments[2] == "aggregate" -> byId[segments[1]]?.let { json(aggregate(it)) } ?: json("{}", 404)
                path == "/chapter" -> json(recent(url))
                path == "/statistics/manga" -> json("""{"result":"ok","statistics":{}}""")
                segments.size == 3 && segments[0] == "at-home" -> chapterIndex[segments[2]]?.let { json(atHome(segments[2])) } ?: json("{}", 404)
                else -> { unknown += url.toString(); json("{}", 404) }
            }
            "uploads.mangadex.org" -> byId[segments.getOrNull(1)]?.let { w -> png(images.getOrPut("cover-${w.id}") { cover(w) }) }
                ?: json("{}", 404)
            PAGES_HOST -> {
                val chapter = chapterIndex[segments.getOrNull(1)]
                val page = segments.getOrNull(2)?.substringBefore('.')?.toIntOrNull()
                if (chapter == null || page == null) json("{}", 404)
                else png(images.getOrPut("${segments[1]}-$page") { page(chapter.first, chapter.second, page) })
            }
            REPO_HOST -> when {
                path.endsWith("/repo.json") -> json("""{"meta":{"name":"Repositorio de ejemplo","signingKeyFingerprint":"00:11:22:33"}}""")
                path.endsWith("/index.min.json") -> json(repoIndex())
                else -> json("{}", 404)
            }
            else -> { unknown += url.toString(); json("{}", 404) }
        }
    }

    // ---------- Respuestas como las de MangaDex ----------

    private fun mangaJson(w: Work): JsonObject = buildJsonObject {
        put("id", w.id)
        put("type", "manga")
        putJsonObject("attributes") {
            putJsonObject("title") { put("en", w.title) }
            putJsonArray("altTitles") { addJsonObject { put("es-la", w.title) } }
            putJsonObject("description") { put("es-la", w.description) }
            put("originalLanguage", w.lang)
            put("status", w.status)
            put("year", w.year)
            put("contentRating", "safe")
            putJsonArray("tags") {
                w.tags.forEach { t ->
                    addJsonObject {
                        put("id", tagIds.getValue(t))
                        putJsonObject("attributes") { putJsonObject("name") { put("en", t) }; put("group", "genre") }
                    }
                }
            }
            putJsonObject("links") {}
        }
        putJsonArray("relationships") {
            addJsonObject {
                put("id", uuid("portada-${w.index}")); put("type", "cover_art")
                putJsonObject("attributes") { put("fileName", "portada-${w.index}.png") }
            }
            addJsonObject {
                put("id", uuid("autor-${w.index}")); put("type", "author")
                putJsonObject("attributes") { put("name", w.author) }
            }
        }
    }

    private fun list(items: List<JsonObject>, offset: Int, limit: Int) = buildJsonObject {
        put("result", "ok")
        put("data", JsonArray(items.drop(offset).take(limit)))
        put("limit", limit)
        put("offset", offset)
        put("total", items.size)
    }.toString()

    private fun mangaList(url: okhttp3.HttpUrl): String {
        val ids = url.queryParameterValues("ids[]").filterNotNull()
        val title = url.queryParameter("title")?.lowercase()
        val langs = url.queryParameterValues("originalLanguage[]").filterNotNull()
        val tagFilter = url.queryParameterValues("includedTags[]").filterNotNull()
        val any = url.queryParameter("includedTagsMode") == "OR"
        val status = url.queryParameterValues("status[]").filterNotNull()
        var result = works
        if (ids.isNotEmpty()) result = result.filter { it.id in ids }
        if (!title.isNullOrBlank()) result = result.filter { w -> title.split(' ').all { it in w.title.lowercase() } }
        if (langs.isNotEmpty()) result = result.filter { it.lang in langs }
        if (status.isNotEmpty()) result = result.filter { it.status in status }
        if (tagFilter.isNotEmpty()) result = result.filter { w ->
            val own = w.tags.map { tagIds.getValue(it) }
            if (any) tagFilter.any { it in own } else tagFilter.all { it in own }
        }
        // Orden estable que no coincide con el de la biblioteca (para que Explorar se vea distinto).
        if (url.queryParameter("order[rating]") != null) result = result.sortedBy { (it.index * 7) % 12 }
        val limit = url.queryParameter("limit")?.toIntOrNull() ?: 30
        val offset = url.queryParameter("offset")?.toIntOrNull() ?: 0
        return list(result.map(::mangaJson), offset, limit)
    }

    private fun entity(w: Work) = buildJsonObject { put("result", "ok"); put("data", mangaJson(w)) }.toString()

    private fun chapterJson(w: Work, n: Int, withManga: Boolean): JsonObject = buildJsonObject {
        put("id", w.chapterId(n))
        put("type", "chapter")
        putJsonObject("attributes") {
            put("chapter", n.toString())
            put("title", CHAPTER_TITLES[(n + w.index) % CHAPTER_TITLES.size])
            put("translatedLanguage", "es-la")
            put("pages", PAGES)
            val date = iso(releaseOf(w, n))
            put("publishAt", date)
            put("readableAt", date)
            put("isUnavailable", false)
        }
        putJsonArray("relationships") {
            if (withManga) addJsonObject { put("id", w.id); put("type", "manga") }
            addJsonObject {
                put("id", uuid("grupo-${w.index % 3}")); put("type", "scanlation_group")
                putJsonObject("attributes") { put("name", GROUPS[w.index % GROUPS.size]) }
            }
        }
    }

    private fun feed(w: Work, url: okhttp3.HttpUrl): String {
        val byDate = url.queryParameter("order[readableAt]") != null
        val chapters = (1..w.chapters).reversed().map { chapterJson(w, it, withManga = false) }
        val limit = url.queryParameter("limit")?.toIntOrNull() ?: 100
        val offset = url.queryParameter("offset")?.toIntOrNull() ?: 0
        return list(if (byDate) chapters else chapters, offset, limit)
    }

    private fun aggregate(w: Work) = buildJsonObject {
        put("result", "ok")
        putJsonObject("volumes") {
            putJsonObject("none") {
                put("volume", "none")
                put("count", w.chapters)
                putJsonObject("chapters") {
                    (1..w.chapters).forEach { n -> putJsonObject("$n") { put("chapter", "$n"); put("id", w.chapterId(n)); put("count", 1) } }
                }
            }
        }
    }.toString()

    private fun recent(url: okhttp3.HttpUrl): String {
        val all = works.flatMap { w -> (1..w.chapters).map { n -> w to n } }
            .sortedWith(compareByDescending<Pair<Work, Int>> { releaseOf(it.first, it.second) }.thenBy { it.first.index })
            .map { chapterJson(it.first, it.second, withManga = true) }
        val limit = url.queryParameter("limit")?.toIntOrNull() ?: 100
        val offset = url.queryParameter("offset")?.toIntOrNull() ?: 0
        return list(all, offset, limit)
    }

    private fun atHome(chapterId: String) = buildJsonObject {
        put("result", "ok")
        put("baseUrl", "https://$PAGES_HOST")
        putJsonObject("chapter") {
            put("hash", chapterId)
            put("data", buildJsonArray { (1..PAGES).forEach { add("$it.png") } })
            put("dataSaver", buildJsonArray { (1..PAGES).forEach { add("$it.png") } })
        }
    }.toString()

    private fun tags() = buildJsonObject {
        put("result", "ok")
        put("data", JsonArray(tagIds.map { (name, id) ->
            buildJsonObject {
                put("id", id); put("type", "tag")
                putJsonObject("attributes") { putJsonObject("name") { put("en", name) }; put("group", "genre") }
            }
        }))
        put("limit", 100); put("offset", 0); put("total", tagIds.size)
    }.toString()

    private fun repoIndex(): String {
        fun ext(name: String, pkg: String, lang: String) =
            """{"name":"Tachiyomi: $name","pkg":"eu.kanade.tachiyomi.extension.$lang.$pkg","apk":"$pkg.apk","code":4,"version":"1.4.4","nsfw":0,""" +
                """"sources":[{"id":"${pkg.hashCode()}","name":"$name","lang":"$lang","baseUrl":"https://$pkg.ejemplo.test"}]}"""
        return "[" + listOf(
            ext("Fuente Aurora", "aurora", "es"),
            ext("Biblioteca Nube", "nube", "es"),
            ext("Lectura Brisa", "brisa", "es"),
            ext("Archivo Cometa", "cometa", "es"),
        ).joinToString(",") + "]"
    }

    // ---------- Imágenes dibujadas ----------

    /**
     * Dibuja las portadas en el hilo de la prueba: los gráficos nativos de Robolectric deben arrancar en
     * él (si lo hacen en un hilo de OkHttp el proceso aborta).
     */
    fun warmUp(chapters: List<Pair<Int, Int>>) {
        works.forEach { w -> images.getOrPut("cover-${w.id}") { cover(w) } }
        chapters.forEach { (i, n) ->
            val w = works[i]
            (1..PAGES).forEach { p -> images.getOrPut("${w.chapterId(n)}-$p") { page(w, n, p) } }
        }
    }

    private fun cover(w: Work): ByteArray {
        val width = 512; val height = 728
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), w.colors.first, w.colors.second, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        // Astro, montañas y una figura: cada obra con su composición.
        val random = java.util.Random(w.index * 31L + 7)
        paint.color = withAlpha(Color.WHITE, 70)
        c.drawCircle(120f + random.nextInt(280), 150f + random.nextInt(120), 70f + random.nextInt(40), paint)
        repeat(30) {
            paint.color = withAlpha(Color.WHITE, 60 + random.nextInt(120))
            c.drawCircle(random.nextInt(width).toFloat(), random.nextInt(height / 2).toFloat(), 1.5f + random.nextFloat() * 2, paint)
        }
        for (layer in 0..2) {
            val path = Path()
            val base = height * (0.55f + layer * 0.1f)
            path.moveTo(0f, height.toFloat())
            path.lineTo(0f, base)
            var x = 0f
            while (x < width) {
                x += 60f + random.nextInt(90)
                path.lineTo(x, base - 40 - random.nextInt(110 - layer * 25))
            }
            path.lineTo(width.toFloat(), height.toFloat())
            path.close()
            paint.color = blend(w.colors.second, Color.BLACK, 0.15f + layer * 0.25f)
            c.drawPath(path, paint)
        }
        // Silueta del protagonista.
        paint.color = blend(w.colors.second, Color.BLACK, 0.7f)
        val cx = 160f + random.nextInt(200)
        c.drawCircle(cx, height * 0.56f, 26f, paint)
        c.drawRoundRect(RectF(cx - 34, height * 0.56f + 22, cx + 34, height * 0.56f + 170), 26f, 26f, paint)
        // Sin título dibujado: la app ya lo muestra sobre la portada y quedaría repetido.
        return bmp.toPng()
    }

    private fun page(w: Work, chapter: Int, page: Int): ByteArray {
        val width = 720; val height = 1100
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(Color.WHITE)
        val random = java.util.Random(w.index * 1000L + chapter * 50 + page)
        // Dos viñetas por página, con margen blanco como en un webtoon.
        val panels = listOf(RectF(24f, 24f, width - 24f, 560f), RectF(24f, 590f, width - 24f, height - 24f))
        panels.forEachIndexed { i, r ->
            val top = blend(w.colors.first, Color.WHITE, 0.25f + 0.1f * i)
            paint.shader = LinearGradient(0f, r.top, 0f, r.bottom, top, w.colors.second, Shader.TileMode.CLAMP)
            c.drawRect(r, paint)
            paint.shader = null
            // Horizonte y una figura.
            paint.color = blend(w.colors.second, Color.BLACK, 0.35f)
            val path = Path().apply {
                moveTo(r.left, r.bottom); lineTo(r.left, r.bottom - 120 - random.nextInt(80))
                var x = r.left
                while (x < r.right) { x += 80f + random.nextInt(80); lineTo(x.coerceAtMost(r.right), r.bottom - 90 - random.nextInt(120)) }
                lineTo(r.right, r.bottom); close()
            }
            c.drawPath(path, paint)
            paint.color = blend(w.colors.second, Color.BLACK, 0.75f)
            val fx = r.left + 120 + random.nextInt((r.width() - 240).toInt())
            c.drawCircle(fx, r.bottom - 230, 30f, paint)
            c.drawRoundRect(RectF(fx - 38, r.bottom - 205, fx + 38, r.bottom - 40), 30f, 30f, paint)
            // Bocadillo.
            val line = LINES[(w.index * 3 + chapter + page * 2 + i) % LINES.size]
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 30f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
            val wrapped = wrap(line, text, 360f)
            val bubble = RectF(r.left + 40, r.top + 150, r.left + 440, r.top + 180 + wrapped.size * 38f)
            paint.color = Color.WHITE
            c.drawOval(RectF(bubble.left - 20, bubble.top - 16, bubble.right + 20, bubble.bottom + 16), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f; paint.color = Color.BLACK
            c.drawOval(RectF(bubble.left - 20, bubble.top - 16, bubble.right + 20, bubble.bottom + 16), paint)
            paint.style = Paint.Style.FILL
            var y = bubble.top + 44
            wrapped.forEach { l -> c.drawText(l, bubble.centerX() - text.measureText(l) / 2, y, text); y += 38f }
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.color = Color.BLACK
            c.drawRect(r, paint)
            paint.style = Paint.Style.FILL
        }
        return bmp.toPng()
    }

    private fun wrap(text: String, paint: Paint, max: Float): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        text.split(' ').forEach { word ->
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= max || current.isEmpty()) current = candidate
            else { lines += current; current = word }
        }
        if (current.isNotEmpty()) lines += current
        return lines
    }

    private fun Bitmap.toPng(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    companion object {
        const val PAGES = 6
        const val PAGES_HOST = "paginas.ejemplo.test"
        const val REPO_HOST = "extensiones.ejemplo.test"
        const val REPO_URL = "https://$REPO_HOST/index.min.json"

        fun uuid(seed: String): String = UUID.nameUUIDFromBytes(seed.toByteArray()).toString()

        private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)
        private fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt()
            return Color.rgb(ch(16), ch(8), ch(0))
        }

        private val GROUPS = listOf("Traducciones Ejemplo", "Scan de Muestra", "Grupo Demo")
        private val CHAPTER_TITLES = listOf(
            "El primer paso", "Bajo la lluvia", "La puerta cerrada", "Una promesa", "Camino al norte",
            "El mapa roto", "Luces en el puerto", "La carta", "Antes del amanecer", "Ecos",
        )
        private val LINES = listOf(
            "¿Llegaremos antes del amanecer?", "No mires atrás.", "Esta vez lo haré bien.",
            "¿Oíste eso?", "El viento cambió de dirección.", "Te lo prometí, ¿recuerdas?",
            "Aún queda un capítulo por escribir.", "¡Por aquí, rápido!", "Nadie ha vuelto de allí.",
            "Mañana será otro día.", "¿Quién encendió la luz?", "Sigue el mapa.",
        )
    }
}
