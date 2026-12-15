# M2: matriz de las 36 pruebas de aceptación (§23)

Cada fila relaciona un requisito con las pruebas concretas que lo comprueban (clase y método) y su nivel
real de verificación.

## Niveles

| Nivel | Qué significa aquí |
|---|---|
| **Auto-UI** | Prueba automática con la interfaz real de Compose en Robolectric: se dibuja, se toca y se desliza con gestos simulados y se comprueban píxeles o estados. No es un teléfono. |
| **Auto-JVM** | Prueba automática de la lógica en la JVM (con Room en memoria, WorkManager de pruebas y una fuente simulada, sin peticiones reales). |
| **Simulado** | Medición en la JVM con datos y tiempos simulados (§24). Sirve para comparar versiones, no para saber cuánto tarda en el teléfono. |
| **Emulador** | La sonda de CI instala el APK en un emulador Android 14, lo arranca y prueba las extensiones. **No recorre el lector**: ningún requisito de esta tabla está probado en emulador. |
| **Teléfono** | Comprobado en el dispositivo físico. **Ninguno** lo está todavía: es la lista de comprobación de la entrega. |

Todas las filas: **Teléfono: pendiente** · **Emulador: no** (salvo que la app arranca, en la sonda).

## Lector: modos, controles y final (1-18)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 1 | Páginas de derecha a izquierda | `ReaderDoublePageTest.t01_rightToLeftTapsAndSwipes` (toque a la izquierda y deslizar a la derecha avanzan; el otro lado retrocede); `ReaderPagedPagesTest.mangaPagesComeBackInPagedMode`; `ReaderModesM2Test.directionOnlyChangesHowAPairIsDrawn` | Auto-UI, Auto-JVM |
| 2 | Páginas de izquierda a derecha | `ReaderDoublePageTest.t02_leftToRightTapsAndSwipes` (al revés que el 1); `ReaderModesM2Test.directionOnlyChangesHowAPairIsDrawn` | Auto-UI, Auto-JVM |
| 3 | Lectura vertical | `ReaderBlackPagesTest` (12 pruebas: páginas que vuelven al desplazarse en los dos sentidos, tiras altas y mixtas, cachés vaciadas, desplazamiento rápido, conexión perdida y recuperada, imagen rota, capítulo descargado sin red, vuelta del segundo plano, páginas visibles mientras se descargan otras); `ReaderProgressTest.verticalEndWithShortPagesIsNaturalNotAJump`, `nextAfterSeeingTheLastLongPageCompletes` | Auto-UI, Auto-JVM |
| 4 | Doble página | `ReaderDoublePageTest.pairsInMangaOrderPanoramaAloneAndEndCard` (par en orden de manga, panorámica sola, tarjeta de fin, vuelta a una página sin cambiar de página, ninguna imagen pedida dos veces); `ReaderModesM2Test.doublePageOnlyWhenAsked`, `readingPairByPairIsNaturalReading`, `skippingPairsIsStillAJump` | Auto-UI, Auto-JVM |
| 5 | Modo automático y manual | `ReaderModesM2Test.autoUsesTheCheckedFormatNotOnlyTheLanguage`, `autoPrefersTheShapeOfThePagesFromTheSource`, `autoFallsBackToLanguageAndThenToVertical`, `mostSpecificLevelWins` | Auto-JVM |
| 6 | Preferencias por obra | `ReaderModesM2Test.mostSpecificLevelWins`, `scopeSaysWhereEachValueComesFrom`, `defaultsAreTheBehaviourBeforeM2`, `badOrUnknownValuesFallBackSafely`; `BookmarksM2Test.t26_backupsKeepReaderSettings` (la obra conserva su ajuste al restaurar) | Auto-JVM |
| 7 | Panorámicas y número impar de páginas | `ReaderModesM2Test.coverGoesAloneAndTheRestInPairs`, `oddCountLeavesTheLastPageAlone`, `panoramaGoesAloneAndItsPartnerToo`, `withoutLoneCoverEverythingIsPaired`, `everyPageIsInExactlyOneSpreadInOrder`; `ReaderDoublePageTest.pairsInMangaOrderPanoramaAloneAndEndCard` | Auto-JVM, Auto-UI |
| 8 | Orientación | `ReaderViewM2Test.t08_orientationOnlyWhileReading` (horizontal, vertical, automática y vuelta a la de antes al salir) | Auto-UI |
| 9 | Zoom y ajuste | `ReaderViewM2Test.t09_pinchZoomsAndNormalScrollIsUntouched` (pellizco, desplazamiento y toques sin zoom, mover la vista ampliada, que la lista avance como lectura), `t09_zoomMath`, `t09_zoomOnlyCountsWhatTheZoomedViewShows`; `ReaderModesM2Test.fitsNeverDistortThePage` | Auto-UI, Auto-JVM |
| 10 | Brillo | `ReaderViewM2Test.t10_brightnessOnlyWhileReading`; `ReaderModesM2Test.systemBrightnessInASessionOverridesAGeneralBrightness`, `brightnessIsStoredWithADotWhateverTheLanguage` | Auto-UI, Auto-JVM |
| 11 | Pantalla completa | `ReaderViewM2Test.t11_fullscreenOnlyWhileReading` (pantalla encendida mientras se lee, todo restablecido al salir) | Auto-UI |
| 12 | Controles | `ReaderDoublePageTest.t01_…`, `t02_…` (toques laterales y deslizar); `ReaderDoublePageTest.pairsInMangaOrderPanoramaAloneAndEndCard` (un toque no cambia de capítulo: lleva a la tarjeta de fin y vuelve); `ReaderRestoreTest.usingThePageBarToReachTheEndIsAJump` | Auto-UI, Auto-JVM |
| 13 | Final en vertical | `ReaderEndCardM2Test.t13_verticalEndCardMarksOffersNextAndNeverChangesChapterByItself` (lector real: la tarjeta aparece tras la última imagen, leer hasta ella marca el capítulo y se guarda, dice cuál es el siguiente, tocar los bordes o seguir deslizando no cambia de capítulo, «Siguiente capítulo» abre el 2 sin marcarlo), `t13_lastChapterSaysUpToDateAndManualModeMarksOnlyWithTheButton` (último capítulo: «Estás al día…», sin «Siguiente»; en modo manual solo el botón lo marca); `ReaderModesM2Test.endTextsDistinguishUpToDateFromFinished`, `readStatusNeverClaimsReadWithoutReason`; `ReaderProgressTest.verticalEndWithShortPagesIsNaturalNotAJump`; `ReaderViewM2Test.t09_zoomOnlyCountsWhatTheZoomedViewShows` (con zoom, el final es ver el borde de la última página) | Auto-UI, Auto-JVM |
| 14 | Final en horizontal | `ReaderDoublePageTest.pairsInMangaOrderPanoramaAloneAndEndCard` (tarjeta como página propia, sin tapar la última, vuelta atrás) | Auto-UI |
| 15 | Último capítulo disponible | `ReaderModesM2Test.endTextsDistinguishUpToDateFromFinished` («al día» frente a «finalizada»); `ReaderRestoreTest.endOfChapterRules` | Auto-JVM |
| 16 | Registro al terminar | `ReaderProgressTest.finishingAndPressingNextMarksEachChapter`, `leavingAChapterUnfinishedDoesNotComplete`, `jumpingToTheEndThenNextDoesNotComplete`, `manualModeNeverCompletesOnNext`, `completionIsSavedLocallyEvenIfMyAnimeListFails`; `ReaderRestoreTest.readingPageByPageCompletesWithoutWaiting`, `jumpingStraightToTheEndDoesNotMarkTheChapterRead` | Auto-JVM |
| 17 | Lectura rápida | `ReaderProgressTest.repeatedNextTapsOpenOnlyTheNextChapter`; `ReaderBlackPagesTest.fastScrollCancelsLoadsThatComeBackLater` | Auto-JVM, Auto-UI |
| 18 | Cambio de capítulo con guardado lento | `ReaderProgressTest.slowPersistenceAndImmediateCloseLoseNothing`, `v1089_slowWritesAndConsecutiveChapterChanges`, `concurrentSavesNeverUndoACompletion` | Auto-JVM |

## Marcadores, notas, restauración y copias (19-26)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 19 | Marcadores: crear, ver, ir, editar y borrar | `BookmarksM2Test.t19_bookmarksCrud`; `BookmarksSheetTest.listsOpensEditsAndDeletesOneByOne` | Auto-JVM, Auto-UI |
| 20 | Marcadores en imágenes largas | `BookmarksM2Test.t20_bookmarkInsideALongImageKeepsItsHeight` | Auto-JVM |
| 21 | Cambio de proveedor con marcadores | `BookmarksM2Test.t21_providerChangeKeepsTheOriginal` | Auto-JVM |
| 22 | Notas | `BookmarksM2Test.t22_chapterNotesCrud`; `BookmarksSheetTest.noteDialogWritesAndSaves` | Auto-JVM, Auto-UI |
| 23 | Restaurar desde segundo plano | `ReaderRestoreTest.restoredReaderReopensTheChapterBeingReadNotTheOriginalOne`, `freshNavigationStillOpensTheChapterTheUserChose`; `ReaderBlackPagesTest.pagesComeBackAfterReturningFromTheBackground` | Auto-JVM, Auto-UI |
| 24 | Reinicio de la app | `ReaderRestoreTest.pagePositionIsSavedAndReused`, `aRereadResumesWhereItWasLeft`; `DownloadErrorsM2Test.pendingRetriesSurviveARestart`; `AutoDownloadsTest.survivesAnAppRestart`; medición §24 «reabrir» (vuelve a la página en que se dejó) | Auto-JVM, Simulado |
| 25 | Sin conexión | `OfflineProgressTest` (3); `ReaderBlackPagesTest.downloadedChapterIsShownWithoutAnyNetwork` | Auto-JVM, Auto-UI |
| 26 | Copias de seguridad | `BookmarksM2Test.t26_backupsKeepBookmarksAndNotes`, `t26_backupsKeepReaderSettings`; `BackupTest` (ida y vuelta, unión, formatos anteriores) | Auto-JVM |

## Precarga, caché y descargas (27-36)

| # | Requisito | Pruebas | Nivel |
|---|---|---|---|
| 27 | Precarga 0 / 1 / 2 capítulos | `ReaderPrefetchTest.targetsSkipNoticesAndRespectCount`, `defaultsAreOneChapterWifiOnly250Mb`; `ReaderRestoreTest.nextChapterPageListIsPrefetchedOnUnmeteredNetworkAndReused`, `nothingIsPrefetchedOnMeteredNetworkWithWifiOnly`, `downloadedChaptersAreNotPrefetched`, `twoChaptersAreQueuedAndChangingChapterCancels`; `ReaderPrefetchImagesTest` (13) | Auto-JVM |
| 28 | Desplazamiento repetido | `ReaderBlackPagesTest.pagesComeBackAfterScrollingAwayInBothDirections`, `tallAndMixedPagesComeBack`; `ReaderPrefetchTest.longSessionMemoryStaysWithinTheWindow` | Auto-UI, Auto-JVM |
| 29 | Imágenes expulsadas de la caché | `ReaderBlackPagesTest.pagesComeBackAfterTheMemoryCacheIsCleared`, `pagesComeBackAfterBothCachesAreCleared`; `ReaderPrefetchImagesTest.imagesEvictedFromTheCacheAreRequestedAgain`; `ReaderPrefetchTest.releasedImagesCanBeRequestedAgain` | Auto-UI, Auto-JVM |
| 30 | Descargas simultáneas | `AutoDownloadsTest.v1089_simultaneousAutomaticDownloads`, `noDuplicates`; `DownloadNoticesTest.addingDuringTheDownloadGrowsTheSameBatch` | Auto-JVM |
| 31 | Recuperar páginas con error | `ReaderRestoreTest.retryingAPageEscalatesAndNeverLoops`, `pageErrorsAreExplained`; `ReaderBlackPagesTest.losingAndRecoveringTheConnection`, `aPageThatNeverArrivesBecomesAnErrorAfterTheLimit`, `aBrokenImageIsAnErrorNotABlankPage` | Auto-JVM, Auto-UI |
| 32 | Descarga con 404 | `DownloadErrorsM2Test.failuresAreClassifiedAndNotAllCalled404`, `aChapterWithoutPagesIsReportedAsGone`, `retriesAreSpacedAndBounded`, `whenAlmostEverythingIsMissingItStopsAsking`, `aProviderRestrictionStopsTheChapterWithoutInsisting` | Auto-JVM |
| 33 | Recuperación posterior de una imagen | `DownloadErrorsM2Test.anImageThatComesBackLaterIsRecoveredByTheAutomaticRetry`; `AutoDownloadsTest.complementoM2_failedAutomaticChapterIsRetriedSpacedAndBounded` | Auto-JVM |
| 34 | La cola sigue tras un error | `DownloadImagesM2Test.t12_aFailedChapterDoesNotStopTheRestOfTheQueue` | Auto-JVM |
| 35 | Notificaciones con el motivo | `DownloadErrorsM2Test.theErrorNoticeSaysWhichChapterAndWhy`, `messageNamesPagesAndCode`, `severalFailuresMakeOneSummary`, `repeatedAutomaticFailuresDoNotRepeatTheNotice` | Auto-JVM |
| 36 | Suscripciones, exclusiones y cancelaciones | `CierreM12DeleteTest` (19: borrar uno, todo, reactivar con o sin exclusiones, obra entera, cancelar en curso, concurrencia, reinicio, copias); `DownloadErrorsM2Test.disablingAutoOrCancellingStopsTheRetries`; `AutoDownloadsTest.cancellingAutomaticDownloads` | Auto-JVM |

## Complemento tras la auditoría de v1.0.120

| Requisito | Pruebas | Nivel |
|---|---|---|
| Reintentos de descargas automáticas con error (espaciados, acotados, aparte en el desglose) | `AutoDownloadsTest.complementoM2_failedAutomaticChapterIsRetriedSpacedAndBounded`; `DownloadErrorsM2Test.retriesAreSpacedAndBounded`, `automaticRetriesStopAfterTheLimit`, `pendingRetriesSurviveARestart` | Auto-JVM |
| Validación de las imágenes descargadas (por su contenido, sin decodificar) | `DownloadImagesM2Test.t05` a `t11` | Auto-JVM |
| Integridad del CBZ (solo con todas las imágenes válidas; sin `.part` ni CBZ incompletos) | `DownloadImagesM2Test.t10_theChapterIsOnlyCompletedWhenEveryImageIsValid`; `DownloadErrorsM2Test.missingImagesNeverMarkTheChapterAsDownloaded`, `partialPagesAreLimitedAndCleaned` (el CBZ abre con sus 4 imágenes); `AutoDownloadsTest.losingWifiMidChapterLeavesNothingHalfDone` | Auto-JVM |

## Rendimiento (§24)

Ver `m2-rendimiento.md` (`ReaderM2Benchmark` y `DownloadBenchmark`, v1.0.120 frente a M2, rondas alternadas). Nivel: **Simulado**. Ninguna medición se ha hecho en el teléfono.

## Tutoriales y capturas

| Requisito | Pruebas | Nivel |
|---|---|---|
| Tutoriales del lector (zoom, doble página, ajustes, final, marcadores, notas, finalización) con imágenes que existen | `TutorialsTest` (cada imagen citada está en los recursos; cada destino abre una pantalla real) | Auto-JVM |
| Capturas reales con datos ficticios | `DemoTour` con `-Dscreenshots` (la app de verdad, en Robolectric, con obras y páginas de ejemplo): `lector-zoom`, `lector-doble`, `lector-ajustes`, `lector-fin`, `lector-marcadores`, además de las anteriores | Auto-UI (no son del teléfono) |

## Regresiones anteriores que siguen abiertas

No se dan por resueltas solo porque no se hayan reproducido. Tienen pruebas automáticas que pasan, pero
quedan **abiertas hasta comprobarlas en el teléfono**:

| Regresión | Pruebas que pasan | Estado |
|---|---|---|
| Páginas negras | `ReaderBlackPagesTest` (12), `ReaderPagedPagesTest`; medición §24 (alguna página tarda un instante en aparecer tras deslizar, en las dos versiones; ninguna se queda en negro) | Abierta: pendiente en el teléfono |
| Tirones en sesiones largas | `ReaderSmoothnessTest` (7), `ReaderPrefetchTest.longSessionMemoryStaysWithinTheWindow` | Abierta: los fotogramas solo se miden en el teléfono (diagnóstico del lector) |
| Capítulos que no quedan como leídos | `ReaderProgressTest` (21), `ReaderRestoreTest` (18) | Abierta: pendiente en el teléfono |
| Precarga efectiva en el teléfono | `ReaderPrefetchImagesTest` (13), `ReaderRestoreTest` (precarga) | Abierta: en la medición §24 la precarga pide 5 de 16 imágenes del siguiente capítulo mientras se lee (igual que en v1.0.120); el teléfono, con su red real, puede ser distinto |
| Descargas automáticas de futuras publicaciones | `AutoDownloadsTest.futurePublicationIsQueuedByThePeriodicCheck`, `publicationSeenFirstInTheDetailIsDownloadedToo` | Abierta: necesita una publicación real en el teléfono |
