# Auditoría técnica de Shiori v1.0.37: hallazgos y seguimiento

Documento de referencia permanente. La auditoría externa revisó la v1.0.37 (commit 1bef58e). Este
archivo recoge el diagnóstico sobre la v1.0.39 y el estado de cada hallazgo hasta cerrarlo. La
segunda auditoría (v1.0.51) y la etapa A de estabilidad están en `docs/auditoria-v1.0.51.md`; lo que
quedó para las etapas B y C, en `docs/hoja-de-ruta.md`.

## Niveles de verificación

- **Implementado:** el cambio está en el código y compila.
- **Probado automáticamente:** pruebas de lógica pura (sin red ni base de datos): reglas, textos,
  cálculos.
- **Probado (simulado):** pasan pruebas automáticas con base de datos en memoria, fuentes falsas,
  servidores simulados o cifrado simulado (Robolectric). No demuestra que funcione con proveedores
  reales ni en un móvil.
- **Verificado en dispositivo:** comprobado en un móvil Android real y, si aplica, con proveedores
  reales (MyAnimeList, MangaDex, extensiones). Lo confirma el usuario.
- **Pendiente de comprobación:** falta verificarlo en el móvil (se dice qué falta).

Ninguna corrección se da por cerrada solo con pruebas simuladas. Que algo «siga funcionando» en el
móvil demuestra continuidad funcional, no el detalle interno (por ejemplo, cómo se guarda un dato):
eso se anota aparte y solo cuenta como verificado si se comprobó ese detalle.

## Estado de los hallazgos

| # | Hallazgo | Estado | Versión | Archivos | Pruebas |
|---|---|---|---|---|---|
| 5.1 | La copia completa no incluye `mal_links` | **Verificado en dispositivo** (restauración sobre la instalación existente: 73 vínculos). **No probado en instalación limpia** | v1.0.41 | `data/backup/BackupManager.kt`, `data/mal/MyAnimeList.kt` | `BackupTest.restoresLocalProgressAndMalTracking`, `restoresOldFormatWithoutMalLinks`, `malLinkMergeNeverLosesProgress` |
| 5.2 | Compatibilidad con copias anteriores | Probado (simulado) | v1.0.41 | `data/backup/BackupManager.kt` | `BackupTest.restoresOldFormatWithoutMalLinks`, `rejectsOtherFiles` |
| 5.3 | Tokens de MyAnimeList sin cifrar | Implementado y probado (simulado). **Verificado en dispositivo** con la v1.0.45: «Revisar vínculos» → «Sesión en este móvil» dice «cifrada con una clave de Android Keystore (AES-256-GCM). No hay llaves sin cifrar». **Limitación**: es la comprobación que hace la propia app; nadie ha abierto el archivo desde fuera | v1.0.41 | `data/mal/TokenCipher.kt`, `data/mal/MyAnimeList.kt` | `MalTokensTest` (3) |
| 5.4 | Tokens fuera de las copias | Probado (simulado); en el móvil no se abrió el archivo | v1.0.41 | `res/xml/*_rules.xml` (ya estaba), `BackupManager.kt` | `BackupTest.restoresLocalProgressAndMalTracking` (la copia no contiene las llaves) |
| 5.5 | Desconectar MyAnimeList borraba todos los vínculos (hallado en este diagnóstico) | Probado (simulado) | v1.0.41 | `data/mal/MalSync.kt`, `data/mal/MyAnimeList.kt` | `MalSyncTest.disconnectKeepsTracking` |
| 5.6 | Copias automáticas en la carpeta elegida (SAF) | **Verificado en dispositivo** (copias del 7-12 y de la 1:24 en «Copia Shiori») | — | — | — |
| E1 | Obras de fuentes con «Manga» en el nombre (MangasIn…) marcadas como manga: Mago Infinito se leía de derecha a izquierda (hallado al probar la v1.0.41) | **Verificado en dispositivo** (v1.0.45): Mago Infinito se lee en vertical en automático; mangas y manhwas con su tipo correcto | v1.0.43 | `data/extensions/ExtensionCatalog.kt`, `data/extensions/ExtMeta.kt`, `data/local/Database.kt`, `data/MangaRepository.kt`, `data/mal/MalSync.kt`, `MangaApp.kt` | `MalSyncTest.fixesKindGuessedFromTheSourceName`, `ThemeAndDownloadsTest.sourceNamesGiveTheKind` |
| 5.7 | Mezcla de cuentas de MyAnimeList: los vínculos no sabían de qué cuenta eran; al conectar otra cuenta se le enviaba el seguimiento de la anterior (hallado en la revisión del bloque 1) | Implementado y probado (simulado). En el móvil (v1.0.45): 74 vínculos de esta cuenta, 0 de otra, 0 sin cuenta; sincroniza bien. **Separación con una segunda cuenta real sin probar** (no hay otra cuenta) | v1.0.45 | `data/mal/MyAnimeList.kt`, `data/mal/MalSync.kt`, `data/backup/BackupManager.kt`, `data/local/Database.kt` (v8), `MangaApp.kt`, `ui/settings/SettingsScreen.kt` | `MalSyncTest.oldSessionAdoptsItsLinks`, `anotherAccountDoesNotGetTheOldTracking`, `importDoesNotDuplicateOtherAccountWorks`, `BackupTest.malLinkMergeKeepsAccountsApart`, `LibraryTest.migratesFromVersion3` (3 → 8) |
| 5.8 | 45 obras restauradas frente a 73 vínculos con MyAnimeList | **Verificado en dispositivo** (v1.0.45): 74 vínculos, 45 de obras de la biblioteca (21 «Sin fuente»), 29 de obras quitadas, 0 no encontrados, 0 sin buscar. Coincide con la explicación | v1.0.45 | `data/mal/MalSync.kt` (`review`), `ui/settings/SettingsScreen.kt` | `MalSyncTest.reviewExplainsTheLinks` |
| 2 | Identidad propia de las obras (base de datos v9) | Probado (simulado). **Verificado en dispositivo** (v1.0.47, continuidad funcional; v1.0.49: al cambiar de proveedor en El Mago Infinito se conservan progreso, estado y seguimiento). **Pendiente de comprobación**: comparar el identificador interno (no el número de MyAnimeList 154692, que fue lo que se apuntó) antes y después de cambiar de fuente; desde la v1.0.51 está en «Información técnica» con botón para copiarlo | v1.0.47, v1.0.49, v1.0.51 | ver «Informe del bloque 2» y «Comprobaciones del bloque 2» | `IdentityTest` (6), `MalSyncTest` (identidad y cambio de fuente), `BackupTest` (formatos 1, 2 y 3), `LibraryTest.migratesFromVersion3` |
| UI1 | Botones del aviso de actualización desalineados (visto en la v1.0.45 y en la v1.0.47, que dibujaba el código de la versión instalada) | Rediseñado según la especificación: tres botones en columna, mismo ancho, texto a la izquierda, «Actualizar ahora» principal; no se mueven al descargar. Probado (simulado, con capturas a 320 dp y letra grande). Pendiente en dispositivo (se verá al pasar de la v1.0.49 a la siguiente) | v1.0.49 | `ui/update/UpdateDialog.kt` | `UpdateDialogLayoutTest` (2) |
| R1 | Copias automáticas acumuladas (varias del mismo día) | Implementado y probado (simulado): frecuencia diaria/semanal/mensual/apagada, se conservan 3/7/14/30 automáticas, manuales y previas a migración aparte. **Verificado en dispositivo** (v1.0.49): las opciones se guardan (el usuario eligió diaria y 3). **Pendiente de comprobación**: que tras la siguiente copia automática queden solo 3 automáticas | v1.0.49 | ver «Copias de seguridad: retención» | `BackupTest.keepsOnlyTheNewestAutomaticBackups`, `backupFrequencyPeriods` |
| 1, 3 | Independencia de MangaDex y MyAnimeList | Implementado y probado (simulado). **Verificado en dispositivo** (v1.0.49): extensiones como proveedor prioritario, filtros de Explorar con obras de extensiones, «Traducción incompleta» en las fichas, «Buscar fuente» encontró obras antes sin proveedor. Ver C1–C4 para lo que falló | v1.0.49 | ver «Informe del bloque 3» | ver «Informe del bloque 3» |
| 4 | +18 en tres estados y botón recordado | Implementado y probado (simulado). **Verificado en dispositivo** (v1.0.49): el botón se recuerda al cerrar y abrir. Siguen saliendo obras aparentemente adultas con el botón apagado: v1.0.51 cuenta también las etiquetas «Adulto», «+18», «Erótico» y «Contenido sexual» de la propia fuente (ver +18). **Pendiente de comprobación** · **En el móvil con la v1.0.51 (≈205 extensiones):** siguen saliendo obras +18 con el botón apagado (extensiones sin la marca de adultos en su repositorio y obras sin etiquetas). Pasa a la etapa B6 | v1.0.49, v1.0.51 | ver «Informe del bloque 3» | `Block3Test`, `BackupTest.adultButtonIsRemembered`, `MalSyncTest.remembersExtensionChecks` |
| UI2 | Filtros de la biblioteca: el orden quedaba fuera de la pantalla | Dos filas sin desplazamiento lateral. Probado (simulado, capturas a 320 dp y letra grande). **Verificado en dispositivo y aprobado** (v1.0.49) | v1.0.49 | `ui/library/LibraryScreen.kt` | `LibraryFiltersLayoutTest` (2) |
| C1 | «I Killed the Main Player»: Shiori dice que la fuente llega al 9; Tatakai ve unos 141 en Mangas.in | Investigado: la fuente activa en Shiori es **MangaDex**, que solo tiene 8 capítulos en español (hasta el 9; 58 en otros idiomas). El 9 es correcto para esa fuente. El fallo es que no se encontró la versión de Mangas.in (ver C2). Corregido además: decimales de las extensiones (12.1 salía 12.100000381…), números de tomo/temporada o del título tomados como número de capítulo. Nuevo «Diagnóstico de capítulos» para comparar fuente y Shiori. **Pendiente de comprobación**: el diagnóstico en el móvil (sin él no se sabe qué devuelve Mangas.in) · **Diagnóstico del móvil (v1.0.51):** la fuente activa ya no es MangaDex sino Mangas.in (ext. 1.6.6): 142 entradas numeradas 1–141; las últimas son «Capítulo 141: Reseña» y «Capítulo 140.1: Aviso», así que la historia llega al 140. El diagnóstico mostró «Fuente activa: ?» (fallo de `DetailViewModel.diagnose`). Abierto: pasa a las etapas C1 (avisos y reseñas no son capítulos) y C5 (diagnóstico y «?») | v1.0.51 | `data/extensions/ExtensionCatalog.kt`, `data/works/SourceDiagnostics.kt`, `ui/detail/TechnicalInfo.kt` | `ChapterSourcesTest` (6) |
| C2 | «Buscar en otras fuentes» no encuentra obras que sí están en una extensión instalada | Causas en el código: buscaba solo el texto escrito, una vez; las fuentes que fallaban o tardaban más de 12 s se daban por «sin resultados» sin avisar; las variantes sin apóstrofo nunca se probaban. Ahora prueba los títulos conocidos de la obra (fuente, alternativos, alias, MyAnimeList) y una versión sin signos, y dice qué fuentes no respondieron. **Pendiente de comprobación** · **En el móvil (v1.0.51):** mejora (The Horizon y Legend of the Northern Blade aparecen buscando desde la obra), pero la búsqueda masiva no las encuentra, Land of the Lustrous solo tras instalar otra extensión, Latna Saga tiene otro nombre en cada fuente, hubo un tiempo agotado de 12 s y The Novel's Extra encontró el remake. Abierto: etapa C4 | v1.0.51 | `ui/detail/DetailViewModel.kt`, `ui/detail/OtherSources.kt`, `data/works/WorkStatus.kt` | `ChapterSourcesTest.searchTriesTitlesWithoutSigns` |
| C3 | Vincular con MyAnimeList: títulos alternativos sin depender de MangaDex | Además de MangaDex, se buscan los títulos que da la fuente de la obra y los guardados. «Blinker Genio de la Academia Mágica» no está en MyAnimeList ni en MangaDex: se resuelve buscando «Blinker» y guardando el alias. **Pendiente de comprobación** · **En el móvil (v1.0.51):** buscar en MyAnimeList por el título en español sigue sin funcionar. Abierto: etapa C4 | v1.0.51 | `data/mal/MalSync.kt`, `ui/detail/DetailViewModel.kt` | `MalSyncTest.usesTheSourceTitlesWithoutMangaDex`, `findsSpanishTitlesThroughMangaDex` |
| C4 | «86» se tomaba como número de MyAnimeList | Tres modalidades: Título (por defecto), Número y Enlace. Por título, «86» es un título; los enlaces y «id:154692» se reconocen solos. **Limitación**: MyAnimeList no busca textos de menos de 3 letras, así que «86» se encuentra por MangaDex o escribiendo el título completo. **Pendiente de comprobación** · **Verificado en dispositivo** (v1.0.51): «86» funciona | v1.0.51 | `data/mal/MalSync.kt`, `ui/detail/MalLink.kt` | `MalSyncTest.numericTitlesAreSearchedAsTitles`, `findsByMalNumberOrLink` |
| C5 | Restaurar decía «restauradas 45 obras…» y luego «No había nada que restaurar..» | Ahora distingue, por tipo: en la copia, nuevas, actualizadas y ya al día; nunca dos puntos. **Pendiente de comprobación** · **Verificado en dispositivo** (v1.0.51): el mensaje nuevo se entiende. Aparte: una copia protegida no se pudo restaurar (etapa C6) | v1.0.51 | `data/backup/BackupManager.kt`, `data/extensions/ExtensionManager.kt` | `BackupTest.restoresNewFormatOntoExistingWorks`, `restoreMessageHasSinglePeriods` |
| C6 | Tipos de copia poco visibles; no se podía abrir la carpeta | Cada copia con icono y color de su tipo (automática, manual, protegida previa a una migración, guardada en archivo, antigua o sin clasificar) y si se borra sola. «Abrir la carpeta» con el gestor de archivos (si lo permite; solo la carpeta elegida). **Pendiente de comprobación** · **Verificado en dispositivo** (v1.0.51): tipos visibles y «Abrir la carpeta» funciona. Abierto: al borrar archivos desde el gestor la lista no se refresca (etapa C6) | v1.0.51 | `ui/settings/SettingsScreen.kt`, `data/backup/BackupPolicy.kt` | `BackupTest.keepsOnlyTheNewestAutomaticBackups` (también: un archivo ajeno no se toca) |
| N1 | Notificaciones: no duplicar entre fuentes | Revisado y con prueba nueva: un aviso por obra de Shiori y por novedad; el mismo capítulo en dos traducciones avisa una vez; cambiar de fuente no avisa de los capítulos de la nueva; un aviso no impide los siguientes. Sin cambios en el código. **Pendiente de comprobación** en la v1.0.49/51 (no ha salido ningún capítulo nuevo) · Sigue pendiente; los avisos no deben contar comunicados (etapa C7) | v1.0.51 | `data/MangaRepository.kt` (`checkUpdates`) | `NotificationsTest` |

| E2 | Cierre de la app con la extensión MangaMillion (v1.0.51): R8 había sellado métodos de las bibliotecas compartidas | Etapa A de la segunda auditoría: reglas de R8, comprobación del ABI, contención, estado por extensión y modo seguro. Probado (simulado), comprobación del ABI correcta y sonda OK en emulador. **Verificado en dispositivo** (v1.0.54): sonda OK y buscar «86» con MangaMillion y Comiwa ya no cierra la app | v1.0.54 | ver `docs/auditoria-v1.0.51.md` | `ExtensionStabilityTest` (31), sonda en emulador (CI) |

Bloque 1 aprobado por el usuario tras probar la v1.0.45. Limitaciones que siguen anotadas: la
comprobación del cifrado es la que hace la propia app; la restauración se probó sobre la instalación
existente, no en una limpia; la separación de cuentas no se ha probado con una segunda cuenta real.

Decisiones del usuario (8-12-2026):
- +18: tres estados (no adulto, adulto, desconocido). Se ocultan solo las obras que una fuente fiable
  (clasificación de MangaDex o de MyAnimeList) marca como contenido sexual explícito. Géneros como
  ecchi, romance, violencia, gore o psicológico no bastan. Las desconocidas se ven con su portada.
- El botón «+18» viene apagado al instalar, pero recuerda la última elección y va en las copias.
- Entrega por bloques. No se empieza el siguiente sin la confirmación del usuario.

---

# Diagnóstico inicial (sobre la v1.0.39)

Revisado sobre el código de `main` (commit 9029d9d, v1.0.39). Para cada hallazgo se indica si sigue
presente, qué hay exactamente en el código y qué se propone. Las tareas del final están ordenadas
para proteger primero los datos.

## 1. Independencia de MangaDex

| Lugar | Estado en v1.0.39 | Detalle |
|---|---|---|
| `MangaRepository.homeFeed()` | **Sigue** | Destacados, Novedades, Tendencia y Top 10 salen solo de MangaDex (`getRecentChapters`, `getMangaBatch`). |
| `MangaRepository.discover()` | **Sigue** | Las 4 filas de Descubrimiento usan la búsqueda, las valoraciones y los seguidores de MangaDex. Las extensiones no tienen esos datos. |
| `ExploreViewModel.fetch()` + `hasMangaDexFilters` | **Sigue (fallo real)** | En «Todas las fuentes» **sin búsqueda**, elegir tipo, estado o un género hace que solo se consulte MangaDex: las extensiones desaparecen sin aviso. **Con búsqueda**, MangaDex recibe los filtros y las extensiones no (solo el tipo se filtra después, y solo si se conoce el país): el resultado mezcla obras filtradas y sin filtrar. |
| `ExploreViewModel.takeGenreRequest()` | **Sigue** | Tocar un género en Inicio cambia Explorar a «MangaDex» a la fuerza. |
| `MalSync.locate()` | **Sigue** | Para las obras «Sin fuente», MangaDex se prueba siempre primero y gana si tiene capítulos, aunque el usuario prefiera otra fuente. |
| `MalSync.findSourcesFor()` | **Sigue** | Solo se vuelven a revisar las obras de MangaDex sin capítulos; una obra de extensión que se quedó sin capítulos nunca se revisa. |
| `MalSync.mangaDexMatch()` / `resolve()` | Parcial | MangaDex se usa para conseguir títulos en español y el número de MyAnimeList. **No es obligatorio**: si falla, se sigue con los títulos de MyAnimeList. |
| Prioridad de proveedores | **No existe** | Las extensiones se ordenan por uso en la biblioteca; MangaDex va aparte y delante. No hay prioridad global ni por obra. |
| Capacidades de cada proveedor | **No existen** | Explorar decide qué filtros enseñar con `isExtSource`, no preguntando a la fuente qué admite. |

## 2. Identidad de las obras

- **Sigue.** El identificador de cada obra *es* el de su proveedor: el UUID de MangaDex,
  `ext:<fuente>:<url>` o `mal:<número>`. Ese mismo texto es la clave en: `library`,
  `chapter_progress.mangaId`, `history.mangaId`, `chapter_reads.mangaId`, `downloads.mangaId` (y la
  carpeta de cada descarga), `mal_links`, `readability`, `ext_meta` y el modo de lectura de cada obra
  (ajuste `reader_mode_<id>`).
- `moveToSource()` crea **otra obra** con el id nuevo, copia el estado y borra la vieja. Se pierde
  el vínculo con su historial, sus estadísticas y sus descargas, que siguen con el id antiguo; el
  modo de lectura de esa obra también se pierde.
- **Marcado de capítulos al cambiar de fuente:** toma el capítulo más alto leído y marca **todos**
  los anteriores de la fuente nueva (`0..máximo`). Si se leyeron el 1 y el 50, quedan marcados del
  1 al 50. No distingue equivalencias seguras (mismo número) de aproximadas.
- Una obra no puede tener a la vez varias fuentes de lectura ni varios servicios de seguimiento.

## 3. MyAnimeList

| Punto | Estado |
|---|---|
| Importación completa con «Sin fuente» | Correcta (se conserva). |
| MangaDex como requisito | No lo es para importar ni para conservar; sí es el primer proveedor probado (ver 1). |
| Cobertura del progreso | **Falta.** `plausible()` solo descarta fuentes con *demasiados* capítulos. Una fuente con los capítulos 1–20 se acepta aunque vayas por el 80. |
| Estados del resultado | **Faltan.** Solo hay «encontrada» o «sin fuente». No se distingue: no encontrada, encontrada sin capítulos, traducción incompleta, capítulos posteriores a tu progreso, fuente que falló y coincidencia dudosa. |
| Confirmación manual | Existe «Buscar en otras fuentes» en la ficha. **Falta** proponer las coincidencias dudosas para confirmarlas. |
| Caché de búsquedas fallidas | **Falta** para la búsqueda de fuentes: cada «Buscar fuente» repite todas las consultas. Solo la vinculación con MyAnimeList espera 7 días. |
| Títulos alternativos | Se usan al buscar, pero **no se guardan**. |
| No reducir el progreso de MyAnimeList | Correcto: siempre se envía el mayor de los dos. |
| `applyProgress()` | Marca del capítulo `appliedRead+1` al leído según MyAnimeList: es lo que significa «N capítulos leídos». Al cambiar de fuente se pone `appliedRead = 0` y se vuelve a marcar todo (ver 2). |

## 4. Filtro +18

- **`AdultFilter` ya no existe** (quitado en la v1.0.39 a petición tuya: clasificaba mal obras como
  *Koi to Uso* o *Berserk*). Hoy el +18 se aplica a MangaDex, por su clasificación, y a las
  extensiones marcadas +18 enteras. Las obras sueltas de las demás extensiones no se filtran.
- `ExtMeta.adult` es sí/no: no hay estado «desconocido».
- El botón «+18» **no se guarda** a propósito: vuelve a estar apagado al abrir la app. Así se hizo
  en la v1.0.29 cuando pediste que viniera «desactivado por defecto». La auditoría dice lo
  contrario («conservarlo tras reiniciar, como se pidió originalmente»).
- Los destacados de Inicio son solo para todo público: correcto.

## 5. Copias de seguridad

- **Sigue:** `ShioriBackup` no incluye `mal_links`. Al restaurar en otro móvil se pierden el
  vínculo con MyAnimeList, la valoración, los capítulos leídos según MyAnimeList, lo ya aplicado y
  el último estado sincronizado. Las obras «Sin fuente» se recuperan (su número va en el id), pero
  sin su progreso de MyAnimeList.
- No se pierden los ajustes ni los modos de lectura por obra: van en `settings`.
- Las copias automáticas en la carpeta elegida (SAF, permiso permanente): correcto.
- **Tokens de MyAnimeList:** se guardan **sin cifrar** en `mal_auth.xml`. Están fuera de las copias
  de Android y de las de Shiori, pero no se protegen con Android Keystore.

## Tareas, en orden

1. **Copias de seguridad completas.** Incluir `mal_links` (formato 2, compatible con copias
   antiguas). Hacer una copia automática antes de cualquier migración de la base de datos. Pruebas
   de restauración.
2. **Tokens cifrados con Android Keystore.** Pasar los tokens actuales y borrar los que están sin
   cifrar. Nunca entran en copias.
3. **Identidad propia de cada obra** (base de datos v9; la v8 se usó para la cuenta de los vínculos, ver 5.7):
   - Tabla `works` con un id permanente de Shiori, y tabla `work_refs` con las fuentes de lectura y
     los servicios de seguimiento de cada obra (prioridad por obra).
   - Migración con copia previa que conserve biblioteca, estados, progreso, historial,
     estadísticas, descargas, MyAnimeList y modos de lectura.
   - Cambiar de fuente cambia solo la referencia. Capítulos: mismo número = equivalencia
     confirmada; lo demás queda como progreso aproximado («leído hasta el N») sin marcar capítulos
     sueltos.
   - Sin fusiones automáticas cuando hay dudas.
4. **Búsqueda de fuentes para MyAnimeList:**
   - Prioridad de proveedores, sin MangaDex obligatorio.
   - Cobertura respecto a tu progreso.
   - Los seis resultados posibles, visibles.
   - Coincidencias dudosas para confirmar a mano.
   - Títulos alternativos guardados y caché de búsquedas fallidas.
5. **Explorar con capacidades por fuente:**
   - En «Todas las fuentes», los filtros se aplican a todas: en origen si la fuente los admite, o
     localmente si hay datos.
   - Aviso claro de qué fuentes no se pudieron filtrar.
   - El género de Inicio ya no obliga a usar MangaDex.
   - Prioridad global de proveedores en Ajustes.
6. **Inicio:** las filas que solo MangaDex puede dar (valoraciones, seguidores) se marcan como «de
   MangaDex». Con MangaDex desactivado, Novedades y Populares salen de tus fuentes.
7. **+18:** clasificación de tres estados (no adulto, adulto, desconocido), según lo que decidas.

Cada tarea termina con: problema, archivos, cambio de comportamiento, pruebas hechas (separando
simuladas de reales), pruebas pendientes en el móvil, y riesgos.

---

# Informe del bloque 1 (tareas 1 y 2): copias de seguridad y llaves seguras

**Problemas que existían**
- La copia completa no guardaba los vínculos con MyAnimeList. Al restaurar en otro móvil se perdían
  la obra vinculada, los capítulos leídos según MyAnimeList, la valoración, lo ya aplicado y el
  último estado sincronizado.
- Las llaves de acceso de MyAnimeList se guardaban sin cifrar (aunque fuera de las copias).
- Además se encontró que **Desconectar** MyAnimeList borraba todos los vínculos, aunque el aviso
  decía que la biblioteca se quedaba como estaba. Las obras «Sin fuente» perdían su progreso
  importado.

**Archivos modificados**
- `data/backup/BackupManager.kt`: formato 2 con `malLinks`; `mergeMalLink()` para unir sin perder
  nada; mensaje de restauración con el número de vínculos.
- `data/mal/MyAnimeList.kt`: `MalLinkEntity` serializable; `MalClient` guarda las llaves cifradas
  (`access_sealed`, `refresh_sealed`), cifra y borra las antiguas sin cifrar al arrancar, y cierra
  la sesión si una llave ya no se puede descifrar. Nuevas consultas `forgetSyncState()` y
  `upsertAll()`.
- `data/mal/TokenCipher.kt` (nuevo): AES-256-GCM con una clave de Android Keystore que no sale del
  móvil.
- `data/mal/MalSync.kt`: desconectar conserva los vínculos y olvida solo el estado sincronizado y
  los cambios pendientes.
- `README.md`; pruebas: `BackupTest.kt`, `MalTokensTest.kt` (nuevo), `MalSyncTest.kt`,
  `FakeTokenCipher.kt` (nuevo).

**Comportamiento que cambia**
- Las copias nuevas (manuales y automáticas) llevan el seguimiento de MyAnimeList. Al restaurar,
  los capítulos leídos y lo aplicado nunca bajan; un vínculo encontrado gana a «no encontrado»; la
  valoración y el estado sincronizado se toman del más reciente.
- Las copias antiguas (formato 1) se restauran igual que antes.
- La primera vez que se abra esta versión, la sesión de MyAnimeList se cifra sola, sin volver a
  conectar. Si el móvil no pudiera cifrarla, se borra y habrá que conectar de nuevo.
- Desconectar MyAnimeList ya no borra el seguimiento.

**Pruebas ejecutadas (todas simuladas: Robolectric, base de datos en memoria, cifrado falso)**
- Suite completa: 64 pruebas, 0 fallos, 1 omitida (la que usa la API real de MangaDex). Lint: 0
  errores.
- Nuevas: restauración completa con progreso local y seguimiento importado, copia de formato 1,
  unión de vínculos sin pérdidas, la copia no contiene llaves, cifrado de la sesión antigua, móvil
  sin cifrado disponible, cierre de sesión, desconectar conserva el seguimiento.

**Pendiente de comprobar en el móvil**
1. Tras actualizar, Ajustes → MyAnimeList sigue conectado y «Sincronizar ahora» funciona (prueba
   real de que la sesión se cifró con Android Keystore).
2. «Hacer copia ahora» y abrir el archivo: aparece `"malLinks"` y no aparece ninguna llave.
3. Restaurar esa copia: el mensaje dice cuántos vínculos con MyAnimeList se restauraron.
4. Las copias automáticas siguen apareciendo en la carpeta elegida.

**Riesgos y limitaciones**
- El cifrado con Android Keystore no se puede probar en Robolectric: solo se ha probado la lógica
  con un cifrado simulado. La prueba real es el punto 1 de arriba.
- Si se conectaba después otra cuenta de MyAnimeList distinta, el seguimiento de la anterior se
  enviaba a la nueva. **Corregido en la v1.0.45** (ver 5.7 y el informe siguiente).
- Las copias hechas con esta versión no se pueden restaurar en versiones anteriores (avisan de que
  la copia es de una versión más nueva).

**Resultado de las pruebas en el móvil (v1.0.41, 8-12-2026)**
- Actualización desde la v1.0.39 dentro de la app: funciona.
- MyAnimeList sigue conectado y sincroniza (Real Life, capítulo 66, llegó a MyAnimeList). Esto
  demuestra **continuidad funcional** tras el cambio de almacenamiento, no que las llaves estén
  guardadas cifradas: eso queda pendiente (5.3).
- Restaurar copia: «45 obras, 2587 capítulos con progreso, 6 entradas del historial y 73 vínculos con
  MyAnimeList». La restauración se hizo **sobre la instalación existente**, no sobre una instalación
  limpia: demuestra que la copia se lee y se une con lo que había, no que reconstruya todo desde cero.
- Copias automáticas presentes en la carpeta elegida.
- No se abrió el archivo de la copia para ver que no lleva llaves (queda probado solo en simulación).

**Observaciones del usuario y respuesta**
- Mago Infinito se abría como manga (derecha a izquierda): **fallo real**, corregido en la v1.0.43
  (E1). La causa: una fuente con «Manga» en el nombre marcaba como manga todas sus obras. Ahora
  solo «Manhwa» o «Manhua» en el nombre de la fuente indican el tipo. Al abrir la app se olvida una
  vez el tipo «manga» de las obras de extensiones, para volver a comprobarlo. Al sincronizar, el
  tipo que dice MyAnimeList corrige el de la biblioteca. Si no se sabe el tipo, se lee en vertical.
- MyAnimeList decía 194 con el 195 abierto: un capítulo cuenta como leído al llegar a su última
  página. Es lo esperado.
- Quitar una obra de la biblioteca no la quita de MyAnimeList: es así a propósito, para no borrar
  nada de tu lista por error. Anotado para una fase posterior (ver «Pendientes para fases
  posteriores»).
- Un capítulo tardaba mucho en cargar: depende de la fuente y no se pudo reproducir aquí. Anotado
  (ver «Pendientes para fases posteriores»).

---

# Informe previo al bloque 2: cuentas de MyAnimeList y revisión de vínculos (v1.0.45)

## 5.7 Mezcla de cuentas

**Problema.** Los vínculos con MyAnimeList (`mal_links`) no guardaban de qué cuenta eran. Desde la
v1.0.41, desconectar conserva los vínculos (correcto), pero si después se conectaba **otra** cuenta,
la sincronización le enviaba el estado y los capítulos de las obras seguidas con la anterior, y la
importación podía mezclar las dos listas.

**Solución (base de datos v8, migración 7 → 8: solo añade la columna `account` a `mal_links`; no
cambia ni borra ninguna fila).**
- Cada vínculo guarda el número de la cuenta de MyAnimeList (`users/@me`) con la que se creó. Al
  conectar, Shiori guarda el número de la cuenta.
- Sincronizar, enviar cambios, importar la lista, buscar fuentes y marcar capítulos leídos según
  MyAnimeList **solo usan los vínculos de la cuenta conectada**. Los de otra cuenta, o sin cuenta,
  no se envían, no se sobrescriben y no se mezclan; el mensaje de la sincronización dice cuántas
  obras se saltaron.
- Al importar la lista de otra cuenta no se crea una obra «Sin fuente» duplicada para una obra que
  ya sigue la cuenta anterior.
- Un vínculo «no encontrado» (sin obra de MyAnimeList) no guarda datos de ninguna cuenta: la cuenta
  conectada lo vuelve a buscar.
- **Compatibilidad con la sesión ya conectada (v1.0.41–v1.0.43):** esa sesión no guardaba el número
  de la cuenta. La primera vez que sincroniza, Shiori lo pide a MyAnimeList y le asigna los vínculos
  sin cuenta, porque se crearon con esa misma sesión. Así, actualizar no cambia nada para quien
  usa una sola cuenta. Límite conocido: si con la v1.0.41–v1.0.43 ya se había conectado otra cuenta
  tras desconectar, esa mezcla ya ocurrió y no se puede deshacer automáticamente.
- **Conexión nueva:** los vínculos sin cuenta **no** se asignan solos (podrían ser de otra cuenta).
- **Traspaso explícito:** Ajustes → MyAnimeList → «Revisar vínculos» → «Pasar a esta cuenta…»,
  con confirmación. Pasa a la cuenta conectada el seguimiento de otra cuenta o sin cuenta y
  sincroniza: se envía lo de Shiori (estado y capítulos leídos aquí) y en MyAnimeList los capítulos
  nunca bajan. La otra cuenta no cambia.
- **Desconectar** conserva la biblioteca, el progreso local y los vínculos (con su cuenta).
- **Copias:** el vínculo lleva su cuenta. Las copias anteriores (sin cuenta) se restauran como «sin
  cuenta». Al restaurar, un vínculo de una cuenta distinta (o sin cuenta frente a uno con cuenta)
  **no se une** con el del móvil: se queda el del móvil, salvo que el del móvil fuera «no
  encontrado» y el de la copia sí.

**Pruebas (simuladas):** sesión antigua que adopta sus vínculos; otra cuenta que no recibe nada
(ni al sincronizar ni al leer) hasta el traspaso, y después sí; importación sin duplicados; unión
de copias por cuenta y lectura de copias sin cuenta; migración 3 → 8 conservando los datos.

**Pendiente en el móvil (v1.0.45):**
1. Tras actualizar, «Sincronizar ahora» funciona igual que antes y no dice que haya obras de otra
   cuenta.
2. «Revisar vínculos» muestra los vínculos como «de esta cuenta» (salvo los que nunca se
   sincronizaron).
3. Opcional, solo si tienes otra cuenta de prueba: desconectar, conectar la otra y comprobar que no
   recibe nada hasta usar «Pasar a esta cuenta…».

## 5.8 Por qué 45 obras y 73 vínculos

**Hecho comprobado en el código.** La tabla `mal_links` tiene como clave el id de la obra: cada obra
de la biblioteca tiene como mucho un vínculo. Por tanto, de los 73 vínculos encontrados, como mucho
45 son de obras de la biblioteca y **al menos 28 son de obras que ya no están en ella**.

**Origen.** Quitar una obra de la biblioteca (`removeFromLibrary`) borra solo la obra, no su vínculo
con MyAnimeList; así ha sido siempre. Coincide con lo que contaste: borraste obras antes de
restaurar. El mensaje de la restauración cuenta todos los vínculos **de la copia**, no solo los de
obras de la biblioteca.

**¿Se pierde algo o hay riesgo?** No. Esos vínculos no se envían a MyAnimeList (la sincronización
recorre solo la biblioteca) y sirven si vuelves a añadir la obra (recupera su vínculo y su
progreso de MyAnimeList). **No se borra ningún registro.**

**Otras causas posibles, que se ven en «Revisar vínculos» (solo lectura):**
- vínculos «no encontrados» (no cuentan en los 73);
- obras «Sin fuente»;
- obras de la biblioteca aún sin buscar en MyAnimeList;
- la misma obra de MyAnimeList vinculada a dos obras de la biblioteca (por ejemplo, la misma obra
  añadida desde dos fuentes): se lista como duplicado, **sin unir nada**;
- de qué cuenta es cada vínculo.

**Números reales en el móvil (v1.0.45):** 74 vínculos guardados, 74 encontrados, 0 no
encontrados, 0 sin buscar; 45 de obras de la biblioteca (21 de ellas «Sin fuente»); 29 de obras ya
quitadas; 74 de esta cuenta, 0 de otra, 0 sin cuenta. Ejemplo comprobado: Bjorko-chan, quitada de Shiori, sigue en MyAnimeList (como se
espera: Shiori nunca borra nada en MyAnimeList).

## Pendientes para fases posteriores (anotados, no implementados)

La lista completa y actualizada está en `docs/hoja-de-ruta.md`.

| Asunto | Estado | Fase |
|---|---|---|
| Mago Infinito se leía como manga (de derecha a izquierda) | Verificado en el móvil con la v1.0.45 (E1) | Cerrado |
| Mieruko-chan: posible sentido de lectura incorrecto | Anotado; sin investigar | Fase posterior |
| Dar fuente a las 21 obras «Sin fuente» | Bloque 3: la búsqueda prueba más títulos (español de MangaDex, variantes sin paréntesis, alias) y apunta en la ficha cuándo se buscó, en cuántos proveedores y que no se encontró con seguridad. No se inventan resultados. **Verificado en dispositivo** (v1.0.49): encontró fuente para varias (p. ej. «El hijo menor del maestro de la espada»); otras siguen sin fuente en las extensiones instaladas (p. ej. «Land of the Lustrous») | Parcial: depende de las extensiones instaladas |
| Optimizar el sistema de fuentes | Anotado | Fase posterior |
| Mejoras estéticas y funciones del documento maestro | Anotado; no se empieza hasta terminar la auditoría | Fase posterior |
| Carga lenta de algunos capítulos | Sin reproducir; falta saber la fuente y el capítulo | Por investigar cuando se repita |
| Quitar una obra de Shiori no la quita de MyAnimeList (borrado independiente: solo Shiori, solo MyAnimeList o los dos) | Comportamiento actual a propósito. Más adelante, opciones explícitas: quitar solo de Shiori, solo de MyAnimeList o de las dos. **Nunca borrado remoto automático** | Fase posterior a los bloques de la auditoría |
| Corregir a mano el formato de una obra (manga, manhwa, manhua) cuando los metadatos están mal | Anotado | Fase posterior a los bloques de la auditoría |
| Descargas: abrir directamente la ficha de la obra (y sin internet), mostrar solo los capítulos descargados, mantener número y tamaño, borrar por capítulo o por obra | Aprobado; solo anotado | Fase posterior |
| Orden de capítulos ascendente/descendente guardado por obra, y botón «Localizar capítulo actual» (desplaza y resalta sin abrir el lector; «Continuar leyendo» se queda). **En todas las fichas**, se llegue desde donde se llegue (no solo descargas) | Aprobado; solo anotado | Fase posterior |
| Etiqueta «Nuevo»: dura hasta las 00:00 (hora local) del día siguiente; no desaparece al abrir, leer ni reiniciar; es distinta del número de capítulos pendientes | Aprobado; solo anotado. Hoy desaparece al ver la lista de capítulos | Fase posterior |
| Obras sin día de publicación conocido | Anotado | Fase posterior (calendario inteligente) |
| Vistas de la biblioteca de 2, 3 o 4 columnas y en lista (3 por defecto), en Ajustes → Apariencia y con un botón rápido; preferencia separada para Biblioteca, Explorar y Descubrir; se guarda y va en las copias | Aprobado; solo anotado | Fase posterior |
| Calendario inteligente y avisos: pausas, temporadas, obra terminada o cancelada, traducciones nuevas, fuente encontrada para obras sin fuente; tipos y frecuencia configurables (6 h por defecto), horas de silencio, historial y enlace directo. Nunca inventar eventos | Anotado | Fase del calendario |
| Revisar qué versiones se quedan en GitHub | El borrado automático tras cada publicación está **desactivado** mientras duren las pruebas de migración; se revisará a mano (Actions → «Limpiar versiones») | Al terminar las pruebas |

---

# Informe del bloque 2: identidad propia de cada obra (base de datos v9, v1.0.47)

**Problema.** El identificador de una obra era el de su fuente (UUID de MangaDex,
`ext:<fuente>:<url>` o `mal:<número>`). Cambiar de fuente creaba otra obra y borraba la anterior;
quitar una extensión o que MangaDex perdiera los capítulos dejaba la obra sin forma de seguir
siendo la misma.

## Modelo nuevo (v9)

| Qué | Dónde | Clave |
|---|---|---|
| Identidad de la obra (permanente) y sus datos generales (título, portada, país, fecha de creación) | tabla `works` | `id` = `w:<uuid>` |
| Referencias externas: fuentes de lectura (`READ`: MangaDex, `ext:<fuente>`) y seguimiento (`TRACK`: `mal:<número>`) | tabla `work_refs` (`ref`, `workId`, `provider`, `kind`, `priority`, `confirmed`, `addedAt`) | `ref` (cada referencia es de **una sola** obra) |
| Biblioteca (estado, fechas, géneros, calendario) | `library` | `mangaId` = identidad; `sourceId` = fuente activa (null = «Sin fuente») |
| Progreso por capítulo (página exacta) | `chapter_progress` | `chapterId`; `mangaId` = identidad; `sourceId` = fuente del capítulo |
| Historial, capítulos leídos por día | `history`, `chapter_reads` | `chapterId`; `mangaId` = identidad; `sourceId` = fuente |
| Descargas | `downloads` | `chapterId`; `mangaId` = identidad; `sourceId` = fuente (da la carpeta del archivo) |
| Seguimiento por cuenta de MyAnimeList (capítulos, valoración, estado sincronizado, cuenta) | `mal_links` | `mangaId` = identidad |
| Datos de una fuente concreta (capítulos legibles, +18/país/géneros de extensiones) | `readability`, `ext_meta` | id de la fuente (sin cambios: describen la fuente, no la obra) |
| Tiempo de lectura por día | `reading_time` | día (sin cambios) |
| Modo de lectura por obra | DataStore `reader_mode_<id>` | se busca por la identidad y luego por sus referencias; los nuevos se guardan con la identidad |

**Decisiones de arquitectura**
- La identidad nunca cambia: ni al cambiar de fuente, ni al quitar o romperse una extensión, ni si
  MangaDex pierde los capítulos, ni al desconectar MyAnimeList, ni al cambiar título o portada.
- Las pantallas pueden usar la identidad o una referencia; el repositorio traduce. Todo lo que se
  guarda cuelga de la identidad y cada fila recuerda su fuente (`sourceId`). Así el progreso y el
  historial de la fuente anterior siguen guardados y se pueden abrir.
- El número de MyAnimeList es una referencia de la obra (`mal:<n>`, sin cuenta). Lo propio de cada
  cuenta sigue en `mal_links` con su cuenta. Solo se añade como referencia cuando es seguro
  (MangaDex o la extensión lo dan, vínculo a mano, importación por número); una coincidencia solo
  por título queda como vínculo, no como referencia.
- No hay identificadores sacados del título normalizado.
- Nada se une solo: una referencia que ya es de otra obra no se mueve (salvo al cambiar de fuente a
  una obra que **ya no está** en la biblioteca: esa obra conserva todos sus datos y solo deja de
  usar esa referencia). Dos obras con el mismo título siguen siendo dos. Dos obras vinculadas al
  mismo número de MyAnimeList siguen siendo dos (se listan como duplicado en «Revisar vínculos»).
  Los vínculos de cuentas distintas nunca se mezclan.
- Quitar una obra de la biblioteca solo quita su fila de `library`: su identidad, referencias,
  progreso, historial, descargas y vínculos se conservan. Al volver a añadirla (desde Explorar, su
  ficha o la importación de MyAnimeList) es la misma obra, con su fuente y lo leído.
- Original, adaptación, secuela o edición: son obras distintas salvo que una referencia segura diga
  lo contrario (en MyAnimeList cada una tiene su número). No se deduce nada del título.

**Diferencias con el diseño propuesto antes de empezar**
- `library.mangaId` es la identidad y la fuente activa va en `library.sourceId` (en vez de una
  referencia «activa» por prioridad): una consulta menos en cada pantalla.
- **Sin** columna `readUpTo` (progreso aproximado): no se muestra nada como «leído (aprox.)». Lo no
  equivalente con seguridad simplemente no se marca en la fuente nueva y sigue guardado con la
  anterior.
- La copia previa a la migración va solo a la carpeta privada de la app (no a la carpeta de copias
  elegida) y **no** hay botón «Volver a la base de datos anterior» (ver «Recuperación»).
- Los modos de lectura no se copian: se leen con la clave antigua si no hay una nueva.

## Migración 8 → 9 (`data/local/IdentityMigration.kt`)

1. **Copia previa** (`data/local/PreMigrationCopy.kt`): antes de abrir la base de datos, si es de
   una versión anterior, se vuelca lo pendiente del registro (WAL) y se copia el archivo entero a
   `files/db-copias/manga-v8-<fecha>.db` (primero como `.part`, comprobando el tamaño). No se borra
   sola y no entra en las copias de Google (`backup_rules.xml`, `data_extraction_rules.xml`).
2. **Análisis**: se recogen todos los identificadores de obra de `library`, `history`, `downloads`,
   `mal_links`, `chapter_progress` y `chapter_reads` (también los de obras ya quitadas). El título
   sale, por este orden, de la biblioteca, el historial, las descargas o MyAnimeList; la fecha de
   creación es la más antigua conocida.
3. **Una obra por identificador antiguo**, con ese identificador como referencia confirmada
   (`mal:<n>` como `TRACK`, el resto como `READ`). Nada se une.
4. El número de MyAnimeList de cada vínculo encontrado pasa a ser referencia `TRACK` de su obra
   (si dos obras tienen el mismo, solo la primera vinculada; las dos conservan su vínculo).
5. Columna nueva `sourceId` en `library`, `chapter_progress`, `history`, `chapter_reads` y
   `downloads` = identificador antiguo (null en las «Sin fuente»), y `mangaId` = la identidad.
   `mal_links` cambia solo su `mangaId`.
6. **Comprobación**: mismo número de filas en cada tabla, ninguna fila sin obra, ninguna obra de
   más. Si algo no cuadra, la migración lanza un error.
7. Todo ocurre en **una transacción** (Room la abre para las migraciones): si falla, se deshace
   entera y la base de datos queda en la v8 sin cambios. No hay migración destructiva ni
   `fallbackToDestructiveMigration`: la app nunca borra la biblioteca para arrancar.

Descargas: el archivo de cada capítulo sigue en `downloads/<hash fuente>/<hash capítulo>.cbz`
(calculado con `sourceId`), así que **no se mueve ningún archivo**.

## Cambio de fuente (`MangaRepository.moveToSource`)

- No crea otra obra ni borra nada: añade la fuente como referencia preferida y cambia
  `library.sourceId`. Estado, fecha de alta, valoración, vínculo con MyAnimeList, historial,
  estadísticas y descargas se quedan.
- El calendario y «NUEVO» se recalculan (otra fuente, otra numeración).
- Capítulos (`data/ChapterMatch.kt`): solo se marca como leído en la fuente nueva un capítulo con
  el **mismo número** que uno terminado y sin volúmenes que se contradigan. No se marca si el número
  está en varios volúmenes de la fuente nueva, si el volumen no coincide, si no tiene número
  (oneshots) o si la lista de capítulos de la fuente nueva no se pudo leer. Lo leído a medias nunca
  se da por terminado y su página no se traslada (la paginación puede ser otra). Lo no marcado no
  se pierde: sigue guardado con su fuente y su página, y se puede resolver más adelante.
- Si la fuente elegida ya es otra obra de la biblioteca, no se cambia (devuelve false) y se abre
  esa obra: no se unen solas.
- Lo leído según MyAnimeList se vuelve a aplicar en la fuente nueva al abrir la ficha.

## Copias de seguridad

- **Formato 3**: añade `works` y `workRefs`. Al restaurar, cada obra de la copia es la del móvil
  con su misma identidad o con alguna referencia en común; si no hay ninguna, se crea con su
  identidad y sus referencias. Las referencias que en el móvil son de otra obra no se mueven.
- **Formatos 1 y 2** (v1.0.45 y anteriores): cada id antiguo es una referencia; si en el móvil ya es
  de una obra, es esa; si no, se crea. La fuente de cada fila es su id antiguo.
- Restaurar dos veces la misma copia no duplica nada.
- **No hay vuelta atrás de formato**: una copia de formato 3 no se puede restaurar en la v1.0.45 o
  anteriores (dice «Esta copia es de una versión más nueva de Shiori»). Las copias antiguas siguen
  sirviendo en las dos versiones.
- Siguen fuera de las copias: la sesión de MyAnimeList y las extensiones (se vuelven a descargar con
  su firma comprobada).

## Recuperación ante una migración fallida

1. Si la migración falla, Android deshace la transacción: la base de datos queda en la v8 con todos
   sus datos. Esa versión de la app no podrá abrirse, pero **no borra nada**. **No desinstalar**
   (desinstalar sí borra los datos).
2. Se publica una versión corregida; al instalarla encima, migra la base de datos v8 que quedó
   intacta. (Android no deja instalar encima una versión anterior, como la v1.0.45, sin desinstalar.)
3. Si aun así faltara algo: la copia exacta de la v8 está en `files/db-copias/` (carpeta privada;
   para sacarla hace falta `adb` en un móvil con depuración, o una versión futura con un botón para
   exportarla), y las copias de seguridad JSON (automáticas o manuales) se pueden restaurar en la
   versión nueva.
4. Limitaciones: no hay botón para volver a la copia previa; volver a la v1.0.45 después de migrar
   no es posible sin desinstalar, y las copias de formato 3 no se pueden abrir en la v1.0.45. Por eso
   conviene hacer una copia manual **antes** de actualizar.

## Archivos

- Nuevos: `data/works/Works.kt` (`WorkIds`, `Providers`, `RefKind`, `WorkEntity`, `WorkRefEntity`,
  `WorkDao`, `WorkStore`), `data/local/IdentityMigration.kt`, `data/local/PreMigrationCopy.kt`,
  `data/ChapterMatch.kt`.
- Cambiados: `data/local/Database.kt` (v9, `sourceId`), `MangaApp.kt` (copia previa y migración),
  `data/MangaRepository.kt` (traducción identidad/referencia, `setStatus`, `moveToSource`,
  progreso, calendario), `data/Models.kt` (`hasReadingSource`), `data/download/Downloads.kt`,
  `data/mal/MalSync.kt`, `data/backup/BackupManager.kt` (formato 3, `BackupIdentity`),
  `data/SettingsRepository.kt` (modo de lectura con varias claves), `ui/detail/*`,
  `ui/home/HomeViewModel.kt`, `ui/library/LibraryViewModel.kt`, `ui/reader/ReaderViewModel.kt`,
  `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`.
- Cambio visual aparte: `ui/update/UpdateDialog.kt` (botones del aviso de actualización).

## Pruebas (simuladas, Robolectric; 81 pruebas, 0 fallos, 1 omitida que necesita internet)

Datos de prueba inventados que imitan la biblioteca real (obras de MangaDex, de extensiones y «Sin
fuente», obras quitadas con historial y vínculo, dos cuentas de MyAnimeList, vínculos «no
encontrados», dos obras con el mismo título y dos con el mismo número de MyAnimeList, descargas con
su archivo). Sin credenciales ni datos personales.

| # | Prueba exigida | Cómo se prueba |
|---|---|---|
| 1 | Migración 8 → 9 | `IdentityTest.migratesVersion8KeepingEverything` (base v8 creada con las migraciones reales 3 → 8), `LibraryTest.migratesFromVersion3` (3 → 9) |
| 2 | Todas las obras | ídem: 5 de la biblioteca + 2 quitadas = 7 obras, una por id antiguo |
| 3 | Historial | ídem (también el de una obra quitada) |
| 4 | Capítulos leídos y posiciones | ídem (página 7 de 20 a medias, terminados, `chapter_reads`, tiempo de lectura) |
| 5 | Valoraciones y estados | ídem (estado de cada obra; valoración, capítulos y estado sincronizado de cada vínculo) |
| 6 | Vínculos con MyAnimeList | ídem (7 vínculos con su cuenta) |
| 7 | Vínculos huérfanos | ídem (obras quitadas conservan vínculo, sin volver a la biblioteca) |
| 8 | Separación de cuentas | ídem (vínculo de la cuenta 2 intacto); `MalSyncTest.anotherAccountDoesNotGetTheOldTracking`, `importDoesNotDuplicateOtherAccountWorks`, `BackupTest.malLinkMergeKeepsAccountsApart` |
| 9 | Obras «Sin fuente» | ídem (sin fuente, con estado, número de MyAnimeList y capítulos importados); `MalSyncTest.readdedWorkIsTheSameWork` |
| 10 | Varias fuentes en una identidad | `IdentityTest.oneIdentityManyProviders`, `MalSyncTest.switchingSourcesKeepsTheIdentityAndProgress` |
| 11 | Cambio de fuente sin cambiar la identidad | `MalSyncTest.switchingSourcesKeepsTheIdentityAndProgress`, `movesToAnotherSource`, `movesZeroChapterMangaDexWork`, `doesNotMergeTwoLibraryWorks`; equivalencia de capítulos: `IdentityTest.chapterEquivalenceOnlyWhenClear` |
| 12 | Sin duplicados por la migración | `IdentityTest.migratesVersion8KeepingEverything` (las dos «Obra A» y las dos con el mismo número de MyAnimeList siguen separadas) |
| 13 | Descargas | ídem: la fila apunta al mismo archivo `.cbz`, que sigue en su sitio |
| 14 | Copias antiguas y nuevas | `BackupTest.restoresNewFormatOntoExistingWorks` (formato 3 en un móvil con la obra con otra identidad, dos veces; formato futuro rechazado), `oldFormatMapsToTheExistingWork` (formato 2), `restoresOldFormatWithoutMalLinks` (formato 1), `backupRoundTripAndMerge` |
| 15 | Migración fallida | `IdentityTest.failedMigrationLeavesVersion8Intact` (estado inesperado simulado: la migración falla y la base de datos sigue en v8, con todas sus filas y sin columnas nuevas); `copiesTheDatabaseBeforeMigrating` |
| 16 | Sincronizaciones repetidas | `MalSyncTest.importsTheWholeList` (importar tres veces y sincronizar: mismas obras y vínculos), `sendsShioriProgress` |
| 17 | Funciones del bloque 1 | Toda la batería anterior sigue pasando: `MalTokensTest`, `BackupTest`, pruebas de cuentas y «Revisar vínculos» de `MalSyncTest` |

Además: `IdentityTest.readerModeFallsBackToTheOldKey` (el modo de lectura elegido antes se
conserva).

**Nada de esto está verificado en dispositivo todavía.**

## Riesgos pendientes

- Es el cambio más grande hasta ahora: toca casi todas las pantallas. Las pruebas cubren los datos;
  la navegación entre pantallas solo se puede comprobar en el móvil.
- `mal_links` sigue teniendo una fila por obra: una obra no puede tener a la vez seguimiento de dos
  cuentas (el de la otra cuenta se conserva y no se envía; no se sobrescribe).
- Una obra creada por una copia de formato 3 cuya fuente activa en el móvil ya es referencia de otra
  obra queda con esa fuente compartida (no se une ni se mueve). Caso raro; se verá en «Revisar
  vínculos».
- Sin vuelta atrás a la v1.0.45 tras migrar (ver «Recuperación»).

## Qué comprobar en el móvil (v1.0.47)

1. **Antes de actualizar**: hacer una copia de seguridad manual (Ajustes → Copia de seguridad).
2. Actualizar sin desinstalar. La app abre sin errores.
3. Biblioteca: mismas obras (45), mismos estados, mismas portadas; las 21 «Sin fuente» siguen ahí.
4. Ajustes → MyAnimeList → «Revisar vínculos»: los mismos números que en la v1.0.45 (74 vínculos, 45
   vinculadas, 21 sin fuente, 29 de obras quitadas, 74 de esta cuenta).
5. Historial y estadísticas: mismas entradas y mismo tiempo de lectura.
6. Abrir una obra a medias: «Continuar» lleva al mismo capítulo y página.
7. Una obra descargada: se lee sin internet.
8. Una obra con modo de lectura elegido a mano: lo conserva. Mago Infinito sigue en vertical.
9. Cambiar de fuente una obra (ficha → «Buscar en mis extensiones»): sigue siendo la misma obra en la
   biblioteca, con su estado, su vínculo y su historial; los capítulos se marcan solo si coinciden.
10. Quitar una obra y volver a añadirla: vuelve con su progreso.
11. «Sincronizar ahora» dos veces: «Todo está al día», sin obras repetidas.
12. Hacer una copia nueva (formato 3) y, si se puede, restaurarla.
13. El aviso de actualización: los tres botones juntos y alineados a la derecha.

---

# Comprobaciones del bloque 2, aviso de actualización, copias y bloque 3 (v1.0.49)

Base de datos **v10** (solo añade: no cambia ni borra nada de la v9). Antes de migrar se guarda la
copia exacta de la v9 en `db-copias` (igual que en el bloque 2).

## Comprobaciones del bloque 2

- **Identidad visible en la ficha**: debajo de la fuente aparece «Identidad en Shiori: XXXXXXXX ·
  referencias», con la fuente activa marcada. El código son los 8 primeros caracteres de la
  identidad y no cambia al cambiar de fuente (`ui/detail/DetailViewModel.kt`, `DetailScreen.kt`).
- **Prueba controlada**: `MalSyncTest.switchingSourcesKeepsTheIdentityAndProgress`,
  `shortSourceGetsASuggestionNotASwitch` (aceptar la fuente propuesta conserva identidad, estado y
  vínculo), `IdentityTest` (descarga anterior a la migración: el `.cbz` real se sigue leyendo).
- **Vínculos huérfanos** (punto 7): «Revisar vínculos» separa, sin borrar ni unir nada, los de obras
  quitadas en tres grupos: con el mismo número de MyAnimeList que una obra de la biblioteca (la misma
  obra con otra referencia antigua: historial válido), con el mismo título pero otro número (posible
  incoherencia, para revisar a mano) y el resto (obras quitadas de verdad). `MalSyncTest.reviewExplainsTheLinks`.

## Aviso de actualización (cambio visual aparte)

Tres botones en columna, del mismo ancho, con el texto a la izquierda: «Actualizar ahora» (principal),
«Más tarde» y «Omitir esta versión» (secundarios). Mientras descarga, el primero dice «Descargando…» y
nada se mueve. La lógica de actualización no cambia. `UpdateDialogLayoutTest` comprueba bordes,
alturas (≥ 48 dp), separación, alineación del texto y que no se mueve, a 320 dp con letra normal y
grande (×1,6). **Ojo**: el aviso lo dibuja la versión instalada; el diseño nuevo se verá al
actualizar *desde* la v1.0.49.

## Copias de seguridad: retención

| Tipo | Archivo | Se borra sola |
|---|---|---|
| Automática | `shiori-auto-AAAA-MM-DD_HH-mm-ss.json` | Sí: se conservan las N más recientes (3, 7, 14 o 30; 7 por defecto) |
| Manual («Hacer una copia ahora») | `shiori-manual-…json` | **No**; solo si el usuario la borra (con confirmación) |
| Previa a una migración | `db-copias/manga-vN-….db` (privada) | **No**; no se restaura desde la app (ver «Recuperación») |
| Exportada / de fuentes | `shiori-copia-…`, `shiori-fuentes-…` | No |
| Otras (no reconocidas) | cualquier otro nombre | **Nunca** |

- Frecuencia: diaria (por defecto), semanal, mensual o apagada. Como mucho una automática por día,
  semana ISO o mes. El ajuste antiguo «cada N horas» se traduce la primera vez.
- Antes de borrar nada, la copia nueva se vuelve a leer y se comprueba (tamaño y contenido). Solo se
  borran automáticas de la misma carpeta.
- Cada copia muestra tipo, fecha, tamaño, versión de Shiori y formato. La carpeta elegida (SAF) se
  mantiene.
- **Formato 3**: las copias de los formatos 1 y 2 se siguen restaurando (se convierten). Limitaciones:
  una copia de formato 3 no la entiende una versión anterior a la v1.0.47 (la rechaza como «más
  nueva»); los alias de obras (bloque 3) van en un campo nuevo que las versiones anteriores ignoran.
- Archivos: `data/backup/BackupPolicy.kt`, `BackupManager.kt`, `AutoBackupWorker.kt`,
  `data/SettingsRepository.kt`, `ui/settings/SettingsScreen.kt`.

## Bloque 3 (tareas 4–7)

### Base de datos v10 (`data/local/Database.kt`, `data/works/WorkStatus.kt`)

| Tabla / columna | Para qué |
|---|---|
| `work_titles` (workId, norm, title, kind) | Otros títulos de cada obra: alias del usuario (USER), títulos de MyAnimeList (MAL). Van en las copias |
| `source_checks` (workId, outcome, candidate, candidateLast, sourcesTried, checkedAt, updateFailedAt) | Resultado de la última búsqueda de fuente, la fuente propuesta (sin aplicar) y si falló la última revisión de capítulos. No va en las copias: se vuelve a averiguar |
| `ext_meta.rating` (-1 / 0 / 1) | Clasificación +18 de tres estados de las obras de extensiones |

### MangaDex sin privilegios (tareas 4–6)

- **Prioridad de proveedores** (Ajustes → MyAnimeList → «Dónde buscar fuente primero»): MangaDex
  primero (por defecto, como antes), extensiones primero o solo extensiones.
- **Explorar**: en «Todas las fuentes», tipo, géneros y estado **ya no quitan las extensiones**.
  MangaDex filtra en su servidor; las obras de extensiones se filtran en el móvil con lo que cada
  fuente dice de ellas (`ui/explore/LocalFilters.kt`). Un aviso explica lo que no se puede filtrar:
  sin géneros conocidos no salen con géneros elegidos; el estado de publicación solo se conoce si la
  fuente lo dice. Tocar un género en Inicio abre «Todas las fuentes» (antes forzaba MangaDex).
- **Inicio**: las filas que solo puede dar MangaDex lo dicen («Según MangaDex…», «Capítulos recién
  publicados en MangaDex», «con datos de MangaDex»). Las extensiones no tienen una lista común de
  novedades ni datos de popularidad: lo nuevo de tus obras de cualquier fuente sale en «Nuevos
  capítulos de tu biblioteca». **Limitación**: no hay un Inicio alternativo sin MangaDex.
- Sin consultas masivas: se mantienen la concurrencia limitada (8 fuentes a la vez en Explorar, unas
  pocas al buscar fuente), los tiempos máximos por fuente y las cachés existentes. Sin repositorios
  por defecto; las comprobaciones de firma no cambian.

### Disponibilidad real y fuentes alternativas (tarea 5)

- Estados en la ficha (`data/works/WorkStatus.kt` → `Availability`, `ui/detail/AvailabilityRow.kt`):
  disponible para continuar, al día, traducción incompleta, sin capítulos en español, sin proveedor,
  sin comprobar y error de consulta. Compara el último capítulo en español de la fuente activa con
  hasta dónde vas (lo leído en Shiori o en MyAnimeList, lo que sea más). Ej.: 8 capítulos y vas por el
  100 → «Traducción incompleta · su fuente llega al cap. 8; vas por el 100».
- **«Buscar fuente»** (antes «Buscar fuente para obras sin fuente») e «Importar» revisan: obras sin
  fuente, obras de MangaDex sin capítulos en español y **obras cuya fuente no llega a tu progreso**.
  - Sin fuente o sin capítulos: se asigna la fuente comprobada (mismo número de MyAnimeList, o mismo
    título sin contradecir autores ni país, y número de capítulos posible). Si la primera no llega a
    tu progreso se sigue buscando y se queda la que más capítulos tenga.
  - Con fuente que se queda corta: **nunca se cambia sola**. Si otra fuente comprobada tiene más
    capítulos, la ficha la propone («Cambiar a esta fuente» con confirmación, o «Descartar»). Al
    cambiar se conservan identidad, estado, progreso, historial y vínculos.
  - Si la obra encontrada ya es otra de la biblioteca, no se une: queda como no encontrada.
  - El resultado queda en la ficha: cuándo se buscó, en cuántos proveedores y que no se encontró con
    seguridad. **No se inventan resultados.** Al terminar, Ajustes lista las obras sin fuente y las
    que tienen una fuente con más capítulos.
- **Las 21 obras sin fuente**: la búsqueda prueba ahora también los títulos en español de MangaDex,
  variantes del título (sin paréntesis, lo de dentro) y los alias guardados. Si una obra no está en
  ninguna fuente instalada, seguirá sin fuente (y la ficha lo dice).
- Los fallos al revisar capítulos ya no se ocultan: la ficha muestra «Error de consulta».

### MyAnimeList: búsqueda y vínculo a mano (tarea 6)

En la ficha → MyAnimeList (`data/mal/MalSync.searchCandidates`, `ui/detail/MalLink.kt`):
- Se puede pegar el **enlace** o escribir el **número** de MyAnimeList (también `mal:123`).
- El texto se prueba tal cual, sin paréntesis, sin signos y lo de dentro del paréntesis; también los
  alias guardados de la obra.
- **Títulos en español**: si MyAnimeList no los conoce, se buscan en MangaDex (que sabe títulos en
  español y el número de MyAnimeList de la obra). «Campo de Batalla Superhumano» → MangaDex
  «Superhuman Battlefield» → MyAnimeList nº … («The Esper's Game»).
- Cada candidata dice cómo se encontró («Vía MangaDex: …») y su número. **Nada se vincula solo**: el
  usuario la elige. Se puede marcar «Guardar «…» como otro título de esta obra» (alias). Un número o
  un enlace no se guardan como alias.
- Al vincular se guardan también los títulos de MyAnimeList de la obra. Los alias se usan después
  para buscar fuente y para la vinculación automática por título exacto (que ya existía; sin
  similitudes).
- El progreso no cambia al vincular: lo leído en Shiori se envía y los capítulos de MyAnimeList solo
  avanzan.
- **Limitación**: un título que sea solo un número (p. ej. «86») se toma como número de MyAnimeList;
  basta escribir el título completo.

### +18 en tres estados (punto 8)

- `AdultRating` (`data/extensions/ExtMeta.kt`): **adulta** si MangaDex la clasifica como erótica o
  pornográfica, o si la propia fuente la etiqueta como hentai, porno, pornográfico o smut (etiquetas
  explícitas, comparadas enteras); **no adulta** si MangaDex la clasifica para todo público o
  sugerente; **desconocida** en los demás casos. Romance, ecchi, violencia, gore o «adulto» no bastan.
  *Decisión a confirmar*: las etiquetas explícitas de la propia fuente cuentan como clasificación
  fiable (la decisión anterior mencionaba MangaDex y MyAnimeList).
- Con el botón «+18» apagado se ocultan solo las adultas; **las desconocidas se ven** (puede colarse
  alguna, como se aceptó). Las portadas no se ocultan.
- Se aplica en Explorar (todas las fuentes y cada extensión), en la búsqueda de otras fuentes de la
  ficha (extensiones +18 enteras, como antes) y en la búsqueda de MyAnimeList. MangaDex ya filtraba en
  su servidor. La biblioteca y el historial no se filtran (son obras que elegiste tú).
- El botón está **apagado en una instalación nueva y luego se recuerda** (ajuste `show_adult`, va en
  las copias). Sin la edad confirmada no se puede encender; al quitar el permiso se apaga.
- Los destacados de Inicio siguen siendo solo para todo público.
- Las obras comprobadas antes de la v10 se clasifican con sus etiquetas guardadas (sin pedir nada a
  internet).

### Notificaciones de capítulos nuevos (16.2)

Revisado en el código, sin cambios: la revisión usa la fuente activa de cada obra (una por obra) y
avisa por la identidad de la obra, así que una obra con varias fuentes no avisa dos veces. Lo único
nuevo es que un fallo de revisión se apunta (no cambia los avisos). **No hay prueba automática** de la
notificación en sí (necesita las fuentes reales); se verificó en el móvil con El Mago Infinito.

### GitHub

El paso que borraba versiones antiguas tras cada publicación está **desactivado** (no se borra nada
durante las pruebas de migración). Commits, etiquetas y versiones se conservan; la limpieza queda
para una revisión a mano.

### Archivos del bloque 3

`data/works/WorkStatus.kt` (nuevo), `ui/explore/LocalFilters.kt` (nuevo),
`ui/detail/AvailabilityRow.kt` (nuevo), `data/local/Database.kt`, `MangaApp.kt`,
`data/MangaRepository.kt`, `data/Models.kt`, `data/SettingsRepository.kt`,
`data/backup/BackupManager.kt`, `data/extensions/ExtMeta.kt`, `data/mal/MalSync.kt`,
`data/mal/MyAnimeList.kt`, `data/mal/ReadingProviders.kt`, `data/remote/GenreNames.kt`,
`ui/detail/DetailScreen.kt`, `DetailViewModel.kt`, `MalLink.kt`, `ui/explore/ExploreScreen.kt`,
`ExploreViewModel.kt`, `ui/home/HomeScreen.kt`, `ui/settings/SettingsScreen.kt`,
`ui/library/LibraryScreen.kt`, `.github/workflows/android.yml`, `limpiar-versiones.yml`.

## Pruebas (simuladas, Robolectric; 100 pruebas, 0 fallos, 1 omitida que necesita internet; lint sin errores)

| Criterio de aceptación | Prueba |
|---|---|
| Identidad permanente entre proveedores | `MalSyncTest.switchingSourcesKeepsTheIdentityAndProgress`, `shortSourceGetsASuggestionNotASwitch` |
| Biblioteca, progreso y vínculos conservados (migración v10) | `IdentityTest.migratesVersion8KeepingEverything` (8 → 10), `LibraryTest.migratesFromVersion3` (3 → 10) |
| Cuentas de MyAnimeList separadas | `MalSyncTest.anotherAccountDoesNotGetTheOldTracking`, `importDoesNotDuplicateOtherAccountWorks`, `BackupTest.malLinkMergeKeepsAccountsApart` |
| Búsqueda por títulos alternativos | `MalSyncTest.findsSpanishTitlesThroughMangaDex`, `normalizesTitlesForTheSearch` |
| Vínculo por número o enlace | `MalSyncTest.findsByMalNumberOrLink` |
| Proveedores sin privilegios | `MalSyncTest.prefersTheSourceThatReachesYourProgress`, `extensionsOnlyNeverUsesMangaDex`, `Block3Test.sourcePriorityDefaultsToMangaDexFirst` |
| Disponibilidad real de capítulos | `Block3Test.availabilityStates`, `MalSyncTest.shortSourceGetsASuggestionNotASwitch` |
| Filtros en todas las fuentes | `Block3Test.mangaDexFiltersApplyToExtensions`, `explainsWhatCannotBeFiltered` |
| +18 de tres estados y botón recordado | `Block3Test.adultRatingIsReliableOnly`, `adultFilterHidesOnlyKnownAdultWorks`, `BackupTest.adultButtonIsRemembered`, `MalSyncTest.remembersExtensionChecks` |
| Retención segura de copias | `BackupTest.keepsOnlyTheNewestAutomaticBackups`, `backupFrequencyPeriods`; alias en copias: `restoresNewFormatOntoExistingWorks` |
| Aviso de actualización estable | `UpdateDialogLayoutTest` (2) |
| Filtros de la biblioteca visibles | `LibraryFiltersLayoutTest` (2) |
| Descargas sin internet | `IdentityTest.migratesVersion8KeepingEverything` (`.cbz` real) |
| Sincronizaciones repetidas sin duplicados | `MalSyncTest.importsTheWholeList` |

**Nada del bloque 3 está verificado en dispositivo todavía.**

## Riesgos

- La búsqueda de fuente revisa ahora más obras (también las que se quedan cortas): puede tardar más.
  Sigue siendo de una en una y solo al pulsar «Importar» o «Buscar fuente».
- El estado de disponibilidad depende de la última revisión de capítulos; si una fuente numera raro
  (capítulos «0», especiales), puede salir «incompleta» o «al día» sin serlo.
- Filtrar extensiones en el móvil solo es tan bueno como sus datos: obras sin géneros o sin país no se
  pueden filtrar (el aviso lo dice).
- La propuesta de fuente guarda la ficha de la obra propuesta; si la fuente cambia la URL, al aceptarla
  puede fallar (se puede buscar a mano con «Buscar en otras fuentes»).
- Las etiquetas explícitas de las fuentes como clasificación +18: decisión pendiente de confirmar.

## Qué comprobar en el móvil (v1.0.49)

1. Antes de actualizar, hacer una copia manual. Actualizar sin desinstalar; la app abre.
2. Biblioteca: las mismas 45 obras; los filtros en dos filas («Todos los estados» | «Todos los
   formatos», y debajo el orden a todo el ancho), sin tener que deslizar.
3. **Identidad**: en una obra con varias fuentes, apuntar el código «Identidad en Shiori», cambiar de
   fuente («Buscar en otras fuentes») y comprobar que el código es el mismo y que estado, progreso y
   vínculo siguen.
4. Ficha de una obra: la línea «Disponibilidad: …». En una de las que decían «8 capítulos en español»
   y vas más avanzado: «Traducción incompleta».
5. Ajustes → MyAnimeList → «Buscar fuente»: al terminar, la lista de obras sin fuente y de las que
   tienen otra fuente con más capítulos; en su ficha, «Cambiar a esta fuente» o «Descartar».
6. Vincular con MyAnimeList escribiendo «Campo de Batalla Superhumano»; y pegando un enlace de
   MyAnimeList; y escribiendo un número.
7. Explorar → «Todas las fuentes» con un género: salen también obras de tus extensiones y el aviso.
8. «+18»: encenderlo, cerrar la app y volver: sigue encendido. Con él apagado no salen obras +18.
9. Copias: Ajustes → Copia de seguridad: frecuencia, cuántas se conservan, tipo de cada copia.
10. Notificaciones de capítulos nuevos: siguen llegando (El Mago Infinito).
11. El aviso de actualización nuevo se verá al actualizar desde esta versión a la siguiente.

---

# Correcciones tras la evaluación de la v1.0.49 (v1.0.51)

El bloque 3 quedó **aprobado provisionalmente** tras las pruebas en el móvil de la v1.0.49 (ver la
tabla de estado), pendiente de estas correcciones y de una segunda auditoría externa. La base de
datos no cambia (sigue en v10): no hay migración.

## Decisiones confirmadas tras la v1.0.49

- **+18**: además de MangaDex y MyAnimeList, cuentan las etiquetas de la propia fuente que indican
  contenido sexual adulto: hentai, porno/pornografía, smut, erótico/erótica, «Contenido sexual»,
  «Adulto» y «+18» (comparadas enteras, sin tildes). Romance, ecchi, maduro (mature), violencia, gore
  y «Young Adult» no cuentan. Tres estados (adulto, no adulto, desconocido); las desconocidas se ven
  con normalidad, así que alguna obra adulta sin clasificación fiable puede seguir apareciendo.
  *A revisar*: «Adulto» se interpreta como contenido sexual (como en MangaUpdates); si alguna fuente
  lo usa para obras solo violentas, se verían ocultas de más.
- **Investigación de etiquetas**: las extensiones de Mihon no tienen un campo de clasificación por
  obra; lo único que dan son los géneros/etiquetas de la ficha y la marca +18 de la extensión entera
  (que ya se usaba). Shiori ya leía las etiquetas; faltaba contar «Adulto», «+18» y «Erótico».
- **Biblioteca, Historial, Descargas y Lector** no ocultan obras por el filtro +18. El filtro se aplica
  en Explorar y en la búsqueda de otras fuentes; los destacados de Inicio siguen siendo aptos para
  todo público; el botón se recuerda.
- **GitHub**: no se borran versiones durante el desarrollo.
- **Copias**: 7 automáticas por defecto; se respeta la elección del usuario (3).

## C1. Discrepancia de capítulos («I Killed the Main Player»)

Comprobado con la API pública de MangaDex: la obra (MyAnimeList nº 165028, MangaDex
`a4896718-…`) tiene en MangaDex 8 capítulos en español (del 1 al 9) y 58 en todos los idiomas. Es la
fuente activa de esa obra en Shiori, así que «su fuente llega al cap. 9» es correcto. Tatakai usa
Mangas.in (unos 141). El problema real es que Shiori **no encontró** la obra en Mangas.in.

Revisado punto por punto:

| Punto | Resultado |
|---|---|
| Identidad y referencia usadas | La fuente activa (MangaDex). Ahora se ven en «Información técnica» |
| Versión de la extensión | Se muestra en el diagnóstico |
| Edición e idioma | MangaDex: solo `es` y `es-la`; extensiones: solo fuentes en español |
| Paginación | MangaDex: páginas de 500 hasta el total, sin repetidos (prueba con 3 páginas). Extensiones: la lista entera la da la extensión (sin páginas en Shiori) |
| Límites o truncamientos | Ninguno: solo se descartan capítulos ilegibles o repetidos (la misma dirección dos veces); distintas traducciones del mismo número se conservan |
| Caché | La de capítulos es solo de la sesión; el diagnóstico compara lo que había en memoria con lo que devuelve ahora |
| Capítulos y volúmenes | **Corregido**: «Vol. 2 - 15», «Tomo 3 - 15», «Temporada 2 - 7» o un número en el título de la obra se tomaban como número de capítulo cuando la fuente no daba el número |
| Decimales | **Corregido**: 12.1 de una extensión salía 12.100000381469727 |
| Motor de extensiones | Sin cambios: la extensión devuelve la lista; Shiori solo la convierte |
| Resultado de la extensión frente al de Shiori | El diagnóstico muestra «devueltos por la fuente» y «mostrados en Shiori», con los descartes y por qué |

**Diagnóstico de capítulos** (ficha → «Información técnica» → «Diagnóstico de capítulos»): solo lee,
no cambia nada, y el texto se puede copiar. Incluye versión de Shiori, identificador, número de
MyAnimeList, progreso, fuente activa (con versión de la extensión y referencia), capítulos devueltos
y mostrados, números distintos, sin número, rango, nombres de los primeros y últimos capítulos, lo
guardado en la biblioteca (último capítulo y última revisión), y, para cada extensión (las 30 más
usadas como mucho), qué devolvió con cada título: resultados, ninguno, **error o tiempo agotado**.
De las obras con el mismo título, lee sus capítulos.

**Datos que hacen falta para cerrar C1** (sin ellos no se puede saber qué devuelve Mangas.in, porque
la web no es accesible desde el entorno de desarrollo y no se ejecutan extensiones fuera del móvil):
1. En Tatakai, el título exacto con el que aparece la obra en Mangas.in.
2. En Shiori v1.0.51, en la ficha de «Yo maté al jugador de la academia»: «Información técnica» →
   «Diagnóstico de capítulos» → «Copiar», y pegar el texto.

No se inventan capítulos ni se cambia el progreso: si una fuente tiene menos, la ficha lo dice.

## C2. «Buscar en otras fuentes»

Causas encontradas en el código (no en la extensión):
- Se buscaba solo el texto del cuadro, una vez, en cada fuente.
- Una fuente que fallaba o tardaba más de 12 s quedaba como «sin resultados», sin aviso.
- La variante sin apóstrofo («The Espers Game») se descartaba por parecerse a la original.

Ahora:
- Sin cambiar el texto, prueba hasta 3 títulos conocidos de la obra (el de la fuente, los
  alternativos, los alias guardados y el de MyAnimeList) y su versión sin signos; con otro texto,
  ese y su versión sin signos.
- MangaDex también con los dos primeros títulos.
- Dice al final qué fuentes no respondieron («no se sabe si la tienen»).
- Cada resultado dice con qué título se encontró si no es el escrito.

La búsqueda automática («Buscar fuente») ya probaba varios títulos; ahora también la versión sin
signos.

## C3. MyAnimeList: títulos alternativos y modalidades

- Búsqueda: el texto y sus variantes, los títulos guardados (alias, de MyAnimeList) y, **sin
  depender de MangaDex**, los títulos que da la fuente de la obra (título y alternativos). MangaDex
  sigue siendo una ayuda más para títulos en español.
- Casos de la v1.0.49: «Campo de Batalla Superhumano» se buscó en «Buscar en otras fuentes», que es
  otra ventana; en la de MyAnimeList se encuentra vía MangaDex. «Blinker Genio de la Academia
  Mágica» no existe en MyAnimeList ni en MangaDex: se busca «Blinker» y se guarda el título como
  alias.
- **Modalidades** (botones encima del cuadro): Título (por defecto), Número y Enlace. Por título,
  «86» es un título; un enlace de MyAnimeList o «id:154692» se reconocen solos. Por número acepta
  también un enlace.
- **Limitación**: MyAnimeList no busca textos de menos de 3 letras; «86» se encuentra por MangaDex
  o escribiendo el título completo («86 Eighty-Six»). La ventana lo explica.
- Nada se vincula solo; los alias se guardan y se reutilizan.

## C4. Identidad visible

Ficha → «Información técnica» (plegada; enseña los 8 primeros caracteres):
- **Identificador de Shiori** completo (`w:…`), con botón para copiarlo. No cambia al cambiar de fuente.
- **MyAnimeList**: su número, aparte.
- **Referencias de proveedores**: cada una con su nombre, su referencia y cuál es la activa.
- «Copiar todo» y «Diagnóstico de capítulos».

La línea de disponibilidad pasó arriba, debajo de los botones (antes estaba al final, debajo de
todos los capítulos). La arquitectura de identidad no cambia.

## C5. Copias de seguridad y restauración

- Cada copia con icono y color de su tipo:
  - automática (se borra sola cuando hay más de las elegidas);
  - manual (no se borra sola);
  - protegida, previa a una migración (base de datos completa en la carpeta privada; no se restaura
    desde la app ni se borra sola);
  - guardada en un archivo;
  - solo fuentes;
  - antigua o sin clasificar (nunca se borra sola).
- Cada copia muestra fecha, tamaño, versión y formato cuando se pueden leer.
- «Abrir la carpeta»: abre la carpeta elegida con el gestor de archivos, si lo permite; si no, lo
  dice. Nunca se exponen los archivos internos de Shiori.
- Retención: con 3, quedan como mucho 3 automáticas reconocidas. No se borran manuales, protegidas,
  sin clasificar ni archivos ajenos (prueba con un `foto.jpg` en la carpeta).
- Restaurar ahora dice, por tipo (obras, capítulos con progreso, historial, vínculos), cuántos había
  en la copia, cuántos eran nuevos, cuántos se actualizaron (fusionados porque la copia tenía algo más
  reciente) y cuántos ya estaban al día. Lo examinado no se presenta como restaurado.
- Repositorios y extensiones: «ya estaban todos; no había nada nuevo que añadir».
- Nunca dos puntos seguidos.

## C6. Notificaciones

Sin cambios en el código; prueba nueva (`NotificationsTest`) con un servidor simulado:
- un aviso por obra de Shiori;
- el mismo capítulo en dos traducciones avisa una vez (un capítulo);
- sin novedades no se repite;
- un capítulo nuevo después vuelve a avisar;
- al cambiar de fuente, los capítulos de la nueva no avisan ni cuentan como «nuevos»;
- un capítulo nuevo de verdad en la nueva fuente sí avisa, con la misma identidad.

Las ampliaciones (temporadas, hiatus, historial de avisos, configuración) siguen en su fase.

## Pruebas de la v1.0.51

110 pruebas, 0 fallos, 1 omitida (necesita internet); Android Lint sin errores (35 avisos de tipos ya
existentes).

| Qué | Prueba | Tipo |
|---|---|---|
| Listado largo (141 capítulos sin número de la fuente), disponibilidad con progreso 140 | `ChapterSourcesTest.longListArrivesWhole` | Simulado (fuente simulada) |
| Decimales | `ChapterSourcesTest.decimalsKeepTheirValue` | Automática |
| Ediciones/traducciones y repetidos | `ChapterSourcesTest.editionsAndRepeatsAreCountedApart` | Simulado |
| Tomos, temporadas y números en el título | `ChapterSourcesTest.volumesSeasonsAndTitlesAreNotChapterNumbers` | Automática |
| Paginación de MangaDex (3 páginas, repetido entre páginas, capítulo externo) | `ChapterSourcesTest.mangaDexFeedIsReadPageByPage` | Simulado (servidor simulado) |
| Variantes sin signos | `ChapterSourcesTest.searchTriesTitlesWithoutSigns` | Automática |
| MyAnimeList por título, número y enlace; «86» como título | `MalSyncTest.findsByMalNumberOrLink`, `numericTitlesAreSearchedAsTitles` | Simulado |
| Títulos de la fuente sin MangaDex | `MalSyncTest.usesTheSourceTitlesWithoutMangaDex` | Simulado |
| Restauración: nuevas, actualizadas, al día | `BackupTest.restoresNewFormatOntoExistingWorks` | Simulado |
| Mensaje sin dobles puntos | `BackupTest.restoreMessageHasSinglePeriods` | Automática |
| Retención 3 sin tocar manuales, protegidas ni archivos ajenos | `BackupTest.keepsOnlyTheNewestAutomaticBackups` | Simulado |
| +18 con etiquetas de la fuente | `Block3Test.adultRatingIsReliableOnly` | Automática |
| Notificaciones | `NotificationsTest` | Simulado |

**Nada de la v1.0.51 está verificado en el móvil todavía.**

## Riesgos

- C1 sigue abierto hasta tener el diagnóstico del móvil.
- «Buscar en otras fuentes» hace ahora hasta 3 consultas por fuente: con muchas extensiones tarda
  más. Se para en cada fuente al encontrar el mismo título.
- El diagnóstico consulta hasta 30 extensiones con 2–4 títulos: puede tardar un minuto.
- «Adulto» como etiqueta +18 puede ocultar de más si alguna fuente lo usa para obras solo violentas.
- «Abrir la carpeta» depende del gestor de archivos del móvil.
- La numeración de capítulos sin número de la fuente sigue siendo una deducción del nombre.

## Qué comprobar en el móvil (v1.0.51)

1. El aviso de actualización al pasar de la v1.0.49 a esta: tres botones en columna, del mismo ancho,
   texto a la izquierda, sin moverse al descargar.
2. Ficha de El Mago Infinito → «Información técnica»: copiar el identificador de Shiori, cambiar de
   fuente y comprobar que es el mismo (y que MyAnimeList sigue siendo 154692).
3. «Yo maté al jugador de la academia»: «Diagnóstico de capítulos» → «Copiar» y enviarlo, y el título
   con el que aparece en Mangas.in en Tatakai.
4. «Buscar en otras fuentes» en esa obra sin cambiar el texto: qué encuentra y si avisa de fuentes
   que no respondieron.
5. MyAnimeList: «Campo de Batalla Superhumano» por título; un número en «Número»; un enlace pegado;
   «86 Eighty-Six».
6. Explorar con +18 apagado: ¿siguen saliendo «La tienda de placer» y similares? (si siguen, el
   diagnóstico o la ficha dirán qué etiquetas trae la fuente).
7. Copias: los tipos con su icono, «Abrir la carpeta» y, tras la próxima copia automática, que quedan
   3 automáticas.
8. Restaurar una copia: el mensaje nuevo (nuevas / actualizadas / ya al día) y sin «..».
9. Notificaciones de capítulos nuevos cuando salga alguno.
