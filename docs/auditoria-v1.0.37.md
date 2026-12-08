# Auditoría técnica de Shiori v1.0.37: hallazgos y seguimiento

Documento de referencia permanente. La auditoría externa revisó la v1.0.37 (commit 1bef58e). Este
archivo recoge el diagnóstico sobre la v1.0.39 y el estado de cada hallazgo hasta cerrarlo.

## Niveles de verificación

- **Implementado:** el cambio está en el código y compila.
- **Probado (simulado):** pasan pruebas automáticas con base de datos en memoria, fuentes falsas o
  cifrado simulado (Robolectric). No demuestra que funcione con proveedores reales ni en un móvil.
- **Verificado en dispositivo:** comprobado en un móvil Android real y, si aplica, con proveedores
  reales (MyAnimeList, MangaDex, extensiones). Lo confirma el usuario.

Ninguna corrección se da por cerrada solo con pruebas simuladas. Que algo «siga funcionando» en el
móvil demuestra continuidad funcional, no el detalle interno (por ejemplo, cómo se guarda un dato):
eso se anota aparte y solo cuenta como verificado si se comprobó ese detalle.

## Estado de los hallazgos

| # | Hallazgo | Estado | Versión | Archivos | Pruebas |
|---|---|---|---|---|---|
| 5.1 | La copia completa no incluye `mal_links` | **Verificado en dispositivo** (restauración sobre la instalación existente: 73 vínculos). **No probado en instalación limpia** | v1.0.41 | `data/backup/BackupManager.kt`, `data/mal/MyAnimeList.kt` | `BackupTest.restoresLocalProgressAndMalTracking`, `restoresOldFormatWithoutMalLinks`, `malLinkMergeNeverLosesProgress` |
| 5.2 | Compatibilidad con copias anteriores | Probado (simulado) | v1.0.41 | `data/backup/BackupManager.kt` | `BackupTest.restoresOldFormatWithoutMalLinks`, `rejectsOtherFiles` |
| 5.3 | Tokens de MyAnimeList sin cifrar | Implementado y probado (simulado). En el móvil: **continuidad funcional verificada** (sigue conectado y sincroniza tras actualizar). **Almacenamiento interno sin verificar**: pendiente de «Revisar vínculos» → «Sesión en este móvil» (v1.0.45) | v1.0.41 | `data/mal/TokenCipher.kt`, `data/mal/MyAnimeList.kt` | `MalTokensTest` (3) |
| 5.4 | Tokens fuera de las copias | Probado (simulado); en el móvil no se abrió el archivo | v1.0.41 | `res/xml/*_rules.xml` (ya estaba), `BackupManager.kt` | `BackupTest.restoresLocalProgressAndMalTracking` (la copia no contiene las llaves) |
| 5.5 | Desconectar MyAnimeList borraba todos los vínculos (hallado en este diagnóstico) | Probado (simulado) | v1.0.41 | `data/mal/MalSync.kt`, `data/mal/MyAnimeList.kt` | `MalSyncTest.disconnectKeepsTracking` |
| 5.6 | Copias automáticas en la carpeta elegida (SAF) | **Verificado en dispositivo** (copias del 7-12 y de la 1:24 en «Copia Shiori») | — | — | — |
| E1 | Obras de fuentes con «Manga» en el nombre (MangasIn…) marcadas como manga: Mago Infinito se leía de derecha a izquierda (hallado al probar la v1.0.41) | Implementado y probado (simulado). Pendiente en dispositivo: abrir Mago Infinito | v1.0.43 | `data/extensions/ExtensionCatalog.kt`, `data/extensions/ExtMeta.kt`, `data/local/Database.kt`, `data/MangaRepository.kt`, `data/mal/MalSync.kt`, `MangaApp.kt` | `MalSyncTest.fixesKindGuessedFromTheSourceName`, `ThemeAndDownloadsTest.sourceNamesGiveTheKind` |
| 5.7 | Mezcla de cuentas de MyAnimeList: los vínculos no sabían de qué cuenta eran; al conectar otra cuenta se le enviaba el seguimiento de la anterior (hallado en la revisión del bloque 1) | Implementado y probado (simulado). Pendiente en dispositivo | v1.0.45 | `data/mal/MyAnimeList.kt`, `data/mal/MalSync.kt`, `data/backup/BackupManager.kt`, `data/local/Database.kt` (v8), `MangaApp.kt`, `ui/settings/SettingsScreen.kt` | `MalSyncTest.oldSessionAdoptsItsLinks`, `anotherAccountDoesNotGetTheOldTracking`, `importDoesNotDuplicateOtherAccountWorks`, `BackupTest.malLinkMergeKeepsAccountsApart`, `LibraryTest.migratesFromVersion3` (3 → 8) |
| 5.8 | 45 obras restauradas frente a 73 vínculos con MyAnimeList | Investigado en el código; herramienta de revisión implementada y probada (simulado). Pendiente: ver los números reales en el móvil | v1.0.45 | `data/mal/MalSync.kt` (`review`), `ui/settings/SettingsScreen.kt` | `MalSyncTest.reviewExplainsTheLinks` |
| 2 | Identidad propia de las obras | Pendiente (bloque 2) | — | — | — |
| 1, 3 | Independencia de MangaDex y MyAnimeList | Pendiente (bloque 3) | — | — | — |
| 4 | +18 en tres estados y botón recordado | Pendiente (bloque 3) | — | — | — |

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

**Pendiente:** abrir Ajustes → MyAnimeList → «Revisar vínculos» en el móvil y anotar los números
reales aquí.

## Pendientes para fases posteriores (anotados, no implementados)

| Asunto | Estado | Fase |
|---|---|---|
| Mago Infinito se leía como manga (de derecha a izquierda) | Corregido en código en la v1.0.43 (E1); pendiente de verificar en el móvil | Verificación con la v1.0.45 |
| Carga lenta de algunos capítulos | Sin reproducir; falta saber la fuente y el capítulo | Por investigar cuando se repita |
| Quitar una obra de Shiori no la quita de MyAnimeList | Comportamiento actual a propósito. Más adelante, opciones explícitas: quitar solo de Shiori, solo de MyAnimeList o de las dos. **Nunca borrado remoto automático** | Fase posterior a los bloques de la auditoría |
| Corregir a mano el formato de una obra (manga, manhwa, manhua) cuando los metadatos están mal | Anotado | Fase posterior a los bloques de la auditoría |

---

# Diseño propuesto del bloque 2: identidad propia de cada obra (pendiente de aprobación)

**Situación actual.** El identificador de una obra es el de su fuente (UUID de MangaDex,
`ext:<fuente>:<url>` o `mal:<número>`) y aparece en 6 tablas, en el modo de lectura de cada obra y
en las descargas. Cambiar de fuente obliga a crear otra obra y borrar la vieja.

**Modelo nuevo (base de datos v9)**
- `library.mangaId` pasa a ser el **id permanente de Shiori**: `w:<uuid>` para todas las obras.
  Nunca cambia.
- Nueva tabla `work_refs (workId, kind, provider, ref, priority, confirmed, addedAt)`. Guarda las
  referencias de cada obra:
  - `kind = READ`: fuentes de lectura (MangaDex, extensiones). Puede haber varias; la de mayor
    prioridad es la activa.
  - `kind = TRACK`: servicios de seguimiento (MyAnimeList hoy; preparado para otros).
  - `confirmed = false`: coincidencia dudosa, nunca se usa sin que la confirmes.
- `mal_links` sigue, pero colgada del id permanente.
- Los datos propios de una fuente se quedan con el id de la fuente, porque describen a la fuente y
  no a la obra: `readability` y `ext_meta`.
- Progreso aproximado: columna `readUpTo` en `library` («leído hasta el N»). Viene de MyAnimeList o
  de la fuente anterior, sin marcar capítulos sueltos. Los capítulos por debajo se ven como «leído
  (aprox.)». Los que abres en el lector quedan como leídos seguros.

**Migración 8 → 9 (sin pérdidas)**
1. **Antes de migrar**, se copia el archivo de la base de datos entero a la carpeta privada. Si
   elegiste carpeta de copias, también a esa carpeta. Ajustes ofrecerá «Volver a la base de datos
   anterior» hasta que confirmes que todo está bien.
2. Cada obra de la biblioteca recibe su `w:<uuid>` y una referencia `READ` a su fuente actual. Las
   «Sin fuente» no tienen ninguna; su `mal:<n>` pasa a una referencia `TRACK`.
3. Se cambia el id en `chapter_progress`, `history`, `chapter_reads`, `downloads` y `mal_links`.
   Las filas del historial y las estadísticas de obras que ya no están en la biblioteca reciben
   también un id permanente, para no perderlas.
4. Las descargas guardan su carpeta actual en una columna nueva: **no se mueve ningún archivo**.
5. Los modos de lectura por obra (`reader_mode_<id>`) se pasan al id nuevo.
6. Comprobación final: mismo número de filas en cada tabla. Si algo no cuadra, la migración se
   aborta y la app sigue con la base de datos copiada.

**Cambio de fuente (`moveToSource`)**
- Solo añade o activa una referencia `READ`: el id, el historial, las estadísticas, las descargas y
  MyAnimeList no se tocan.
- Capítulos:
  - Mismo número en las dos fuentes = equivalencia **confirmada**: se marca como leído.
  - Lo demás no se marca: queda como progreso **aproximado** (`readUpTo`). Si leíste el 1 y el 50,
    en la fuente nueva se marcan el 1 y el 50, y «leído hasta el 50» se muestra como aproximado,
    sin rellenar del 2 al 49.
- Ninguna fusión automática: si dos obras de la biblioteca apuntan a la misma fuente o a la misma
  obra de MyAnimeList, se avisa y eliges tú.

**Pantallas.** Ficha, lector, biblioteca, inicio, historial, calendario y descargas reciben el id
permanente. Desde Explorar se abre una obra por el id de su fuente: si ya está en tu biblioteca, se
muestra esa obra.

**Copias de seguridad.** El formato 3 incluye `work_refs` y `readUpTo`. Las copias de formato 1 y 2
se convierten al restaurarlas (cada id antiguo pasa a su obra).

**Pruebas previstas (simuladas).** Migración con una base de datos v7 real de prueba, con todas las
tablas llenas y comprobando cada dato:
- obra «Sin fuente»;
- obra con descargas;
- obra con modo de lectura propio;
- historial de una obra ya borrada;
- cambio de fuente con saltos de capítulos;
- restauración de copias de formato 1, 2 y 3.

**Riesgo principal.** Es el cambio más grande hecho hasta ahora: toca casi todas las pantallas. Por
eso la copia previa y la opción de volver atrás.
