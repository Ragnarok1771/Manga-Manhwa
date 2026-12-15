# Cierre correctivo de M1.2 (revisión de la v1.0.111)

Qué se corrigió tras la revisión de la v1.0.111, cómo y con qué pruebas. Los niveles de verificación se
dicen por separado: **implementado**, **probado automáticamente** (JVM + Robolectric, datos simulados),
**probado en emulador** (la sonda de la CI), **verificado en el teléfono** y **pendiente**. Nada de lo de
este documento se ha comprobado todavía en el teléfono del usuario.

Publicado como **v1.0.120** (versionCode 120), firmado con la misma clave que las versiones anteriores.

## 1. Problema principal: borrar todo y la descarga automática (§3-§9)

**Qué pasaba (v1.0.111).** Al borrar todas las descargas de una obra con descarga automática, cada
capítulo borrado quedaba **excluido para siempre** de la descarga automática (para que no se volviera a
bajar enseguida), la suscripción seguía activada, y al volver a activarla no había forma de recuperar lo
borrado. Con «Capítulos pendientes» además se descartan los leídos, así que solo quedaba algún capítulo
suelto en cola (el caso de Mount Hua: 1 capítulo).

**Qué hace ahora.**

| Operación | Comportamiento |
|---|---|
| Borrar un capítulo | Queda excluido de la automática. **Nunca** desactiva la suscripción. |
| Borrar todo de una obra con automática | Confirmación con capítulos, cola, espacio liberado y lo que se conserva. Casilla **«Desactivar también la descarga automática»**, marcada de serie. Marcada: se desactiva y se quitan sus automáticas pendientes. Desmarcada: sigue activada, lo borrado queda excluido y lo que se publique después se descarga. |
| Borrar todas las descargas de Shiori | La misma política: dice cuántas obras con automática tenían algo descargado o en cola y ofrece desactivarlas (marcado de serie). Las demás suscripciones no cambian. No toca progreso, historial, Biblioteca, preferencias ni la caché temporal de imágenes. |
| Volver a activar | Si hay capítulos borrados de esa obra: **«Permitir volver a descargar capítulos eliminados»** (marcada de serie). Marcada: se quitan **solo las exclusiones de esa obra** (por su identidad permanente) y se pone en cola según la modalidad. |
| Lo que nunca quita exclusiones | Abrir la ficha, reiniciar, la revisión periódica, recuperar la conexión, actualizar Shiori, restaurar una copia, el cambio automático de fuente. |

Nunca se desactiva una suscripción por un error, por falta de espacio ni porque falte un archivo.

**Vista previa (§6).** Antes de activar se muestra el desglose: capítulos de la historia, ya
descargados, ya en cola, ya leídos (solo con «Capítulos pendientes»), borrados por ti, avisos o
incompatibles, y los que se pondrán en cola (y cuántos de ellos se habían borrado). Cada capítulo cuenta
**una sola vez**, en este orden: descargado → en cola → leído (pendientes) → borrado → a poner en cola.
La vista previa y la operación usan **la misma función** (`AutoDownloadPlan.breakdown`), con las mismas
entradas, así que el número mostrado es el que se pone en cola. En el diálogo se puede elegir la
modalidad **solo para esa obra** (columna `mode` en `auto_downloads`, base de datos v21, migración que
solo añade una columna); la general y las demás obras no cambian.

**Concurrencia (§8).** Un único cerrojo (`DownloadManager.ops`) ordena poner en cola, borrar, cancelar el
lote, activar, desactivar, reconciliar y rechazar lo restaurado. La reconciliación pide la lista a la red
**fuera** del cerrojo y, ya con él, vuelve a comprobar que la obra sigue activada y con la misma fuente
antes de decidir. Una descarga en curso que se borra lo ve enseguida; si termina justo después, se
comprueba otra vez tras renombrar el archivo y se borra (no queda archivo ni fila). Los borrados van por
tandas (límite de SQLite en Android 8-11). Tras borrar todo se quitan la pausa pendiente y el aviso de
resumen; el contador del lote solo cuenta lo que sigue existiendo.

**Conservación (§9).** Borrar descargas no marca nada como no leído ni toca progreso, historial, estados,
MyAnimeList, identidad, fuentes ni calendario. Exclusiones y modalidad propia van en las copias de
seguridad; al restaurar, nada se descarga sin confirmar. No hay migraciones destructivas.

## 2. Apertura lenta de la primera ficha (§10-§11)

**Causa.** La ficha de una obra de la biblioteca (identidad `w:`) no tenía nada en memoria al iniciar
Shiori: mostraba una rueda hasta que la fuente devolvía los datos de la obra, y la lista de capítulos solo
se guardaba en memoria, así que tras reiniciar siempre había que esperar a la red.

**Cambio.**

- Los datos de la obra que ya están en el móvil (Biblioteca o descargas: título, portada, géneros) se
  muestran al momento, con la línea «Datos guardados en el móvil · actualizando la ficha…», y se
  sustituyen al llegar los de la fuente. Sin conexión: «No se pudieron actualizar los datos de la obra
  (se ven los guardados)».
- La última lista de capítulos de cada fuente se guarda en la caché de la app (`ChapterListStore`,
  `cacheDir/chapter-lists`, como mucho 300 listas, escritura atómica). Al abrir la ficha se muestra al
  momento marcada como **«Lista guardada hoy a las 18:05 · comprobando novedades…»** y se sustituye por la
  de la fuente. Si la fuente falla, la lista sigue a la vista con «no se pudo comprobar si hay capítulos
  nuevos» y el motivo.
- Con una lista guardada **no** se marca nada como visto, no se sincroniza con MyAnimeList y no se pone
  nada en cola: eso solo se hace con la lista recién pedida.
- Mientras carga sin lista, el encabezado dice «Capítulos», nunca «0 capítulos».
- No se añaden consultas masivas: el número de consultas y escrituras es el mismo de antes (tabla).
- No afecta a la carga diferida de extensiones.

**Medición (simulada, JVM + Robolectric, MangaDex simulado: datos 300 ms, capítulos 600 ms, 150
capítulos; lento 4 s).** No es una medición en el teléfono.

| Caso | Datos básicos antes → después | Lista de capítulos antes → después | Completa antes → después | Peticiones | Consultas BD | Escrituras BD |
|---|---|---|---|---|---|---|
| 1. Primera apertura tras iniciar | 376 → 64 ms | 654 → 672 ms | 655 → 673 ms | 2 → 2 | 123 → 125 | 14 → 14 |
| 2. Segunda apertura, misma ficha | 310 → 11 ms | 11 → 11 ms | 310 → 308 ms | 1 → 1 | 84 → 86 | 8 → 8 |
| 3. Otra obra | 310 → 7 ms | 607 → 613 ms | 607 → 613 ms | 2 → 2 | 87 → 89 | 7 → 7 |
| 4. Con lista guardada, tras reiniciar | 308 → 9 ms | 605 → **9 ms** (guardada) | 605 → 615 ms | 2 → 2 | 94 → 96 | 8 → 8 |
| 5. Sin lista guardada, tras reiniciar | 310 → 8 ms | 606 → 615 ms | 606 → 615 ms | 2 → 2 | 97 → 99 | 7 → 7 |
| 6. Proveedor lento (4 s) | 4011 → 6 ms | 4007 → **6 ms** (guardada) | 4011 → 4013 ms | 2 → 2 | 104 → 106 | 8 → 8 |
| 7. Sin conexión, obra ya vista | 11 → 12 ms | error → **12 ms** (guardada, marcada) | 19 → 12 ms | 2 → 2 | 30 → 29 | 0 → 0 |
| 7b. Sin conexión, obra nueva | 8 → 10 ms | error → error | 12 → 15 ms | 2 → 2 | 30 → 32 | 0 → 0 |
| 8. Con descargas en curso | 307 → 8 ms | 604 → **8 ms** (guardada) | 604 → 611 ms | 2 → 2 | 201 → 196 | 16 → 16 |

Tiempo de trabajo en el hilo principal: 12-101 ms en todos los casos (el más alto, la primera apertura,
incluye el arranque de Robolectric). El caso 2 repite la petición de datos de la obra porque la respuesta
simulada no trae autores (la app vuelve a pedir datos incompletos); con MangaDex real los trae.
Archivos: `rendimiento/fichas-antes.md` y `fichas-despues.md` de la entrega; prueba bajo demanda
`DetailOpenBenchmark` (`-Dperf=<archivo>`).

## 3. Actualizador (§13)

| Punto | v1.0.111 | Ahora |
|---|---|---|
| Huella SHA-256 | Se comprobaba solo si venía; ausente y mal formada se trataban igual (sin comprobar). | Tres estados: **válida** (se exige), **ausente** (se avisa antes de descargar y, al instalar, se dice qué se comprobó, sin decir nunca que se comprobó la huella) y **mal formada** (no se descarga). |
| Redirecciones | OkHttp las seguía solo, y por defecto permite pasar de HTTPS a HTTP. | Se siguen a mano (como mucho 5) y cada salto tiene que ser HTTPS; si no, se detiene sin instalar nada. También para la consulta a GitHub. |
| Firma en Android 8 / 8.1 | Solo se comparaba desde Android 9. | Desde Android 9 con los certificados de firma; en 8 y 8.1 con las firmas del paquete (`GET_SIGNATURES`). Una firma que no se puede leer no se da por buena. |
| Firma distinta | Proponía desinstalar. | Explica que no se ha instalado nada y los datos siguen intactos, y que **no** se desinstale sin hacer antes una copia (desinstalar borra la biblioteca y el progreso). |

Se mantienen las comprobaciones de tamaño, paquete y versión y las del instalador oficial de Android. No
cambia la firma ni el paquete. **Esto no es una solución al aviso de Play Protect.**

## 4. Play Protect (§12)

El usuario ha decidido **no** registrarse ahora como desarrollador. No se ha creado ninguna cuenta, ni se
ha iniciado verificación de identidad, ni pagado nada, ni registrado dispositivos, ni publicado en Google
Play. El informe `play-protect.md` se mantiene con sus hipótesis (sin confirmar). Queda documentado como
**limitación externa**, no como requisito de M2. No hay nada que oculte, manipule o eluda Play Protect.

## 5. Pruebas de aceptación (§16)

Todas **probadas automáticamente** con datos simulados; ninguna en el teléfono.

| # | Caso | Prueba |
|---|---|---|
| 1 | Borrar un capítulo (obra con automática) | `CierreM12DeleteTest.t01` |
| 2 | Borrar todo + desactivar | `t02` |
| 3 | Borrar todo + conservar | `t03` |
| 4 | Reactivar con exclusiones antiguas | `t04` |
| 5 | Reactivar recuperando | `t05` |
| 6 | Reactivar conservando | `t06` |
| 7 | Obra completa | `t07` |
| 8 | Capítulos pendientes | `t08` |
| 9 | Vista previa = lo que se pone en cola | `t09` (las 4 combinaciones) |
| 10 | Varias condiciones a la vez | `t10` |
| 11 | Borrar todas las descargas de Shiori | `t11` |
| 12 | Las demás suscripciones no cambian | `t12` |
| 13 | Cancelar una descarga en curso | `t13` |
| 14 | Reconciliar y borrar a la vez | `t14` (10 vueltas) |
| 15 | Publicación nueva durante el borrado | `t15` |
| 16 | Reanudar tras reiniciar | `t16` |
| 17 | Restaurar una copia | `t17` |
| 18 | Progreso, historial y Biblioteca conservados | `t18` |
| 19 | Avisos y contadores tras borrar | `t19` |
| 20 | Apertura inicial de la ficha | `DetailOpenTest.firstOpenShowsTheLibraryDataAtOnceAndNeverZeroChapters` |
| 21 | Apertura con lista guardada | `afterARestartTheSavedListShowsAtOnceMarkedAndIsReplacedByTheSourceOne` |
| 22 | Sin conexión | `offlineKeepsTheSavedListAndSaysItCouldNotCheck`, `offlineWithoutASavedListShowsTheError` |
| 23 | Proveedor lento | `afterARestart…` (la fuente no responde hasta que se libera) |
| 24 | Con descargas en curso | `opensWhileDownloadsAreRunning` |
| 25 | Actualización con SHA-256 válida | `UpdateIntegrityTest.aValidDigestIsEnforced` |
| 26 | Huella ausente o mal formada | `anAbsentOrMalformedDigestIsTold` |
| 27 | Huella equivocada | `aWrongDigestDiscardsTheDownload` |
| 28 | Certificado incompatible | `anIncompatibleCertificateIsExplainedWithoutSuggestingToUninstallFirst` |
| 29 | Verificación desde Android 8 | `signaturesAreReadFromAndroid8On` |
| 30 | Redirecciones inseguras | `insecureRedirectsStopTheDownload` |

Además: `CierreM12ScreensTest` (los diálogos nuevos y el aviso de lista guardada, con capturas bajo
demanda) y las 7 pruebas de `DetailOpenTest` sobre la lista guardada. Se mantienen todas las pruebas
anteriores (las de M1 y M1.2 incluidas).

**Límites de las pruebas.** La firma real de un APK en Android 8 no se puede probar en la JVM: se prueba
la lectura de las firmas con objetos de Android simulados. La prueba de una descarga en curso usa una
fuente simulada; la red real y el comportamiento de Android en segundo plano solo se ven en el teléfono.

**Defecto en dos pruebas antiguas del Calendario (no en la app).** Al publicar, la compilación de main
falló en `CierreM11Test.r01`: la prueba fijaba el martes y el viernes como días de publicación, y un
martes, mientras no sale nada, la etiqueta correcta de ese día es «Pendiente» y no «Provisional».
`r03` tenía el mismo problema con el miércoles. Se corrigieron **solo las pruebas** (ahora eligen días
que no son hoy, como ya hacía `r02`); el Calendario no se ha tocado. Las 78 pruebas de
`CierreM11Test`, `CalendarAcceptanceTest` y `RevisionV1089Test` se ejecutaron con la fecha del sistema
simulada en cada día de la semana (del martes 15 al lunes 21 de diciembre de 2026): pasan los siete días.

**Pruebas intermitentes (tampoco en la app).** En las ejecuciones completas de esta revisión fallaron
de vez en cuando otras dos pruebas antiguas; las dos eran defectos de la propia prueba:

- `ReaderBlackPagesTest.aPageThatNeverArrivesBecomesAnErrorAfterTheLimit` simulaba «una página que no
  llega» con una espera real de 4 s, y con el equipo muy cargado la página podía llegar antes de mirar.
  Ahora el servidor simulado retiene la página hasta que la petición se cancela (como una conexión real
  al vencer el límite) y el reloj solo se adelanta cuando la petición ya está en marcha. El límite de 45 s
  del lector no ha cambiado.
- `AutoDownloadsTest.v1089_simultaneousAutomaticDownloads` anotaba las páginas descargadas en una lista
  no sincronizada; como las descargas van en paralelo, a veces se perdía una anotación (47 de 48). La
  lista es ahora sincronizada (también en `DownloadNoticesTest` y `CierreM12DeleteTest`, que la copiaban).

En una de esas ejecuciones falló además, una sola vez, `ReaderBlackPagesTest.pagesComeBackAfterScrollingAwayInBothDirections`
con un error de hilo de Compose durante la prueba (`CalledFromWrongThreadException`). No se ha vuelto a
reproducir y no se conoce la causa: **queda como pendiente**, sin darlo por corregido.

Esto no cambia el estado de las incidencias del lector, que siguen abiertas.

## 6. Lo que se mantiene de M1.2 (§14-§15)

Concurrencia limitada, límites por fuente, prioridad de lo manual, reutilización de la caché, integridad
de los CBZ, contador del lote, pausar/reanudar/cancelar, espera de Wi-Fi, resumen y preferencias de
avisos: sin cambios. Del lector siguen **abiertos** (no se dan por corregidos por no reproducirse):
páginas negras originales, tirones en sesiones largas, registro de capítulos terminados y rendimiento real
de la precarga. No se ha rediseñado el lector.

## 7. Comprobaciones en el teléfono

1. Mount Hua (o una obra con automática y varios capítulos descargados): Descargas › papelera de la obra.
   Comprobar el texto, que la casilla «Desactivar también la descarga automática» viene marcada y que,
   tras borrar, el botón de la ficha queda desactivado.
2. Volver a activarla: comprobar el desglose y que con «Permitir volver a descargar capítulos eliminados»
   el número de «Se pondrán en cola» es el esperado (con «Capítulos pendientes», sin los leídos).
3. Repetir el paso 1 con la casilla desmarcada y comprobar que, al publicarse un capítulo, se descarga
   solo ese.
4. «Borrar todas las descargas»: comprobar el número de obras con automática y que las demás siguen igual.
5. Cerrar Shiori del todo, abrirla y entrar en una obra de la Biblioteca: el título y la lista deben verse
   al momento con «Lista guardada… · comprobando novedades…» (si ya se abrió antes en esta versión).
6. En modo avión, abrir una obra ya vista: la lista guardada con «no se pudo comprobar…».
7. Actualizar a la versión siguiente desde el aviso: anotar qué dice sobre la huella SHA-256 y lo que
   pida Play Protect (ver `play-protect.md` §8).
