# M3: matriz de las 36 pruebas de aceptación (§24)

Cada fila relaciona un requisito de M3 con las pruebas concretas que lo comprueban (clase y método) y su nivel
real de verificación. Las pruebas están en `app/src/test/java/com/mangamanhwa/app/` y se ejecutan con
`./gradlew :app:testDebugUnitTest`. Los informes originales (XML de JUnit) van en la entrega.

## Niveles

| Nivel | Qué significa aquí |
|---|---|
| **Automatizada** | Prueba automática de la lógica en la JVM, con Room en memoria, WorkManager de pruebas y MyAnimeList o fuentes simuladas (ninguna petición real). |
| **Interfaz** | Prueba automática con la pantalla real de Compose en Robolectric: se dibuja, se toca y se comprueba lo que se ve. No es un teléfono. |
| **Simulada** | Medición en la JVM con datos inventados (bibliotecas de 100 a 2000 obras, capítulos y fuentes simuladas). Sirve para comparar versiones, no para saber cuánto tarda en el teléfono. |
| **Visual** | Capturas reales de la app (Robolectric, datos ficticios) revisadas a ojo: las de los tutoriales y la documentación (`DemoTour`) y las que guardan las pruebas de interfaz. |
| **Emulador** | La sonda de CI instala el APK en un emulador Android 14, lo arranca y prueba las extensiones. **No recorre la Biblioteca, la ficha ni el lector**: ningún requisito de esta tabla está probado en emulador. |
| **Teléfono** | Comprobado en el Galaxy A53. **Ninguno** lo está todavía: es lo que recoge `m3-checklist-telefono.md`. |

Todas las filas: **Teléfono: pendiente** · **Emulador: no** (solo que la app instala y arranca, en la sonda).

## Biblioteca, Historial, Descargas y Resumen (1-13)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 1 | Navegación entre las 4 pestañas | `LibraryScreenM3Test.t01_fourTabsInsideTheLibrary` (Biblioteca, Historial, Descargas y Resumen dentro de Biblioteca; ninguna pestaña nueva abajo) | Interfaz, Visual |
| 2 | Conservación de la Biblioteca | `LibraryOrganizeM3Test.t02_libraryKeepsEveryWorkWhatEverTheDiscoveryAndAdultFilters` (los filtros +18 y de calidad de Explorar nunca ocultan obras propias) | Automatizada |
| 3 | Filtros por estado | `LibraryOrganizeM3Test.t03_statusFilterWithRealCountsThatUpdateAtOnce` (recuentos reales que cambian al momento); `LibraryScreenM3Test.t06_moreFiltersShowWhatIsOnAndClearAll` | Automatizada, Interfaz |
| 4 | Formatos y géneros | `LibraryOrganizeM3Test.t04_formatFilterUsesTheFormatOnTheCardAndGenresNeedAllChosen` | Automatizada |
| 5 | Búsqueda por títulos alternativos | `LibraryOrganizeM3Test.t05_searchFindsAlternativeTitlesAndAliasesWithoutAccentsOrCase`; `LibraryHistoryResumenM3Test.historySearchAndFilter` (también en el Historial) | Automatizada |
| 6 | Combinar y restablecer filtros | `LibraryOrganizeM3Test.t06_filtersCombineAndClearingKeepsSearchAndSort`, `publicationStatusFilterUsesTheSameStatusAsTheCalendar`, `pendingProgressAndOfflineComeFromLocalDataAndUnknownIsNotZero`; `LibraryScreenM3Test.t06_moreFiltersShowWhatIsOnAndClearAll`, `cardsShowWhatIsLeftToReadAndWhatIsDownloaded` | Automatizada, Interfaz, Visual |
| 7 | Orden por valoración | `RatingsM3Test.t7_t8_libraryFiltersSortsAndSummarizesRatings`; `LibraryOrganizeM3Test.sortHasBothDirectionsUnknownLastAndStableTies`; `LibraryScreenM3Test.sortMenuHasBothDirectionsWithTheirText` | Automatizada, Interfaz |
| 8 | Obras sin valorar | `RatingsM3Test.t7_t8_libraryFiltersSortsAndSummarizesRatings` («Sin valorar» al final en los dos sentidos, nunca 0; filtro y Resumen) | Automatizada |
| 9 | Preferencias de presentación conservadas | `LibraryOrganizeM3Test.t09_presentationAndSortAreRememberedAndGoInBackups` | Automatizada |
| 10 | Historial agrupado por fecha | `LibraryHistoryResumenM3Test.t10_historyIsGroupedByLocalDayWithTheRealReadMark`, `historySearchAndFilter`; `LibraryScreenM3Test.t10_historyTabShowsTheRealReadMarkSearchAndFilter` | Automatizada, Interfaz, Visual |
| 11 | Borrar el historial sin tocar nada más | `LibraryHistoryResumenM3Test.t11_deletingHistoryKeepsProgressReadsBookmarksNotesAndDownloads` | Automatizada |
| 12 | Acceso a Descargas | `LibraryHistoryResumenM3Test.t12_downloadedSummaryCountsOnlyFinishedChapters`, `resumenLinksOpenTheirGroupInTheLibrary` (lo descargado abre Descargas); `LibraryScreenM3Test.t01_fourTabsInsideTheLibrary` | Automatizada, Interfaz |
| 13 | Resumen sin duplicar obras vinculadas | `LibraryHistoryResumenM3Test.t13_resumenCountsEachWorkOnceAndMatchesTheLibrary`, `removingAndErasingAWorkKeepsTheTabsCoherent`; `LibraryScreenM3Test.t13_resumenShowsLibraryFactsAndOpensEachGroup` | Automatizada, Interfaz, Visual |

## Valoraciones (14-21)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 14 | Valoración rápida con medios puntos | `RatingsM3Test.t14_quickRatingInHalfPoints`; `RatingUiM3Test.quickInHalfPointsAndConfirmedDelete` | Automatizada, Interfaz, Visual |
| 15 | Editar y quitar valoraciones | `RatingsM3Test.t15_editAndDeleteRatings`; `RatingUiM3Test.quickInHalfPointsAndConfirmedDelete` (quitar pide confirmación) | Automatizada, Interfaz |
| 16 | Cálculo ponderado | `RatingsM3Test.t16_weightedCalculation` (decimal exacto, 2 decimales); `RatingUiM3Test.advancedCompleteShowsTheScore` | Automatizada, Interfaz |
| 17 | Pesos que no suman 100 % | `RatingsM3Test.t17_weightsThatDoNotAddUpTo100AreRejected`; `RatingUiM3Test.weightsMustAddUpTo100AndCanBeReset` («Guardar» no se activa) | Automatizada, Interfaz, Visual |
| 18 | Criterios sin puntuar | `RatingsM3Test.t18_unscoredCriteriaMakeADraft` (borrador, nunca 0); `RatingUiM3Test.advancedDraftBreakdownAndHistoricalWeights` | Automatizada, Interfaz |
| 19 | Restablecer los pesos | `RatingsM3Test.t19_resetWeights`; `RatingUiM3Test.weightsMustAddUpTo100AndCanBeReset` | Automatizada, Interfaz |
| 20 | Pesos históricos conservados | `RatingsM3Test.t20_historicalWeightsAreKept`; `RatingUiM3Test.advancedDraftBreakdownAndHistoricalWeights` | Automatizada, Interfaz |
| 21 | Elegir rápida o avanzada | `RatingsM3Test.t21_quickAndAdvancedChoice` (principal, nunca se suman); `RatingUiM3Test.rowShowsShioriAndMalSeparately` | Automatizada, Interfaz, Visual |

## Reseñas, datos personales y copias (22-30)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 22 | Reseñas: crear, editar y borrar | `ReviewsRemovalM3Test.t22_reviewsCreateEditDelete` (fechas; guardar sin cambios no cambia la de edición); `ReviewRemovalUiM3Test.editorCreatesWithOptionalTitleAndSpoilers`, `editorEditsAndDeletesWithConfirmation`, `rowWithoutSpoilersShowsTheTextAndOnlyTheCreationDate` | Automatizada, Interfaz, Visual |
| 23 | Spoilers | `ReviewsRemovalM3Test.t23_t24_spoilerFlagIsKeptAndNothingIsSent`; `ReviewRemovalUiM3Test.rowHidesSpoilersUntilAskedAndShowsDates` (título y texto ocultos hasta «Mostrar») | Automatizada, Interfaz, Visual |
| 24 | Sin conexión | `RatingsM3Test.t24_t25_offlineAndIndependentFromMal` (con la red de la prueba caída, todo se guarda); `ReviewsRemovalM3Test.t23_t24_spoilerFlagIsKeptAndNothingIsSent` (las reseñas se guardan en local sin ninguna petición) | Automatizada |
| 25 | Independencia de MyAnimeList | `RatingsM3Test.t24_t25_offlineAndIndependentFromMal` (ninguna operación toca `mal_links` ni envía nada); `RatingUiM3Test.rowShowsShioriAndMalSeparately`; `ReviewsRemovalM3Test.t23_t24_…`, `t25_libraryBulkRemoveKeepsDataAndMal` | Automatizada, Interfaz |
| 26 | Cambio de proveedor conservando datos personales | `ReviewsRemovalM3Test.t26_providerChangeKeepsPersonalData` (valoración, reseña y vínculo van con la identidad de la obra, no con la fuente) | Automatizada |
| 27 | Quitar en local y en remoto, de forma explícita | `ReviewsRemovalM3Test.t27a_removeFromShioriKeepsEverythingAndBlocksReimport`, `t27b_removeFromMalOnlyKeepsShioriAndIsNotReAdded`, `t27c_malFailureIsReportedAndCanBeRetried`, `t27d_eraseAllDeletesOnlyThatWork`, `t25_libraryBulkRemoveKeepsDataAndMal`; `ReviewRemovalUiM3Test.removeOnlyFromShioriExplainsWhatIsKept`, `removeOnlyFromMalLeavesShioriAlone`, `withoutMalOnlyShioriIsOffered`, `eraseNeedsItsOwnBoxAndASecondConfirmation`, `eraseIsNotOfferedWithoutPersonalData`, `partialFailureIsNotShownAsDoneAndOffersRetryAndUndo`, `malOnlyFailureSaysNothingWasRemoved`; `LibraryHistoryResumenM3Test.removingAndErasingAWorkKeepsTheTabsCoherent` | Automatizada, Interfaz, Visual |
| 28 | Restaurar copias anteriores | `RatingsM3Test.t28_t29_backupsKeepRatings` y `ReviewsRemovalM3Test.t28_t29_backupsKeepReviews` (una copia sin los campos nuevos se lee y no quita nada del móvil); `ReviewsRemovalM3Test.t28b_oldBackupBringsARemovedWorkBackWithoutSurprises` (una copia de cuando la obra estaba en la Biblioteca la devuelve, sin pisar lo más reciente, sin descargas ni envíos a MyAnimeList, y repetirla no duplica) | Automatizada |
| 29 | Restaurar valoraciones y reseñas | `RatingsM3Test.t28_t29_backupsKeepRatings`, `ReviewsRemovalM3Test.t28_t29_backupsKeepReviews` (vuelven iguales, con sus pesos y fechas; restaurar dos veces no duplica; lo cambiado después en el móvil no lo pisa una copia más antigua; filas que no se entienden se ignoran) | Automatizada |
| 30 | Migraciones | `RatingsM3Test.t30_migration23To24AddsRatingsWithoutTouchingData`, `ReviewsRemovalM3Test.t30_migration24To25AddsReviewsAndMarksWithoutTouchingData` (solo añaden; repetir la 24 → 25 no falla); cadena completa hasta v25 en `MigrationV18Test`, `IdentityTest`, `LibraryTest`, `BookmarksM2Test`, `DownloadErrorsM2Test` | Automatizada |

## Correcciones de M2 y regresión (31-36)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 31 | «Quitar zoom» en manga y en doble página | `ReaderZoomM3Test.t31_resetButtonRightToLeft`, `t31_resetButtonLeftToRight`, `t31_resetButtonInDoublePage` (con la pantalla de la v1.0.132 la de doble página falla: no había forma de quitarlo) | Interfaz, Visual |
| 32 | Desplazarse por una página ampliada | `ReaderZoomM3Test.t32_panningAZoomedPageMovesTheImageAndTurnsOnlyWithAnIntentionalSwipe`, `t32_aZoomedLastPageNeverChangesChapter` | Interfaz |
| 33 | Descargas parciales con memoria acotada | `PartialPagesM3Test` (5: copia lo conocido, repetir no duplica, archivo roto, límite de espacio, capítulo de 300 imágenes); `PartialMemoryBenchmark` (pico de memoria de 92 MB a 9 MB con 240 imágenes) | Automatizada, Simulada |
| 34 | Reintentos de descargas fallidas antes de M2 | `LegacyFailuresM3Test.legacyFailuresAreNotReactivatedOnTheirOwn`, `aManualRetryMovesItIntoTheM2Retries`, `aManualLegacyFailureKeepsSayingOnlyByHand` | Automatizada |
| 35 | Rendimiento con bibliotecas grandes | `LibraryBenchmark` (100, 500 y 2000 obras, v1.0.132 frente a M3; ver «Rendimiento» en `m3-biblioteca-avanzada.md`) | Simulada |
| 36 | Regresiones del lector y de las descargas | Todo el paquete anterior sigue pasando: lector (`ReaderBlackPagesTest`, `ReaderPagedPagesTest`, `ReaderProgressTest`, `ReaderRestoreTest`, `ReaderPrefetchTest`, `ReaderPrefetchImagesTest`, `ReaderSmoothnessTest`, `ReaderModesM2Test`, `ReaderDoublePageTest`, `ReaderViewM2Test`, `ReaderEndCardM2Test`) y descargas (`DownloadErrorsM2Test`, `DownloadImagesM2Test`, `AutoDownloadsTest`, `CierreM12DeleteTest`, `DownloadNoticesTest`); `ReaderZoomM3Test.brightnessDefaultsToTheSystemOneAndIsNeverPerWork`; `ReaderM2Benchmark` (v1.0.132 frente a M3, rondas alternadas) | Automatizada, Interfaz, Simulada |

## Otras correcciones de M3-1

| Requisito | Pruebas | Nivel |
|---|---|---|
| Validación de imágenes según la versión de Android (AVIF desde Android 12, HEIF desde Android 9) | `ImageCheckM3Test` (4) | Automatizada |
| Un mismo cierre inesperado cuenta una sola vez para el modo seguro | `CrashReporterChainM3Test` (2) | Automatizada |

## Comprobaciones pedidas al aprobar M3-5

| Comprobación | Pruebas |
|---|---|
| Valoraciones y reseñas ligadas a la identidad permanente | `ReviewsRemovalM3Test.t26_…`, `t27d_…` (la identidad y el vínculo con MyAnimeList se conservan al borrar) |
| Cambio de proveedor | `ReviewsRemovalM3Test.t26_providerChangeKeepsPersonalData` |
| Protección de spoilers (título y texto) | `ReviewRemovalUiM3Test.rowHidesSpoilersUntilAskedAndShowsDates` |
| Quitar solo de Shiori, solo de MyAnimeList y de los dos | `ReviewsRemovalM3Test.t27a_…`, `t27b_…`, `t27c_…`; `ReviewRemovalUiM3Test.removeOnlyFromShiori…`, `removeOnlyFromMal…`, `partialFailure…` |
| Errores de conexión en operaciones remotas | `ReviewsRemovalM3Test.t27c_…` (sin conexión y servidor caído); `ReviewRemovalUiM3Test.partialFailureIsNotShownAsDoneAndOffersRetryAndUndo`, `malOnlyFailureSaysNothingWasRemoved` |
| Recuperación de operaciones parciales | `ReviewsRemovalM3Test.t27c_…` (reintentar solo MyAnimeList; repetirlo no hace daño); `ReviewRemovalUiM3Test.partialFailure…` («Reintentar MyAnimeList» y «Volver a añadir a Shiori») |
| Protección contra reimportaciones | `ReviewsRemovalM3Test.t27a_…` («Importar mi lista» no la trae y lo dice), `t27b_…` (la sincronización no la vuelve a añadir a tu lista) |
| Volver a añadir una obra por decisión propia | `ReviewsRemovalM3Test.t27a_…` (vuelve con todo), `t27d_…` (tras borrar, vuelve limpia: no reaparece nada borrado, tampoco los capítulos que MyAnimeList ya tenía como leídos) |
| Borrado definitivo solo de la obra elegida | `ReviewsRemovalM3Test.t27d_eraseAllDeletesOnlyThatWork`; `LibraryHistoryResumenM3Test.removingAndErasingAWorkKeepsTheTabsCoherent` |
| Restauración repetida sin duplicados | `RatingsM3Test.t28_t29_…`, `ReviewsRemovalM3Test.t28_t29_…`, `t28b_…` |
| Conservación de valoraciones y reseñas más recientes | `RatingsM3Test.t28_t29_…`, `ReviewsRemovalM3Test.t28_t29_…`, `t28b_…` |
| Coherencia de Biblioteca, Historial, Descargas y Resumen | `LibraryHistoryResumenM3Test.removingAndErasingAWorkKeepsTheTabsCoherent`, `t11_…`, `t13_…` |

## Tutoriales, documentación y capturas

| Requisito | Pruebas | Nivel |
|---|---|---|
| Tutoriales al día (131 temas), sin duplicados, con imágenes que existen y destinos que abren una pantalla real | `TutorialsTest` | Automatizada |
| Capturas reales con datos ficticios | `DemoTour` con `-Dscreenshots` (la app de verdad, en Robolectric, con obras de ejemplo) y las capturas de `LibraryScreenM3Test`, `RatingUiM3Test`, `ReviewRemovalUiM3Test` y `ReaderZoomM3Test` | Visual (no son del teléfono) |

## Regresiones anteriores que siguen abiertas

No se dan por resueltas solo porque no se hayan reproducido. Tienen pruebas automáticas que pasan, pero quedan
**abiertas hasta comprobarlas en el teléfono en uso prolongado** (sección D de `m3-checklist-telefono.md`):

| Regresión | Pruebas que pasan | Estado |
|---|---|---|
| Páginas negras | `ReaderBlackPagesTest` (12), `ReaderPagedPagesTest` | Abierta: pendiente en el teléfono |
| Tirones en sesiones largas | `ReaderSmoothnessTest` (7), `ReaderPrefetchTest.longSessionMemoryStaysWithinTheWindow` | Abierta: los fotogramas solo se miden en el teléfono (diagnóstico del lector) |
| Capítulos que no quedan como leídos | `ReaderProgressTest`, `ReaderRestoreTest` | Abierta: pendiente en el teléfono |
| Precarga efectiva | `ReaderPrefetchImagesTest`, `ReaderM2Benchmark` | Abierta: la red real del teléfono puede ser distinta |
| Descargas automáticas de futuras publicaciones | `AutoDownloadsTest.futurePublicationIsQueuedByThePeriodicCheck`, `publicationSeenFirstInTheDetailIsDownloadedToo` | Abierta: necesita una publicación real |
| Fallo ocasional «Detected multithreaded access to SnapshotStateObserver» en `ReaderPagedPagesTest` (solo en pruebas) | No se ha vuelto a reproducir | Abierta: si vuelve, se guarda el informe |
