# Documento maestro de Shiori

Empezado al aprobarse el cierre funcional de la etapa C (v1.0.80, revisión externa con 8,8/10). Ordena
en bloques lo que queda por hacer. **Esta numeración organiza los bloques, pero no sustituye ni elimina
los requisitos aprobados antes** (ver «Aprobado para fases posteriores» en `docs/hoja-de-ruta.md`).
Cada bloque necesita la autorización del usuario. Con «SHIORI — Autorización de inicio de M1 y anexos
complementarios» quedan autorizados, **en este orden**: la **fase previa a M1** (Anexo I: fluidez del
lector e integridad del progreso), **M1** (descargas automáticas) y **M1.1** (Anexo II: calendario,
publicaciones y notificaciones). M2 se autorizó después («Cierre funcional de M1.2 e inicio de M2», su
complemento y la autorización de cierre). M3 se autorizó con «Aprobación funcional de M2 e inicio de M3» y su cierre con «Aprobación de M3-5 y autorización
del cierre M3-6». No se empieza M4 ni los siguientes hasta recibir la autorización expresa. Los
requisitos no se reducen por los límites de uso; si algo queda pendiente o bloqueado, se documenta.

## Orden de los bloques

| Bloque | Contenido | Estado |
|---|---|---|
| Previa | Fluidez del lector e integridad del progreso (Anexo I) | **Autorizada** — ver `docs/fase-previa-m1.md` |
| M1 | Descargas automáticas por obra | **Implementado** — ver `docs/m1-descargas-automaticas.md` (pendiente de comprobar en el móvil) |
| M1.1 | Calendario, publicaciones y notificaciones (Anexo II) | **Implementado** (pendiente de comprobar en el móvil; `docs/m1-1-calendario.md`) |
| M2 | Lector avanzado (con el cierre funcional de M1.2 y su complemento) | **Implementado** (pendiente de comprobar en el móvil; `docs/m2-lector-avanzado.md`, matriz en `docs/m2-matriz-pruebas.md`) |
| M3 | Biblioteca avanzada, valoraciones y reseñas (con las correcciones iniciales de M2) | **Implementado** (pendiente de comprobar en el móvil; `docs/m3-biblioteca-avanzada.md`, matriz en `docs/m3-matriz-pruebas.md`) |
| M4 | Colecciones manuales e inteligentes | Sin autorizar |
| M5 | Inicio, Explorar y Descubrir | Sin autorizar |
| M6 | AniList | Sin autorizar |
| M7 | Estadísticas y objetivos | Sin autorizar |
| M8 | Calendario y notificaciones avanzadas (lo que no entra en M1.1) | Sin autorizar |
| M9 | Personalización | Sin autorizar |
| M10 | Bienvenida y centro de tutoriales | Adelantado en la revisión de la v1.0.89 (hecho para las funciones actuales); en adelante, al día según la regla permanente de mantenimiento (abajo) |
| M11 | Presentación pública en GitHub | Adelantado en la revisión de la v1.0.89 (README y guías); en adelante, mantenerlo al día |
| — | Auditoría final | — |

Forma de trabajo: un bloque cada vez, en cambios diferenciados, con sus pruebas, su documentación y una
compilación publicada propia. Al terminar un bloque se entrega: resumen de cambios, archivos
modificados, pruebas automáticas, Lint, compilación release, capturas de las funciones nuevas,
limitaciones y comprobaciones pendientes para el móvil; y se detiene el trabajo. Si el límite de uso
interrumpe un bloque, se deja documentado su estado real, sin dar por hecho lo que no se ha probado.

## Regla permanente: mantenimiento de tutoriales y documentación

Recibida con «SHIORI — Regla permanente de mantenimiento de tutoriales y documentación» (durante M3). Es
**obligatoria para M3 y para todos los bloques, correcciones y actualizaciones futuras**, y forma parte de los
criterios de aceptación de cada uno. No sustituye ni reduce ninguna especificación ya autorizada.

**1. Mantenimiento de tutoriales.** Todo cambio que afecte a la experiencia del usuario incluye la
actualización del centro de tutoriales:

| Cambio | Qué se hace en los tutoriales |
|---|---|
| Funcionalidad nueva | Se crea su tutorial. |
| Funcionalidad modificada | Se actualiza el tutorial existente. |
| Rediseño completo de una pantalla | Se rehace su tutorial y se sustituyen instrucciones y capturas obsoletas. |
| Funcionalidad eliminada | Se eliminan los tutoriales que queden obsoletos. |
| Controles que cambian de sitio | Se actualizan instrucciones, capturas y accesos directos. |
| Corrección interna sin cambios visibles | No se crean tutoriales innecesarios. |

Nunca se acumulan tutoriales duplicados de versiones antiguas de una misma funcionalidad: hay un tema por
funcionalidad, con lo que hace la última versión.

**2. Conservación del centro de tutoriales.** Se mantienen la organización por categorías, el buscador, el
acceso sin conexión, las capturas al día, los accesos directos que funcionan, el seguimiento de temas
completados y la compatibilidad con los temas visuales. Un retoque menor conserva el estado de completado.
Un rediseño sustancial se señala como actualizado y el usuario puede volver a consultarlo; nunca se reinicia
todo el progreso por una actualización.

Cómo se aplica en Shiori (desde M3): cada tema tiene una **revisión** (`revision`, 1 de serie, en
`Tutorials.kt`). Los retoques menores no la cambian. Un rediseño sustancial la sube y explica qué cambió
(`changes`, obligatorio en ese caso). Quien ya había completado el tema lo sigue teniendo completado (cuenta
en «Completados»), pero lo ve marcado como **«Actualizado»** —en su fila, en su categoría y en «Actualizados
desde que los completaste» al principio del centro—, con el aviso de lo que cambió dentro del tema. Al volver
a abrirlo deja de señalarse. La revisión vista de cada tema se guarda en `tutorials_revisions`, que va en
las copias de seguridad con los temas completados; una copia antigua sin ese dato no borra nada. Primer caso:
«Zoom» del lector (revisión 2, por «Quitar zoom» y el desplazamiento con zoom en los modos de páginas).

**3. Documentación pública.** El mismo criterio vale para el README de GitHub, el manual de usuario
(`docs/usuario/`), las capturas y la documentación pública. El historial de versiones se conserva como
registro histórico; los manuales describen siempre la última versión publicada.

**4. Criterio obligatorio de entrega.** Antes de publicar cualquier versión se comprueba:

- que las funcionalidades nuevas están documentadas (tutorial y manual);
- que los tutoriales existentes siguen siendo correctos;
- que no quedan instrucciones obsoletas;
- capturas, enlaces y accesos directos;
- el índice de búsqueda y los contadores de temas.

Comprobaciones automáticas que lo apoyan (`TutorialsTest`): contenido real en cada tema, nada sin
implementar presentado como disponible, capturas y accesos directos existentes, búsqueda local, progreso
con revisiones, y que el índice público `docs/usuario/tutoriales.md` coincide con la app (mismos temas,
títulos, resúmenes, orden y contadores). Las pruebas no sustituyen la revisión del contenido: se revisa a
mano en cada entrega. El centro de tutoriales evoluciona junto con Shiori, no es una colección de
instrucciones de versiones anteriores.

## Regla permanente: guía de comprobación y resumen de cambios en cada entrega

Recibida con «SHIORI — Aprobación de M3-5 y autorización del cierre M3-6». Se aplica a **todas las versiones
finales y actualizaciones futuras**, junto con la regla de tutoriales y documentación.

**1. Guía de comprobación en el teléfono** (`checklist-telefono.md`; en M3, `docs/m3-checklist-telefono.md`), aparte
del informe técnico. Cada comprobación lleva:

1. el nombre de la funcionalidad;
2. si es nueva, modificada o corregida;
3. su ubicación exacta en Shiori;
4. los pasos concretos;
5. el resultado esperado;
6. el resultado incorrecto que cuenta como fallo;
7. el tiempo aproximado o las condiciones necesarias;
8. espacio para marcar Correcto, Error o Pendiente, con observaciones.

Con capturas reales donde ayuden y sin frases genéricas. Se organiza en: **A. Prioritarias** (cortas, para
evaluar y autorizar el bloque siguiente), **B. Completas** (todo lo nuevo o modificado), **C. Regresión** y **D. Uso
prolongado** (fallos intermitentes, sesiones largas y publicaciones futuras). No se pide repetir lo que ya
prueban las pruebas automáticas. No se obliga a borrar datos importantes: para operaciones destructivas o
remotas se recomienda una obra de prueba y una copia previa. Nada modifica la cuenta de MyAnimeList sin
autorización del usuario: esos puntos se marcan como opcionales.

**2. Resumen de cambios** (en M3, `docs/m3-novedades.md`), comprensible para el usuario: funcionalidades añadidas,
modificadas, rediseños, errores corregidos, limitaciones conocidas, lo pendiente de comprobar y dónde están los
controles nuevos. Distingue lo nuevo de lo que ya existía y no se limita a nombres de archivos.

Se conserva en todos los bloques: identidad permanente, progreso sin conexión, restauración del
lector, precarga, gestión de proveedores, MyAnimeList, notificaciones, copias de seguridad, seguridad
y contención de extensiones, compatibilidad ABI, R8 y modo seguro. No se cambia nada aprobado sin una
causa justificada. Sin servidores de pago, root, Shizuku ni dependencias de aplicaciones externas.
Shiori sigue siendo una app para teléfonos Android. El nombre y el icono no cambian.

## M1 — Descargas automáticas por obra (autorizado; implementado)

Cómo se ha hecho, pruebas y comprobaciones pendientes: `docs/m1-descargas-automaticas.md`.

### Botón en la ficha

- Botón de descarga automática en la ficha de cada obra, junto a «Orden» y «Localizar capítulo
  actual». Dice claramente si está activada o desactivada: icono reconocible, color de estado y
  descripción accesible. No se confunde con la descarga manual de un capítulo.
- Se activa obra por obra. En una instalación nueva, ninguna obra la tiene activada.
- Al activarla por primera vez se informa de la modalidad configurada y se pide confirmación antes de
  empezar una descarga grande.

### Ajustes → Descargas automáticas

- Solo dos modalidades (sin «solo nuevos» ni «próximos 3/5/10/20»):
  - **Obra completa**: todos los capítulos de la historia compatibles disponibles y los que se
    publiquen.
  - **Capítulos pendientes**: los capítulos de la historia disponibles que aún no se han terminado, y
    los que se publiquen.
- La modalidad general se aplica a las obras con la descarga automática activada.
- «Solo Wi-Fi», activado por defecto; al desactivarlo se permiten datos móviles.
- Las preferencias se conservan al cerrar Shiori, reiniciar el teléfono y actualizar la app.

### Publicaciones nuevas

- Se usa el registro existente (`PublicationLog`, `publication_events`). Un capítulo nuevo de una obra
  con descarga automática entra en la cola, la detecte la revisión periódica, la actualización manual
  de la Biblioteca, Inicio, Calendario o la ficha.
- Tres consecuencias independientes: etiqueta «Nuevo», notificación y descarga automática. Un evento
  visto (p. ej. detectado al abrir la ficha) también descarga: no depende del estado PENDING de la
  notificación. Desactivar las notificaciones, abrir la ficha, consultar la publicación o quitar la
  notificación no impiden la descarga.
- Además de reaccionar a lo nuevo, se **reconcilia** lo pendiente al activar la función y al
  recuperarse las condiciones (conexión, espacio): los capítulos que ya existían también se descargan
  según la modalidad.

### Cola y condiciones

- Se reutiliza el sistema de descargas existente (sin una segunda arquitectura si no hace falta), con
  WorkManager y las restricciones de Android en segundo plano.
- Cola persistente que sobrevive al reinicio; concurrencia limitada; respeto de los límites de cada
  proveedor; reintentos acotados; pausa sin conexión y reanudación con una conexión permitida; pausa si
  falta espacio; sin duplicados; se conservan las descargas completas y el progreso.
- No se promete descarga instantánea: ocurre cuando Shiori detecta la novedad y puede ejecutar la tarea.
- Con «Solo Wi-Fi», si se pierde el Wi-Fi se pausan las descargas automáticas: nunca datos móviles sin
  permiso. No se descarga de proveedores que no lo permitan.

### Qué se descarga

- Solo capítulos de la adaptación ilustrada compatible y en el idioma que corresponde.
- Se excluyen avisos, comunicados, anuncios, reseñas, capítulos de novela (texto) identificados y
  duplicados. Capítulos partidos y especiales con su tratamiento de siempre: la deduplicación
  narrativa no impide descargar las partes de un capítulo partido. Un capítulo no cuenta como
  descargado si le faltan partes o imágenes.
- Se usa la fuente elegida por el usuario; nunca se cambia de proveedor en silencio. Si el usuario
  cambia de fuente, la cola se reevalúa sin mezclar traducciones ni ediciones.

### Pantalla de Descargas

- Las automáticas se ven en la pantalla de Descargas existente, con su estado: pendiente, descargando,
  pausada por conexión, pausada por espacio, completada o error. Se pueden consultar y cancelar.
- Desactivar la descarga automática de una obra cancela sus trabajos automáticos pendientes, conserva
  los archivos ya descargados y no toca las descargas manuales.
- Leer un capítulo no borra su descarga. Si el usuario borra a mano un capítulo descargado, no se
  vuelve a descargar de inmediato: queda **excluido** hasta que el usuario pida descargarlo otra vez.
- El progreso sigue compartido entre Biblioteca, Descargas e Historial. Las descargas permanentes se
  distinguen claramente de la caché temporal de la precarga.

### Copias de seguridad

- Incluyen las obras con descarga automática, la modalidad, la preferencia de conexión y las
  exclusiones manuales. Compatibles con las copias anteriores. Sin migraciones destructivas.
- No incluyen los archivos descargados (salvo una opción que lo habilite).
- Al restaurar, se avisa antes de empezar descargas grandes derivadas de las preferencias recuperadas.

### Pruebas de aceptación

Con datos de prueba controlados y fuentes autorizadas; nunca pruebas masivas contra proveedores reales.

1. Activar y desactivar por obra.
2. Descarga de obra completa.
3. Descarga de capítulos pendientes.
4. Publicación futura detectada.
5. Publicación detectada al abrir la ficha.
6. Notificaciones desactivadas con la descarga automática activa.
7. Reinicio de la app.
8. Recuperación de la conexión.
9. Pérdida del Wi-Fi.
10. Sin duplicados.
11. Falta de espacio.
12. Capítulos partidos.
13. Avisos y novelas excluidos.
14. Cancelación de las automáticas.
15. Las descargas manuales se conservan.
16. Borrado manual sin redescarga inmediata.
17. Preferencias restauradas desde una copia.

### Integración con la fase previa (Anexo I §9)

Orden de prioridad del trabajo con imágenes: 1) lo que se ve en el lector; 2) las siguientes páginas
del capítulo actual; 3) la precarga de capítulos siguientes; 4) las descargas automáticas en segundo
plano. Las descargas ceden el paso al lector, pero no se detienen. La modalidad «Capítulos pendientes»
depende de que los capítulos leídos queden registrados: si eso no estuviera resuelto, se documenta el
bloqueo antes de aprobarla. No hay modalidades «Solo capítulos nuevos» ni «Próximos capítulos»
(descartadas).

## M1.1 — Calendario, publicaciones y notificaciones (implementado, Anexo II)

Estado: implementado y probado automáticamente (30 pruebas de aceptación simuladas), con su **cierre
correctivo** (revisión de la v1.0.87: 25 pruebas de regresión y 5 de avisos, simuladas). Diseño,
decisiones y comprobaciones pendientes en el móvil: `docs/m1-1-calendario.md` (§16 para el cierre).
Pendiente de verificar en el dispositivo.

Problema de partida (56 obras en Biblioteca): en el Calendario salen obras ya finalizadas, terminadas de
leer, abandonadas o en «Plan para leer»; algunas activas salen como «Sin día fijo»; algunas
publicaciones avisan y otras no (una obra con el día bien puesto en el Calendario no avisó; otra avisó
pero sigue «Sin día fijo»). Se investigan esos casos sin suponer la causa. **Sin excepciones por título**:
la solución vale para todas las obras.

- **Tres estados separados**: publicación original, lectura personal y disponibilidad de la traducción.
- **Estado de publicación**: en publicación, finalizada, hiatus, entre temporadas, cancelada, pendiente
  de publicación o desconocida. Prioridad a MyAnimeList con identidad confirmada; fuentes oficiales y
  metadatos fiables; MangaDex complementario; arquitectura preparada para AniList (sin adelantar M6).
  Un fin de temporada no es el fin de la obra; meses sin capítulos no prueban que haya terminado. Se
  guarda la procedencia y la fecha de comprobación, y se puede corregir a mano.
- **Por estado personal** (predeterminado): Leyendo, sí; En pausa, sí y configurable; Plan para leer,
  no (ajuste para incluirlo, desactivado por defecto); Terminado y Abandonado, excluidos. Cambia al
  cambiar el estado. Nunca se borran obras, historial, progreso, valoraciones, descargas ni
  vinculaciones, ni se cambia MyAnimeList por excluir una obra del Calendario.
- **Finalizadas**: sin seguimiento si la traducción está completa (cobertura narrativa, adaptación,
  idioma, edición, capítulos partidos, extras, faltantes; no solo el número más alto). Con traducción
  pendiente se sigue si el estado personal lo permite. Sin pruebas suficientes, se conserva la duda.
- **Días de publicación**: los menos «Sin día fijo» posibles, con calendarios oficiales, fechas
  anunciadas, metadatos fiables, historial original y en español, fechas de los proveedores y
  configuración manual. Fuentes públicas y autorizadas, sin servidores de pago (comprobar condiciones y
  fiabilidad antes de añadir una API). Se distingue fecha original confirmada, de traducción
  confirmada, estimada, manual y desconocida. Nunca se inventan fechas.
- **Patrones** (local): semanal, quincenal, mensual, varios días por semana o irregular; de 4 a 8
  publicaciones fiables para uno semanal; una sola publicación no fija un día; fuera avisos, reseñas y
  duplicados; fecha real ≠ primera detección (menos confianza si solo hay detección); las importaciones
  masivas de capítulos antiguos no cuentan; zona horaria, medianoche y temporadas; se reevalúa.
- **Manual en la ficha**: automático o manual, uno o varios días, frecuencia, fecha de referencia,
  volver a automático; se muestra procedencia y confianza; lo manual manda sobre lo estimado pero no
  prueba que haya salido nada; va en las copias.
- **Calendario**: se distingue confirmada, estimada, disponible en español, pendiente, hiatus y
  desconocida (sección aparte, sin días inventados); motivos de inclusión, exclusión o falta de día; una
  fecha prevista no es un capítulo disponible; coherencia con Inicio y Biblioteca.
- **Fuentes vinculadas**: primero la fuente activa; si no hay novedad, las alternativas compatibles ya
  vinculadas (acotado: nunca cientos de extensiones por obra), con cachés, concurrencia, cancelación y
  reintentos acotados; sin cambiar de proveedor en silencio (se dice cuál lo tiene); sin novelas ni
  adaptaciones incompatibles; sin duplicados. Las descargas automáticas solo desde la fuente elegida.
- **Frecuencia inteligente**: el día previsto cada 1, 3 o 6 horas (configurable); los demás días, la
  habitual; hiatus, menos; finalizadas completas y excluidas, sin comprobaciones periódicas. Agrupado en
  el sistema que ya existe (ningún trabajo por obra), respetando Android y los proveedores, sin prometer
  horas exactas, con la actualización manual intacta.
- **Avisos que no llegan**: revisar PublicationEvent, PublicationLog, PublicationNotifier y
  LibraryUpdateWorker (detección, identidad, registro, estado anterior y personal, preferencias, permisos
  y canales, tareas retrasadas, entrega, deduplicación, supresión, fecha real y detección, manual frente
  a automática). Son independientes: detección, «Nuevo» hasta medianoche, notificación y descarga
  automática. Una fecha prevista no avisa por sí sola; toda publicación real y elegible puede avisar;
  abrir fichas o actualizar no pierde avisos pendientes; política clara si ya se está leyendo ese
  capítulo (sin perder el evento ni la descarga); no se sustituyen avisos de otras obras.
- **Diagnóstico por obra** (ficha o Calendario, copiable, sin credenciales): identidad, estados,
  inclusión y motivo, día y frecuencia, procedencia y confianza, última y próxima comprobación, fuentes
  consultadas y pendientes, último capítulo conocido y detectado, fecha real y detección, estado del
  evento, de la notificación, motivo de supresión y descarga automática.
- **Ajustes**: obras en pausa, Plan para leer (desactivado), fuentes alternativas, fechas estimadas,
  frecuencia del día previsto y avisos; se conservan al cerrar, reiniciar y actualizar.
- **Con M1**: excluir una obra del Calendario no borra descargas, no toca el progreso ni desactiva en
  silencio una descarga automática (se mantienen las comprobaciones mínimas para ella); se reutiliza el
  registro de publicaciones de la v1.0.80; sin peticiones duplicadas; la lectura va primero.
- **Copias**: configuración, preferencias, correcciones de estado, programaciones manuales, historial
  para los patrones y lo necesario para no repetir avisos; compatibles con las anteriores; restaurar no
  provoca una avalancha de avisos; sin migraciones destructivas.
- **30 pruebas de aceptación** (Anexo II §27), con datos controlados, separando simulaciones de pruebas
  reales: finalizada con traducción completa e incompleta, activa, hiatus, fin de temporada, Terminado,
  Abandonado, Plan para leer sin y con seguimiento, cambio de estado, patrón semanal, quincenal y
  mensual, cambio de día, publicación aislada, avisos y reseñas fuera del patrón, importación masiva,
  corrección manual, restauración, publicación prevista que no llega, original sin traducción, en la
  fuente activa, en una alternativa, duplicada entre proveedores, actualización manual, automática,
  aviso pendiente tras reiniciar, con descargas automáticas, con lectura larga, sin conexión, cambio de
  día y de zona horaria.

## M1.2 — Revisión de la v1.0.97: descargas, avisos de descarga y lector (implementado)

Autorizado como corrección antes de M2, con dos anexos en la misma compilación: Play Protect y la
auditoría integral del lector (P0, que sustituye al anexo de las páginas negras). Detalle, matriz de
requisitos B.1 → M1.2, pruebas y comprobaciones para el móvil: `docs/m1-2-descargas-y-lector.md`;
Play Protect: `docs/play-protect.md`.

- Descargas: hasta 3 imágenes a la vez (1 con el lector abierto), CBZ sin comprimir con CRC, menos
  escrituras, lista del siguiente capítulo por adelantado. Simulado: 46 → 97 capítulos/min.
- Un aviso por lote (silencioso, id fijo) con Pausar/Reanudar/Cancelar y resumen final; ajustes de avisos
  en Descargas (copias incluidas, canales propios). Sin servicio en primer plano ni permisos nuevos.
- Lector: páginas troceadas que se guardan ya troceadas, aviso de carga siempre visible, límite de 45 s
  con acciones; precarga que prepara las imágenes desde la primera imagen del capítulo y reaprovecha las
  ya guardadas cuando la lista caduca; diagnóstico integral.
- Actualizador: huella SHA-256 de GitHub, solo HTTPS, firma ilegible rechazada.
- Base de datos v20 (sin cambios). Implementado y probado automáticamente; **pendiente de verificar en
  el dispositivo**. Las páginas negras siguen abiertas hasta comprobarlo en el teléfono. Play Protect: no
  resuelto (no depende solo de la app). **M2 no empieza sin autorización.**

## M2 — Lector avanzado (implementado)

Autorizado con «SHIORI — Cierre funcional de M1.2 e inicio de M2», el complemento tras la auditoría de la
v1.0.120 y la autorización de cierre de M2. Detalle: `docs/m2-lector-avanzado.md`; matriz de las 36
pruebas con su nivel real: `docs/m2-matriz-pruebas.md`; medición antes/después: `docs/m2-rendimiento.md`.

- Descargas: un capítulo con imágenes que faltan nunca queda como descargado; queda «con error» con su
  motivo y páginas; reintentos automáticos espaciados y limitados (404 sin bucles); validación de las
  imágenes por su contenido y del CBZ completo. Base de datos v22.
- Lector: modo automático explicado (fuente, formato, idioma; nunca por título), doble página, ajuste de
  página, orientación, brillo, pantalla completa, zoom vertical hasta 3×, tarjeta de fin de capítulo y
  ajustes en tres niveles (solo ahora, obra, general) incluidos en las copias.
- Marcadores y notas de capítulo, locales, en las copias. Base de datos v23 (solo añade tablas).
- Tutoriales (122 temas), README y guías al día.
- Implementado y probado automáticamente; **pendiente de verificar en el teléfono**. Siguen **abiertas**
  hasta comprobarlas en él: páginas negras, tirones en sesiones largas, capítulos que no quedan leídos,
  rendimiento real de la precarga y descargas automáticas de publicaciones futuras.
- **M3 no empieza sin autorización.**

## M3 — Biblioteca avanzada, valoraciones y reseñas (implementado)

Autorizado con «SHIORI — Aprobación funcional de M2 e inicio de M3» (con las correcciones iniciales de M2), las
aprobaciones de M3-4 y M3-5 y la autorización del cierre M3-6. Detalle: `docs/m3-biblioteca-avanzada.md`; matriz
de las 36 pruebas: `docs/m3-matriz-pruebas.md`; guía para el teléfono: `docs/m3-checklist-telefono.md`; resumen
para el usuario: `docs/m3-novedades.md`.

- Correcciones de M2: «Quitar zoom» en todos los modos, gestos con zoom en los modos de páginas, memoria al
  guardar lo bajado de un capítulo fallido, descargas fallidas de antes de M2, formatos de imagen por versión de
  Android.
- Biblioteca: recuentos por estado, búsqueda por títulos alternativos y alias, filtros combinables, orden en los
  dos sentidos recordado y en las copias, tarjetas con valoración, pendientes y descargas.
- Historial con «Leído» real, búsqueda y filtro; Resumen con datos de la Biblioteca y accesos a cada grupo.
- Valoraciones rápida y avanzada con pesos e historial de pesos (base de datos v24); reseñas con spoilers
  (base de datos v25). Locales y privadas.
- Quitar de Shiori, de MyAnimeList o de los dos, conservando los datos; borrar los datos personales solo con
  consentimiento aparte; protección frente a reimportaciones; todo en las copias.
- Decisiones confirmadas en la aprobación de M3-5: identidad permanente y vínculo con MyAnimeList conservados al
  borrar; spoilers que se vuelven a ocultar al salir de la ficha (también el título); eliminación múltiple solo
  local; restaurar una copia antigua puede devolver una obra a la Biblioteca sin pisar lo más reciente ni
  provocar descargas o sincronizaciones.
- Tutoriales (131 temas), README y manual al día.
- Implementado y probado automáticamente; **pendiente de verificar en el teléfono**. Siguen **abiertas** hasta
  comprobarlas en él: páginas negras, tirones en sesiones largas, capítulos que no quedan leídos, rendimiento
  real de la precarga y descargas automáticas de publicaciones futuras.
- **M4 no empieza sin autorización expresa.**

## M10 — Bienvenida y centro de tutoriales (adelantado en la revisión de la v1.0.89)

**Estado:** hecho para todas las funciones actuales (detalle en `docs/revision-v1.0.89.md` §6):
bienvenida de primera instalación, acceso desde Inicio y Ajustes, 114 temas en 12 categorías (107 en la v1.0.89; 3 de Descargas en M1.2; 4 de borrado y recuperación en su cierre),
búsqueda, progreso, capturas reales y funcionamiento sin conexión. **Tarea futura:** mantener y
ampliar los tutoriales a la vez que cada función nueva (AniList, Descubrir, valoraciones, colecciones,
estadísticas… cuando se aprueben e implementen), sin describir nada que no exista.

Requisitos registrados originalmente:

- Objetivo: que alguien que nunca ha visto Shiori pueda usarla bien.
- Primera instalación: un mensaje de bienvenida que presenta el centro de tutoriales, con «Abrir» u
  «Omitir». No se repite al abrir, reiniciar ni actualizar.
- Acceso permanente desde Inicio y Ajustes.
- Por categorías, cada apartado se puede consultar por separado: primeros pasos y configuración;
  extensiones, fuentes y repositorios compatibles; búsqueda rápida, ampliada y exhaustiva; géneros,
  formatos y filtros; selector +18 y modos; Biblioteca, estados y vistas; agrupación y comparación de
  proveedores; vincular y cambiar de fuente; ordenar y localizar capítulos; lector, gestos y
  navegación; terminar capítulos; precarga y recuperación de errores; descargas manuales y automáticas;
  lectura sin conexión; MyAnimeList; Calendario y notificaciones; copias de seguridad y restauración;
  personalización; diagnóstico y solución de problemas; actualizaciones de Shiori. Más adelante:
  AniList, Descubrir, valoraciones, colecciones, estadísticas y lo demás que se apruebe.
- Capturas reales, pasos uno a uno y accesos directos a las pantallas cuando se pueda. Funciona sin
  conexión. Se actualiza junto con las funciones.
- No se hace durante M1: se desarrolla poco a poco cuando se autorice.

## M11 — Presentación pública en GitHub (adelantado en la revisión de la v1.0.89)

**Estado:** README rediseñado con capturas reales (tema oscuro y rosa, obras ficticias), descarga
destacada, funciones, primeros pasos, galería y documentación; guías de usuario de tutoriales y hoja de
ruta pública (`docs/revision-v1.0.89.md` §7). **Sin hacer:** el apartado de fuentes recomendadas,
porque ningún repositorio se ha podido comprobar de forma verificable (se explica en el tutorial).
**Tarea futura:** mantener el README, las capturas y las guías al día con cada versión.

Requisitos registrados originalmente:

- GitHub como presentación oficial para usuarios nuevos. El README principal presenta: nombre Shiori,
  icono definitivo, descripción, funciones reales, capturas actuales, descarga de la última versión,
  instalación, primeros pasos, tutoriales, configuración de fuentes, preguntas frecuentes, privacidad
  e historial de versiones.
- La documentación técnica y las auditorías, separadas de lo dirigido a usuarios; se conservan todos
  los informes de auditoría.
- Un apartado de fuentes recomendadas por el creador, con idioma, compatibilidad, estabilidad y
  disponibilidad autorizada del contenido; sin presentarlo como garantía absoluta de seguridad. Nunca
  se instalan repositorios automáticamente.
- Nunca datos personales, tokens, claves privadas, archivos de firma ni la biblioteca del usuario: las
  capturas públicas con datos ficticios o anonimizados. El nombre y el icono no cambian.
- Se puede hacer una reorganización preliminar más adelante; no hace falta durante M1.
- Reorganización preliminar hecha en el cierre correctivo de M1.1 (README nuevo, guías en `docs/usuario/`,
  índice en `docs/README.md`, capturas con datos de ejemplo). Quedan para M11: tutoriales y el apartado
  de fuentes recomendadas por el creador (sin recomendar ninguna hasta comprobarla).

## Notas para revisiones futuras (de la aprobación de la v1.0.80)

- `ProviderEligibility`: mantener visibles las incompatibilidades o discrepancias detectadas aunque
  haya una confirmación manual o coincida el número de MyAnimeList.
- Una advertencia por cantidad de capítulos no es prueba definitiva de que una fuente sea la novela.
- MyAnimeList sin cuenta: los metadatos públicos no deben exigir cuenta; sin credenciales privadas ni
  servidores de pago; la app sigue funcionando si MyAnimeList no está disponible.
