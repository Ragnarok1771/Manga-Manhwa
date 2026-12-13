package com.mangamanhwa.app.data.extensions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/** Idiomas que muestra Shiori: español de España y de Latinoamérica. */
val SPANISH_LANGS = setOf("es", "es-419", "es-la", "es-mx", "es-ar")

fun isSpanish(lang: String?): Boolean = lang != null && lang.lowercase() in SPANISH_LANGS

/** Variantes de español que se pueden elegir para las fuentes. */
enum class SpanishVariant(val label: String) {
    SPAIN("Español (España)"),
    LATAM("Español latino");

    companion object {
        fun of(lang: String?): SpanishVariant? = when (lang?.lowercase()) {
            "es" -> SPAIN
            "es-419", "es-la", "es-mx", "es-ar" -> LATAM
            else -> null
        }
    }
}

/** Datos generales del repositorio de extensiones. */
data class RepoInfo(
    val url: String,
    val name: String,
    /** SHA-256 (hex, minúsculas) del certificado con el que se firman sus extensiones. */
    val signingKey: String,
)

data class RepoSource(val id: Long, val name: String, val lang: String, val baseUrl: String)

/** Una extensión que ofrece el repositorio (solo con sus fuentes en español). */
data class AvailableExtension(
    val name: String,
    val pkg: String,
    val apkUrl: String,
    val iconUrl: String?,
    val libVersion: String,
    val versionCode: Long,
    val versionName: String,
    /** true si el repositorio la marca como contenido solo para adultos. */
    val adult: Boolean,
    val sources: List<RepoSource>,
    /** Repositorio del que viene (lo rellena el gestor de extensiones). */
    val repoUrl: String = "",
) {
    /** Tipo de obras que publica (se calcula una vez). */
    val kinds: Set<ExtensionKind> by lazy { ExtensionKind.of(this) }
}

/**
 * Qué publica una extensión, deducido de su nombre y el de sus fuentes (los repositorios no lo
 * indican). Una web puede tener de todo: sin pistas en el nombre se considera "Varios".
 */
enum class ExtensionKind(val label: String) {
    MANGA("Manga"),
    MANHWA("Manhwa"),
    MANHUA("Manhua"),
    COMICS("Cómics"),
    MIXED("Varios"),
    ;

    companion object {
        fun of(ext: AvailableExtension): Set<ExtensionKind> =
            fromNames(listOf(ext.name, ext.pkg) + ext.sources.map { it.name })

        fun fromNames(names: List<String>): Set<ExtensionKind> {
            val text = names.joinToString(" ").lowercase()
            val kinds = buildSet {
                if ("manhwa" in text || "webtoon" in text || "toon" in text) add(MANHWA)
                if ("manhua" in text) add(MANHUA)
                if ("manga" in text) add(MANGA)
            }.toMutableSet()
            // Solo se marca como de cómics si no hay pistas de manga, manhwa ni manhua.
            if (kinds.isEmpty() && ("comic" in text || "cómic" in text)) kinds += COMICS
            return kinds.ifEmpty { setOf(MIXED) }
        }
    }
}

data class RepoIndex(val info: RepoInfo, val extensions: List<AvailableExtension>)

/**
 * Comprobación de la dirección de un repositorio antes de pedirla (cierre de M1.1 §10). Shiori no trae
 * ni recomienda repositorios: el usuario pone el suyo, y aquí solo se mira que la dirección tenga sentido
 * y sea segura. Que la dirección sea válida no dice nada de si el repositorio es de fiar.
 */
object RepoAddress {
    /** null si la dirección se puede pedir; si no, qué le pasa (en palabras para el usuario). */
    fun problem(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return "Escribe la dirección del repositorio."
        if (text.any { it.isWhitespace() }) return "La dirección no puede tener espacios."
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(text)?.groupValues?.get(1)?.lowercase()
        if (scheme == "http") return "La dirección no es segura (empieza por http://). Shiori solo añade repositorios con https://."
        if (scheme != null && scheme != "https" && text.substring(scheme.length + 1).firstOrNull()?.isDigit() != true) {
            return "Solo se admiten direcciones web (https://)."
        }
        val base = ExtensionRepoClient.baseUrl(text)
        val url = base.toHttpUrlOrNull() ?: return "No es una dirección web válida."
        if (!url.host.contains('.') || url.host.startsWith('.') || url.host.endsWith('.')) return "Falta el dominio (p. ej. ejemplo.com)."
        if (text.substringBefore('?').lowercase().endsWith(".apk")) {
            return "Eso es el archivo de una extensión (.apk), no un repositorio: pega la dirección de su índice (index.min.json)."
        }
        return null
    }
}

/**
 * Lo que se sabe de un repositorio tras leer su índice (cierre de M1.1 §10): cuántas extensiones tienen
 * fuentes en español, cuántas son solo para adultos y si dice con qué llave firma (sin llave no se puede
 * instalar nada: no habría cómo comprobar las extensiones).
 */
data class RepoCompatibility(val spanish: Int, val adult: Int, val signed: Boolean) {
    val usable: Boolean get() = signed && spanish > 0

    val note: String
        get() = when {
            !signed -> "No dice con qué llave firma sus extensiones: no se puede instalar nada de él."
            spanish == 0 -> "Se puede leer, pero no tiene extensiones con fuentes en español."
            adult > 0 -> "$spanish extensiones con fuentes en español ($adult solo para adultos)."
            else -> "$spanish extensiones con fuentes en español."
        }

    companion object {
        fun of(info: RepoInfo, extensions: List<AvailableExtension>) =
            RepoCompatibility(extensions.size, extensions.count { it.adult }, info.signingKey.isNotBlank())
    }
}

/**
 * Lee el índice de un repositorio de extensiones compatible con Mihon.
 * Acepta el formato nuevo (index.pb, protobuf, puede venir comprimido) y el antiguo (index.min.json).
 */
class ExtensionRepoClient(private val client: OkHttpClient, private val json: Json) {

    suspend fun fetch(userUrl: String): RepoIndex = withContext(Dispatchers.IO) {
        val base = baseUrl(userUrl)
        val pb = runCatching { download("$base/index.pb") }.getOrNull()
        if (pb != null) {
            runCatching { parseProto(base, pb) }.getOrNull()?.let { return@withContext it }
        }
        val legacy = runCatching { download("$base/index.min.json") }.getOrNull()
            ?: throw IOException("No se encontró un repositorio de extensiones en esa dirección.")
        parseLegacy(base, legacy)
    }

    private fun download(url: String): ByteArray {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return ungzip(response.body.bytes())
        }
    }

    // ---- Formato protobuf (index.proto de extensions-lib) ----

    private fun parseProto(base: String, bytes: ByteArray): RepoIndex {
        val index = Proto.decode(bytes)
        val signingKey = index.string(3)?.normalizeKey().orEmpty()
        val name = index.string(1).orEmpty().ifBlank { base.substringAfter("://").substringBefore('/') }
        val list = index.message(101)
            ?: index.string(102)?.let { Proto.decode(download(resolve(base, it))) }
            ?: Proto.Message(emptyMap())
        val extensions = list.messages(1).mapNotNull { ext ->
            val sources = ext.messages(8).map { s ->
                RepoSource(
                    id = s.long(1) ?: 0L,
                    name = s.string(2).orEmpty(),
                    lang = s.string(3).orEmpty(),
                    baseUrl = s.string(4).orEmpty(),
                )
            }.filter { isSpanish(it.lang) }
            if (sources.isEmpty()) return@mapNotNull null
            val resources = ext.message(3)
            val apk = resources?.string(1) ?: return@mapNotNull null
            AvailableExtension(
                name = ext.string(1).orEmpty().removePrefix("Tachiyomi: "),
                pkg = ext.string(2) ?: return@mapNotNull null,
                apkUrl = resolve(base, apk),
                iconUrl = resources.string(2)?.let { resolve(base, it) },
                libVersion = ext.string(4).orEmpty(),
                versionCode = ext.long(5) ?: 0L,
                versionName = ext.string(6).orEmpty(),
                adult = ext.long(7) == 3L,
                sources = sources,
            )
        }
        return RepoIndex(RepoInfo(base, name, signingKey), extensions.sortedBy { it.name.lowercase() })
    }

    // ---- Formato antiguo (JSON) ----

    private fun parseLegacy(base: String, bytes: ByteArray): RepoIndex {
        val root = json.parseToJsonElement(bytes.decodeToString())
        val array = root as? JsonArray ?: throw IOException("El índice del repositorio no es válido.")
        val repoMeta = runCatching { json.parseToJsonElement(download("$base/repo.json").decodeToString()).jsonObject }
            .getOrNull()?.get("meta")?.jsonObject
        val extensions = array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            fun str(key: String) = o[key]?.jsonPrimitive?.contentOrNull
            val sources = o["sources"]?.jsonArray.orEmpty().mapNotNull { s ->
                val so = s as? JsonObject ?: return@mapNotNull null
                RepoSource(
                    id = so["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                    name = so["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    lang = so["lang"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    baseUrl = so["baseUrl"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }.filter { isSpanish(it.lang) }
            if (sources.isEmpty()) return@mapNotNull null
            val version = str("version").orEmpty()
            AvailableExtension(
                name = str("name").orEmpty().removePrefix("Tachiyomi: "),
                pkg = str("pkg") ?: return@mapNotNull null,
                apkUrl = "$base/apk/${str("apk") ?: return@mapNotNull null}",
                iconUrl = "$base/icon/${str("pkg")}.png",
                libVersion = version.substringBeforeLast('.', ""),
                versionCode = o["code"]?.jsonPrimitive?.longOrNull ?: 0L,
                versionName = version,
                adult = (o["nsfw"]?.jsonPrimitive?.intOrNull ?: 0) == 1,
                sources = sources,
            )
        }
        val name = repoMeta?.get("name")?.jsonPrimitive?.contentOrNull
            ?: base.substringAfter("://").substringBefore('/')
        val key = repoMeta?.get("signingKeyFingerprint")?.jsonPrimitive?.contentOrNull?.normalizeKey().orEmpty()
        return RepoIndex(RepoInfo(base, name, key), extensions.sortedBy { it.name.lowercase() })
    }

    companion object {
        /** "…/index.min.json", "…/index.pb", "…/repo.json" o la carpeta: siempre la carpeta, sin "/" final. */
        fun baseUrl(userUrl: String): String {
            var url = userUrl.trim().trimEnd('/')
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
            val last = url.substringAfterLast('/')
            if (last.endsWith(".json") || last.endsWith(".pb") || last.endsWith(".gz")) {
                url = url.substringBeforeLast('/')
            }
            return url
        }

        private fun resolve(base: String, path: String): String = when {
            path.startsWith("http://") || path.startsWith("https://") -> path
            else -> "$base/${path.removePrefix("/")}"
        }

        fun ungzip(bytes: ByteArray): ByteArray =
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
            } else {
                bytes
            }

        fun String.normalizeKey(): String = lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
    }
}

/** Lector mínimo del formato binario de protobuf: solo lo necesario para el índice. */
internal object Proto {
    class Message(private val fields: Map<Int, List<Any>>) {
        fun string(n: Int): String? = (fields[n]?.firstOrNull() as? ByteArray)?.decodeToString()
        fun long(n: Int): Long? = fields[n]?.firstOrNull() as? Long
        fun message(n: Int): Message? = (fields[n]?.firstOrNull() as? ByteArray)?.let { decode(it) }
        fun messages(n: Int): List<Message> = fields[n].orEmpty().mapNotNull { (it as? ByteArray)?.let(::decode) }
    }

    fun decode(bytes: ByteArray): Message {
        val fields = HashMap<Int, MutableList<Any>>()
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw IOException("Índice dañado")
                val b = bytes[pos++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IOException("Índice dañado")
            }
        }
        while (pos < bytes.size) {
            val key = varint()
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> fields.getOrPut(field) { mutableListOf() }.add(varint())
                1 -> pos += 8
                2 -> {
                    val len = varint().toInt()
                    if (len < 0 || pos + len > bytes.size) throw IOException("Índice dañado")
                    fields.getOrPut(field) { mutableListOf() }.add(bytes.copyOfRange(pos, pos + len))
                    pos += len
                }
                5 -> pos += 4
                else -> throw IOException("Índice dañado")
            }
        }
        return Message(fields)
    }
}
