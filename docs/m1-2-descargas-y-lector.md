# M1.2 — Descargas, avisos de descarga y auditoría integral del lector

Corrección de M1.1 / revisión de la v1.0.97, con dos anexos integrados en la misma compilación:

- **Anexo de Play Protect:** informe aparte en [`docs/play-protect.md`](play-protect.md).
- **Anexo definitivo del lector (P0):** sustituye al anexo anterior de las páginas negras.

Base: v1.0.97 (`11c6373`). **M2 no empieza sin autorización.**

## 0. Niveles de verificación

Cada resultado lleva uno de estos niveles, sin mezclarlos:

| Nivel | Significa |
|---|---|
| **Implementado** | El código está hecho. |
| **Probado automáticamente** | Lo comprueba una prueba que se ejecuta en cada compilación. Las pruebas usan JVM + Robolectric, con servidores y fuentes simulados. |
| **Probado (simulado)** | Medido con una simulación controlada, no en un teléfono. |
| **Probado en emulador** | No hay emulador en este entorno: **nada de M1.2 se ha probado en emulador.** |
| **Verificado en dispositivo** | Solo lo puede hacer el usuario. **Nada de M1.2 lo está todavía.** |
| **Pendiente** | Todavía sin hacer o sin comprobar. |

Lo intermitente que no se reprodujo **no se da por corregido**. Queda abierto, con las herramientas de diagnóstico preparadas.

## 1. Velocidad de las descargas

### 1.1 Cómo se midió

`DownloadBenchmark` (prueba bajo demanda: `-Dperf=<archivo.md>`) baja los mismos capítulos en modo manual y automático, con el código real de `DownloadManager` / `DownloadWorker`.

- **Proveedor simulado:**
  - 12 páginas de 150 kB por capítulo;
  - 60 ms de espera por imagen y 150 ms por lista;
  - un enlace compartido de 5 MB/s.
- **Escenarios:** 1, 10 y 30 capítulos; 3 obras; con el lector abierto; con precarga; y con fallos (1 de cada 25 peticiones).
- No se descargó nada de proveedores reales.
- La versión anterior se midió en el mismo entorno independiente (la del commit `11c6373`), nunca sobre la base de datos del usuario.
- Nivel: **probado (simulado)**.

### 1.2 Antes y después (resumen)

| Medición | Antes (v1.0.97) | Después |
|---|---|---|
| 30 capítulos, manual | 39,2 s · 45,9 cap./min | 18,5 s · 97,3 cap./min |
| 30 capítulos, automática | 39,2 s · 46,0 cap./min | 18,5 s · 97,5 cap./min |
| 3 obras × 10, automática | 39,1 s | 18,5 s |
| 10 capítulos con el lector abierto | 13,7 s | 12,0 s (1 imagen a la vez: el lector manda) |
| 10 capítulos con fallos | 17,3 s · 4 reintentos | 10,2 s · 4 reintentos |
| 10 capítulos, 2 ya precargados por el lector | — | 5,3 s · 24 imágenes sacadas de la caché, sin pedirlas |
| Escrituras en la base de datos (30 cap.) | 450 | 90 |
| Escritura del CBZ (30 cap.) | 1 018 ms | 62 ms |
| Relecturas de la lista de cola (30 cap.) | 422 | 61 |
| Memoria pico (30 cap.) | 28 MB | 20 MB |

Las tablas completas, con todas las columnas, van en la entrega: `rendimiento/antes.md` y `rendimiento/despues.md`.

**Manual y automática:** no había una diferencia propia entre las dos; las dos usan la misma cola y el mismo trabajo. Que en el teléfono las automáticas parecieran más lentas tiene dos explicaciones posibles, **sin confirmar**:

- las automáticas suelen correr en segundo plano, donde Android aplaza el trabajo;
- antes, la cola se recorría capítulo a capítulo con muchas escrituras.

No se promete ninguna velocidad: depende de la fuente y de la red.

### 1.3 Causas encontradas y cambios

| Causa (medida) | Cambio |
|---|---|
| Una imagen detrás de otra, siempre | Hasta 3 imágenes a la vez del mismo capítulo, y 1 si el lector está abierto. Sigue el límite por fuente; no se suben las conexiones sin control. |
| El CBZ se comprimía (las imágenes no se comprimen más) | Se guarda sin comprimir (STORED) con su CRC: el mismo archivo íntegro, sin trabajo de CPU inútil. |
| Progreso escrito en la base de datos en cada página | Como mucho cada 750 ms. |
| La lista de páginas del siguiente capítulo se pedía al terminar el anterior | Se pide por adelantado, mientras se baja el actual. |
| La cola se volvía a leer entera tras cada capítulo | Se lee una vez por vuelta. Las manuales van antes que las automáticas, sin bloquearlas para siempre. |
| Reintentos con esperas largas | Reintentos a 1 s y 2 s, contados («Reintentando» en el aviso). |
| Imágenes ya precargadas por el lector se volvían a bajar | Se sacan de la caché de imágenes (sin petición). |

Prioridades (§7):

1. Las imágenes visibles: mientras una página que se ve está cargando, la precarga y las descargas esperan, y nunca para siempre.
2. Las páginas siguientes del capítulo.
3. La precarga de capítulos.
4. Las descargas.

Sin lector abierto, las descargas no tienen límites artificiales. El guardado del progreso no espera a nada.

## 2. Avisos de las descargas (§8–§14)

Nivel: **implementado y probado automáticamente** (`DownloadNoticesTest`, 17 pruebas). **Pendiente en el teléfono.**

### 2.1 Un aviso por lote

- **Lote:** lo pedido desde que la cola estaba vacía. Lo que se añade mientras baja entra en el mismo lote y el total crece.
- **Un único aviso**, con id fijo, silencioso, sin sonido ni vibración, actualizado como mucho una vez por segundo. Muestra:
  - el título de la obra (o «N obras», con una línea por obra al desplegarlo);
  - «37 de 200 capítulos · 18,5 %» y la barra;
  - el estado;
  - el capítulo en curso («Ahora: Cap. 38 (4 de 12 páginas)»).
- **El porcentaje es de capítulos, no de bytes.** No se inventan cantidades: mientras la fuente no dice cuántas páginas tiene el capítulo, no se muestra «a de b páginas».
- **Estados:** Preparando, Descargando, Reintentando, En pausa, Esperando conexión, Esperando Wi-Fi, Espacio insuficiente, Completada, Completada con errores y Cancelada.
- **Al terminar** desaparece el aviso de progreso y queda un resumen: completa, o parcial con el número de errores. Una cancelación no deja resumen. No quedan avisos obsoletos.
- **Acciones:** tocar el aviso abre Descargas.
  - *Pausar* y *Reanudar* cambian la cola real.
  - *Cancelar* quita lo pendiente del lote, conserva lo ya descargado y deja esos capítulos excluidos de la descarga automática, para que no se vuelvan a bajar solos.
  - Nada de eso desactiva la descarga automática de la obra.
  - Al pausar, el capítulo a medias vuelve a la cola sin dejar archivos a medias.
- **Tras un reinicio**, el lote y la pausa se recuperan: se guardan en preferencias propias, y el estado de cada capítulo en la base de datos.
- El nuevo estado `PAUSED_USER` se guarda como texto en la columna existente. **No hay migración** (base de datos v20).

### 2.2 Ajustes (§13)

En *Descargas → Avisos de las descargas*:

- mostrar el progreso;
- avisar al terminar;
- avisar de errores;
- sonido al terminar (desactivado de serie).

Se guardan y entran en las copias de seguridad. Usan canales propios, independientes de los avisos de capítulos nuevos: apagar uno no apaga el otro.

### 2.3 Android (§14): sin servicio en primer plano

Las descargas siguen con WorkManager y el aviso es una notificación normal. **No se usa** un servicio en primer plano (FGS `dataSync`) ni una tarea UIDT. Motivos:

- **El permiso:** FGS `dataSync` pide `FOREGROUND_SERVICE_DATA_SYNC`.
- **El límite:** desde Android 15 ese tipo tiene un tope de 6 horas al día.
- **Los dos:** cambian la forma de instalar y de funcionar de la app, sin pruebas en el teléfono que lo justifiquen.

El permiso `FOREGROUND_SERVICE` que añadía WorkManager se quita del manifiesto, porque no se usa.

Consecuencias:

- Android puede aplazar una descarga larga en segundo plano. Se retoma sola.
- En Android 14 o posterior el aviso se puede apartar aunque siga descargando.
- Si el usuario niega el permiso de notificaciones, las descargas siguen y el progreso se ve en la tarjeta de Descargas (prueba `deniedPermissionStillDownloads`).

Si en el teléfono se ve que Android corta descargas largas, se propondría FGS con datos, antes de hacerlo.

### 2.4 Integridad (§15)

- Un capítulo solo queda «Descargado» con todas sus páginas escritas y el archivo cerrado.
- Al perder la conexión, quedarse sin espacio, pausar, cancelar o reiniciar, el capítulo a medias se descarta y vuelve a la cola. Los completos se conservan.
- Nada se borra solo: ni descargas ni progreso.
- La caché temporal (precarga) y las descargas permanentes siguen separadas.

Pruebas: `pauseMidChapterLeavesNothingHalfDone`, `losingWifiMidChapterLeavesNothingHalfDone`, `runningOutOfSpacePausesAndResumes`, `restartKeepsBatchAndPause` y `downloadedChapterIsShownWithoutAnyNetwork`.

## 3. Auditoría integral del lector (anexo definitivo, P0)

### 3.1 Qué se revisó

- `ReaderScreen`, `ReaderViewModel`, `ReaderPrefetch` y `VerticalPage` (carga, troceado y decodificación por partes).
- La caché de memoria y de disco de Coil, el reciclaje de `LazyColumn`, la cancelación de peticiones y la prioridad de red.
- Las descargas permanentes, la navegación entre capítulos, el guardado del progreso y el diagnóstico.
- Todo ello comparado con las versiones aprobadas: la B.1 (v1.0.60), el cierre de C (v1.0.74 / v1.0.80), la fase previa a M1 y la revisión de la v1.0.89.

No se dio por hecha una causa común.

### 3.2 Páginas negras al volver a una página

**Causa probable (no confirmada en el teléfono)**, en dos partes:

1. **Páginas troceadas no se guardaban.** En la fase previa a M1 se dejó de guardar en memoria la imagen entera de las páginas troceadas, para no tenerla dos veces. Pero los trozos tampoco se guardaban: al volver había que decodificar otra vez la página entera.
2. **El aviso de carga quedaba lejos de la vista.** Mientras tanto, el hueco con el alto de la página se veía negro, porque el indicador de carga estaba centrado y en una tira alta caía fuera de la pantalla.

Si la decodificación tardaba o se cancelaba al seguir desplazando, el hueco seguía negro.

**Cambios:**

- **Trozos en caché.** Las páginas troceadas se guardan ya troceadas en la caché de memoria, con su límite (`PreparedPages`): al volver se ven al momento. Si Android libera esa memoria, se recuperan del disco y, si hace falta, de la red.
- **Aviso visible.** En las tiras altas el aviso de carga se repite arriba, en medio y abajo, y el lector nunca muestra un hueco negro sin aviso.
- **Tiempo máximo.** Pasados 45 s, la página pasa a error con *Reintentar página*, *Buscar alternativa* y *Diagnóstico* (`aPageThatNeverArrivesBecomesAnErrorAfterTheLimit`, con el reloj llevado a mano).
- **Imagen vacía.** Una imagen sin píxeles se pide otra vez una sola vez y, si sigue vacía, es un error con acciones.
- **Al reintentar** se ve «cargando», no el error anterior.
- **Sin bucles.** No hay reintentos solos; cada vez que se vuelve a la página, se intenta una vez.
- **Registro por página** (`PageTrace`): qué se pidió, de dónde salió, si se canceló y cuánto tardó. Va en el diagnóstico.

Nivel: **probado automáticamente**. `ReaderBlackPagesTest`, 12 pruebas, **comprueba el color que se dibuja**, no solo que la petición terminó. `ReaderPagedPagesTest` hace lo mismo en el modo de páginas. **Pendiente de verificar en el teléfono:** el caso del usuario no se reprodujo aquí, así que **sigue abierto**.

**Nota sobre un fallo de las pruebas (no de la app).** En una ejecución completa, `prefetchOfTheSamePagesDoesNotBlankThem` falló una vez: la página 8 se dio por caducada en 0,3 s reales. Antes, `pagesComeBackAfterTheMemoryCacheIsCleared` había fallado una vez sin causa visible, quizá por lo mismo. La causa está en las pruebas: mientras gira el indicador de carga, el reloj simulado de Compose avanza fotograma a fotograma más deprisa que el real. Así «pasaban» 45 s mientras la imagen aún se decodificaba en otro hilo. En el teléfono el reloj es el real. Las pruebas de pantalla quitan ahora ese límite (una página que no llega sigue fallando, por la espera de 15 s de la prueba). El límite se comprueba aparte, con el reloj llevado a mano. La app no cambia de comportamiento: sigue siendo 45 s.

### 3.3 Precarga (regresiones confirmadas en simulación)

| Problema | Desde | Efecto | Cambio |
|---|---|---|---|
| La lista precargada caducaba y la fuente daba direcciones nuevas | v1.0.80 (listas con caducidad) | Las imágenes ya precargadas con la dirección antigua no servían: lector lento, 0 de 150 páginas listas | La lista caducada se vuelve a pedir y se combina conservando las direcciones cuya imagen ya está en el disco (`PrefetchPlan.merge`) |
| La precarga de imágenes esperaba a la mitad del capítulo | fase previa | Un lector rápido llegaba al siguiente sin nada preparado | Empieza en cuanto se ve la primera imagen del capítulo actual: primero 8 páginas del siguiente, y todas a partir de la mitad |
| Paraba al primer fallo | v1.0.74 | Un fallo dejaba el resto sin preparar (5 de 150) | Salta la imagen que falla y para solo tras 3 seguidas |
| Un cambio de objetivo cancelaba la imagen en curso | v1.0.74 | Peticiones tiradas y repetidas | La que está en curso termina; los capítulos fuera de la ventana se olvidan |

Simulación: 6 capítulos de 30 páginas, imagen 400 ms, lista 300 ms. Nivel **probado (simulado)**, prueba `simulatedReadingBeforeAndAfter`.

| Lector | Páginas ya en el disco al abrir, antes → ahora | Peticiones |
|---|---|---|
| Normal (4 s/página) | 150 → 150 | 151 → 151 |
| Rápido (0,4 s/página) | 30 → 110 | 36 → 116 |
| Lento (25 s/página; caduca la lista) | 0 → 150; primera imagen lista 0/5 → 5/5 | 156 → 151 |
| Una página falla en cada capítulo | 5 → 145 | 11 → 151 |
| Precarga de 2 capítulos | 150 → 150 | igual |
| Precarga desactivada | 0 → 0 | 6 → 6 |

- En ningún escenario se repitió una imagen.
- Como mucho se recuerdan tantas listas como capítulos de precarga.
- Se mantienen las 3 opciones (desactivada, 1 capítulo de serie, 2 capítulos), «solo Wi-Fi» y la caché de 250 MB.
- Un capítulo descargado no se precarga: se lee del archivo, sin peticiones.

### 3.4 Capítulos leídos y guardado del progreso

No se encontró una regresión nueva. El registro de leídos sigue las reglas aprobadas:

- final natural + *Siguiente capítulo* → el anterior queda leído;
- sin tiempos mínimos ni confirmaciones;
- protección contra saltos;
- páginas que fallaron → no se marca.

Además:

- El guardado es local, idempotente y anterior a la transición. No espera a MyAnimeList.
- Las 22 pruebas de `ReaderProgressTest` siguen pasando, incluida la de guardado artificialmente lento.
- Una página que agota el tiempo cuenta como fallida e impide marcarlo solo. Así lo aprobado: el diagnóstico dice por qué no se marcó.

**Pendiente:** el caso original del usuario, en el teléfono.

### 3.5 Fluidez (P1)

Se conservan las correcciones de la fase previa:

- sin repintado del lector en cada fotograma;
- precarga sin decodificar;
- alto estable de las páginas;
- cesión de paso a lo visible.

Las descargas, ahora en paralelo, bajan a 1 imagen a la vez con el lector abierto y esperan mientras carga lo visible.

**Sin medir en el teléfono:** el diagnóstico del lector da fotogramas, porcentaje de tirones y P50/P95/P99, memoria, recolector de basura y temperatura.

### 3.6 Diagnóstico integral (§17)

*Diagnóstico* (desde el menú del lector o desde una página que falla) se puede copiar. Incluye:

- **Lector:** versión, modo de lectura, criterio de leído, capítulo y página.
- **Estado de carga:** estado de cada página y su procedencia (red, memoria, disco o descarga), dimensiones original y decodificada, errores de decodificación, cancelaciones, y estado de la caché y de la memoria.
- **Precarga:**
  - la configuración y si está permitida ahora;
  - los capítulos que se preparan;
  - las imágenes preparadas, reutilizadas o pendientes;
  - los motivos para no empezar, parar o quedar incompleta;
  - las listas reutilizadas al cambiar de capítulo.
- **Progreso:** la transición entre capítulos, los guardados pendientes y el motivo de no marcar como leído.
- **Fluidez:** fotogramas y tirones.

No lleva direcciones completas, cabeceras ni claves. El historial es acotado.

## 4. Matriz de requisitos (B.1 → M1.2)

En la columna de pruebas, «Nueva» señala las pruebas añadidas en esta revisión.

| Requisito aprobado | Versión | Implementación actual | Pruebas | Regresión encontrada | Corrección | Limitación |
|---|---|---|---|---|---|---|
| Lectura vertical sin huecos negros al volver | B.1 (v1.0.60) | `VerticalPage` + `PreparedPages` | `ReaderBlackPagesTest` (12). Nueva | Sí (troceadas sin caché, aviso fuera de vista) | §3.2 | Sin verificar en el móvil |
| Modo de páginas (manga), dirección D→I / I→D | B.1 | `PagedReader` (pager + zoom) | `ReaderPagedPagesTest`. Nueva | No | — | — |
| Tiras largas sin borrosidad (por partes) | B.1 | `LongImage`, `PageLayout.slices` | `LongImageTest`, `StageBReaderTest`, `tallAndMixedPagesComeBack` | No | — | Páginas > 16 384 px × ancho se reducen |
| Restaurar capítulo, página y posición (también tras segundo plano) | B.1 | `ReaderViewModel` + `SavedStateHandle` | `ReaderRestoreTest`, `pagesComeBackAfterReturningFromTheBackground` | No | — | — |
| Progreso sin conexión | B.1 | `OfflineProgressTest` | 3 pruebas + `downloadedChapterIsShownWithoutAnyNetwork` | No | — | — |
| Reintentar página, sin bucles | B.1 / C | `PageRecovery` | `retryingAPageEscalatesAndNeverLoops`, `aBrokenImageIsAnErrorNotABlankPage` | Mostraba el error anterior al reintentar | §3.2 | — |
| Selector de capítulos, orden y localizar actual | B.1 | `ChapterPicker` | pruebas de capítulos (B.1) | No | — | — |
| Criterio de leído (automático, preguntar o manual), sin tiempo mínimo | C (v1.0.62) | `ReadTracking`, `ProgressWriter` | `ReaderProgressTest` (22), `ReaderRestoreTest` | No | — | Caso del usuario sin reproducir |
| Alternativa desde una página / otra fuente | C / v1.0.74 | `PageActions`, alternativas | `pageAlternativeSearchEnds…`, `v1089_alternativeChapterCounts…` | No | — | Se abre el capítulo entero en la otra fuente |
| Precarga 0/1/2, solo Wi-Fi, caché 250 MB | v1.0.74 / v1.0.80 | `PrefetchPlan`, `ImagePrefetcher` | `ReaderPrefetchTest` (8), `ReaderPrefetchImagesTest` (14), `ReaderRestoreTest` (4) | Sí (§3.3) | §3.3 | Sin medir en el móvil |
| Fluidez (sin repintado, precarga sin decodificar, prioridad) | fase previa | `FrameStats`, `ReaderPriority` | `ReaderSmoothnessTest` (7) | No | Descargas: 1 imagen con el lector abierto | Sin medir en el móvil |
| Descarga automática por obra | M1 (v1.0.85) | `AutoDownloads` | `AutoDownloadsTest` (24) | Pérdida de Wi-Fi a mitad, con descargas en paralelo | Comprobación del Wi-Fi tras cada imagen | Futuras publicaciones: pendiente en el móvil |
| Descargas: cola, estados y Descargas rediseñada | B.1 / M1 | `DownloadManager`, `DownloadsScreen` | `DownloadsTest`, `DownloadsRedesignTest` | No | M1.2: lote, avisos y acciones | §2.3 |
| Diagnóstico del lector | C / fase previa | `ReaderMetrics`, `PageTrace`, `PrefetchStatus` | `metrics…`, `statusIsReadableAndHasNoAddresses` | — | Ampliado (§3.6) | — |
| MyAnimeList tras leer | C | cola de MAL independiente | `completionIsSavedLocallyEvenIfMyAnimeListFails`, `chaptersFinishedOfflineCountForMyAnimeList` | No | — | — |

## 5. Las 30 pruebas del lector (anexo §14)

«Se ve» significa que la prueba comprueba los píxeles dibujados. Todas son **pruebas automáticas** con Robolectric y gráficos nativos (no son de emulador ni de dispositivo).

| # | Caso | Prueba |
|---|---|---|
| 1 | Arriba y abajo, repetido | `pagesComeBackAfterScrollingAwayInBothDirections` (3 vueltas, se ve) |
| 2 | Fuera de la pantalla y volver | ídem |
| 3 | Recuperar anteriores y posteriores | ídem |
| 4 | Lento y rápido | `fastScrollCancelsLoadsThatComeBackLater` |
| 5 | Muy largas | `tallAndMixedPagesComeBack` (9 000 y 40 000 px) |
| 6 | Dimensiones distintas | ídem |
| 7 | Manga horizontal | `ReaderPagedPagesTest.mangaPagesComeBackInPagedMode` |
| 8 | Manhwa / manhua (vertical) | `tallAndMixedPagesComeBack` |
| 9 | Internet | todas las de `ReaderBlackPagesTest` (servidor simulado) |
| 10 | Caché | `pagesComeBackAfterTheMemoryCacheIsCleared` |
| 11 | Descargados | `downloadedChapterIsShownWithoutAnyNetwork` |
| 12 | Sin conexión total | ídem + `losingAndRecoveringTheConnection` |
| 13 | Caché de memoria liberada | `pagesComeBackAfterTheMemoryCacheIsCleared` |
| 14 | Caché de disco liberada | `pagesComeBackAfterBothCachesAreCleared` |
| 15 | Precarga 0 | `nothingIsPrefetchedOnMeteredNetworkWithWifiOnly`, `simulatedReadingBeforeAndAfter` |
| 16 | Precarga 1 | `nextChapterPageListIsPrefetchedOnUnmeteredNetworkAndReused`, simulación |
| 17 | Precarga 2 | `twoChaptersAreQueuedAndChangingChapterCancels`, simulación |
| 18 | Descargas manuales simultáneas | `pagesAreShownWhileOtherImagesAreBeingFetched`, `lowerPriorityWorkWaitsForVisiblePagesButNeverForever` |
| 19 | Automáticas simultáneas | `cierre23_readerAndAutoDownloadsTogether`, ídem |
| 20 | Sesiones largas | `longSessionMemoryStaysWithinTheWindow` |
| 21 | Segundo plano | `pagesComeBackAfterReturningFromTheBackground`, `restoredReaderReopensTheChapterBeingRead…` |
| 22 | Cambios consecutivos | `v1089_slowWritesAndConsecutiveChapterChanges` |
| 23 | Pérdida y vuelta de la conexión | `losingAndRecoveringTheConnection`, `resumesWhenTheConnectionComesBack` |
| 24 | Errores de decodificación | `aBrokenImageIsAnErrorNotABlankPage`, `unsupportedFilesFallBack` |
| 25 | Cancelaciones | `fastScrollCancelsLoadsThatComeBackLater`, `cancellingReleasesTheImageInFlight` |
| 26 | Cambio de fuente | `pageAlternativeSearchEndsAndIsDiscardedWhenChapterChanges`, `v1089_alternativeChapterCountsForTheWorkBeingRead` |
| 27 | Cambios rápidos de capítulo | `repeatedNextTapsOpenOnlyTheNextChapter` |
| 28 | Relecturas | `rereadingKeepsTheChapterRead`, `v1089_realRereadStillSavesItsPosition` |
| 29 | Registro de completados | `finishingAndPressingNextMarksEachChapter` |
| 30 | Persistencia artificialmente lenta | `slowPersistenceAndImmediateCloseLoseNothing` |

### Pruebas de la precarga (§15)

| Caso | Prueba |
|---|---|
| Se inicia | `stageStartsWithTheFirstImageAndGrowsAtHalf` |
| Prepara imágenes, no solo direcciones | `preparesEveryImageOnceInReadingOrder` |
| Primeras páginas con antelación | `headStageOnlyPreparesTheFirstPages` |
| El lector las usa sin volver a pedirlas | `prefetchOfTheSamePagesDoesNotBlankThem`; benchmark «2 ya precargados» (24 desde la caché) |
| Progresiva; la ventana se desplaza | `stageStarts…`, `targetsSkipNoticesAndRespectCount` |
| Obsoletos cancelados; reutilizables conservados | `twoChaptersAreQueuedAndChangingChapterCancels`, `staleListKeepsTheImagesAlreadyOnDisk`, `aNewTargetDoesNotCancelTheImageInFlight` |
| Expulsadas recuperables | `imagesEvictedFromTheCacheAreRequestedAgain`, `releasedImagesCanBeRequestedAgain` |
| Sin acumulación en sesiones largas | `longSessionMemoryStaysWithinTheWindow` |
| Wi-Fi | `withoutAllowedNetworkNothingIsRequested`, `nothingIsPrefetchedOnMetered…` |
| Descargados sin peticiones | `downloadedChaptersAreNotPrefetched`. Nueva |
| Sin negras ni tirones | `prefetchOfTheSamePagesDoesNotBlankThem`, `prefetchDoesNotDecodeTheImage` |
| Mejora medible frente a desactivada | `simulatedReadingBeforeAndAfter` |

## 6. Las 26 pruebas de aceptación de M1.2 (§19)

| # | Caso | Prueba |
|---|---|---|
| 1 | Rendimiento comparable entre manual y automática | `DownloadBenchmark` (bajo demanda; §1.2) |
| 2 | Cola de 1 capítulo | `singleChapterShowsProgressThenSummary` |
| 3 | Varios capítulos | `counterOfTheBatch` |
| 4 | Varias obras | `severalWorksInOneNotice` |
| 5 | Contador | `counterOfTheBatch` |
| 6 | Sin duplicados | `noDuplicates`, `oneSilentNoticeWithAFixedId` |
| 7 | Ids estables | `oneSilentNoticeWithAFixedId` |
| 8 | Actualizaciones silenciosas | ídem |
| 9 | Cantidades desconocidas | `unknownQuantitiesAreNotInvented` |
| 10 | Añadir durante la descarga | `addingDuringTheDownloadGrowsTheSameBatch` |
| 11 | Pausa y reanudación | `pauseAndResume`, `pauseMidChapterLeavesNothingHalfDone` |
| 12 | Cancelar sin borrar lo completo | `cancelKeepsWhatIsDone` |
| 13 | Cancelar sin que se vuelva a bajar | ídem (exclusiones) |
| 14 | Pérdida de conexión | `waitingForTheNetwork`, `resumesWhenTheConnectionComesBack` |
| 15 | Pérdida de Wi-Fi | `losingWifiPausesWithoutUsingMobileData`, `losingWifiMidChapterLeavesNothingHalfDone` |
| 16 | Falta de espacio | `notEnoughSpace`, `runningOutOfSpacePausesAndResumes` |
| 17 | Errores parciales | `partialErrors` |
| 18 | Reinicio | `restartKeepsBatchAndPause`, `survivesAnAppRestart` |
| 19 | Conservación de estados | ídem |
| 20 | Permisos denegados | `deniedPermissionStillDownloads` |
| 21 | Preferencias independientes de las publicaciones | `preferencesAreIndependentAndBackedUp`, `notificationsOffDoNotStopDownloads` |
| 22 | Convivencia con el lector | `cierre23_readerAndAutoDownloadsTogether`, `pagesAreShownWhileOtherImagesAreBeingFetched` |
| 23 | Convivencia con la precarga | benchmark «lector + precarga»; `prefetchOfTheSamePagesDoesNotBlankThem` |
| 24 | Integridad del CBZ | `DownloadsTest` (archivo completo y legible); `downloadedChapterIsShownWithoutAnyNetwork` |
| 25 | Lectura sin conexión | `OfflineProgressTest`, `downloadedChapterIsShownWithoutAnyNetwork` |
| 26 | Restauración de preferencias | `preferencesAreIndependentAndBackedUp`, `preferencesRestoredFromABackupWaitForConfirmation` |

Las pruebas anteriores se mantienen.

## 7. Mediciones del lector (§16)

| Medición | Dónde | Nivel |
|---|---|---|
| Siguiente → primera imagen, listas, carga media | Diagnóstico del lector (en el móvil) | Implementado; **sin medir en el teléfono** |
| Imágenes reutilizadas y aciertos de caché | Diagnóstico (procedencia por página) y simulación §3.3 | Simulado |
| Peticiones redundantes | Simulación §3.3 (0 repetidas) y benchmark | Simulado |
| Fotogramas, tirones, P50/P95/P99 | `FrameStats` en el diagnóstico | **Sin medir en el teléfono** |
| Memoria y recolector de basura | Diagnóstico; memoria pico del benchmark | Simulado / sin medir en el teléfono |
| Con descargas a la vez | Benchmark «lector abierto», página visible en 92–95 ms con y sin descargas | Simulado |

No se usaron Macrobenchmark, Perfetto ni JankStats en un dispositivo: no hay emulador ni teléfono en este entorno. El diagnóstico del lector es la herramienta para medirlo en el teléfono.

## 8. README y tutoriales

- **Insignia de versión:** lee la última publicación del repositorio actual (`Ragnarok1771/Shiori`) con caché de 30 minutos. Cambia sola con cada publicación.
- **Capturas:** a ancho fijo (160 px). En el móvil salen 2 por fila; en el ordenador, 4.
- **Tutoriales nuevos en Descargas:** avisos, pausar/reanudar/cancelar y descargas simultáneas, más la tarjeta del lote. 110 temas.
- **Manual de usuario:** actualizado (funciones, limitaciones, historial y hoja de ruta).

## 9. Fe de erratas

`app/build/entrega/revision-v1.0.89/LEEME.md` decía «69 informes». **Eran 68 informes XML de pruebas.** La cifra incluía por error la carpeta `binary/`.

Ese archivo no se borra. La corrección va aquí y en el LEEME de la entrega de M1.2.

## 10. Limitaciones y pendientes

1. **Páginas negras:**
   - corregido lo encontrado;
   - **sin verificar en el teléfono**, así que sigue abierto;
   - si vuelve a pasar: *Diagnóstico* en esa página y *Copiar*.
2. **Tirones, capítulos no marcados y lentitud en sesiones largas:** sin medir en el teléfono.
3. **Una página que quedó en error a la vista** no se reintenta sola al volver la conexión. Se recupera:
   - pulsando *Reintentar página*;
   - o pasando por ella otra vez.

   Así no hay reintentos en bucle.
4. **Descargas largas en segundo plano:** Android puede aplazarlas (no hay servicio en primer plano), y el aviso se puede apartar en Android 14+.
5. **Pausar** descarta el capítulo que estaba a medias, que vuelve a empezar al reanudar.
6. **Velocidad:** medida con una fuente simulada. Depende de cada fuente y de la red.
7. **Pendientes de M1.1 y anteriores:**
   - descarga automática de publicaciones futuras («El Mago Infinito», «Retorno a la secta del Monte Hua»);
   - validación prolongada de los avisos de publicaciones;
   - fechas del Calendario.
8. **Play Protect:** ver [`docs/play-protect.md`](play-protect.md). No se declara resuelto.

## 11. Comprobaciones en el teléfono

Ninguna está hecha todavía.

1. **Actualizar** a la nueva versión desde el aviso de Shiori, sin desinstalar.
   - Confirmar que se conservan la Biblioteca, el progreso y las descargas.
   - Anotar qué dice Play Protect (ver `play-protect.md` §8).
2. **Descargas manuales:** pedir unos 30 capítulos de una obra.
   - Hay un único aviso, con «N de 30 capítulos · %».
   - Tocarlo abre Descargas.
   - *Pausar* → queda «En pausa» y no baja nada.
   - *Reanudar* → sigue.
   - Al terminar, queda un resumen.
3. **Cancelar** a mitad: lo descargado se conserva y lo cancelado no vuelve a bajar solo.
4. **Descargas automáticas** con Wi-Fi y sin él: «Esperando Wi-Fi» y no usa datos móviles.
5. **Ajustes de avisos:** apagar «Mostrar el progreso» → no hay aviso y la tarjeta de Descargas sigue.
6. **Velocidad:** comparar a ojo con la v1.0.97 la misma obra y la misma red.
7. **Lector vertical** (manhwa largo): bajar 20 páginas, subir hasta el principio y bajar otra vez.
   - Ninguna página negra sin aviso.
   - Si pasa, *Diagnóstico* → *Copiar* y enviarlo.
8. **Precarga** (1 capítulo, Wi-Fi): leer un capítulo y pulsar *Siguiente*. Las primeras páginas deberían salir sin esperar. Anotar «Siguiente → primera imagen» del diagnóstico.
9. **Lectura con descargas en marcha:** las páginas visibles cargan primero.
10. **Capítulos leídos:** terminar, *Siguiente* → el anterior queda leído en Biblioteca, Historial y Descargas.
11. **Manga en modo de páginas:** pasar hacia delante y hacia atrás.
12. **Sin conexión** (modo avión) con un capítulo descargado: se lee entero.
