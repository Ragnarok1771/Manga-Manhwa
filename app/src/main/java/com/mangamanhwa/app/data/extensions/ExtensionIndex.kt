package com.mangamanhwa.app.data.extensions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Lo que se sabe de una fuente sin ejecutar el código de su extensión: basta para listarla en Explorar,
 * en Ajustes o en la ficha. El objeto de la fuente se crea solo cuando hay que pedirle algo.
 */
@Serializable
data class SourceMeta(
    val id: Long,
    val name: String,
    val lang: String,
    val supportsLatest: Boolean = true,
)

/** Una extensión ya cargada alguna vez: sus datos y sus fuentes, para no tener que volver a cargarla al abrir. */
@Serializable
data class IndexEntry(
    val pkg: String,
    val name: String,
    val versionCode: Long,
    val versionName: String,
    /** Tamaño y fecha del archivo: si cambian (otra versión), la entrada ya no vale. */
    val size: Long,
    val modified: Long,
    val signatures: List<String>,
    val classNames: String,
    val sources: List<SourceMeta>,
    /** La propia extensión se declara solo para adultos (metadato "tachiyomi.extension.nsfw"). */
    val nsfw: Boolean = false,
    /** Versión de la biblioteca de extensiones (se vuelve a comprobar por si cambian las compatibles). */
    val lib: Double? = null,
)

/**
 * Índice de las extensiones instaladas (en la carpeta privada de Shiori). Al abrir la app se leen las
 * extensiones desde aquí, sin ejecutar su código; antes se cargaban todas (también las desactivadas) y
 * con 200 instaladas el arranque y Explorar tardaban segundos.
 */
class ExtensionIndex(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val entries: ConcurrentHashMap<String, IndexEntry> by lazy {
        ConcurrentHashMap<String, IndexEntry>().also { map ->
            runCatching { json.decodeFromString<List<IndexEntry>>(file.readText()) }.getOrNull()
                ?.forEach { map[it.pkg] = it }
        }
    }

    /** La entrada de [pkg] si sigue valiendo para ese archivo (mismo tamaño y fecha). */
    fun get(pkg: String, ext: File): IndexEntry? =
        entries[pkg]?.takeIf { it.size == ext.length() && it.modified == ext.lastModified() }

    fun put(entry: IndexEntry) {
        if (entries[entry.pkg] == entry) return
        entries[entry.pkg] = entry
        save()
    }

    fun remove(pkgs: Collection<String>) {
        if (pkgs.none { entries.remove(it) != null }) return
        save()
    }

    val size: Int get() = entries.size

    fun nsfw(pkg: String): Boolean = entries[pkg]?.nsfw == true

    @Synchronized
    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(entries.values.sortedBy { it.pkg }))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}

/**
 * Crea cada cosa (las fuentes de una extensión) la primera vez que se pide, como mucho [parallel] a la
 * vez y una sola vez aunque la pidan varios a la vez. Si quien la pidió se cancela, la creación sigue
 * (otro la usará). Si falla (devuelve null), no se guarda.
 */
class OnDemand<K : Any, V : Any>(
    private val scope: CoroutineScope,
    parallel: Int,
    private val create: suspend (K) -> V?,
) {
    private val ready = ConcurrentHashMap<K, V>()
    private val pending = ConcurrentHashMap<K, Deferred<V?>>()
    /** Cambia al olvidar algo: lo que se estaba creando entonces ya no se guarda (p. ej. se desactivó). */
    private val epochs = ConcurrentHashMap<K, Long>()
    @Volatile private var epochAll = 0L
    private val gate = Semaphore(parallel)
    private val _count = MutableStateFlow(0)

    /** Cuántas hay creadas ahora mismo. */
    val count: StateFlow<Int> = _count.asStateFlow()

    fun peek(key: K): V? = ready[key]

    fun isReady(key: K): Boolean = ready.containsKey(key)

    suspend fun get(key: K): V? {
        ready[key]?.let { return it }
        val job = pending.computeIfAbsent(key) {
            val epoch = epochOf(key)
            scope.async(start = CoroutineStart.LAZY) {
                gate.withPermit {
                    ready[key] ?: create(key)?.also {
                        if (epochOf(key) == epoch) {
                            ready[key] = it
                            _count.value = ready.size
                        }
                    }
                }
            }
        }
        job.start()
        return try {
            job.await()
        } finally {
            if (job.isCompleted) pending.remove(key, job)
        }
    }

    /** Guarda algo ya creado por otro camino (al instalar o volver a comprobar una extensión). */
    fun offer(key: K, value: V) {
        ready[key] = value
        _count.value = ready.size
    }

    /** Olvida lo creado y lo que se esté creando (al desactivar, bloquear o desinstalar la extensión). */
    fun forget(key: K) {
        epochs.merge(key, 1L, Long::plus)
        pending.remove(key)
        if (ready.remove(key) != null) _count.value = ready.size
    }

    @Synchronized
    fun forgetAll() {
        epochAll++
        pending.clear()
        ready.clear()
        _count.value = 0
    }

    private fun epochOf(key: K): Long = epochAll * 1_000_003L + (epochs[key] ?: 0L)
}
