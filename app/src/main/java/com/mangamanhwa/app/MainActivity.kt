package com.mangamanhwa.app

import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import androidx.compose.ui.graphics.luminance
import com.mangamanhwa.app.ui.theme.ThemeColor
import com.mangamanhwa.app.ui.theme.ThemeColors
import com.mangamanhwa.app.ui.downloads.DownloadsScreen
import com.mangamanhwa.app.ui.downloads.DownloadsViewModel
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import com.mangamanhwa.app.data.extensions.SafeMode
import com.mangamanhwa.app.data.extensions.EngineProbe
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import com.mangamanhwa.app.ui.components.NavGuard
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mangamanhwa.app.ui.calendar.CalendarScreen
import com.mangamanhwa.app.ui.calendar.CalendarViewModel
import com.mangamanhwa.app.ui.detail.DetailScreen
import com.mangamanhwa.app.ui.detail.DetailViewModel
import com.mangamanhwa.app.ui.explore.ExploreScreen
import com.mangamanhwa.app.ui.extensions.ExtensionsScreen
import com.mangamanhwa.app.ui.extensions.ExtensionsViewModel
import com.mangamanhwa.app.ui.home.HomeScreen
import com.mangamanhwa.app.ui.home.HomeViewModel
import com.mangamanhwa.app.ui.explore.ExploreRequests
import com.mangamanhwa.app.ui.explore.ExploreViewModel
import com.mangamanhwa.app.ui.library.LibraryScreen
import com.mangamanhwa.app.ui.library.LibraryViewModel
import com.mangamanhwa.app.ui.reader.ReaderScreen
import com.mangamanhwa.app.ui.reader.ReaderViewModel
import com.mangamanhwa.app.ui.settings.BackupStatusDialog
import com.mangamanhwa.app.ui.settings.SettingsScreen
import com.mangamanhwa.app.ui.theme.MangaTheme
import com.mangamanhwa.app.ui.update.UpdateDialog
import com.mangamanhwa.app.ui.update.UpdateViewModel
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object LibraryRoute
@Serializable object ExploreRoute
@Serializable object CalendarRoute
@Serializable object SettingsRoute
@Serializable object ExtensionsRoute
@Serializable object DownloadsRoute
/** [downloaded]: se abre desde Descargas (empieza mostrando solo los capítulos descargados). */
@Serializable data class DetailRoute(val mangaId: String, val downloaded: Boolean = false)
/** Centro de tutoriales; [category]/[topic]: dónde empezar (null: la portada). */
@Serializable data class TutorialsRoute(val category: String? = null, val topic: String? = null)
/** [page]/[offset]: abrir en esa página y altura (un marcador); -1 = donde toque. */
@Serializable data class ReaderRoute(
    val mangaId: String,
    val chapterId: String,
    val advance: Boolean = false,
    val page: Int = -1,
    val offset: Int = 0,
)

private data class TopLevel(
    val route: Any,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val topLevels = listOf(
    TopLevel(HomeRoute, "Inicio", Icons.Outlined.Home, Icons.Filled.Home),
    TopLevel(LibraryRoute, "Biblioteca", Icons.Outlined.CollectionsBookmark, Icons.Filled.CollectionsBookmark),
    TopLevel(ExploreRoute, "Explorar", Icons.Outlined.Explore, Icons.Filled.Explore),
    TopLevel(CalendarRoute, "Calendario", Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth),
    TopLevel(SettingsRoute, "Ajustes", Icons.Outlined.Settings, Icons.Filled.Settings),
)

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        // Al volver a la app, "NUEVO" se calcula con el día y la zona horaria de ahora.
        com.mangamanhwa.app.data.Today.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = appContainer.settings
        // Los colores guardados se leen antes de dibujar nada (así no parpadea el tema por defecto).
        val initialColors = runCatching {
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(400) { settings.current().themeColors } }
        }.getOrNull().orEmpty()
        val themeFlow = settings.settings.map { it.themeColors }.distinctUntilChanged()
        setContent {
            val saved by themeFlow.collectAsStateWithLifecycle(initialValue = initialColors)
            val colors = remember(saved) { ThemeColors.parse(saved) }
            val dark = colors[ThemeColor.BACKGROUND].luminance() <= 0.5f
            LaunchedEffect(dark) {
                // Iconos de la barra de estado claros u oscuros según el fondo elegido.
                val style = if (dark) {
                    androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            MangaTheme(colors) { App() }
        }
        handleLink(intent)
        runProbeIfAsked(intent)
        openDownloadsIfAsked(intent)
    }

    /** Se tocó el aviso de las descargas: se abre Descargas. */
    private fun openDownloadsIfAsked(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(com.mangamanhwa.app.data.download.DownloadNotifier.EXTRA_OPEN_DOWNLOADS, false) != true) return
        intent.removeExtra(com.mangamanhwa.app.data.download.DownloadNotifier.EXTRA_OPEN_DOWNLOADS)
        // M2 §4: el aviso de error lleva al capítulo que falló (Descargas lo muestra y lo señala).
        intent.getStringExtra(com.mangamanhwa.app.data.download.DownloadNotifier.EXTRA_CHAPTER)?.let {
            intent.removeExtra(com.mangamanhwa.app.data.download.DownloadNotifier.EXTRA_CHAPTER)
            com.mangamanhwa.app.data.download.DownloadNotifier.highlight.value = it
        }
        com.mangamanhwa.app.data.download.DownloadNotifier.openDownloads.value = true
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
        runProbeIfAsked(intent)
        openDownloadsIfAsked(intent)
    }

    /**
     * Prueba automática del motor de extensiones (la usa la CI en un emulador con el APK release):
     * `am start ... --ez shiori.sonda true`. El resultado va al registro del sistema (etiqueta ShioriSonda).
     */
    private fun runProbeIfAsked(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(EXTRA_PROBE, false) != true) return
        intent.removeExtra(EXTRA_PROBE)
        val container = appContainer
        ProcessScope.launch {
            container.extensionManager.ready.first { it }
            EngineProbe(applicationContext, container.extensionCatalog).run()
        }
    }

    private companion object {
        const val EXTRA_PROBE = "shiori.sonda"
    }

    /** "shiori://mal-callback?…": MyAnimeList vuelve tras aceptar (o rechazar) la conexión. */
    private fun handleLink(intent: android.content.Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "shiori" || uri.host != "mal-callback") return
        intent.data = null // que no se repita al girar la pantalla
        val sync = appContainer.malSync
        lifecycleScope.launch {
            val message = runCatching { sync.finishLogin(uri) }.fold(
                onSuccess = { "Conectado con MyAnimeList. Sincronizando tu biblioteca…" },
                onFailure = { "No se pudo conectar con MyAnimeList: ${it.message}" },
            )
            android.widget.Toast.makeText(this@MainActivity, message, android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val context = LocalContext.current
    val container = context.appContainer
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val currentTop = topLevels.firstOrNull { top -> destination?.hasRoute(top.route::class) == true }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // Bienvenida de la primera instalación (revisión v1.0.89 §15): se apunta como vista al mostrarla, así
    // no vuelve a salir sola; desde Tutoriales se puede ver cuando se quiera.
    var showWelcome by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val (installed, updated) = com.mangamanhwa.app.ui.tutorials.WelcomeGate.installTimes(context)
        val seen = container.settings.welcomeSeen.first()
        if (com.mangamanhwa.app.ui.tutorials.WelcomeGate.shouldShow(seen, installed, updated)) {
            showWelcome = true
            container.settings.setWelcomeSeen()
        }
        // El permiso de avisos se pide después de la bienvenida, no encima de ella.
        androidx.compose.runtime.snapshotFlow { showWelcome }.first { !it }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            container.settings.current().notifyNewChapters
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val updateViewModel: UpdateViewModel = viewModel { UpdateViewModel(container.updateChecker, container.settings) }
    LaunchedEffect(Unit) { updateViewModel.checkOnStart() }
    UpdateDialog(updateViewModel, context)
    BackupStatusDialog(container.backupManager)
    CrashDialog()
    SafeModeDialog(onOpenExtensions = { navController.navigate(ExtensionsRoute) })
    val openDownloads by com.mangamanhwa.app.data.download.DownloadNotifier.openDownloads.collectAsStateWithLifecycle()
    LaunchedEffect(openDownloads) {
        if (openDownloads) {
            com.mangamanhwa.app.data.download.DownloadNotifier.openDownloads.value = false
            if (navController.currentBackStackEntry?.destination?.hasRoute(DownloadsRoute::class) != true) navController.navigate(DownloadsRoute)
        }
    }
    if (showWelcome) {
        com.mangamanhwa.app.ui.tutorials.WelcomeScreen(
            onLearn = {
                showWelcome = false
                if (navController.currentBackStackEntry?.destination?.hasRoute(TutorialsRoute::class) != true) {
                    navController.navigate(TutorialsRoute())
                }
            },
            onSkip = { showWelcome = false },
        )
    }
    val openTutorialTarget: (com.mangamanhwa.app.data.tutorials.TutorialTarget) -> Unit = { target ->
        val page = target.settingsPage
        // Para ir a una pestaña se cierra antes el tutorial: si no, al restaurar la pestaña volvería a salir.
        val toTab = page != null || target in setOf(
            com.mangamanhwa.app.data.tutorials.TutorialTarget.LIBRARY,
            com.mangamanhwa.app.data.tutorials.TutorialTarget.EXPLORE,
            com.mangamanhwa.app.data.tutorials.TutorialTarget.CALENDAR,
        )
        if (toTab && navController.currentBackStackEntry?.destination?.hasRoute(TutorialsRoute::class) == true) {
            navController.popBackStack()
        }
        when {
            page != null -> {
                com.mangamanhwa.app.ui.settings.SettingsRequests.page.value = page
                navController.goToTab(SettingsRoute)
            }
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.WELCOME -> showWelcome = true
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.EXTENSIONS -> navController.navigate(ExtensionsRoute)
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.DOWNLOADS -> navController.navigate(DownloadsRoute)
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.LIBRARY -> navController.goToTab(LibraryRoute)
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.EXPLORE -> navController.goToTab(ExploreRoute)
            target == com.mangamanhwa.app.data.tutorials.TutorialTarget.CALENDAR -> navController.goToTab(CalendarRoute)
        }
    }

    Scaffold(
        topBar = {
            // Inicio no lleva barra superior: la ruleta de destacados llega hasta arriba.
            if (currentTop != null && currentTop.route != HomeRoute) {
                CenterAlignedTopAppBar(title = { Text(currentTop.label) })
            }
        },
        bottomBar = {
            if (currentTop != null) {
                NavigationBar {
                    topLevels.forEach { top ->
                        val selected = top == currentTop
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.goToTab(top.route)
                            },
                            icon = { Icon(if (selected) top.selectedIcon else top.icon, contentDescription = null) },
                            label = { Text(top.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = HomeRoute,
            enterTransition = NavGuard.enter,
            exitTransition = NavGuard.exit,
            popEnterTransition = NavGuard.enter,
            popExitTransition = NavGuard.exit,
            // Las pantallas de detalle y lector gestionan su propio espacio (barras del sistema).
            modifier = when {
                currentTop == null -> Modifier
                currentTop.route == HomeRoute -> Modifier.padding(bottom = padding.calculateBottomPadding())
                else -> Modifier.padding(padding)
            },
        ) {
            composable<HomeRoute> { entry ->
                HomeScreen(
                    viewModel = viewModel { HomeViewModel(container.repository, container.settings) },
                    onOpenManga = { NavGuard.navigate(navController, entry, DetailRoute(it)) },
                    onRead = { mangaId, chapterId -> NavGuard.navigate(navController, entry, ReaderRoute(mangaId, chapterId)) },
                    onOpenExtensions = { NavGuard.navigate(navController, entry, ExtensionsRoute) },
                    onOpenLibrary = { if (NavGuard.isActive(navController, entry)) navController.goToTab(LibraryRoute) },
                    onOpenGenre = { genre ->
                        if (NavGuard.isActive(navController, entry)) {
                            ExploreRequests.genre.value = genre.id
                            navController.goToTab(ExploreRoute)
                        }
                    },
                    onOpenTutorials = { NavGuard.navigate(navController, entry, TutorialsRoute()) },
                )
            }
            composable<TutorialsRoute> { entry ->
                val route = entry.toRoute<TutorialsRoute>()
                com.mangamanhwa.app.ui.tutorials.TutorialsScreen(
                    settings = container.settings,
                    onBack = { NavGuard.back(navController, entry) },
                    onAction = openTutorialTarget,
                    category = route.category,
                    topic = route.topic,
                )
            }
            composable<ExtensionsRoute> { entry ->
                ExtensionsScreen(
                    viewModel = viewModel {
                        ExtensionsViewModel(container.extensionManager, container.settings, container.extensionCatalog) {
                            EngineProbe(context.applicationContext, container.extensionCatalog).run()
                        }
                    },
                    backupManager = container.backupManager,
                    onBack = { NavGuard.back(navController, entry) },
                )
            }
            composable<LibraryRoute> { entry ->
                LibraryScreen(
                    viewModel = viewModel {
                        val installedAt = runCatching {
                            context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
                        }.getOrNull()
                        LibraryViewModel(container.repository, container.settings, installedAt)
                    },
                    downloadsViewModel = viewModel { DownloadsViewModel(container.downloads, container.settings, container.repository) },
                    onOpenManga = { NavGuard.navigate(navController, entry, DetailRoute(it)) },
                    onOpenDownloaded = { NavGuard.navigate(navController, entry, DetailRoute(it, downloaded = true)) },
                    onRead = { mangaId, chapterId, advance ->
                        NavGuard.navigate(navController, entry, ReaderRoute(mangaId, chapterId, advance))
                    },
                )
            }
            composable<ExploreRoute> { entry ->
                ExploreScreen(
                    viewModel = viewModel { ExploreViewModel(container.repository, container.settings) },
                    onOpenManga = { NavGuard.navigate(navController, entry, DetailRoute(it)) },
                )
            }
            composable<CalendarRoute> { entry ->
                CalendarScreen(
                    viewModel = viewModel { CalendarViewModel(container.repository) },
                    onOpenManga = { NavGuard.navigate(navController, entry, DetailRoute(it)) },
                )
            }
            composable<SettingsRoute> { entry ->
                SettingsScreen(
                    settingsRepository = container.settings,
                    updateViewModel = updateViewModel,
                    onOpenExtensions = { NavGuard.navigate(navController, entry, ExtensionsRoute) },
                    backupManager = container.backupManager,
                    onOpenDownloads = { NavGuard.navigate(navController, entry, DownloadsRoute) },
                    malSync = container.malSync,
                    autoDownloads = container.autoDownloads,
                    searchSources = container.extensionCatalog.sources,
                    onOpenTutorials = { NavGuard.navigate(navController, entry, TutorialsRoute()) },
                )
            }
            composable<DownloadsRoute> { entry ->
                DownloadsScreen(
                    viewModel = viewModel { DownloadsViewModel(container.downloads, container.settings, container.repository) },
                    onBack = { NavGuard.back(navController, entry) },
                    onOpenWork = { NavGuard.navigate(navController, entry, DetailRoute(it, downloaded = true)) },
                )
            }
            composable<DetailRoute> { entry ->
                val route = entry.toRoute<DetailRoute>()
                DetailScreen(
                    viewModel = viewModel {
                        DetailViewModel(route.mangaId, container.repository, container.malSync, container.settings, route.downloaded)
                    },
                    onBack = { NavGuard.back(navController, entry) },
                    onRead = { chapterId -> NavGuard.navigate(navController, entry, ReaderRoute(route.mangaId, chapterId)) },
                    onReadAt = { sourceId, chapterId, page, offset ->
                        NavGuard.navigate(navController, entry, ReaderRoute(sourceId, chapterId, page = page, offset = offset))
                    },
                    onReplace = { id ->
                        if (NavGuard.isActive(navController, entry)) {
                            navController.navigate(DetailRoute(id)) { popUpTo(entry.destination.id) { inclusive = true } }
                        }
                    },
                    collections = {
                        viewModel(key = "work-collections") {
                            LibraryViewModel(container.repository, container.settings, null, backgroundWork = false)
                        }.collections
                    },
                )
            }
            composable<ReaderRoute> { entry ->
                val route = entry.toRoute<ReaderRoute>()
                ReaderScreen(
                    viewModel = viewModel {
                        ReaderViewModel(
                            route.mangaId, route.chapterId, container.repository, container.settings, route.advance,
                            createSavedStateHandle(),
                            openAtPage = route.page.takeIf { it >= 0 },
                            openAtOffset = route.offset,
                        )
                    },
                    onBack = { NavGuard.back(navController, entry) },
                    onOpenElsewhere = { b ->
                        // Otra fuente: un lector nuevo con la fuente del marcador, en lugar de este.
                        if (NavGuard.isActive(navController, entry)) {
                            navController.navigate(ReaderRoute(b.sourceId, b.chapterId, page = b.page, offset = b.pageOffset)) {
                                popUpTo(entry.destination.id) { inclusive = true }
                            }
                        }
                    },
                )
            }
        }
    }
}

/** Si la app se cerró sola la última vez, lo cuenta y deja copiar el motivo para enviarlo. */
@Composable
private fun CrashDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashReporter.pending(context)) }
    val text = report ?: return
    val close = {
        CrashReporter.clear(context)
        report = null
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Shiori se cerró inesperadamente") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "La última vez la app se cerró por un error. Si copias el informe y lo envías, se puede corregir.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(text.take(1500), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Informe de Shiori", text))
                close()
            }) { Text("Copiar informe") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cerrar") } },
    )
}

/** Al arrancar en modo seguro (tras varios cierres seguidos) se explica qué pasa y qué se puede hacer. */
@Composable
private fun SafeModeDialog(onOpenExtensions: () -> Unit) {
    val active by SafeMode.active.collectAsStateWithLifecycle()
    var seen by rememberSaveable { mutableStateOf(false) }
    if (!active || seen) return
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val suspects = SafeMode.suspects.mapNotNull { pkg -> container.extensionManager.installed.value.firstOrNull { it.pkg == pkg }?.name ?: pkg }
    AlertDialog(
        onDismissRequest = { seen = true },
        title = { Text("Modo seguro") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (SafeMode.reason ?: "Shiori se cerró varias veces seguidas.") +
                        " Esta vez se ha abierto sin ejecutar ninguna extensión. Tu biblioteca, el progreso, las " +
                        "descargas, los ajustes y MyAnimeList están intactos.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (suspects.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Posible causa: ${suspects.joinToString()}", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "En Extensiones puedes reactivarlas de una en una para dar con la que falla, o salir del modo seguro.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                seen = true
                onOpenExtensions()
            }) { Text("Ver extensiones") }
        },
        dismissButton = {
            TextButton(onClick = {
                seen = true
                scope.launch { container.extensionManager.exitSafeMode() }
            }) { Text("Salir del modo seguro") }
        },
    )
}

/** Cambia de pestaña conservando el estado de cada una (como al tocar la barra inferior). */
private fun androidx.navigation.NavHostController.goToTab(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
