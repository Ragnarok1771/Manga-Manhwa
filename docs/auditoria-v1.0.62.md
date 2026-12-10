# Tercera auditoría externa: Shiori v1.0.62 y correcciones de cierre de la etapa C

Documento de referencia permanente. Las auditorías anteriores siguen en `docs/auditoria-v1.0.37.md`
(primera) y `docs/auditoria-v1.0.51.md` (segunda, con las etapas A, B, B.1 y C). Lo aprobado para más
adelante está en `docs/hoja-de-ruta.md`.

## Resumen

- Auditoría de la v1.0.62 (commit `ef6e726`) más el informe del usuario en su móvil (Galaxy A53,
  Android 16). Autoriza **una sola compilación correctora** de cierre de la etapa C, en este orden:
  P0 (novelas y formatos incompatibles), agrupación (§6), precarga (§4), alternativa de página (§5),
  cobertura (§7), MyAnimeList (§8), «Nuevo» hasta medianoche (§9), navegación rápida (§10), +18 (§11)
  y avisos (§12). Se conserva todo lo aprobado (§13). El documento maestro no se empieza.
- Además, el **icono nuevo** que propuso el usuario (commit `45b281e`).

Niveles de verificación (los mismos de siempre): **Implementado**, **Probado automáticamente** (lógica
pura), **Probado (simulado)** (Robolectric, servidores o fuentes falsas), **Probado en emulador** (APK
release en el Android emulado de la CI), **Verificado en dispositivo** (lo confirma el usuario) y
**Pendiente de comprobación**. Nada de esta entrega está verificado todavía en el móvil.

## Estado de cada punto

| Punto | Causa encontrada | Corrección | Commit | Pruebas | Nivel |
|---|---|---|---|---|---|
| P0 Novelas y formatos incompatibles | El comparador y la vinculación con MyAnimeList ordenaban por capítulos sin mirar el formato: una novela con más «capítulos» salía recomendada | `ProviderEligibility`: cada candidato es confirmado, dudoso o incompatible (novela, formato distinto, otra obra en MyAnimeList). Solo los confirmados se recomiendan; los incompatibles se ven atenuados con el motivo. Una fuente vinculada incompatible muestra «revisa esta asociación» y «Separar de esta obra» (sin borrar nada; no se separa la fuente activa). MyAnimeList rechaza novelas y formatos incompatibles | `a267e01` | `ProviderEligibilityTest` (8), `C2ScreensTest` (+2), `ChapterCoverageTest`, `MalSyncTest` | Probado (simulado) |
| §6 Agrupación | Un título largo y distintivo bastaba para unir dos obras | `WorkGrouper`: el título solo propone; hace falta un dato que lo confirme (mismo país de origen, formato o año). Novelas, ediciones, remakes y spin-offs nunca se unen. La tarjeta agrupada dice «hasta N» con la mejor cobertura ya comprobada (sin consultas nuevas) | `42255ca` | `WorkGroupingTest` (13), `StageBTest`, `MergeTitlesTest` | Probado (simulado) |
| §4 Precarga y lentitud entre capítulos | Las peticiones de precarga de Coil del capítulo actual no se cancelaban al cambiar de capítulo: se acumulaban y cada transición era más lenta. No había precarga del siguiente capítulo | Peticiones guardadas y canceladas al cambiar o quedar obsoletas. Precarga de 0/1/2 capítulos siguientes (por defecto 1, solo con Wi-Fi), lista de páginas reutilizada (10 min), imágenes de una en una y solo cerca del final; nunca de descargados ni avisos. Caché de imágenes configurable (150–1000 MB). Mediciones en «Diagnóstico» del lector | `245607f` | `ReaderPrefetchTest` (5), `ReaderRestoreTest` (+3) | Probado (simulado). **Rendimiento real pendiente de medir en el móvil** |
| §5 Alternativa desde una página | Solo había alternativa para el capítulo entero, no desde la página que falla | En la página que no carga: «Reintentar página», «Buscar alternativa» y «Diagnóstico». Busca el mismo capítulo en las fuentes vinculadas y, si no, en otras (límite de fuentes y consultas), en un idioma legible. Abre el capítulo entero en la otra fuente; se descarta si cambias de capítulo | `ff60ec9` | `PageAlternativeScreensTest` (4), `ReaderRestoreTest` (+1) | Probado (simulado) |
| §7 Cobertura (140.1/140.2) | Las partes decimales sin el número entero contaban como capítulos distintos; los partidos incompletos y la numeración por tomo confundían el recuento | Partes .1/.2 sin entero cuentan como un capítulo; se avisa de partidos incompletos; numeración por tomo detectada; otros idiomas no cuentan. El ranking prefiere la fuente con el siguiente capítulo **completo**. «Corregir clasificación…» en cada capítulo (manda sobre las reglas) | `c760615` | `CoverageV062Test` (7), `ChapterCoverageTest` (16) | Probado (simulado) |
| §8 MyAnimeList (`findInExtensions`, `rankHits`) | Se quedaba con el primer resultado y `rankHits` ordenaba por título exacto antes que por cobertura | Modo rápido (para al primero suficiente) y modo comparar (al cambiar de fuente: mira todas con límites y elige con el ranking de fuentes). El progreso dice los límites | `0d73fba` | `MalSyncTest` (42), `ProviderEligibilityTest` | Probado (simulado) |
| §9 «Nuevo» hasta medianoche | Abrir la ficha ponía `newCount = 0` (`markSeen`) y la etiqueta usaba ese mismo número | Tres cosas separadas: publicación reciente (`newMarkAt`, `newMarkCount`, la etiqueta), sin ver (`newCount`) y leído (progreso). Fecha de publicación fiable o primera detección; se fija una vez; los avisos no la crean. Dura hasta la medianoche local; cambia sola a medianoche, con la zona horaria y al volver a la app, igual en Biblioteca, Inicio y Calendario | `584d60b` | `NewLabelTest` (5), `LibraryTest`, `IdentityTest`, `NotificationsTest`, `LibraryCardsLayoutTest` | Probado (simulado) |
| §10 Navegación rápida | La pantalla que se desvanecía (fundido de 700 ms) seguía recibiendo toques: al pasar de Explorar a Biblioteca podía abrirse una obra de Explorar | Solo la pantalla activa navega (`NavGuard`); un segundo «atrás» no cierra otra pantalla; fundidos de 180/90 ms. Sin esperas artificiales: la pantalla nueva responde desde el primer instante | `b4a5e14` | `NavGuardTest` (2, con Compose y reloj controlado; falla sin la corrección) | Probado (simulado) |
| §11 +18 (Berserk, Vagabond) | `AdultRating` daba +18 con cualquier etiqueta genérica («Adulto», «+18», «+19», «Sexual») y entonces ni preguntaba a MangaDex | Etiquetas explícitas (hentai, porno, smut, erótico) → +18. Genéricas: manda MangaDex si conoce la obra (segura/sugerente → no adulta); si no, con solo violencia o temas duros quedan sin clasificar (se ven en el modo equilibrado, no en el estricto ni en «Solo +18»); con indicios sexuales o sin contexto, +18 por prudencia. Lo guardado con las reglas anteriores se vuelve a comprobar una vez | `f0868b2` | `AdultV062Test` (3), `AdultRevisionTest` (2), `AdultFilterTest` (6) | Probado (simulado). **Berserk y Vagabond en el móvil: pendiente** |
| §11 Selector +18 | El selector medía 32 dp y los demás filtros (FilterChip) 48 dp táctiles con 32 visibles; en una fila alineada arriba quedaba 8 dp más alto | El selector ocupa lo mismo que un FilterChip y la fila centra en vertical. Mismos colores, iconos y comportamiento | `f0868b2` | `AdultV062Test.selectorIsAlignedWithTheOtherFilters` (falla sin la corrección) | Probado (simulado) |
| §12 Avisos desde otras fuentes | `checkUpdates()` solo mira la fuente activa | **No se cambia en esta entrega** (la auditoría lo deja como opcional): consultar también las fuentes vinculadas multiplica las peticiones y necesita su propia deduplicación. Queda pendiente para la fase de avisos | — | `NotificationsTest` (sin cambios) | Pendiente |
| Icono | Petición del usuario | Página de manga con pétalo; adaptativo, con versión temática (Android 13+) | `45b281e` | — | Implementado |

## Pruebas y Lint de esta entrega

- Pruebas unitarias y de pantalla (JVM con Robolectric): **357 pruebas en 50 clases, 0 fallos, 1
  omitida** (en la v1.0.62: 308 en 41). Al pasar la batería completa salieron dos fallos de las propias
  pruebas, ya corregidos: `B1ScreensTest` buscaba el texto antiguo «Reintentar» (ahora «Reintentar
  página»), y el recorrido de capturas (`ScreenshotTour`, con red real) no abría el lector porque
  Robolectric no declara internet en la red activa (fallo de la prueba desde la v1.0.60, no de la app).
- Android Lint (debug): **0 errores, 33 advertencias** (en la v1.0.62: 0 y 34). Ninguna nueva.
- `NavGuardTest` y la alineación del selector +18 se comprobaron también al revés: sin la corrección,
  fallan.

## Investigaciones

### Berserk y Vagabond salían como +18

No se forzó nada a mano. Con las reglas anteriores, una etiqueta como «Adulto» o «+18» de una fuente
en español bastaba para clasificar la obra como +18, y como ya estaba clasificada no se preguntaba a
MangaDex. Esas fuentes ponen «Adulto» o «+18» tanto a obras sexuales como a obras solo violentas o de
temas duros (seinen, gore, histórico, artes marciales). Ahora una etiqueta genérica sola no decide;
MangaDex manda si conoce la obra. No se consultó ninguna fuente desde el desarrollo: las pruebas usan
etiquetas representativas. **Pendiente de comprobar en el móvil** con las fuentes reales.

### Lentitud al pasar de capítulo

Ver §4. La causa reproducible en código: las peticiones de precarga del capítulo actual seguían vivas
al cambiar de capítulo y competían con las del nuevo. Las mediciones (tiempo hasta la primera página,
peticiones canceladas, capítulos precargados, aciertos de la lista reutilizada) se ven en
«Diagnóstico» del lector. **Faltan las cifras del móvil**: en la CI no hay red real ni fuentes reales.

## Migración de base de datos v14 → v15

Solo añade dos columnas a `library` (`newMarkAt INTEGER` nulo y `newMarkCount INTEGER NOT NULL
DEFAULT 0`). No borra ni cambia datos. Antes de actualizar se guarda la copia protegida exacta de la
base de datos (como en las versiones anteriores). Las obras empiezan sin etiqueta «Nuevo»; la
siguiente revisión la pone si hay capítulos nuevos. Probada en `LibraryTest` (v3 → v15) e
`IdentityTest` (v8 → v15). La recuperación de copias protegidas usa todas las migraciones.

Otros cambios de datos, sin migración:

- Revisión de una sola vez de lo comprobado de obras de extensiones (`ext_meta`, una caché): las +18
  solo por una etiqueta genérica vuelven a «sin clasificar» para comprobarse de nuevo. No toca la
  biblioteca ni el progreso.
- Correcciones manuales de la clase de un capítulo: en las preferencias de la app (desde la v1.0.80
  también van en las copias de seguridad).
- Lo nuevo de la cobertura (partidos incompletos, otros idiomas, numeración por tomo) va dentro de un
  campo de texto que ya existía.

## Limitaciones conocidas de esta entrega

- La alternativa de página abre **el capítulo entero** en otra fuente; no se sustituye una sola página.
- El tamaño de la caché de imágenes se aplica al **reiniciar** la app.
- Las correcciones manuales de la clase de un capítulo no van en las copias de seguridad. *(Resuelto en
  la v1.0.80: ver abajo.)*
- La cobertura guardada de cada fuente se actualiza al volver a comprobarla (no se recalcula sola).
- La agrupación es más estricta: puede haber más tarjetas separadas de la misma obra cuando no hay un
  dato que lo confirme.
- El recuento de capítulos nuevos (y la etiqueta) usa los números de la historia tal cual: un capítulo
  partido en .1 y .2 publicado el mismo día cuenta como dos. *(Resuelto en la v1.0.80.)*
- Una fuente que da solo la fecha (sin hora) no se usa como fecha de publicación de «Nuevo»: vale la
  primera detección.
- Los avisos siguen mirando solo la fuente activa (§12).
- Obras +18 de fuentes que solo ponen «Adulto» y violencia, y que MangaDex no conoce, quedan «sin
  clasificar»: se ven con el +18 apagado en el modo equilibrado (no en el estricto).

## Pendiente de comprobación en el móvil

1. Pasar de capítulo varias veces seguidas: sin la lentitud creciente; las mediciones del diagnóstico.
2. «I Killed the Main Player»: 140.1/140.2 y la fuente recomendada.
3. Una novela nunca recomendada ni propuesta por MyAnimeList.
4. Página que no carga → «Buscar alternativa».
5. «Nuevo»: sigue tras abrir la ficha, leer, cerrar la app y reiniciar; desaparece a medianoche.
6. Explorar → Biblioteca muy rápido: no se abre la obra de Explorar.
7. Berserk y Vagabond con el +18 apagado; los tres modos; el selector alineado.
8. El icono nuevo en el lanzador (y el temático en Android 13+).

---

# Revisión de la v1.0.74 y cierre funcional de la etapa C (v1.0.80)

Revisión del asesor de la v1.0.74 (nota 8,7/10) más el informe del usuario en su móvil. Autoriza **una
sola actualización** en este orden: novelas (P0), avisos (P1), MyAnimeList como referencia de
metadatos (P1), +18 sexual frente a madurez (P1), selector compacto (P2), precarga, alternativa
ampliable, «Nuevo» y copias, conservando todo lo aprobado. El nombre («Shiori») y el icono no cambian.
El documento maestro no se empieza. **Nada de esta entrega está verificado todavía en el móvil.**

## Estado de cada punto

| Punto | Causa encontrada | Corrección | Commit | Pruebas | Nivel |
|---|---|---|---|---|---|
| P0 Novelas («I Killed the Main Player», capítulo 142 de novela) | Una fuente **vinculada** heredaba el formato y el número de MyAnimeList de la obra: con eso se daba por confirmada aunque fuera la novela. Los capítulos de novela marcados en el título contaban como de la historia | Cada fuente se juzga **por sus propios datos** (`ref_meta`: su título, sus etiquetas, su país de MangaDex, su número de MyAnimeList y el tipo de esa entrada) o por lo que diga el usuario («Sí es» / «No es» / «Deshacer»). Sin datos propios queda pendiente de confirmar, salvo la fuente que se está leyendo. Nuevo tipo de entrada **Capítulo de novela (texto)**, que no cuenta: catálogo solo de texto → incompatible; mixto → pendiente. Muchos más capítulos que la fuente activa (más de un 25 % + 5) → pendiente. Lo mismo en alternativas, búsqueda ampliada, agrupación de Explorar y MyAnimeList | `a007914` | `NovelRefsTest` (6), `NovelRefsRepoTest` (2), `ProviderEligibilityTest`, `C2ScreensTest`, `ChapterCoverageTest` | Probado (simulado) |
| P1 Avisos («Lector Omnisciente», «Cómo criar villanos») | Solo la revisión periódica avisaba. Si los capítulos nuevos los encontraba antes otra vía (actualizar la Biblioteca a mano, Inicio, Calendario o abrir la ficha), quedaban como ya conocidos y la revisión periódica no veía nada nuevo: no llegaba ningún aviso. Además, todos los avisos usaban el mismo número y uno nuevo tapaba al anterior | Registro único y persistente (`publication_events`): toda vía que detecta capítulos los apunta (pendiente, avisado, visto, no avisado), uno por obra y capítulo de la historia (otra fuente, traducción o partes no repiten). Un aviso por obra con su propio número, agrupados bajo un resumen. Lo pendiente se avisa al abrir la app y al empezar la revisión periódica (cada 6 h). Abrir la ficha lo marca como visto y quita su aviso. Con los avisos desactivados o sin permiso se marca «no avisado» (no salen de golpe después) | `886dfed` | `PublicationsTest` (7), `NewLabelTest` (5), `ChapterKindsRepoTest` | Probado (simulado) |
| P1 MyAnimeList como referencia | MyAnimeList solo se usaba para el seguimiento | Metadatos por número de MyAnimeList conocido (tipo, títulos, autores, géneros, `nsfw`, capítulos, estado), con la cuenta o sin ella (Client ID), guardados 30 días (`mal_meta`), dos a la vez, una sola petición aunque la pidan varias tarjetas y pausa de 10 min si falla. En la ficha, «Datos de MyAnimeList (consultados el …)»; su tipo da el formato de la obra | `44f1d85` | `MalMetaTest` (5) | Probado (simulado). **Datos reales de Berserk y Vagabond: pendiente** |
| P1 +18 sexual frente a madurez (Berserk, Vagabond) | Etiquetas genéricas («Adulto», «Maduro», «Seinen», «Gore») y la clasificación «erótica» de MangaDex se tomaban como sexuales | +18 solo por lo **sexual**: MyAnimeList (géneros Hentai o Erotica, o `nsfw` «black») manda sobre MangaDex y sobre las etiquetas genéricas; las etiquetas explícitas de la propia fuente (hentai, porno, smut…), siempre. Se distinguen sexual explícito, erótica fiable, sugerente, violencia, madurez y demografía: «Adulto» con ecchi o desnudos, o seinen violento, queda sin clasificar. Revisión de una sola vez de las +18 sin etiqueta explícita | `44f1d85` | `AdultV062Test`, `AdultRevisionTest`, `AdultFilterTest`, `ExtMeta*` | Probado (simulado). **Berserk y Vagabond en el móvil: pendiente** |
| P2 Selector +18 compacto | Petición del usuario | En la fila solo el icono y «+18» (Excluir: prohibido; Todos: doble marca; Solo +18: embudo), con los mismos colores, alineación y comportamiento. Los nombres y descripciones siguen en el menú y en la accesibilidad («Filtro +18: …») | `658860e` | `AdultV062Test.selectorIsAlignedWithTheOtherFilters`, `Explore*` | Probado (simulado) |
| Precarga en sesiones largas | Las listas de páginas e imágenes precargadas se recordaban para siempre: crecían con cada capítulo leído. Una imagen dada por precargada podía haber salido ya de la caché. Con «solo Wi-Fi», la red se miraba solo al preparar la lista | `PrefetchMemory`: solo se recuerda lo de los capítulos de la ventana actual; lo ya pedido se salta solo si **sigue en la caché** de disco (si no, se vuelve a pedir); con «solo Wi-Fi» se mira la red **antes de cada imagen** y se para si se pierde el Wi-Fi. Con «solo Wi-Fi» apagado se precarga también con datos móviles (como pidió el usuario). Las páginas del capítulo actual siguen teniendo prioridad. Límite de la caché sin cambios | `658860e` | `ReaderPrefetchTest` (8) | Probado (simulado). **Medida en el móvil: pendiente** |
| Alternativa desde una página | La búsqueda ampliada tiene límites (12 fuentes, 2 títulos, 4 candidatas) y si no encontraba nada no decía cuánto había revisado | Los límites rápidos se mantienen. Sin resultados dice cuántas fuentes (de cuántas) y candidatas revisó, y que eso **no** quiere decir que ninguna otra fuente lo tenga. Botón **«Ampliar búsqueda»** (40 fuentes, 4 títulos, 10 candidatas), solo si lo pide el usuario. Las fuentes vinculadas pasan las mismas comprobaciones que el comparador | `658860e` (y `a007914`) | `PageAlternativeScreensTest` (+2), `ReaderRestoreTest` | Probado (simulado) |
| «Nuevo» y copias | Las partes de un capítulo partido contaban dos veces; las correcciones del usuario no iban en las copias | «Nuevo» hasta medianoche, contando por capítulo de la historia (las partes .1/.2 cuentan una vez). Las copias llevan los tipos de capítulo corregidos (`chapterKinds`) y el «Sí es» / «No es» de cada fuente (`sourceVerdicts`): al restaurar se añaden los que faltan (los del móvil mandan). Copias de antes, sin esos campos, se restauran igual; el número de formato no cambia | `886dfed`, `658860e` | `NewLabelTest`, `BackupTest.chapterAndSourceCorrectionsTravelInTheBackup` | Probado (simulado) |
| Lint | `MissingPermission` en el resumen de avisos (`runCatching` no lo reconoce Lint) | `try`/`catch (SecurityException)` y sin resumen si no se avisó de nada | (este commit) | Lint | Probado automáticamente |

Se conserva lo aprobado: R8, ABI, modo seguro, progreso sin conexión, separación de cuentas de
MyAnimeList, copias de seguridad y la limitación documentada de QuickJS.

## Pruebas y Lint de esta entrega

- Pruebas unitarias y de pantalla (JVM con Robolectric): **383 pruebas, 0 fallos, 1 omitida** (en la
  v1.0.74: 357). Fallos encontrados por el camino, corregidos: `ProviderEligibilityTest` y dos de
  `AdultV062Test` esperaban el comportamiento que esta revisión cambia (fuente vinculada confirmada sin
  datos propios; «Adulto» con ecchi como +18): se actualizaron a la regla nueva.
- Android Lint (debug): **0 errores, 33 advertencias** (las mismas que en la v1.0.74). Un error nuevo
  (`MissingPermission`) apareció y se corrigió antes de publicar.

### Sesión larga simulada (no es una medida del móvil)

`ReaderPrefetchTest.longSessionMemoryStaysWithinTheWindow`: 300 capítulos de 40 páginas leídos
seguidos, sin red ni imágenes reales. Las peticiones son las mismas con y sin precarga (solo cambia
cuándo se hacen); lo recordado ya no crece:

| Precarga | Listas pedidas | Imágenes pedidas | Capítulos ya preparados al abrirlos | Máximo recordado | Sin acotar (antes) |
|---|---|---|---|---|---|
| 0 | 300 | 12 000 | 0 | 0 listas, 0 imágenes | 0 |
| 1 | 300 | 12 000 | 299 | 1 lista, 40 imágenes | 11 960 imágenes |
| 2 | 300 | 12 000 | 299 | 2 listas, 80 imágenes | 11 960 imágenes |
| 3 | 300 | 12 000 | 299 | 3 listas, 120 imágenes | 11 960 imágenes |

Los tiempos, la memoria y el consumo reales **solo se pueden medir en el móvil** («Diagnóstico» del
lector).

## Migración de base de datos v15 → v16

Solo añade: tablas `ref_meta` (lo propio de cada fuente y el veredicto del usuario), `mal_meta`
(metadatos de MyAnimeList, caché de 30 días) y `publication_events` (registro de avisos, con dos
índices), y la columna `ext_meta.malRated INTEGER NOT NULL DEFAULT 0`. No borra ni cambia datos. Antes
de actualizar se guarda la copia protegida exacta, como siempre. Probada en `LibraryTest` (v3 → v16) e
`IdentityTest` (v8 → v16). Revisión de una sola vez (clave `adult_signals_mal_v1074`): las +18 de
`ext_meta` sin etiqueta explícita se vuelven a comprobar; no toca la biblioteca ni el progreso.

## Limitaciones conocidas de esta entrega

- **Sustituir una sola página** por la de otra fuente sigue siendo experimental y **no** se hace: se
  abre el capítulo entero en la otra fuente.
- Un capítulo de novela sin ninguna marca en su título («Capítulo 142» a secas) no se puede distinguir
  por los datos de la fuente: la fuente queda pendiente si tiene muchos más capítulos que la activa, y
  se puede marcar a mano (tipo de capítulo o «No es esta obra»).
- Las fuentes vinculadas antes de esta versión sin datos propios guardados se ven «pendientes de
  confirmar» hasta que se consulta su ficha (se hace sola al abrir la ficha de la obra) o el usuario
  las confirma.
- Los avisos siguen mirando solo la fuente activa de cada obra (§12 de la auditoría anterior).
- Los metadatos de MyAnimeList sin cuenta necesitan el Client ID de la compilación; esa vía no se ha
  probado con el servicio real (las pruebas usan datos supuestos).
- «Ampliar búsqueda» también tiene límites (40 fuentes, 4 títulos, 10 candidatas).
- El tamaño de la caché de imágenes se aplica al reiniciar la app.

## Pendiente de comprobación en el móvil

1. «I Killed the Main Player»: la novela (capítulo 142 de texto) no se recomienda ni se propone; «No
   es» / «Sí es» / «Deshacer» en «Fuentes de esta obra».
2. Avisos de «Lector Omnisciente» y «Cómo criar villanos» (también tras actualizar a mano o abrir
   Inicio); un aviso por obra; desaparece al abrir su ficha.
3. Berserk y Vagabond con el +18 apagado; «Datos de MyAnimeList» en su ficha.
4. El selector +18 compacto en Explorar (icono y «+18», colores y menú).
5. Sesión larga de lectura con y sin precarga; perder el Wi-Fi con «solo Wi-Fi» activado.
6. Página que no carga → «Buscar alternativa» → «Ampliar búsqueda».
7. Copia de seguridad con tipos de capítulo corregidos y fuentes confirmadas, restaurada.

## Resultado de la revisión de la v1.0.80

Revisión externa incremental (parche desde la v1.0.74, APK, documentación e informes; sin recompilar
ni ejecutar el APK por su cuenta): SHA-256 del APK coincidente, commit `ce98624`, Room v16, 382 pruebas
(383 con `ScreenshotTour`), 0 fallos, Lint 0 errores y 33 advertencias. Valoración: 8,8/10. **Etapa C
aprobada funcionalmente.** Lo verificado en el móvil y las comprobaciones que siguen pendientes están en
`docs/hoja-de-ruta.md`; las limitaciones de arriba se mantienen (clasificación, recuperación de una
sola página, avisos solo de la fuente activa, QuickJS y aislamiento de extensiones).
