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
- Correcciones manuales de la clase de un capítulo: en las preferencias de la app (no van en las copias
  de seguridad).
- Lo nuevo de la cobertura (partidos incompletos, otros idiomas, numeración por tomo) va dentro de un
  campo de texto que ya existía.

## Limitaciones conocidas de esta entrega

- La alternativa de página abre **el capítulo entero** en otra fuente; no se sustituye una sola página.
- El tamaño de la caché de imágenes se aplica al **reiniciar** la app.
- Las correcciones manuales de la clase de un capítulo no van en las copias de seguridad.
- La cobertura guardada de cada fuente se actualiza al volver a comprobarla (no se recalcula sola).
- La agrupación es más estricta: puede haber más tarjetas separadas de la misma obra cuando no hay un
  dato que lo confirme.
- El recuento de capítulos nuevos (y la etiqueta) usa los números de la historia tal cual: un capítulo
  partido en .1 y .2 publicado el mismo día cuenta como dos.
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
