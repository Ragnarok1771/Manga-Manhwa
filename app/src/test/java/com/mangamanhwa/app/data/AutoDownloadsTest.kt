package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.backup.ShioriBackup
import com.mangamanhwa.app.data.download.AutoDownloadMode
import com.mangamanhwa.app.data.download.AutoDownloadPlan
import com.mangamanhwa.app.data.download.AutoDownloads
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import com.mangamanhwa.app.data.download.DownloadErrorKind
import com.mangamanhwa.app.data.download.DownloadErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * M1 — descargas automáticas por obra: las 17 pruebas de aceptación del documento maestro, con datos de
 * prueba (una fuente simulada, sin peticiones reales) y la cola de descargas de verdad (las páginas se
 * «bajan» con [DownloadManager.pagesOf]/[DownloadManager.bytesOf]).
 */
@RunWith(RobolectricTestRunner::class)
class AutoDownloadsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var downloads: DownloadManager
    private lateinit var auto: AutoDownloads
    private lateinit var settings: SettingsRepository
    private lateinit var extensions: ExtensionManager

    /** Capítulos de cada obra de la fuente simulada: (número, título, grupo). */
    private val feeds = HashMap<String, List<Triple<String, String?, String>>>()
    private var requests = 0

    /** Estado simulado del móvil. */
    private var connected = true
    private var wifi = true
    private var free = 10L * 1024 * 1024 * 1024
    /** Páginas que se han «bajado» (para ver que no se gastan datos donde no toca). */
    /** Páginas pedidas; las descargas van en paralelo, así que la lista es sincronizada. */
    private val fetched: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        requests++
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, title, group) ->
            val t = title?.let { ""","title":"$it"""" } ?: ""
            val key = "$n-${title.orEmpty().filter(Char::isLetterOrDigit)}-$group"
            """{"id":"$id-$key","attributes":{"chapter":"$n"$t,"translatedLanguage":"es","pages":3,"readableAt":"2030-01-01T10:00:00+00:00"},""" +
                """"relationships":[{"id":"grp-$group","type":"scanlation_group","attributes":{"name":"$group"}}]}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() = runBlocking {
        // WorkManager sin ejecutar nada: aquí la cola se procesa a mano (processQueue).
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        extensions = manager
        downloads = DownloadManager(context, db).apply {
            pagesOf = { id -> List(3) { "https://img.test/$id/$it.jpg" } }
            bytesOf = { url -> fetched += url; TestImages.jpeg(url) }
            cachedOf = { null } // Sin la caché de imágenes del proceso (la de otras pruebas).
            wifiOnlyOf = { settings.current().autoDownloadWifiOnly }
            unmetered = { connected && wifi }
            online = { connected }
            freeSpace = { free }
        }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context).apply {
            setAutoDownloadMode(AutoDownloadMode.PENDING)
            setAutoDownloadWifiOnly(true)
            setAutoDownloadsAwaitConfirm(false)
            setNotifyNewChapters(true)
        }
        auto = newAuto()
    }

    /** Como en MangaApp: la revisión de la biblioteca avisa a la descarga automática. */
    private fun newAuto() = AutoDownloads(
        context, db, downloads, settings,
        chaptersOf = { repository.chapters(it) },
        mangaOf = { workId, source ->
            db.libraryDao().get(workId)?.let { Manga(source, it.title, null, "", null, null, "ko", emptyList(), emptyList()) }
                ?: Manga(source, "Obra", null, "", null, null, "ko", emptyList(), emptyList())
        },
        isOnline = { connected },
    ).also { a ->
        repository.autoDownloads = a
        repository.onChaptersChecked = { workId, chapters -> a.reconcile(workId, chapters) }
    }

    @After fun tearDown() = db.close()

    private fun feed(vararg numbers: String, group: String = "g") = numbers.map { Triple(it, null as String?, group) }

    private suspend fun work(source: String, title: String, vararg numbers: String, inLibrary: Boolean = true): String {
        val workId = repository.works.ensure(source, title)
        feeds[source] = feed(*numbers)
        if (inLibrary) {
            db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = source))
            repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) // punto de partida
        }
        return workId
    }

    private suspend fun rows(workId: String) = db.downloadDao().forManga(workId).sortedBy { it.chapterNumber?.toDoubleOrNull() }

    private suspend fun numbers(workId: String, state: DownloadState? = null) =
        rows(workId).filter { state == null || it.downloadState == state }.map { it.chapterNumber }

    /** Lo que haría el trabajo de descargas en segundo plano. */
    private suspend fun runQueue() = downloads.processQueue(settings.current().autoDownloadWifiOnly) { false }

    private suspend fun read(workId: String, vararg numbers: String) {
        val all = repository.chapters(db.libraryDao().get(workId)?.sourceId ?: error("sin fuente"))
        repository.setChaptersRead(all.filter { it.number in numbers }, read = true)
    }

    // 1
    @Test fun enableAndDisablePerWork() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        val b = work("md-b", "B", "1", "2")
        assertFalse(auto.isEnabled(a)) // instalación nueva: ninguna activada
        assertEquals(2, auto.enable(a, null))
        assertTrue(auto.isEnabled(a))
        assertFalse(auto.isEnabled(b))
        assertEquals(listOf("1", "2"), numbers(a))
        assertTrue(rows(a).all { it.auto })
        assertTrue(rows(b).isEmpty())
        auto.disable(a)
        assertFalse(auto.isEnabled(a))
        assertTrue(rows(a).isEmpty()) // lo pendiente automático se cancela
    }

    // 2
    @Test fun wholeWorkDownloadsEverything() = runBlocking {
        settings.setAutoDownloadMode(AutoDownloadMode.WHOLE)
        val a = work("md-a", "A", "1", "2", "3", "4")
        read(a, "1", "2")
        assertEquals(4, auto.enable(a, null))
        assertFalse(runQueue())
        assertEquals(listOf("1", "2", "3", "4"), numbers(a, DownloadState.DONE))
    }

    // 3
    @Test fun pendingModeSkipsFinishedChapters() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3", "4")
        read(a, "1", "2")
        assertEquals(2, auto.enable(a, null))
        runQueue()
        assertEquals(listOf("3", "4"), numbers(a, DownloadState.DONE))
        // Con «Capítulos pendientes», lo leído en otra fuente (mismo número) tampoco se baja.
        db.progressDao().upsert(ChapterProgressEntity("otra-5", a, "5", 3, 3, completed = true, updatedAt = 1, sourceId = "otra"))
        feeds["md-a"] = feed("1", "2", "3", "4", "5", "6")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf("3", "4", "6"), numbers(a))
        // Pasar a «Obra completa» pone en cola lo que faltaba.
        settings.setAutoDownloadMode(AutoDownloadMode.WHOLE)
        auto.modeChanged()
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), numbers(a))
    }

    // 4
    @Test fun futurePublicationIsQueuedByThePeriodicCheck() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        runQueue()
        feeds["md-a"] = feed("1", "2", "3")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf("3"), numbers(a, DownloadState.QUEUED))
        assertEquals(1, repository.publications.pending()[a]?.size) // el aviso sigue su camino aparte
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
    }

    // 5
    @Test fun publicationSeenFirstInTheDetailIsDownloadedToo() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        runQueue()
        // La ficha ve el 3 antes que la revisión: el aviso queda pendiente (M1.1 §22) y se descarga igual.
        feeds["md-a"] = feed("1", "2", "3")
        val list = repository.chapters("md-a", refresh = true)
        repository.markSeen("md-a", 3.0, list)
        assertEquals(PublicationLog.PENDING, repository.publications.recent().single { it.workId == a }.state)
        assertEquals(1, auto.reconcile(a, list)) // lo que hace la ficha al cargar la lista
        // Y si después la ve la revisión, no se duplica.
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf("1", "2", "3"), numbers(a))
    }

    // 6
    @Test fun notificationsOffDoNotStopDownloads() = runBlocking {
        settings.setNotifyNewChapters(false)
        val a = work("md-a", "A", "1")
        auto.enable(a, null)
        feeds["md-a"] = feed("1", "2")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(0, com.mangamanhwa.app.data.update.PublicationNotifier.deliverPending(context, repository.publications, enabled = false))
        assertEquals(listOf("1", "2"), numbers(a))
    }

    // 7
    @Test fun survivesAnAppRestart() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        // Se cierra la app con la cola a medias: la base de datos lo conserva.
        val restarted = DownloadManager(context, db).apply {
            pagesOf = downloads.pagesOf; bytesOf = downloads.bytesOf; cachedOf = downloads.cachedOf; wifiOnlyOf = downloads.wifiOnlyOf
            unmetered = downloads.unmetered; online = downloads.online; freeSpace = downloads.freeSpace
        }
        downloads = restarted
        auto = newAuto()
        assertTrue(auto.isEnabled(a))
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.QUEUED))
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
        // Al volver a abrir no se repite nada.
        assertEquals(0, auto.reconcileAll())
    }

    // 8
    @Test fun resumesWhenTheConnectionComesBack() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        val known = repository.chapters("md-a") // la lista que ya tiene la ficha
        connected = false; wifi = false
        assertEquals(2, auto.enable(a, "md-a", known)) // se activa sin conexión, desde la ficha
        assertTrue(runQueue()) // espera a la red
        assertEquals(listOf("1", "2"), numbers(a, DownloadState.PAUSED_NETWORK))
        assertTrue(fetched.isEmpty())
        // Sin conexión, activar otra obra no pide nada (se reconcilia al volver la red).
        val b = work("md-b", "B", "1", inLibrary = false)
        val before = requests
        assertEquals(0, auto.enable(b, "md-b"))
        assertEquals(before, requests)
        connected = true; wifi = true
        // Lo que hace el trabajo que espera la red.
        db.downloadDao().resume(DownloadState.PAUSED_NETWORK.name)
        auto.reconcileAll()
        assertFalse(runQueue())
        assertEquals(listOf("1", "2"), numbers(a, DownloadState.DONE))
        assertEquals(listOf("1"), numbers(b, DownloadState.DONE))
    }

    // 9
    @Test fun losingWifiPausesWithoutUsingMobileData() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        wifi = false // datos móviles
        assertTrue(runQueue())
        assertEquals(listOf("1", "2"), numbers(a, DownloadState.PAUSED_NETWORK))
        assertTrue(fetched.isEmpty())
        // Una descarga manual sí usa los datos móviles (la pidió el usuario).
        val manual = work("md-m", "M", "1")
        downloads.enqueue(Manga("md-m", "M", null, "", null, null, "ko", emptyList(), emptyList()), repository.chapters("md-m"))
        runQueue()
        assertEquals(listOf("1"), numbers(manual, DownloadState.DONE))
        // Si el usuario permite datos móviles, siguen.
        settings.setAutoDownloadWifiOnly(false)
        db.downloadDao().resume(DownloadState.PAUSED_NETWORK.name)
        runQueue()
        assertEquals(listOf("1", "2"), numbers(a, DownloadState.DONE))
    }

    // 9 (bis): se pierde el Wi-Fi a mitad de un capítulo.
    @Test fun losingWifiMidChapterLeavesNothingHalfDone() = runBlocking {
        val a = work("md-a", "A", "1")
        auto.enable(a, null)
        downloads.bytesOf = { url -> fetched += url; if (fetched.size == 2) wifi = false; TestImages.jpeg(url) }
        assertTrue(runQueue())
        val row = rows(a).single()
        assertEquals(DownloadState.PAUSED_NETWORK, row.downloadState)
        assertFalse(downloads.fileFor(row).exists())
        assertFalse(java.io.File(downloads.fileFor(row).path + ".part").exists())
    }

    // 10
    @Test fun noDuplicates() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        // Dos grupos con el mismo número: se baja una sola traducción (la del grupo con más capítulos).
        feeds["md-a"] = feed("1", "2", "3") + feed("3", group = "otro")
        repository.chapters("md-a", refresh = true)
        assertEquals(3, auto.enable(a, null))
        assertEquals(0, auto.reconcile(a)) // repetir no añade nada
        assertEquals(listOf("1", "2", "3"), numbers(a))
        assertTrue(rows(a).none { it.groups == "otro" })
        // Varias revisiones y la ficha a la vez: siguen siendo tres.
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        auto.reconcileAll()
        assertEquals(3, rows(a).size)
        // Ya descargado a mano: la automática no lo repite.
        val b = work("md-b", "B", "1", "2")
        downloads.enqueue(Manga("md-b", "B", null, "", null, null, "ko", emptyList(), emptyList()), repository.chapters("md-b").filter { it.number == "1" })
        assertEquals(1, auto.enable(b, null))
        assertEquals(listOf(false, true), rows(b).map { it.auto })
    }

    // Revisión de la v1.0.89 §31: descargas automáticas de varias obras a la vez.
    @Test fun v1089_simultaneousAutomaticDownloads() = runBlocking {
        val ids = (1..4).map { i -> work("md-$i", "Obra $i", "1", "2") }
        ids.forEach { auto.enable(it, null) }
        runQueue()
        // Una sola revisión encuentra capítulos nuevos en las cuatro, y además la ficha de dos de ellas
        // los ve a la vez (revisión, ficha y reconciliación general en paralelo).
        ids.forEachIndexed { i, _ -> feeds["md-${i + 1}"] = feed("1", "2", "3", "4") }
        kotlinx.coroutines.coroutineScope {
            launch { repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) }
            launch { auto.reconcile(ids[0], repository.chapters("md-1", refresh = true)) }
            launch { auto.reconcile(ids[2], repository.chapters("md-3", refresh = true)) }
            launch { auto.reconcileAll() }
        }
        // Cada obra, sus capítulos una sola vez, y la cola los descarga todos.
        ids.forEach { assertEquals(listOf("1", "2", "3", "4"), numbers(it)) }
        runQueue()
        ids.forEach { assertEquals(listOf("1", "2", "3", "4"), numbers(it, DownloadState.DONE)) }
        // Cada capítulo se bajó una sola vez (3 páginas por capítulo, 16 capítulos).
        assertEquals(fetched.size, fetched.toSet().size)
        assertEquals(16 * 3, fetched.size)
    }

    // 11
    @Test fun runningOutOfSpacePausesAndResumes() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        free = DownloadManager.MIN_FREE_BYTES - 1
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.PAUSED_SPACE))
        assertTrue(fetched.isEmpty())
        free = 10L * 1024 * 1024 * 1024
        auto.resumePaused()
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
    }

    // 12
    @Test fun splitChaptersDownloadAllTheirParts() = runBlocking {
        val a = work("md-a", "A", "1")
        feeds["md-a"] = feed("1") + listOf(Triple("2", "Parte 1", "g"), Triple("2", "Parte 2", "g"))
        repository.chapters("md-a", refresh = true)
        // Leída la parte 1: con «Capítulos pendientes» la parte 2 sigue tocando.
        read(a, "1")
        val list = repository.chapters("md-a")
        repository.setChaptersRead(list.filter { it.title == "Parte 1" }, read = true)
        assertEquals(1, auto.enable(a, null))
        assertEquals(listOf("Parte 2"), rows(a).map { it.chapterTitle })
        // Con «Obra completa», las dos partes, aunque tengan el mismo número.
        settings.setAutoDownloadMode(AutoDownloadMode.WHOLE)
        auto.modeChanged()
        assertEquals(listOf("1", "2", "2"), numbers(a))
    }

    // 13
    @Test fun noticesAndNovelChaptersAreExcluded() = runBlocking {
        settings.setAutoDownloadMode(AutoDownloadMode.WHOLE)
        val a = work("md-a", "A", "1")
        feeds["md-a"] = feed("1") + listOf(Triple("2", "Aviso", "g"), Triple("3", "Novela 3", "g"), Triple("4", null, "g"))
        repository.chapters("md-a", refresh = true)
        auto.enable(a, null)
        assertEquals(listOf("1", "4"), numbers(a))
        // Sin Android: lo mismo con el plan puro.
        val c = { n: String, t: String? -> Chapter("x$n$t", "s", n, null, t, "es", listOf("g"), 1, null) }
        val picked = AutoDownloadPlan.select(listOf(c("1", null), c("2", "Anuncio"), c("3", "Reseña"), c("4", "[Novela]")), AutoDownloadMode.WHOLE)
        assertEquals(listOf("1"), picked.map { it.number })
    }

    // 14
    @Test fun cancellingAutomaticDownloads() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        // Cancelar una en Descargas: no vuelve sola.
        val second = rows(a).first { it.chapterNumber == "2" }
        downloads.delete(listOf(second.chapterId))
        auto.reconcile(a)
        assertEquals(listOf("1", "3"), numbers(a))
        // Desactivar la obra cancela lo pendiente.
        auto.disable(a)
        assertTrue(rows(a).isEmpty())
        // Pedirlo a mano lo vuelve a permitir.
        downloads.enqueue(Manga("md-a", "A", null, "", null, null, "ko", emptyList(), emptyList()), repository.chapters("md-a").filter { it.number == "2" })
        auto.enable(a, null)
        assertEquals(listOf("1", "2", "3"), numbers(a))
    }

    // 15
    @Test fun manualDownloadsAreKept() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        downloads.enqueue(Manga("md-a", "A", null, "", null, null, "ko", emptyList(), emptyList()), repository.chapters("md-a").filter { it.number == "1" })
        auto.enable(a, null)
        runQueue()
        feeds["md-a"] = feed("1", "2", "3", "4")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) // el 4 queda en cola
        auto.disable(a)
        // Lo descargado (manual y automático) se conserva; solo se quita lo automático pendiente.
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
        assertTrue(rows(a).all { downloads.fileFor(it).exists() })
        // Leer un capítulo no borra su descarga.
        read(a, "1", "2")
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
    }

    // 16
    @Test fun manualDeleteIsNotDownloadedAgainRightAway() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        runQueue()
        val first = rows(a).first()
        downloads.delete(listOf(first.chapterId))
        assertFalse(downloads.fileFor(first).exists())
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        auto.reconcileAll()
        assertEquals(listOf("2"), numbers(a))
        assertEquals(listOf(first.chapterId), db.autoDownloadDao().excluded(a))
    }

    // 17
    @Test fun preferencesRestoredFromABackupWaitForConfirmation() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        downloads.delete(listOf(rows(a).first().chapterId)) // quitado a mano: excluido
        settings.setAutoDownloadMode(AutoDownloadMode.WHOLE)
        settings.setAutoDownloadWifiOnly(false)
        val backups = com.mangamanhwa.app.data.backup.BackupManager(context, db, settings, extensions)
        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertEquals(listOf(a), copy.autoDownloads.map { it.workId })
        assertEquals(1, copy.downloadExclusions.size)
        // Una copia anterior a M1 (sin esos campos) se sigue leyendo.
        assertTrue(backups.decode("""{"app":"${ShioriBackup.APP_ID}","format":1}""").autoDownloads.isEmpty())

        // Móvil nuevo: nada activado, preferencias por defecto y sin descargas.
        db.clearAllTables()
        settings.setAutoDownloadMode(AutoDownloadMode.PENDING)
        settings.setAutoDownloadWifiOnly(true)
        backups.restoreData(copy)
        val restored = repository.works.workIdOf("md-a")!!
        assertTrue(auto.isEnabled(restored))
        assertEquals(AutoDownloadMode.WHOLE, settings.current().autoDownloadMode)
        assertFalse(settings.current().autoDownloadWifiOnly)
        // No empieza nada hasta que el usuario lo confirme.
        assertEquals(1, auto.pendingConfirmation())
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        auto.reconcileAll()
        assertTrue(rows(restored).isEmpty())
        auto.confirmRestored()
        assertEquals(0, auto.pendingConfirmation())
        // Obra completa, sin el capítulo que se había quitado a mano.
        assertEquals(listOf("2"), numbers(restored))
    }

    @Test fun declineRestoredDisablesEverything() = runBlocking {
        val a = work("md-a", "A", "1")
        db.autoDownloadDao().upsert(listOf(com.mangamanhwa.app.data.download.AutoDownloadEntity(a, null, 1)))
        settings.setAutoDownloadsAwaitConfirm(true)
        auto.declineRestored()
        assertFalse(auto.isEnabled(a))
        assertTrue(rows(a).isEmpty())
    }

    @Test fun changingSourceNeverMixesTranslations() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        runQueue()
        // El 2 y el 3 aún no se habían bajado.
        rows(a).filter { it.chapterNumber != "1" }.forEach { db.downloadDao().setState(it.chapterId, DownloadState.QUEUED.name, 0, 3, null) }
        // El usuario pasa la obra a otra fuente: lo pendiente de la anterior se quita; lo descargado se queda.
        feeds["md-z"] = feed("1", "2", "3", "4")
        assertTrue(repository.moveToSource("md-a", Manga("md-z", "A", null, "", null, null, "ko", emptyList(), emptyList())))
        val all = rows(a)
        assertTrue(all.filter { it.downloadState != DownloadState.DONE }.all { it.sourceId == "md-z" })
        assertEquals(listOf("1"), all.filter { it.sourceId == "md-a" }.map { it.chapterNumber })
        assertEquals(listOf("2", "3", "4"), all.filter { it.sourceId == "md-z" }.map { it.chapterNumber })
    }

    // ---- Cierre correctivo de M1.1 (pruebas de regresión 13, 20 y 23, y la 5 de los avisos) ----

    private suspend fun chapterOf(workId: String, number: String) =
        repository.chapters(db.libraryDao().get(workId)!!.sourceId!!).single { it.number == number }

    private suspend fun deliver(): Int {
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        return com.mangamanhwa.app.data.update.PublicationNotifier.deliverPending(context, repository.publications, true) {
            repository.notFollowedReason(it)
        }
    }

    // 13
    @Test fun cierre13_historicalImportQueuesNoDownloads() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        runQueue()
        // Tras actualizar Shiori: sin historial importado y con otra fuente vinculada con los mismos capítulos.
        repository.works.attach(a, "md-b")
        feeds["md-b"] = feed("1", "2", "3", group = "otro")
        db.trackingDao().upsert(listOf(db.trackingDao().get(a)!!.copy(historyImportedAt = null)))
        repository.priorityCheck()
        assertTrue(db.trackingDao().get(a)!!.historyImportedAt != null)
        // Ni descargas nuevas ni de la otra fuente, ni avisos.
        assertEquals(listOf("1", "2", "3"), numbers(a))
        assertTrue(rows(a).all { it.sourceId == "md-a" })
        assertTrue(repository.publications.all().none { it.workId == a })
    }

    // 20
    @Test fun cierre20_completedWorkWithAutoDownload() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(status = ReadingStatus.COMPLETED.name))
        repository.tracking.autoDownloadWorks = { setOf(a) }
        auto.enable(a, null)
        runQueue()
        feeds["md-a"] = feed("1", "2", "3")
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        // Se descarga (comportamiento aprobado) pero no se avisa: no la sigue el Calendario.
        assertEquals(listOf("3"), numbers(a, DownloadState.QUEUED))
        assertEquals(0, deliver())
        val e = repository.publications.all().single { it.workId == a }
        assertEquals(PublicationLog.SKIPPED, e.state)
        assertTrue(e.note!!.startsWith("Obra no seguida"))
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
    }

    // 23
    @Test fun cierre23_readerAndAutoDownloadsTogether() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        runQueue()
        val reading = chapterOf(a, "2")
        repository.saveProgress(reading, 1, 3)
        feeds["md-a"] = feed("1", "2", "3")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf("3"), numbers(a, DownloadState.QUEUED))
        assertEquals(PublicationLog.PENDING, repository.publications.all().single { it.workId == a }.state)
        // Se abre el 3 mientras se baja: su aviso sobra, la descarga sigue y el progreso del 2 no cambia.
        repository.saveProgress(chapterOf(a, "3"), 0, 3)
        assertEquals(PublicationLog.SEEN, repository.publications.all().single { it.workId == a }.state)
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
        assertEquals(1, db.progressDao().get(reading.id)!!.lastPage)
        assertFalse(db.progressDao().get(reading.id)!!.completed)
    }

    // Aviso 5
    @Test fun cierreN5_suppressedNoticeStillDownloads() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        auto.enable(a, null)
        runQueue()
        feeds["md-a"] = feed("1", "2", "3")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        repository.saveProgress(chapterOf(a, "3"), 0, 3)
        val e = repository.publications.all().single { it.workId == a }
        assertEquals(PublicationLog.SEEN, e.state)
        assertEquals(PublicationLog.NOTE_READING, e.note)
        assertEquals(0, deliver())
        // El aviso suprimido no quita la descarga: se completa igual.
        assertEquals(listOf("3"), numbers(a, DownloadState.QUEUED))
        runQueue()
        assertEquals(listOf("1", "2", "3"), numbers(a, DownloadState.DONE))
    }

    // Complemento de M2 (auditoría de v1.0.120), pruebas 1, 2, 3 y 4: un capítulo automático con error no
    // se vuelve a poner en cola en cada revisión ni cuenta como «en la cola»; se recupera con el reintento
    // automático espaciado cuando la fuente vuelve a tener la imagen, y los reintentos tienen un límite.
    @Test fun complementoM2_failedAutomaticChapterIsRetriedSpacedAndBounded() = runBlocking {
        settings.setAutoDownloadWifiOnly(false)
        val a = work("md-a", "A", "1", "2")
        val missing = java.util.Collections.synchronizedSet(HashSet<String>())
        downloads.bytesOf = { url ->
            fetched += url
            if (url in missing) throw java.io.IOException("La página no se pudo descargar (error 404).")
            TestImages.jpeg(url)
        }
        assertEquals(2, auto.enable(a, null))
        val failing = rows(a).first { it.chapterNumber == "2" }.chapterId
        missing += "https://img.test/$failing/1.jpg"
        runQueue()
        assertEquals(listOf("1"), numbers(a, DownloadState.DONE))
        assertEquals(listOf("2"), numbers(a, DownloadState.FAILED))
        val failed = rows(a).first { it.chapterId == failing }
        assertTrue("con su próximo reintento", failed.nextRetryAt != null)
        assertTrue("con su último intento", failed.lastAttemptAt != null)

        // Las revisiones normales no lo vuelven a poner en cola (ni lo duplican): espera su reintento.
        repeat(3) { auto.reconcile(a) }
        assertEquals(listOf("2"), numbers(a, DownloadState.FAILED))
        assertEquals(2, rows(a).size)
        // Y el desglose lo cuenta como error que espera reintento, no como «en la cola».
        val preview = auto.preview(a, repository.chapters("md-a"))
        assertEquals(1, preview.downloaded)
        assertEquals(0, preview.queued)
        assertEquals(1, preview.failed)
        assertEquals(1, preview.retrying)
        assertEquals(0, preview.count)

        // Desaparece el 404: el reintento automático (cuando toca) lo completa.
        missing.clear()
        assertEquals(0, downloads.retryDue(failed.nextRetryAt!! - 1))
        assertEquals(1, downloads.retryDue(failed.nextRetryAt!!))
        runQueue()
        assertEquals(listOf("1", "2"), numbers(a, DownloadState.DONE))
        val done = rows(a).first { it.chapterId == failing }
        assertEquals(null, done.lastAttemptAt)
        assertEquals(null, done.nextRetryAt)

        // Si el error persiste, los reintentos se acaban (no hay bucle) y el capítulo queda con error.
        feeds["md-a"] = feed("1", "2", "3")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        val third = rows(a).first { it.chapterNumber == "3" }.chapterId
        missing += "https://img.test/$third/0.jpg"
        runQueue()
        var now = System.currentTimeMillis()
        while (true) {
            val at = rows(a).first { it.chapterId == third }.nextRetryAt ?: break
            now = at + 1
            assertEquals(1, downloads.retryDue(now))
            runQueue()
        }
        val last = rows(a).first { it.chapterId == third }
        assertEquals(DownloadState.FAILED, last.downloadState)
        assertEquals(DownloadErrors.retryDelays(DownloadErrorKind.UNAVAILABLE).size, last.retries)
        assertEquals(0, downloads.retryDue(now + 30L * 24 * DownloadErrors.HOUR))
        auto.reconcile(a)
        assertEquals(listOf("3"), numbers(a, DownloadState.FAILED))
    }
}
