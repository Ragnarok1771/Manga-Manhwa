# M1.1 — Calendario, publicaciones y avisos (Anexo II)

Estado: **Implementado y probado automáticamente** (simulado, en Robolectric). **Pendiente de comprobar
en el móvil**: ninguna de estas pruebas se ha hecho en el teléfono ni en un emulador.

Sin excepciones por título: todo funciona igual para todas las obras. En este documento no se citan
obras de la biblioteca del usuario.

## 1. Qué había mal y por qué (investigación)

| Problema observado | Causa encontrada en el código | Corrección |
|---|---|---|
| Salen obras finalizadas, terminadas, abandonadas y de «Plan para leer» | El Calendario metía **toda** la biblioteca, sin mirar el estado personal ni el de publicación | Filtro por estado personal y de publicación (§3) |
| Obras activas «Sin día fijo» | El cálculo antiguo usaba solo las fechas de la fuente de los últimos 90 días (3 días distintos como mínimo). Sin fechas en la fuente (muchas extensiones) salía **siempre** «Sin día fijo»; además no apartaba las importaciones de golpe | Historial propio de publicaciones con la fecha real y la de detección (§4) |
| Una obra con el día bien puesto no avisó (caso del sábado 12/12/2026) | **Sin confirmar en el móvil.** Hipótesis por orden de probabilidad: (1) se abrió la ficha antes de la revisión de fondo: hasta ahora la ficha apuntaba el capítulo como «visto» y no avisaba; (2) el capítulo salió primero en otra fuente vinculada; (3) Android retrasó la revisión periódica (cada 6 horas); (4) avisos desactivados o sin permiso (quedaba «no avisado» sin decir por qué) | Abrir la ficha ya no se come el aviso; cada aviso no enviado dice por qué; revisión cada hora el día previsto; fuentes alternativas (§5-§7). El diagnóstico de la ficha dirá cuál fue la causa |
| Una obra avisó pero sigue «Sin día fijo» (caso del domingo 13/12/2026) | **Sin confirmar en el móvil.** Lo más probable: la fuente no da fechas o hay menos de 3 publicaciones en 90 días, así que el cálculo antiguo no podía dar día aunque la detección funcionara | El historial de detecciones sirve para el ritmo (con confianza baja si solo hay detección) |

**Cómo confirmarlo en el móvil**: ficha de la obra › Publicación › «Diagnóstico de publicaciones» › Copiar.
Dice el estado del aviso (pendiente, avisado, visto o no avisado), por qué no se avisó, por qué vía se
detectó, la fecha real y la de detección, y el ritmo con su procedencia.

## 2. Tres estados separados

- **Publicación original**: en publicación, finalizada, hiatus, entre temporadas, cancelada, pendiente de
  publicación o desconocida. Se usa, por este orden: la corrección manual, **MyAnimeList** (solo con la
  identidad confirmada, la referencia «mal:» de la obra) y lo que dice la fuente activa (MangaDex o la
  extensión). Se guarda la procedencia y la fecha de comprobación. Un fin de temporada no es el fin de la
  obra; meses sin capítulos no la dan por terminada. AniList: el estado se guarda con su procedencia, así
  que añadir AniList en M6 es una procedencia más (no se adelanta nada de M6).
- **Lectura personal**: el estado de la biblioteca (Leyendo, En pausa…). Nunca se cambia aquí, ni en
  MyAnimeList.
- **Traducción**: completa, pendiente o desconocida. Solo se calcula con la obra terminada. Compara el
  número de capítulos de MyAnimeList con la **cobertura narrativa** de la fuente activa: último capítulo de
  la historia, huecos, capítulos partidos incompletos y si empieza después del 1 (los avisos, extras,
  reseñas y duplicados no cuentan). Con la numeración por tomos o sin el número de MyAnimeList queda
  «desconocida» (no se adivina).

## 3. Qué obras sigue el Calendario

| Estado personal | Calendario y avisos | Comprobación periódica |
|---|---|---|
| Leyendo | Sí | Habitual |
| En pausa | Sí (se puede quitar en Ajustes) | Habitual |
| Plan para leer | No (se puede activar en Ajustes; desactivado de serie) | Ninguna |
| Completado | No | Ninguna |
| Abandonado | No | Ninguna |

Además: finalizada o cancelada **con la traducción completa** → no se sigue. Finalizada con traducción
pendiente → se sigue. Finalizada sin saber la traducción → se sigue, una vez al día. Hiatus o entre
temporadas → se sigue, una vez al día y sin fecha inventada.

Excluir una obra **no borra nada** (ni historial, progreso, valoraciones, descargas ni vinculaciones) y no
toca MyAnimeList. Si tiene **descarga automática**, se sigue comprobando una vez al día para la descarga,
aunque no salga en el Calendario ni avise. Al cambiar el estado personal, el Calendario cambia al momento.

## 4. Ritmo de publicación (detección en el móvil)

Cada revisión apunta en un **historial de publicaciones** (tabla `release_history`) cada capítulo de la
historia, una vez por capítulo (las partes y las traducciones de otro grupo son el mismo), con:
- la **fecha real** que da la fuente, si la da;
- la **fecha de detección** de Shiori;
- si es «de golpe» (`bulk`): lo que ya había en la primera revisión, tras restaurar una copia o un
  capítulo antiguo que llega tarde. Su detección no dice nada del ritmo.

El cálculo (`PublicationPattern`):
- últimos 180 días, hasta 16 días de publicación; varios capítulos el mismo día cuentan como uno; **4 o
  más el mismo día son una importación** y se descartan;
- **semanal**: 4 publicaciones o más, la mayoría (60 %) el mismo día; **quincenal** y **mensual**: 3 o
  más; **varios días por semana**: 6 o más con 2 a 4 días habituales;
- **una sola publicación nunca fija un día**;
- si solo hay fechas de detección, la confianza es **baja**; con fechas reales, media o alta;
- lo publicado a menos de 2 horas de la medianoche cuenta también para el día de al lado;
- si las 4 últimas cambian de día, manda el día nuevo;
- se recalcula en cada revisión y, sin peticiones, al cambiar la zona horaria del móvil.

**Programación a mano** (ficha › Publicación › Programar a mano): semanal, quincenal, mensual o irregular,
uno o varios días y fecha de referencia para la quincenal y la mensual. Manda sobre la detección y sale
como «Confirmada», pero **no prueba que haya salido nada**: no avisa. «Volver a automático» la quita.
**Corregir estado**: el estado de publicación a mano (o volver a MyAnimeList o la fuente).

No se ha añadido ninguna API nueva de fechas: MyAnimeList no da días de publicación, y no hay calendarios
oficiales públicos, gratuitos y fiables para la mayoría de obras. Se dice en «Limitaciones».

## 5. Calendario

- **Días**: cada obra sale en su próxima fecha. Las semanales, en sus días; las quincenales y mensuales,
  solo en su fecha (nunca cada semana).
- **Marcas**: *Confirmada* (puesta a mano o ritmo con confianza alta), *Estimada* (el resto),
  *Disponible* (hoy ha salido un capítulo de verdad), *Pendiente* (hoy es su día y aún no ha salido). Una
  fecha prevista **nunca** se convierte en «Disponible» ni avisa sola.
- **Otros**: «Hiatus o entre temporadas», «Sin día fijo» (con el motivo de cada obra), «Pendientes de
  revisar» y «No se siguen» (con el motivo). Ninguna obra desaparece: están todas accesibles.
- Ajuste «Mostrar fechas estimadas»: desactivado, lo estimado pasa a «Sin día fijo» explicándolo.
- El día de la ficha y el ritmo que usa Inicio salen del mismo cálculo.

## 6. Comprobaciones (frecuencia inteligente)

La tarea periódica que ya existía (una sola para todas las obras, `LibraryUpdateWorker`) se despierta
**cada hora** y solo revisa las obras a las que les toca:
- el **día previsto**: cada 1, 3 o 6 horas (Ajustes; 3 de serie);
- los demás días y sin fecha: cada 6 horas (como antes);
- hiatus, entre temporadas o terminada sin saber la traducción: una vez al día;
- no seguidas con descarga automática: una vez al día; no seguidas sin ella: nunca.

Android decide la hora exacta (batería, conexión): no se promete una hora concreta. La **actualización
manual** (deslizar en Biblioteca o Calendario) revisa todas las obras, también las no seguidas. Sin
conexión no se pregunta a nadie y nada queda dado por revisado. Si ya hay una revisión completa en
marcha, la periódica la espera en vez de repetir peticiones.

## 7. Fuentes alternativas vinculadas

Si la fuente activa no tiene capítulo nuevo, **el día previsto o con retraso** (pasó su intervalo y un día
más), se mira en las otras fuentes **ya vinculadas** de la obra: solo confirmadas, compatibles (nunca
novelas ni otras versiones marcadas como incompatibles), **como mucho 3**, de una en una, con 20 s por
fuente y **como mucho cada 6 horas** por obra. Se puede desactivar en Ajustes.

Si otra fuente lo tiene: se apunta el capítulo y el aviso dice dónde («Capítulo 41 nuevo (en Fuente B)»).
**No se cambia de fuente**, no se marca leído en la activa y **la descarga automática no descarga de esa
otra fuente**. Cuando llega a la fuente activa es el mismo capítulo: no se avisa otra vez.

## 8. Avisos

Siguen siendo independientes: detección, «Nuevo» hasta medianoche, notificación y descarga automática.

Cambios:
- **Abrir la ficha ya no se come el aviso.** Antes, lo que la ficha veía antes que la revisión quedaba
  «visto» y no avisaba (posible causa del caso del sábado). Ahora queda pendiente y se avisa; abrir la
  ficha solo quita los avisos **ya enviados** de esa obra.
- **Política de lectura**: si abres en el lector el capítulo del aviso antes de que salga, ese aviso
  sobra y no sale (queda apuntado: «Lo estabas leyendo»). Los demás capítulos de la obra se avisan
  aunque estés leyendo. La descarga no se ve afectada.
- Cada aviso no enviado dice **por qué**: avisos desactivados, sin permiso de Android, Android lo
  rechazó, obra no seguida (y el motivo) o restaurado de una copia.
- Un aviso por obra (con su número) bajo un resumen: no se sustituyen avisos de otras obras.
- Lo pendiente se avisa al terminar cada revisión y en la revisión periódica (cada hora): queda guardado
  en la base de datos, así que no se pierde al cerrar la app. Lo que detecta la ficha se avisa en la
  siguiente revisión.

## 9. Diagnóstico por obra

Ficha › Publicación › «Diagnóstico de publicaciones» (copiable). Solo lee lo guardado (sin peticiones,
sin credenciales). Incluye: identidad (8 caracteres y número de MyAnimeList), estado original con
procedencia y fecha, estado personal, traducción, inclusión o exclusión y motivo, nivel de comprobación,
ritmo con procedencia, confianza y número de publicaciones, próxima fecha, última y próxima comprobación,
fuente activa, alternativas consultables y última consulta, último capítulo visto y detectado, fecha real
y de detección de la última publicación, los últimos avisos (estado, vía, fecha de aviso, dónde se
encontró y por qué no se avisó), estado de los avisos y de la descarga automática, y la zona horaria.

## 10. Ajustes › Calendario y avisos

Incluir obras en pausa (sí), incluir Plan para leer (no), mirar en otras fuentes vinculadas (sí), mostrar
fechas estimadas (sí), frecuencia el día previsto (1, 3 o 6 horas; 3) y avisar de capítulos nuevos. Se
guardan en DataStore (se conservan al cerrar, reiniciar y actualizar) y van en las copias.

## 11. Copias de seguridad

Añadido sin cambiar el número de formato (las copias anteriores se siguen restaurando):
- `workTracking`: solo lo que no se puede recalcular (estados y programaciones puestos a mano);
- `releaseHistory`: el historial de publicaciones (para no perder el ritmo);
- `publicationEvents`: el registro de avisos (para no repetir avisos antiguos).

Al restaurar: lo del móvil manda; lo pendiente de la copia queda «no avisado» y las obras recuperadas
empiezan de nuevo su punto de partida (`latestChapter` vacío), así que **no hay avalancha de avisos** por
lo publicado desde la copia. La configuración del Calendario va con el resto de ajustes.

## 12. Base de datos

(Desde el cierre correctivo: versión **19**, ver §16.) Versión **18** (migración 17 → 18, solo añade): tablas `work_tracking` y `release_history` (con índice
por obra) y columnas `note` y `foundIn` en `publication_events`. Nada se borra ni se transforma.
Prueba: `MigrationV18Test` (una base v17 con avisos y biblioteca los conserva).

## 13. Pruebas

- `CalendarAcceptanceTest`: las **30 pruebas de aceptación** del Anexo II §27, numeradas igual (t01-t30),
  con datos controlados: fuente MangaDex simulada con fechas, MyAnimeList guardado en la base de datos,
  avisos en el gestor de notificaciones de Robolectric. **Simuladas**, no en el teléfono.
- `MigrationV18Test`: migración sin pérdida de datos.
- `M11ScreensTest`: capturas (Calendario hoy, otro día, «Otros», sección de la ficha, programación a mano,
  diagnóstico y Ajustes).
- Pruebas anteriores adaptadas a la nueva política de la ficha: `PublicationsTest` (abrir la ficha ya no
  quita el aviso pendiente) y `AutoDownloadsTest` (test 5).

## 14. Limitaciones

- MyAnimeList no da días de publicación: el día sale del historial (fechas de la fuente o de detección).
  Una obra nueva en la biblioteca necesita varias semanas de detecciones si su fuente no da fechas.
- El estado de publicación de la fuente activa se toma de la ficha ya cargada (al abrirla o la que guarda
  la app): las revisiones de capítulos no piden la ficha de la obra, para no duplicar peticiones.
- La comprobación de alternativas no compara versiones (idioma o edición) más allá de lo que ya hace el
  comparador de fuentes.
- La hora exacta de las comprobaciones la decide Android.

## 15. Comprobaciones pendientes en el móvil

1. Calendario: ya no salen las obras Completadas, Abandonadas ni de Plan para leer; están en Otros › «No
   se siguen» con su motivo.
2. Las obras finalizadas con todo traducido salen en «No se siguen»; las que tienen traducción pendiente
   siguen en el Calendario.
3. (Sustituida por el cierre correctivo, §16.6.) Tras unas semanas, menos obras en «Sin día fijo».
4. Un capítulo nuevo avisa aunque se abra antes la ficha de la obra.
5. Abrir el capítulo nuevo en el lector antes del aviso: el aviso no sale y el diagnóstico dice «Lo
   estabas leyendo».
6. Programar una obra a mano (p. ej. lunes) y volver a automático.
7. Corregir el estado de publicación y quitar la corrección.
8. Copiar el diagnóstico de publicaciones de las dos obras de los casos investigados y enviarlo.
9. Ajustes › Calendario y avisos: cambiar cada opción, cerrar y abrir la app, y comprobar que se conserva.
10. Restaurar una copia: sin avalancha de avisos.
11. Con descarga automática en una obra Completada: sigue descargando lo nuevo sin avisar.


## 16. Cierre correctivo de M1.1 (revisión de la v1.0.87)

### 16.1 Calendario vacío tras actualizar (P1) — causa comprobada

En la v1.0.87, tras la migración el historial de publicaciones empieza vacío y:
- una obra revisada antes de actualizar contaba como «comprobada» (`lastCheckedAt > 0`) aunque el
  seguimiento nuevo no tuviera ningún dato, y caía en «Sin día fijo»;
- la revisión periódica esperaba 6 horas desde la última revisión de la versión anterior;
- cada revisión reescribía el día de la biblioteca (`updateDay`) con «sin día» al no haber ritmo;
- con fuentes sin fechas, lo ya publicado se apuntaba como existente (sin fecha) y no servía para el ritmo.

Corrección (sin excepciones por título):
- **Día anterior como provisional**: se recupera el día que calculaba la versión anterior, de la
  biblioteca (obras aún no recalculadas) y de la **copia exacta de la base de datos previa a la
  migración** (`db-copias/…-v17-….db`, solo lectura). Se guarda aparte (`prevFrequency`, `prevDays`,
  `prevAt`, `prevSource`) y nunca pisa lo manual. Se usa, marcado **Provisional** y con su origen, solo si
  lo calculado de nuevo no da día (sin ritmo, o irregular con menos de 4 publicaciones) y caduca a los
  60 días de la última publicación que se conocía entonces. Si la copia no existe (instalación desde una
  versión con base de datos v18), no se inventa nada: la obra espera a la importación del historial.
- **Revisión prioritaria** al arrancar tras actualizar: las obras que se comprueban y no tienen historial
  importado se revisan ya (no a las 6 horas), de una en una por fuente y con el progreso a la vista, como
  la actualización de la Biblioteca. El Calendario sigue mostrando lo que sabía mientras tanto (prueba r03).
- La revisión ya no borra el día de la biblioteca cuando no hay ritmo.
- Las 37 obras «No se siguen» no se reincluyen: el criterio de inclusión no cambia.

### 16.2 Importación de fechas históricas

En la primera revisión de cada obra (una vez) se apuntan las fechas de los capítulos ya publicados de la
fuente activa (solo de su lista de capítulos: ninguna imagen). Si dan menos de 4 fechas en 180 días, se
miran hasta 3 fuentes vinculadas, confirmadas, compatibles y **en español**, y se completan solo las
fechas que faltan. Cada fecha guarda su tipo (`dateKind`): disponible en español (MangaDex), subido a la
fuente (extensión), disponible en otra fuente vinculada en español, o detección de Shiori. Nunca se usa
la hora de la revisión como fecha de publicación, ni fechas de la obra original, de otros idiomas, de
alta o edición de una ficha de catálogo. Se excluyen avisos, reseñas, duplicados, importaciones masivas y
**correcciones retroactivas** (capítulos con fecha posterior a la de otros más altos). La importación no
avisa ni descarga nada. El diagnóstico dice cuántas fechas se importaron y de dónde.

### 16.3 Niveles de confianza

| Marca | Cuándo |
|---|---|
| Oficial | Calendario oficial (ninguno se consulta todavía) |
| Manual | Programación del usuario |
| Habitual | Confianza alta (muchas publicaciones el mismo día) |
| Estimada | Confianza media |
| Provisional | 3 publicaciones semanales coherentes, o el día de la versión anterior |
| Irregular / Sin día fijo | Sin patrón, o 0-1 publicaciones (una sola no es patrón) |

### 16.4 Catálogos públicos

- **MangaUpdates** (API pública, sin cuenta): estado de publicación y capítulos de la obra original
  (solo si está terminada). Política de uso cumplida: atribución en la ficha y el diagnóstico, una
  petición cada 1,1 s como mínimo (de una en una), caché persistente (7 días; 3 sin resultado; 6 h tras
  un error) y consulta bajo demanda (al abrir la ficha, tras la revisión prioritaria y 5 obras por
  revisión periódica). Se puede desactivar (Ajustes › Calendario y avisos).
- Identidad: título exacto (sin el formato que añade MangaUpdates, «(Novel)»), formato compatible
  (una novela nunca es su adaptación), y autor (alta) o tipo/varios títulos (media). Con varias obras
  iguales, ninguna. Solo se usan identidades alta o media.
- Resolución: manual > coincidencia > diferencia menor (gana la ficha más reciente) > terminada frente a
  en publicación: solo decide una ficha reciente de identidad alta frente a otras de hace más de 180 días;
  si no, **«Pendiente de confirmar»** (la obra se sigue comprobando). No es una votación.
- No se usan recuentos globales ni lanzamientos en otros idiomas como disponibilidad en español.
- **AniList: no integrado.** Sus condiciones prohíben usar la API en servicios de listas o seguimiento
  que compitan con el suyo sin autorización. Se pedirá con la integración de cuentas (M6).
- Consulta real (13-12-2026, obras conocidas que no son de ninguna biblioteca): «One Piece» → Manga,
  en publicación, identidad alta (autor); «Solo Leveling» → Manhwa terminado, 200 capítulos, identidad
  media, sin confundirlo con su novela; «Omniscient Reader» → Manhwa en publicación; buscando la novela
  se elige la entrada «(Novel)», nunca el manhwa. Prueba `MangaUpdatesLiveTest` (`-DliveTests=true`).
- MyAnimeList: sin cambios (requiere el Client ID del secreto de GitHub; no se consultó desde aquí).

### 16.5 Avisos y cambios de estado

- Comportamiento aprobado sin cambios: solo se suprime el aviso del mismo capítulo abierto directamente
  en el lector (con su motivo); abrir la ficha no suprime nada; registro, NUEVO, aviso, descarga
  automática y progreso son independientes. Obras terminadas con descarga automática: sin cambios.
- Al pasar una obra a un estado seguido (p. ej. Plan para leer → Leyendo) se revisa enseguida si le
  faltan datos, sin avisar de lo publicado mientras no se seguía.

### 16.6 Casos investigados

- Caso A (sábado 12-12-2026, sin aviso) y caso B (domingo 13-12-2026, avisado pero «Sin día fijo»): sin
  el diagnóstico de esas obras no se afirma la causa. Lo que explica el código de la v1.0.87 para B: un
  aviso es una publicación detectada, y una sola publicación no es un patrón; con el historial vacío tras
  migrar, la obra quedaba sin día. Con el cierre, recibe el día anterior (provisional) o las fechas
  importadas. Para A hace falta su diagnóstico (estado personal, inclusión, nivel de comprobación,
  últimos eventos).

### 16.7 Base de datos v19

Migración 18 → 19, solo añade: columnas `prevFrequency`, `prevDays`, `prevAt`, `prevSource`,
`historyImportedAt` y `historyNote` en `work_tracking`; `dateKind` y `dateSource` en `release_history`;
tabla `external_meta` (caché de catálogos, no va en las copias). Antes de migrar se guarda la copia
exacta de siempre. Las copias de seguridad anteriores se restauran igual (prueba r22).

### 16.8 Repositorios y documentación

Gestor de repositorios: explicación, estado vacío, botón visible, dirección validada (solo https, con
dominio, sin espacios, no un .apk), nombre propio, compatibilidad (extensiones en español, +18, llave
de firma), favoritos, exportar/importar la lista (al importar se vuelven a comprobar la dirección y la
llave), guía de primeros pasos y diálogo de seguridad. Ningún repositorio incluido ni recomendado.
README reorganizado y guías para usuarios en `docs/usuario/`; índice en `docs/README.md`.

### 16.9 Pruebas

- `CierreM11Test` (r01-r12, r14-r19, r21, r22 y avisos n1-n4), `AutoDownloadsTest` (cierre13, cierre20,
  cierre23 y aviso 5), `RepoManagerTest` (r24, r25 y pantallas), `M11ScreensTest.calendarRightAfterUpdating`,
  `MigrationV18Test` (17 → 19). Todas **simuladas** (Robolectric, servicios falsos), no en el teléfono.

### 16.10 Comprobaciones pendientes en el móvil

1. Al abrir la versión nueva, las obras que tenían día vuelven a su día (marca Provisional) sin esperar.
2. La revisión prioritaria muestra su progreso y, al terminar, menos obras en «Sin día fijo».
3. Las 37 obras «No se siguen» siguen fuera.
4. Pasar una obra de Plan para leer a Leyendo: aparece en su día enseguida, sin avisos antiguos.
5. Ficha › Publicación: origen y confianza de la fecha, y estado de MangaUpdates con su atribución.
6. Copiar el diagnóstico de los casos A y B y enviarlo.
7. Extensiones: añadir un repositorio con nombre, ver su compatibilidad, exportar e importar la lista.
8. Pendientes de antes (fase previa y M1): tirones del lector vertical, capítulos completados,
   descarga automática (obra completa, pendientes, futuras), persistencia de suscripciones y
   preferencias, convivencia de descargas, lector y precarga, restaurar preferencias de descarga y
   avisos de obras distintas.

## 17. Revisión de la v1.0.89

Fechas con su precisión (una fecha sin hora ya no se lee como medianoche UTC: el domingo 13 no pasa a
sábado ni el jueves a miércoles), corrección de los historiales ya guardados, Calendario con la semana
pasada (lo publicado), hoy (disponible y pendiente) y las semanas siguientes (lo previsto), «No se
siguen» eliminado, búsqueda ampliada de fechas por tandas y reintentos acotados de la importación. La
marca «Oficial» de §16.3 pasa a llamarse **«Confirmada»** (sigue sin usarse). Base de datos v20 (solo
añade). Detalle, pruebas y comprobaciones para el móvil: `docs/revision-v1.0.89.md`.
