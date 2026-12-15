# M2: Lector avanzado (y cierre funcional de M1.2)

Qué se hizo en M2, cómo y con qué pruebas. Los niveles de verificación van por separado:
**implementado**, **probado automáticamente** (JVM + Robolectric, datos simulados), **probado en
emulador** (la sonda de la CI), **verificado en el teléfono** y **pendiente**. Nada de este documento
se ha comprobado todavía en el teléfono del usuario salvo lo que se dice expresamente.

## 1. Cierre funcional de M1.2

- M1.2 queda cerrado con las comprobaciones en el teléfono que siguen **pendientes** (lista en
  `docs/m1-2-cierre.md`).
- La velocidad de descarga la comprobó **el usuario en su teléfono** y le parece satisfactoria. No hay
  medición propia en el teléfono: las cifras de `docs/m1-2-descargas-y-lector.md` son de una fuente
  simulada.
- Los fallos intermitentes del lector **no están resueltos**: siguen abiertos.
- Google Play Protect sigue siendo una limitación externa que no bloquea (ver `docs/play-protect.md`):
  sin cambio de firma, registros ni pagos.
- Los datos de la entrega anterior (pruebas, medidas, capturas) son de Shiori: no los ha verificado nadie
  de forma independiente.

## 2. Descargas con error y reintentos (§2-§5)

### 2.1 Diagnóstico (Monte Hua, capítulo 191)

El lector y la descarga piden las imágenes por el mismo camino (`shiori-ext://page/...` →
`ExtensionCatalog.imageBytes`). El aviso «la web ya no tiene esta página (error 404)» es la fuente
contestando 404 a imágenes concretas: el usuario confirmó que en el lector tampoco se ven las páginas 25,
26, 27, 29, 30 y 32. No es un fallo de la descarga ni del lector: esas imágenes no están en la fuente.

**Corrección de una afirmación anterior.** Dije que la descarga automática ya reintentaba los capítulos
que fallaban. **No era cierto**: `AutoDownloads.inputs()` cuenta las filas fallidas como «presentes», así
que la reconciliación no las volvía a poner en cola, y solo se reintentaban con «Reintentar fallidas».
Ahora sí hay reintentos automáticos (2.4).

### 2.2 Integridad (§3)

| Requisito | Cómo |
|---|---|
| Nunca marcar como descargado un capítulo incompleto | Si falta una imagen, el capítulo se sigue bajando (para saber cuáles faltan) pero al final se lanza `DownloadFailure` y el `.cbz.part` **no** se renombra a `.cbz`. No hay modo «incompletos». |
| Registrar el fallo | Columnas nuevas en `downloads` (v22): `errorKind`, `errorCode`, `failedPages`, `retries`, `nextRetryAt`. Obra, capítulo y páginas quedan identificados. |
| Conservar el resto | La cola sigue con los demás capítulos; los `.cbz` ya descargados y el progreso de lectura no se tocan. |
| Lo ya bajado, aparte | `PartialPages`: en la **caché** de la app (`descargas-parciales/`), nunca entre las descargas. Una carpeta por capítulo, un archivo por imagen. Límite de 150 MB en total y 7 días; al abrir Shiori se borra lo de capítulos que ya no están pendientes. Se reutiliza al reintentar y se borra al completarse, al quitarlo de la cola o al borrarlo. |
| No insistir con la fuente | Una imagen que da 404 se pide como mucho 2 veces en el intento; con restricción (401, 403, 429, 503) no se repite. Si falta más de un tercio del capítulo (mínimo 8 imágenes), se deja de pedir el resto. |
| Sin excepción por título | Ninguna regla menciona una obra ni un capítulo. |

### 2.3 Motivo y aviso (§4)

Motivos (`DownloadErrorKind`): imágenes no disponibles (404/410), capítulo no disponible (la lista de
páginas da 404 o viene vacía), conexión, tiempo de espera, servidor (5xx), restricción del proveedor
(401/403/429/503), espacio (pausa, no error), archivo inválido (llega texto o nada en lugar de una
imagen), almacenamiento (no se pudo escribir el archivo) y desconocido. Solo se dice «no disponible»
cuando la fuente contestó 404/410.

Mensaje de ejemplo: «6 imágenes no están disponibles en la fuente (páginas 25, 26, 27, 29, 30 y 32 de
48; HTTP 404).»

- **Un fallo:** «No se pudo completar la descarga» + obra, «Capítulo N», motivo y qué pasará (cuándo se
  reintentará sola, o «Toca para ver los detalles y reintentar»).
- **Varios:** «No se pudieron completar N descargas» con hasta 5 líneas «Obra · Cap. N: motivo (HTTP n)»
  y «y N más». Un solo aviso: nunca uno por imagen.
- **Al tocarlo:** abre Descargas, desplaza la lista hasta el capítulo y lo señala unos segundos.
- **Reintentos que vuelven a fallar** con otro reintento programado: no se repite el aviso. Se avisa al
  agotarse.
- Mismos canales y preferencias que antes («Avisar de errores»); el aviso de error es silencioso.
- **Descargas:** cada fallo dice su motivo y el reintento («Se volverá a intentar sola hoy a las 18:40
  (reintento 2 de 5).» / «Ya no se reintentará sola…»). Al tocarlo se abre el detalle (obra, capítulo,
  motivo, detalle, páginas que faltan, respuesta de la fuente, tipo de descarga, reintentos) con
  **Reintentar ahora**. El icono rojo de la ficha abre el mismo detalle (antes reintentaba sin decir nada).

### 2.4 Reintentos automáticos (§5)

- Solo descargas **automáticas** de obras que siguen con la descarga automática activada. Lo manual se
  reintenta cuando el usuario lo pide. Lo cancelado ya no está en la cola y no vuelve.
- Esperas crecientes y acotadas según el motivo:
  - imágenes o capítulo no disponibles, archivo inválido: 1 h, 3 h, 6 h, 12 h, 24 h (5 como mucho);
  - restricción: 2 h, 6 h, 24 h;
  - servidor, tiempo de espera, conexión, desconocido: 30 min, 2 h, 6 h, 24 h;
  - almacenamiento: 6 h, 24 h;
  - sin espacio: ninguno (queda en pausa y sigue al liberar sitio).

  Nunca a intervalos cortos.
- El siguiente reintento se guarda en la base de datos (`nextRetryAt`), así que sobrevive a reinicios. Lo
  programa un único trabajo de WorkManager (`download-retries`, con red) y también se comprueba al abrir
  Shiori y en cada revisión de descargas automáticas.
- En cada reintento se vuelve a pedir la lista de páginas (las direcciones pueden cambiar). Se usa la
  misma fuente y la misma traducción: no se cambia de proveedor ni se sustituyen imágenes sueltas de otra
  fuente.
- Sin duplicados: el reintento devuelve la misma fila a la cola (no crea otra), sin pasar por delante de
  nada; lo ya bajado sale de `PartialPages`.
- Reintentar a mano pone la cuenta a cero.

### 2.5 Pruebas (`DownloadErrorsM2Test`, 16, Robolectric con fuente simulada)

- Clasificación (no todo es 404) y textos.
- Esperas espaciadas y acotadas.
- Caso de 6 imágenes 404 de 48: no se marca, no queda archivo, la cola sigue, se guardan las 42 bajadas.
- **Imagen que da 404 y luego vuelve:** el reintento automático la completa pidiendo solo esa imagen.
- Límite de reintentos y reintento manual posterior.
- Desactivar la automática o cancelar para los reintentos.
- Reinicio con reintento pendiente.
- Restricción sin insistir.
- Corte cuando falta casi todo.
- Capítulo sin páginas.
- Límites y limpieza de lo guardado aparte.
- Aviso de un fallo (texto, canal, capítulo al tocarlo), aviso de varios, sin repetición en reintentos.
- Migración 21 → 22.

Las pruebas de migración anteriores (`MigrationV18Test`, `IdentityTest`) llegan ahora hasta la v22.

**Niveles.** Implementado y probado automáticamente. **Pendiente** en el teléfono:
1. Descargar el capítulo 191 de Monte Hua.
2. Ver el aviso con el motivo y las páginas.
3. Tocar el aviso y llegar al capítulo.
4. Ver el detalle y reintentar.

## 3. Inventario del lector antes de M2 (§6)

Revisado en el código de la v1.0.120 (`ui/reader/*`, `SettingsRepository`, `ReadTracking`, `ReaderPrefetch`)
y en los documentos aprobados (`docs/fase-previa-m1.md` = Anexo I, `docs/m1-2-descargas-y-lector.md` §3-4,
`docs/revision-v1.0.89.md`, auditorías). Leyenda: **Existe** (se conserva tal cual), **Mejorar** (existe
y M2 lo amplía sin rehacerlo), **Falta** (nuevo en M2).

| Requisito M2 | Estado en v1.0.120 | Dónde | Plan M2 |
|---|---|---|---|
| §7 Páginas D→I / I→D | Existe | `PagedReader` (pager con `reverseLayout`) | Se conserva |
| §7 Vertical continuo | Existe | `VerticalReader` + `VerticalPage` (troceado, caché de trozos) | Se conserva; sin cambios en la carga |
| §7 Automático | **Mejorar (fallo)** | `ReaderViewModel.resolve`: solo el idioma original; sin idioma (extensiones) → vertical | Decidir con el formato fiable de la obra (`FormatStore`: corrección manual, MyAnimeList, MangaDex), después el idioma original y las etiquetas de la fuente; explicar en el menú por qué. Es la causa probable de Mieruko-chan (manga japonés abierto desde una extensión sin idioma → vertical) |
| §7 Corrección manual por obra | Existe | `setMangaReaderMode(workId)` (DataStore, en copias) | Se conserva; se muestra «elegido para esta obra» |
| §7 Posición al cambiar de modo | Existe en parte | `setMode` conserva página y desplazamiento | Se comprueba también con doble página |
| §8 Doble página | Falta | — | Nueva opción de diseño para los modos de páginas (Nunca / En horizontal / Siempre), con portada sola, panorámicas solas, impares y última página, respetando la dirección |
| §9 Mostrar/ocultar con un toque | Existe | toque central (páginas) / toque (vertical) | Se conserva |
| §9 Pasar página con toques laterales | Existe (páginas) | tercios de la pantalla | Se conserva |
| §9 Anterior/siguiente capítulo, deslizador, selector | Existe | `BottomOverlay`, `ChapterPicker` | Se conserva |
| §9 Ajustes del lector desde el lector | Mejorar | menú «Modo de lectura» | Hoja de ajustes del lector (modo, doble página, orientación, ajuste, brillo, pantalla completa) |
| §9 Marcadores desde el lector | Falta | — | Botón de marcador y lista |
| §9 Volver a la ficha / progreso | Existe | Atrás; «n / total» | Se conserva |
| §10 Final vertical (tarjeta tras la última imagen) | Falta | solo la barra inferior al llegar al final | Tarjeta al final de la lista: estado de finalización, capítulo, siguiente/anterior, ficha, precarga real |
| §10 «Estás al día» y fin de obra | Mejorar | «Estás al día: no hay más en español.» | Distinguir «sin más capítulos en esta fuente» y «obra finalizada» (solo con un estado fiable) |
| §11 Final en páginas | Mejorar | toque más allá de la última → barra | Tarjeta discreta que no tapa la última página, con «Siguiente» |
| §12 Progreso (Anexo I) | Existe | `ReadTracking`, `ProgressWriter`, `EndOfChapter` | Se conserva; las tarjetas nuevas usan el mismo `openNext` |
| §13 Marcadores | Falta | — | Tabla nueva (v23, solo añade) |
| §14 Notas | Falta | — | Tabla nueva, en copias de seguridad |
| §15 Orientación | Falta | — | Automática / Vertical / Horizontal, general y por obra; solo mientras el lector está abierto |
| §16 Zoom y ajuste | Existe en parte | zoom con gestos en páginas (`ZoomableAsyncImage`, ajuste a pantalla) | Ajustes: pantalla / ancho / alto / original en páginas; en vertical, ancho (como ahora) |
| §17 Brillo | Falta | — | Brillo propio del lector o el del sistema; solo en la ventana del lector |
| §17 Pantalla completa | Existe en parte | barras del sistema ocultas con el menú; botón «Pantalla completa» | Preferencia: ocultar siempre las barras del sistema o mostrarlas con el menú |
| §18 Precarga | Existe | `PrefetchPlan`, `ImagePrefetcher` | No se rediseña |
| §19 Asuntos abiertos | Abierto | páginas negras al volver, tirones, transiciones, leídos | Siguen abiertos; las funciones nuevas no tocan la carga de imágenes |
| §20 Recuperación | Existe | Reintentar página, Buscar alternativa, Ampliar búsqueda, Diagnóstico | Se conserva; en doble página, en cada mitad |
| §21 Sin conexión | Existe | descargas `shiori-dl`, progreso local | Marcadores, notas y ajustes son locales: funcionan sin conexión |
| §22 Ajustes general / obra / sesión | Mejorar | modo general y por obra | Las mismas capas para los ajustes nuevos; en copias; copias anteriores siguen sirviendo |
