# M3 — Biblioteca avanzada, valoraciones y reseñas

Autorizado con «SHIORI — Aprobación funcional de M2 e inicio de M3» (versión de referencia: v1.0.132), junto
con las correcciones iniciales de M2 (parte A), que se integran al principio de M3 sin publicar otra versión
de M2. Durante M3 llegó además la «Regla permanente de mantenimiento de tutoriales y documentación»
(en `docs/documento-maestro.md`), que forma parte de los criterios de aceptación.

Niveles de comprobación que se usan aquí: **unitaria** (lógica en el ordenador), **simulada** (la app o la
cola real en Robolectric con datos o fuentes simuladas), **interfaz** (pantalla real de Compose en Robolectric),
**emulador** (CI) y **teléfono** (solo lo que el usuario comprueba en su Galaxy A53; nada de lo de abajo se ha
comprobado aún en el teléfono).

Siguen **abiertas** de M2 hasta comprobarlas en el teléfono en uso prolongado: páginas negras, tirones,
registro de capítulos completados, precarga en distintas condiciones y descargas automáticas de publicaciones
futuras. No se dan por resueltas porque no hayan reaparecido.

## 1. Correcciones iniciales de M2 (parte A)

### 1.1 «Quitar zoom» en todos los modos (§2)

**Antes (v1.0.132).** «Quitar zoom» solo existía en el modo vertical. En los modos de páginas y en doble
página el zoom solo se quitaba alejando con dos dedos.

**Ahora.** El mismo botón, abajo a la derecha, en vertical, derecha a izquierda, izquierda a derecha y doble
página. Aparece siempre que hay zoom, también con los controles ocultos (se sube un poco si los controles
están a la vista, para no taparlos), y muestra el aumento («Quitar zoom (2,0×)»). Vuelve a la escala y la
posición normales con una animación corta y **no cambia la página, el capítulo ni el progreso**. El estado de
zoom de los modos de páginas lo lleva `PagedZoomState` (`ui/reader/PagedZoom.kt`): uno por página visible, que
sigue a la página asentada (`settledPage`), de modo que no hay dos estados contradictorios; al pasar de
página se quita el zoom de la que se deja atrás.

**Pruebas (interfaz, `ReaderZoomM3Test`).** `t31_resetButtonRightToLeft`, `t31_resetButtonLeftToRight`
(aparece con el menú oculto; quita el zoom sin cambiar página, capítulo ni progreso; después un deslizamiento
normal pasa de página) y `t31_resetButtonInDoublePage`. Con la `ReaderScreen` de la v1.0.132 la de doble
página falla («No llegó: zoom»): no había forma de quitarlo.

### 1.2 Desplazarse por una página ampliada (§3)

**Causa del defecto.** Con zoom, la biblioteca de zoom (telephoto) no consume un arrastre cuando la imagen ya
está en el borde. Su detector de toques trataba entonces ese arrastre largo, no consumido, como **un toque
en el punto donde se levantó el dedo**. Si ese punto caía en la zona de pasar página del borde, el lector
pasaba de página sin querer (o interrumpía la animación de cambio de página). Se localizó con una traza
temporal de quién movía el paginador, ya quitada.

**Corrección.** Con zoom, `Modifier.zoomedPageSwipe` (en el paso final de los gestos) consume el arrastre en
cuanto supera el umbral de arrastre del sistema, así que nunca se toma como toque. Y solo cambia de página con
un **deslizamiento intencionado**: un solo dedo, horizontal (al menos 1,5 veces más que en vertical), de al
menos un 25 % del ancho, y con la imagen **ya en el borde** hacia ese lado al empezar y al terminar el gesto.
Mientras quede imagen por ver, deslizar solo mueve la vista. El sentido sigue la lectura (de derecha a
izquierda, deslizar hacia la derecha avanza). En la última página lleva a la tarjeta de fin, nunca a otro
capítulo. Sin zoom, los gestos de siempre no cambian. El zoom vertical no se ha tocado (no había defecto
concreto).

**Pruebas (interfaz).** `t32_panningAZoomedPageMovesTheImageAndTurnsOnlyWithAnIntentionalSwipe`: arrastre
corto, arrastre largo que llega al borde a mitad, arrastre corto en sentido contrario y arrastre que acaba en
la zona de toque del borde (la regresión de la v1.0.132): en todos sigue la misma página con zoom; un
deslizamiento intencionado desde el borde retrocede (derecha a izquierda) y el zoom se quita.
`t32_aZoomedLastPageNeverChangesChapter`. Repetición: `ReaderZoomM3Test` 5 de 5 seguidas con
`ReaderPagedPagesTest` y `ReaderModesM2Test`; el paquete del lector completo (66 pruebas) 3 de 3.

**Brillo.** Sin cambios: el de serie es el del sistema y no es un ajuste por obra
(`brightnessDefaultsToTheSystemOneAndIsNeverPerWork`); no se tocan los ajustes que ya existan.

**Incidencia durante las pruebas.** Una vez, en una ejecución en grupo, `ReaderPagedPagesTest` falló con
«Detected multithreaded access to SnapshotStateObserver», el mismo tipo de error de hilo de la API v1 de
pruebas de Compose que se documentó en M2 (§5 de `m2-lector-avanzado.md`). No se ha vuelto a reproducir: 3 de
3 sola, 4 de 4 y 5 de 5 en grupo, 3 de 3 con todo el paquete del lector. No quedó la traza (el informe se
sobrescribió). Sin evidencia, no se ha cambiado; si vuelve a fallar se guarda el informe.

### 1.3 Memoria al guardar lo bajado de un capítulo fallido (`keepPartial`, §4)

**Antes.** `keepPartial` leía todas las imágenes del archivo a medias a un mapa en memoria y después las
escribía. El pico crecía con la longitud del capítulo.

**Ahora.** `PartialPages.saveFromZip` copia cada imagen del archivo a medias directamente a su archivo, con un
búfer de 64 KB. Se mantienen los límites (150 MB y una semana), la limpieza (lo más antiguo primero), la
escritura segura (archivo temporal y cambio de nombre; ningún `.tmp` queda atrás) y el reaprovechamiento al
reintentar. Si el archivo a medias está roto, no se guarda nada y no falla.

**Medición (simulada, `PartialMemoryBenchmark`, bajo demanda).** La cola real con una fuente simulada sin red;
la última imagen de cada capítulo da 404, así que se bajan todas las demás, el capítulo falla y se guardan
aparte. Un hilo fuerza la recogida de basura y mide la memoria ocupada cada pocos milisegundos (memoria viva,
no basura pendiente). La misma prueba, sin cambios, con el código de la v1.0.132 y con el nuevo. JVM +
Robolectric, no un teléfono: sirve para comparar.

| Medición | Imágenes | kB por imagen | Antes: memoria viva pico (MB) | Ahora (MB) |
|---|---|---|---|---|
| Capítulo completo (referencia, sin fallo) | 120 | 400 | 7,9 | 10,6 |
| Fallido | 40 | 400 | 17,6 | 8,7 |
| Fallido | 120 | 400 | 46,4 | 8,7 |
| Fallido | 240 | 400 | 92,2 | 9,1 |
| Capítulo completo (referencia, sin fallo) | 60 | 1 500 | 24,3 | 29,2 |
| Fallido | 60 | 1 500 | 119,0 | 24,3 |

Antes, el pico de un capítulo fallido crecía con su tamaño (≈ todas sus imágenes juntas). Ahora es del orden
del de un capítulo que se completa: lo que ocupan las imágenes que se están bajando a la vez. Las referencias
varían entre ejecuciones unos pocos MB (ruido de la medición). En todas se guardaron aparte todas las imágenes
que llegaron (39, 119, 239 y 59). Tiempo total parecido (3,1–3,8 s frente a 3,5–4,2 s en los fallidos).

Esto corrige el pico al **fallar** un capítulo. **No está demostrado** que fuera la causa del aumento de memoria
observado en M2: no se le atribuye.

**Pruebas.** `PartialPagesM3Test` (unitaria: copia lo conocido y salta lo demás, repetir no duplica, archivo roto,
límite de espacio, capítulo de 300 imágenes) y las de M2 que lo usan (`DownloadErrorsM2Test`: reintento que
solo pide lo que faltaba).

### 1.4 Capítulos que fallaron antes de M2 (§4)

**Qué pasa con ellos (comprobado en el código y con pruebas simuladas).** Una descarga que falló con una versión
anterior a M2 no tiene motivo, fecha del intento ni `nextRetryAt`. Por eso:

- no entra en los reintentos automáticos (solo se recogen las que tienen `nextRetryAt`) ni se programa;
- la descarga automática la sigue contando como presente: no la duplica ni la vuelve a poner en cola;
- no se reactivan solas todas a la vez al actualizar (como pide la especificación), ni se tocan las exclusiones.

**Hace falta un primer reintento manual** (en Descargas, «Reintentar fallidas» o el detalle del capítulo, o el
icono rojo de la ficha). Si vuelve a fallar y la obra sigue con la descarga automática, a partir de ahí se
reintenta sola con las esperas de M2.

**Defecto corregido.** Para una de estas descargas automáticas, el detalle decía «Esta obra ya no tiene la
descarga automática activada: no se reintenta sola», aunque la tuviera. Ahora dice: «Falló con una versión
anterior de Shiori, que no reintentaba sola: no tiene reintentos automáticos programados. Reinténtala una
vez; si vuelve a fallar y la obra sigue con la descarga automática, se reintentará sola.»

**Pruebas (simuladas, `LegacyFailuresM3Test`).** No se reactivan (ni a los 30 días), el texto, un reintento
manual que vuelve a fallar pasa a tener su reintento automático y el siguiente la completa, y una manual
antigua sigue siendo «solo si la reintentas tú».

### 1.5 Validación de imágenes (§4)

**Se mantiene** la validación estructural (firma, cabecera con dimensiones, final del archivo) y se documenta
que **no garantiza** que la imagen se decodifique entera: unos datos dañados en mitad del archivo solo se ven
al dibujarla. No se añaden decodificaciones (costarían tiempo y memoria en cada página).

**Defecto corregido: formatos por versión de Android.** Shiori funciona desde Android 8. HEIF solo lo abre
Android 9 o posterior y AVIF Android 12 o posterior, pero la validación los aceptaba en cualquier versión: en
Android 8 a 11 un capítulo AVIF se habría guardado como descargado sin poder verse. Ahora, en esas versiones,
la página se rechaza con el motivo («La imagen está en formato AVIF, que este Android no puede mostrar (hace
falta Android 12 o posterior)») y el capítulo queda con error, sin guardarse incompleto. JPEG, PNG, GIF, WebP y
BMP se admiten en todas. En el teléfono del usuario (Android 16) no cambia nada. Solo afecta a descargas
nuevas: la comprobación de integridad de los CBZ ya guardados mira el archivo ZIP, no los formatos.

**Pruebas (unitarias, `ImageCheckM3Test`)** y las de M2 (`DownloadImagesM2Test`), 12 de 12.

### 1.6 `ExtensionStabilityTest.oldOrLateCrashesDoNotStartSafeMode` (§4)

Se mantiene registrada y sin cambios en lo que comprueba; no se ha tocado ninguna protección del modo seguro.

**Lo averiguado.** En las pruebas, cada una crea de nuevo la app (Robolectric) y `CrashReporter.install` se
volvía a ejecutar en el mismo proceso **envolviendo** el registro anterior. Tras N instalaciones, una sola
excepción no capturada anotaba N cierres. Comprobado: con 4 instalaciones, una excepción anotó 4 cierres
(`CrashReporterChainM3Test`, que falla con el código anterior: «expected 1 but was 4»). En el móvil `install` se
ejecuta una vez por proceso, así que allí no pasaba. Además, esa prueba anota 2 cierres recientes: **una sola**
excepción suelta de un hilo que dejó otra prueba, mientras dura, basta para llegar a 3 y activar el modo
seguro (`oneStrayUncaughtExceptionIsEnoughToReachThreeCrashes`).

**Qué se ha cambiado.** `install` sustituye al registro de Shiori si ya estaba, en vez de envolverlo: un cierre
cuenta una vez. Y la prueba, si vuelve a fallar, dice en su mensaje qué cierres había anotados, el motivo y la
traza del último cierre registrado (el registro guarda la excepción y el hilo).

**Sin confirmar.** No se sabe qué excepción suelta hubo en la ejecución que falló en M2 (no quedó traza). Lo
cambiado evita que se multiplique, pero una excepción suelta durante esa prueba la haría fallar igual: si
vuelve a pasar, el mensaje dirá cuál fue.

## 2. Inventario de Biblioteca antes de M3 (§5)

Revisado en el código de la v1.0.132 (`ui/library/*`, `ui/downloads/*`, `data/MangaRepository.kt`,
`data/local/Database.kt`, `data/works/*`, `data/calendar/*`) y en los documentos aprobados. Leyenda:
**Implementado** (se conserva), **Parcial** (existe y M3 lo amplía sin rehacerlo), **Pendiente** (nuevo en M3).
Las obras se identifican siempre por su identidad permanente (`works`, `w:<uuid>`), nunca por la dirección de
una fuente.

| Requisito M3 | Estado en v1.0.132 | Dónde | Plan M3 |
|---|---|---|---|
| §6 Pestañas Biblioteca, Historial, Descargas, Resumen | Implementado (desde v1.0.19) | `LibraryScreen` (`TABS`, paginador) | Se conservan dentro de la pestaña Biblioteca, sin pestañas nuevas abajo; Descargas sigue también en Ajustes › Descargas |
| §7 Cinco estados con recuento | Implementado | `ReadingStatus`, secciones plegables con su número, orden configurable | Se conserva; recuentos reales también con filtros activos |
| §7 Cambio de estado al momento en Biblioteca, Resumen y Calendario | Implementado (flujos de Room) | `setStatus`, `computeStats`, `PublicationTracker` (lee el estado de la Biblioteca) | Prueba que lo compruebe en los tres |
| §7 Distinto de publicación y traducción | Implementado | `ReadingStatus` / `PubStatus` / `TranslationState` | Se conserva |
| §7 Suscripciones de descarga independientes | Implementado | `auto_downloads` | Se conserva |
| §8 Búsqueda por título | Parcial: solo el título principal | `LibraryViewModel` (`normalizeTitle(entry.title)`) | Añadir títulos alternativos y alias confirmados (`work_titles`), en memoria, sin consultas por obra |
| §8 Filtro por estado y formato | Implementado (uno cada vez) | `LibraryFilterBar` | Se conserva y se combina con los nuevos |
| §8 Filtros por géneros, estado de publicación, capítulos pendientes, descargas, valoración, sin valorar | Pendiente | — | Nuevos, combinables, calculados en local (sin consultar extensiones) |
| §8 Filtros activos visibles y «Restablecer» | Parcial (se ve la etiqueta de cada desplegable) | `LibraryFilterBar` | Fila de filtros activos con quitar uno a uno y restablecer todo |
| §8 Obras propias nunca ocultas por +18 o filtros globales | Implementado (la Biblioteca no aplica el filtro +18) | `LibraryViewModel` | Prueba que lo compruebe |
| §9 Orden | Parcial: 3 criterios (actualizados, título, añadidos), sin sentido ni persistencia | `LibrarySort` | Añadir última lectura, última actualización conocida, pendientes, progreso, valoración y estado; ascendente/descendente; recordado (y en las copias); criterios secundarios estables; «Sin valorar» no es 0 |
| §10 Cuadrícula 2/3/4 y lista | Implementado (recordado, en copias) | `LibraryLayout`, `LayoutPicker` | Se conserva |
| §10 Tarjeta: portada, título, progreso, NUEVO, formato, continuar | Implementado | `LibraryCard`, `CardPills` | Se conserva |
| §10 Tarjeta: pendientes, valoración, disponible sin conexión | Pendiente | — | Nuevas marcas discretas (se abrevian con 4 columnas) |
| §11 Historial por día (Hoy, Ayer…) | Implementado | `HistoryTab`, `groupHistory` | Se conserva |
| §11 Obra, capítulo, fecha y hora, posición, continuar, abrir ficha | Implementado en su mayor parte: «Capítulo 12 · Pág. 5/30», hora, «y N capítulos más» | `HistoryRow`, `historyProgress` | «Leído» sale hoy de haber llegado a la última página, no del registro de capítulo terminado: usar el registro real |
| §11 Borrar entrada sin tocar progreso, leídos, marcadores, notas ni descargas | Implementado (borra solo filas de `history`) | `removeHistory`, `clearHistory` | Prueba que lo compruebe |
| §11 Buscar en el historial | Pendiente | — | Búsqueda sencilla por título |
| §12 Descargas dentro de Biblioteca | Implementado | `DownloadsContent` | Se conserva sin rehacer el motor |
| §12 Recuentos y espacio (sin la caché temporal) | Parcial | Descargas, Ajustes › Almacenamiento | Revisar que no cuenten la caché de precarga ni lo guardado a medias |
| §13 Resumen: obras por estado y formato, géneros | Implementado | `StatsTab`, `computeStats` | Se conserva |
| §13 Resumen: valoradas / sin valorar, media, pendientes conocidos, descargas y espacio, accesos a cada grupo | Pendiente | — | Nuevo, con datos locales reales; lo desconocido se muestra como desconocido, no como 0 |
| §13 Resumen: racha, tiempo leyendo, días, mapa de actividad | **Ya existe** (desde v1.0.19, aprobado) | `StatsTab` | **Se conserva sin ampliarlo** (no se quita nada aprobado); las estadísticas avanzadas y objetivos son de M7. Se señala para que el usuario decida si en M3 debe cambiar |
| §14–18 Valoración propia rápida y avanzada | Pendiente (solo existe la nota de MyAnimeList, que se sincroniza) | `mal_links` | Tablas nuevas (migración que solo añade), nunca se envía a MyAnimeList |
| §19 Reseñas | Pendiente | — | Tabla nueva, privada y local |
| §20 Marcadores y notas de M2 | Implementado | `bookmarks`, `chapter_notes` | Se conservan aparte de reseñas y valoraciones |
| §21 Borrado con MyAnimeList (solo Shiori / solo MyAnimeList / ambas) | Parcial: quitar de la Biblioteca nunca toca MyAnimeList | `removeFromLibrary` | Opción explícita y confirmada para MyAnimeList, con la API permitida |
| §22 Copias con lo nuevo | Pendiente (formato actual sin valoraciones ni reseñas) | `data/backup` | Ampliar el formato de forma compatible |
| §23 Rendimiento | Parcial: filtros y orden en memoria; Resumen calculado en un flujo | `LibraryViewModel` | Medir con bibliotecas simuladas de varios tamaños, antes y después |

Dependencias entre subbloques: las valoraciones (M3-4) alimentan filtros, orden, tarjetas y Resumen (M3-2 y
M3-3), así que esos se preparan para «Sin valorar» desde el principio y se completan cuando existan. Las copias
(M3-5) incluyen todo lo nuevo al final.

### 2.1 Medición de partida de la Biblioteca (§23)

Antes de tocar la Biblioteca se midió la versión v1.0.132 con bibliotecas simuladas (obras inventadas, sin red):
cuánto tarda la lista en estar calculada, desde la base de datos hasta lo que se pinta, sin dibujarla. Mediana
de 5 ejecuciones. Es JVM con Robolectric, no un teléfono: sirve para comparar antes y después, no para prometer
tiempos. Prueba bajo demanda: `LibraryBenchmark` (`-Dperf=<archivo.md>`).

| Obras | Abrir (ms) | Buscar (ms) | Filtrar por estado (ms) | Ordenar por título (ms) | Listas calculadas al abrir |
|---|---|---|---|---|---|
| 100 | 10.0 | 0.3 | 0.2 | 0.6 | 2 |
| 500 | 17.0 | 0.6 | 0.3 | 2.6 | 2 |
| 2000 | 25.7 | 1.6 | 0.5 | 9.4 | 2 |

Buscar, filtrar y ordenar se hacen en memoria (sin consultas por tarjeta ni a internet). Ordenar por título era
lo más costoso porque normalizaba el título en cada comparación (en M3-2 se normaliza una sola vez por obra).

## 2.2 Organización y presentación de la Biblioteca (M3-2, §6–§10)

Sin cambios en la base de datos (sigue en la v23): solo consultas nuevas que leen lo que ya había, observadas
una vez para toda la Biblioteca (nunca una consulta por tarjeta).

| Punto | Qué se hizo | Decisión y motivo |
|---|---|---|
| §6 Pestañas | Se conservan las cuatro (Biblioteca, Historial, Descargas, Resumen) dentro de Biblioteca | Ninguna pestaña nueva abajo |
| §7 Estados | Los menús de estado y de formato muestran cuántas obras hay en cada opción; los cambios se ven al momento en Biblioteca y Resumen | El recuento es sobre toda la Biblioteca, no sobre lo filtrado, para que no «desaparezcan» opciones |
| §8 Búsqueda | Título principal, títulos alternativos guardados (MyAnimeList y fuentes) y alias propios, sin tildes ni mayúsculas | Los títulos se normalizan una vez al cargar, no en cada pulsación |
| §8 Filtros | Estado y formato a la vista; «Más filtros»: estado de publicación, capítulos pendientes, descargas y géneros | Se combinan entre sí; los géneros exigen **todos** los elegidos (Y), porque con O la lista crece al añadir |
| §8 Formato | El filtro usa el mismo formato que muestra la tarjeta (corrección manual, guardado o deducido del idioma) | Antes el filtro y la tarjeta podían discrepar; «Otros» incluye los desconocidos |
| §8 Estado de publicación | El mismo que usa el Calendario (manual, MyAnimeList, catálogos y fuente, con la misma prioridad) | Una sola regla en toda la app |
| §8 Filtros visibles y restablecer | Chips con X por cada filtro extra y «Quitar filtros» | Quitar filtros conserva la búsqueda y el orden; los filtros no se recuerdan al salir (el orden sí) |
| §8 +18 y calidad | No se aplican en la Biblioteca | Nunca ocultan obras propias (prueba incluida) |
| §8 Valoración y «Sin valorar» | Se añaden en M3-4, cuando existan las valoraciones | No se muestra un filtro que no puede funcionar todavía |
| §9 Orden | Actividad reciente, título, añadida, última lectura, último capítulo conocido, pendientes y progreso, en los dos sentidos | Lo desconocido va siempre al final (no es 0); empates por título y después por identidad, para que el orden sea estable |
| §9 Orden por estado | No se añade | La Biblioteca ya se agrupa por estado en secciones |
| §9 Persistencia | Criterio y sentido se recuerdan y van en las copias (`library_sort`, `library_sort_ascending`) | Las copias antiguas sin esas claves dejan el orden de siempre |
| §10 Tarjetas | «N por leer» y marca de capítulos descargados (icono en cuadrícula, «N descargados» en lista) | «Por leer» se calcula por numeración (último capítulo conocido menos el último leído, en Shiori o MyAnimeList); si no se conoce el último capítulo no se muestra nada, nunca 0 |

Pruebas: `LibraryOrganizeM3Test` (9, con base de datos y `LibraryViewModel` reales) y `LibraryScreenM3Test`
(4, con la pantalla real y capturas). Tutoriales actualizados según la regla permanente: «Cuadrículas, listas y
tarjetas», «Búsqueda y filtros» y «Orden» pasan a revisión 2 (salen como «Actualizado» si ya estaban
completados); «Estados» tiene un cambio menor y conserva su estado. Capturas nuevas: `biblioteca` y
`biblioteca-filtros` (obras de ejemplo).

## 2.3 Historial, Descargas y Resumen (M3-3, §11–§13)

Sin cambios en la base de datos (v23): consultas nuevas de solo lectura, una para todo (nunca por fila).

| Punto | Qué se hizo | Decisión y motivo |
|---|---|---|
| §11 «Leído» | Sale del registro de capítulos terminados (`chapter_progress.completed`), no de haber llegado a la última página | El criterio de leído se elige en Ajustes; antes podía decir «Leído» de un capítulo que no constaba como leído (y al revés) |
| §11 Búsqueda y filtro | Por título guardado en el historial, títulos alternativos y alias; Todo / Terminados / A medias | Encuentra también obras que ya no están en la Biblioteca (por su título) |
| §11 Fecha | Días según la zona horaria del teléfono (la misma que el resto de la app); la hora en cada fila | — |
| §11 Formato | El mismo que la tarjeta de la Biblioteca (corrección manual incluida) | Antes se deducía del idioma |
| §11 Borrar | Solo borra filas de `history` | Prueba que comprueba progreso, leídos, marcadores, notas, descargas, Biblioteca y Resumen |
| §12 Descargas | Sin cambios en el motor; el espacio de Ajustes › Almacenamiento ya no cuenta archivos a medio escribir (`.part`) | Lo guardado a medias de capítulos con error está en la caché, aparte |
| §13 Una obra, una vez | El Resumen usa la misma lista que la Biblioteca (identidad de la obra), así que las fuentes y MyAnimeList no cuentan como obras aparte | Se calcula una vez para las dos pantallas |
| §13 Pendientes | Capítulos por leer, obras con pendientes, al día y sin dato | «Sin dato» se dice aparte: no se cuenta como 0 |
| §13 Descargado | Obras, capítulos y espacio de lo terminado (lo mismo que la pestaña Descargas) | No cuenta caché, cola ni errores |
| §13 Formatos y géneros | Mismo formato y mismos géneros que la Biblioteca (sin palabras de formato como «Webtoon» y sin repetidos por mayúsculas) | Así, tocar uno abre exactamente esas obras |
| §13 Accesos | Pendientes, al día, sin dato, estados, formatos y géneros abren la Biblioteca con solo ese filtro; lo descargado abre Descargas | — |
| §13 Valoradas, sin valorar y media | Añadidas en M3-4 (ver 2.4) | Antes de M3-4 no se mostraban: no existían |
| §13 Rachas, tiempo y mapa | Se conservan como estaban (aprobados desde v1.0.19), sin ampliarlos | Las estadísticas avanzadas son de M7 |

Corrección visual de paso: en «Tiempo leyendo», «menos de 1 min» no cabía y se veía «menos de 1»; ahora dice «< 1 min» y
las cifras del Resumen pueden ocupar dos líneas.

Pruebas: `LibraryHistoryResumenM3Test` (6) y dos más en `LibraryScreenM3Test` (pantallas de Historial y Resumen con
capturas). Tutoriales: «Historial» pasa a revisión 2 y «Resumen» es un tema nuevo (123 temas); capturas `historial`
y `resumen` con obras de ejemplo.

## 2.4 Valoraciones rápidas y avanzadas (M3-4, §14–§18)

Base de datos v24: la migración 23 → 24 solo **añade** la tabla `work_ratings` (una fila por obra, con su identidad de
Shiori); no cambia ni borra nada. Los pesos generales son un ajuste (`rating_weights`; sin él, los originales).

| Punto | Qué se hizo | Decisión y motivo |
|---|---|---|
| §14 Propia y aparte | La valoración de Shiori es local; la ficha muestra aparte «Tu nota en MyAnimeList» si existe | Ninguna operación toca `mal_links` (prueba); la puntuación de la comunidad no se guarda en Shiori, así que no se muestra ni se usa |
| §15 Rápida | 1–10 en medios puntos (deslizador y − / +), crear, cambiar y quitar con confirmación | «Sin valorar» es la ausencia de fila, nunca 0 |
| §16 Avanzada | Siete criterios con los pesos de la especificación; media ponderada en decimal exacto, 2 decimales, mitad hacia arriba | Puntuaciones en medios puntos y pesos enteros: la suma es exacta (sin errores de coma flotante) |
| §16 Borrador | Si falta un criterio con peso > 0, no hay nota; se puede guardar y completar después | Un criterio sin puntuar no cuenta como 0 |
| §17 Pesos | Ajustes › Biblioteca y «Pesos…» en la hoja: suma exacta 100 % para guardar, «Restablecer los originales», efecto en la nota de la obra abierta | Peso 0 = el criterio no cuenta |
| §17 Pesos históricos | Cada valoración guarda los pesos con que se hizo; editarla los conserva; «Usar los pesos actuales en esta obra» recalcula solo esa | Un cambio general no altera valoraciones existentes |
| §18 Principal | La primera que se crea es la principal; se puede cambiar; si la principal no tiene nota (borrador o quitada), se usa la otra y la hoja lo dice | Nunca se suman ni se promedian; quitar una deja la otra como principal |
| §15 Biblioteca | Filtro «Tu valoración» (valoradas, sin valorar, 9+, 8+, 7+, 5+, menos de 5), orden «Tu valoración» (sin valorar al final en los dos sentidos), ★ en la tarjeta y Valoradas / Sin valorar / media en el Resumen | Todas las valoraciones se leen de una vez (`observeAll`), nunca por tarjeta |
| §22 Copias | Las valoraciones van en la copia (campo nuevo `ratings`, mismo formato); al restaurar gana la más reciente; copias anteriores siguen restaurando sin tocar las del móvil | Puntuaciones que no se entienden se ignoran |

Pruebas: `RatingsM3Test` (12: §24.7, 8, 14–21, 24, 25, 28–30) y `RatingUiM3Test` (5, interfaz con capturas). Tutoriales:
cuatro temas nuevos (Valoración rápida, Valoración avanzada, Pesos, Shiori y MyAnimeList: diferencias) y revisión
nueva de «Cuadrículas, listas y tarjetas», «Búsqueda y filtros», «Ordenamiento» y «Resumen» (127 temas). Capturas
nuevas `ficha-valoracion`, `ficha-valoracion-rapida` y `valoracion-pesos`; `ficha`, `biblioteca` y `resumen` rehechas.

## 2.5 Reseñas, quitar obras, conservación y copias (M3-5, §19–§22)

Base de datos v25: la migración 24 → 25 solo **añade** la tabla `work_reviews` (una reseña por obra, con su identidad
de Shiori) y dos marcas en `mal_links`, las dos a 0 para todo lo que ya había (`keptOut`: la quitaste de Shiori a
propósito; `offList`: la quitaste de tu lista de MyAnimeList desde Shiori). Si las columnas ya existen, no se vuelven a
añadir (repetirla no falla). No cambia ni borra nada.

| Punto | Qué se hizo | Decisión y motivo |
|---|---|---|
| §19 Reseñas | Título opcional, texto, «Contiene spoilers», fechas de creación y de última edición; ver, editar y borrar (con confirmación) desde la ficha | Guardar sin cambios no toca la fecha de edición; sin texto no hay reseña (para quitarla, «Borrar») |
| §19 Spoilers | Con la marca, la ficha oculta el título y el texto («Tu reseña (con spoilers)») hasta «Mostrar» (solo en esa visita) | El título también puede contar algo (revisión del asesor); ocultar por defecto evita leer algo sin querer |
| §19 Privada | Solo en el móvil y en las copias; nunca se envía a MyAnimeList ni a ningún sitio | Ninguna operación de reseñas toca `mal_links` (prueba) |
| §20 Marcadores y notas | Sin cambios; se conservan al quitar una obra y solo se borran con «Borrar todos mis datos» | — |
| §21 Quitar | «Quitar…» en la ficha: solo de Shiori, solo de MyAnimeList (si la cuenta está conectada y la obra en tu lista) o de los dos; antes de confirmar se lista lo que se conserva | Quitar de la Biblioteca no borra datos personales: valoraciones, reseña, marcadores, notas, progreso, historial y descargas se quedan |
| §21 Borrar datos | Casilla aparte, sin marcar, con la lista de lo que se borrará y segunda confirmación; solo esa obra | Eliminar datos personales exige consentimiento explícito; se conservan identidad, referencias y vínculo con MyAnimeList por si vuelve. Al borrar se apunta como «ya aplicado» lo que MyAnimeList tenía como leído, para que al volver a añadirla no se marque solo (no se recupera nada borrado sin querer); lo leído allí después sí se trae |
| §21 MyAnimeList | `DELETE` de la entrada de tu lista; un 404 cuenta como ya quitada (reintentar es seguro). Si falla (sin conexión, sesión caducada, error del servidor), el resultado lo dice con el motivo y no se marca nada | Primero lo local (no depende de la red) y después MyAnimeList: «Hecho solo en parte» con «Reintentar MyAnimeList» y «Volver a añadir a Shiori» |
| §21 Reimportaciones | «Importar mi lista» no vuelve a traer una obra quitada de Shiori a propósito (y lo dice); la sincronización no vuelve a añadir a tu lista una obra quitada de ella desde Shiori | Las marcas se olvidan solas cuando la añades tú (en Shiori o en MyAnimeList). «Gestionar lista» también marca las que quita |
| §22 Copias | Las reseñas van en la copia (campo nuevo `reviews`, mismo formato) y las marcas con los vínculos; al restaurar gana la más reciente; copias anteriores siguen restaurando sin quitar nada | Reseñas sin texto se ignoran |

Corrección encontrada al probar: al volver una obra a tu lista de MyAnimeList, la marca `offList` se borraba y la misma
sincronización la volvía a escribir con el valor anterior; ahora se guarda el vínculo ya corregido.

Pruebas: `ReviewsRemovalM3Test` (10: §24.22–30 en lo que toca a reseñas y a quitar obras, con MyAnimeList simulado,
fallos de red y del servidor) y `ReviewRemovalUiM3Test` (11, interfaz con capturas). Tutoriales: cuatro temas nuevos
(Reseñas, Spoilers en reseñas, Quitar de Shiori, de MyAnimeList o de los dos, Borrar todos tus datos de una obra) y
revisión nueva de «Añadir y quitar obras», «Importar la Biblioteca», «Sincronización», «Restaurar» y «Qué incluye y
qué no» (131 temas). Capturas nuevas `ficha-resena`, `resena-spoiler`, `quitar-obra`, `quitar-parcial` y
`quitar-borrar`; `ficha` rehecha.

## 2.6 Cierre de M3 (M3-6, §23–§24)

### Cambios de este subbloque

- **Spoilers (revisión del asesor):** con «Contiene spoilers», la ficha oculta también el **título** de la reseña, no
  solo el texto, hasta pulsar «Mostrar».
- **Lo borrado no vuelve sin querer:** al borrar todos los datos de una obra vinculada a MyAnimeList, lo que
  MyAnimeList ya tenía como leído se apunta como «ya aplicado». Así, al volver a añadir la obra, Shiori no vuelve
  a marcar esos capítulos por su cuenta: empieza limpia. Lo que leas después en MyAnimeList sí se trae, como
  siempre. No cambia nada en MyAnimeList ni en las demás obras.
- **Pruebas nuevas:** `LibraryHistoryResumenM3Test.removingAndErasingAWorkKeepsTheTabsCoherent` (quitar y borrar una
  obra deja coherentes Biblioteca, Historial, Descargas y Resumen) y
  `ReviewsRemovalM3Test.t28b_oldBackupBringsARemovedWorkBackWithoutSurprises` (una copia antigua devuelve la obra
  sin pisar lo más reciente, sin descargas ni envíos a MyAnimeList, y repetirla no duplica nada). `t27d` comprueba
  además que, al volver a añadir una obra borrada, no reaparece nada (con un caso de control en el que lo leído en
  MyAnimeList sí se marca).
- **Restaurar no dispara nada remoto:** comprobado en el código. Después de restaurar solo se recargan los
  formatos guardados. No se sincroniza con MyAnimeList ni se ponen descargas en cola: las descargas automáticas
  recuperadas siguen pidiendo confirmación, como desde M1.2.

Batería completa sobre el código final: 786 pruebas, 0 fallos, 2 omitidas a propósito (consultas reales a MangaDex y
MangaUpdates, solo bajo demanda). Lint: 0 errores, 35 avisos (los mismos que al empezar M3) y 1 sugerencia menor.

Matriz de las 36 pruebas: [m3-matriz-pruebas.md](m3-matriz-pruebas.md). Guía para el teléfono:
[m3-checklist-telefono.md](m3-checklist-telefono.md).

### Rendimiento antes y después (§23)

**Nivel: simulado.** Todo se midió en el ordenador (JVM + Robolectric), con datos inventados y sin ninguna petición
real. La misma prueba, sin cambios, con el código de la v1.0.132 y con el de M3. Sirve para comparar, no para
prometer tiempos en el teléfono.

**Biblioteca (`LibraryBenchmark`, mediana de 5).** Tiempo hasta tener calculada la lista que se pinta, sin dibujarla.

| Obras | Abrir: v1.0.132 → M3 (ms) | Buscar | Filtrar por estado | Ordenar por título | Listas calculadas al abrir |
|---|---|---|---|---|---|
| 100 | 10,0 → 23,2 | 0,3 → 0,5 | 0,2 → 0,4 | 0,6 → 0,2 | 2 → 2 |
| 500 | 17,0 → 25,8 | 0,6 → 0,6 | 0,3 → 0,4 | 2,6 → 0,7 | 2 → 2 |
| 2000 | 25,7 → 38,8 | 1,6 → 1,1 | 0,5 → 0,6 | 9,4 → 0,3 | 2 → 2 |

- **Abrir tarda unos 13 ms más**, casi lo mismo con 100 obras que con 2000. Es el coste fijo de leer de la base de
  datos lo que M3 añade a la Biblioteca: títulos alternativos (búsqueda), capítulos leídos y descargados
  (tarjetas y filtros), estado de publicación (filtro) y valoraciones (★, filtro y orden). Son 5 consultas, una
  para toda la Biblioteca, fuera del hilo principal (nunca una por tarjeta), y la lista se sigue calculando 2
  veces al abrir, como antes. No crece con el tamaño de la Biblioteca.
- **Buscar, filtrar y ordenar** siguen en memoria, sin consultas ni internet, en 1 ms o menos con 2000 obras.
  Ordenar por título es hasta 30 veces más rápido, porque el título se normaliza una sola vez por obra.

**Lector (`ReaderM2Benchmark`, 7 rondas de cada versión, alternadas).** El mismo recorrido de M2 (ver
`m2-rendimiento.md`). Mediana y, entre paréntesis, mínimo y máximo.

| Medida | v1.0.132 | M3 |
|---|---|---|
| Abrir el capítulo hasta ver la primera página | 2023 ms (1906–2277) | 2003 ms (1867–2571) |
| Leer el capítulo 1 (11 deslizamientos) | 1513 ms (1259–1671) | 1482 ms (1265–1675) |
| Imágenes del capítulo 2 ya pedidas por la precarga | 5 de 16 (4–7) | 5 de 16 (4–7) |
| Pasar al capítulo 2 | 154 ms (115–196) | 151 ms (112–224) |
| Volver a abrir en la página guardada | 452 ms (428–460) | 462 ms (412–492) |
| Página guardada al volver | la 9 (7 de 7) | la 9 (7 de 7) |
| Peticiones de imágenes / repetidas | 34 / 3 | 34 / 3 |
| Imágenes decodificadas | 63 | 62 |
| Memoria usada al final | 93 MB | 93 MB |
| Página en negro justo después de deslizar | 1 de 77 | 2 de 77 |

Igual dentro del ruido de la medición. Las páginas en negro tras deslizar son, como en M2, una imagen que aún
llegaba de la fuente simulada y apareció enseguida, en las dos versiones. **No demuestra nada sobre las páginas
negras en el teléfono**: siguen abiertas.

**Ficha (`DetailOpenBenchmark`, una ronda de cada versión).** Los 9 casos (primera apertura, segunda, sin conexión,
proveedor lento, con descargas en curso…) dan los mismos tiempos (±6 ms), las mismas peticiones y las mismas
consultas a la base de datos que la v1.0.132. La valoración y la reseña de la ficha no se notan.

**Descargas.** La memoria al guardar lo bajado de un capítulo fallido: ver 1.3 (de 92 MB a 9 MB con 240 imágenes).

## 3. Comprobaciones pendientes en el teléfono (de esta parte)

La guía completa, con dónde, cómo, qué es correcto y qué es un fallo, está en
[m3-checklist-telefono.md](m3-checklist-telefono.md). Resumen:

- Con zoom en manga (derecha a izquierda) y en doble página: «Quitar zoom» aparece y vuelve a la vista normal
  sin cambiar de página; deslizar por la página ampliada no pasa de página por accidente; un deslizamiento
  largo desde el borde sí.
- Con un capítulo largo que falle, que Shiori no vaya más lenta ni se cierre (la memoria es una medición en el
  ordenador).
- Descargas con error de antes de M2: su detalle explica que hace falta reintentarlas una vez.
- Centro de tutoriales: el tema «Zoom» aparece como «Actualizado» si ya lo habías completado.
- Historial: un capítulo terminado dice «Leído» y uno a medias su página; borrar el historial no cambia los leídos
  de la ficha ni el Resumen.
- Resumen: los números de «Tu biblioteca» cuadran con las tarjetas, y tocar uno abre esas obras.
- Valoraciones: valorar una obra en la ficha la muestra al momento en su tarjeta, en el orden «Tu valoración» y en el
  Resumen; con MyAnimeList conectado, la nota de allí sigue igual en MyAnimeList.
- Pesos: con unos que no suman 100, «Guardar» no se activa; una valoración avanzada ya guardada no cambia al cambiar
  los pesos generales.
- Reseñas: escribir una con «Contiene spoilers» la oculta en la ficha hasta «Mostrar»; editarla cambia solo la fecha
  de edición; borrarla no cambia la valoración.
- Quitar solo de Shiori una obra de tu lista de MyAnimeList: sigue en MyAnimeList, e «Importar mi lista» no la vuelve
  a traer (lo dice el mensaje); al añadirla otra vez vuelve con su progreso, valoración y reseña.
- Quitar solo de MyAnimeList: desaparece de tu lista en la web de MyAnimeList y en Shiori sigue igual; sincronizar no
  la vuelve a añadir.
- Con el modo avión, quitar de MyAnimeList dice que no se pudo y ofrece reintentar; al volver la conexión,
  «Reintentar MyAnimeList» la quita.
