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
(401/403/429/503), espacio (pausa, no error), archivo inválido (llega una página web, un JSON, nada, o
una imagen cortada o rota: ver 2.6), almacenamiento (no se pudo escribir el archivo) y desconocido. Solo se dice «no disponible»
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

### 2.6 Complemento tras la auditoría de v1.0.120

**Capítulos automáticos con error (§2).** La auditoría vio que `AutoDownloads` contaba los capítulos con
error como «presentes». Eso era intencionado (si no, la reconciliación los volvería a poner en cola en
cada revisión: reintentos continuos), pero el desglose los mezclaba con los descargados o en cola. Ahora:

- La reconciliación **sigue sin** reponerlos en cola (se comprueba con tres revisiones seguidas). Quien
  los reintenta es el reintento espaciado y acotado de 2.4; agotados, solo «Reintentar» a mano.
- El desglose de la descarga automática (ficha) los cuenta aparte: «Con error: N (M esperando su
  próximo reintento automático)» y «En pausa: N». Nunca cuentan como «descargando» ni como «en cola».
- Cada error guarda motivo, intentos hechos, **último intento** (columna nueva `lastAttemptAt`, añadida
  a la migración 21 → 22, que aún no se ha publicado) y próximo reintento permitido. El detalle del error
  en Descargas muestra «Último intento» y «Reintentos automáticos hechos».
- Se respetan la suscripción, el modo, la red, las pausas, las cancelaciones y las exclusiones como
  en 2.4; un capítulo con error no detiene la cola.

**Imágenes comprobadas por su contenido (§3).** `ImageCheck` mira los primeros bytes (la firma del
formato) y la estructura, sin decodificar la imagen y sin fiarse del `Content-Type`:

| Formato | Qué se comprueba |
|---|---|
| JPEG | Segmentos hasta el marco con el tamaño (SOFn) y marca de fin (FFD9) al final del archivo |
| PNG | Cabecera IHDR con el tamaño y bloque final IEND |
| GIF | Tamaño y byte final del archivo |
| WebP | Tamaño declarado en la cabecera RIFF (que no falte nada) y tamaño de la imagen (VP8, VP8L, VP8X) |
| BMP | Tamaño declarado del archivo y de la imagen |
| HEIF/HEIC, AVIF | Cajas ISO completas y que estén los datos (`mdat`) |

Se rechaza lo que no es una imagen (una página web, un JSON, un texto), una imagen vacía, una cortada
(falta el final o lleva menos datos de los que declara) y una con la estructura rota. No se limita a
JPEG/PNG: se aceptan los formatos que Android puede mostrar, y el archivo del CBZ lleva la extensión del
formato real. Se aplica a la descarga directa, a las extensiones y a lo reutilizado de la caché de la
app (una copia rota en la caché se vuelve a pedir). Una imagen no válida se pide otra vez (hasta 3
intentos, como los demás fallos de red) y, si sigue mal, el capítulo queda con error «archivo inválido».

**Integridad (§4).** Una imagen no válida cuenta como una página que falta: el capítulo no se marca como
descargado, no queda un `.cbz` incompleto y el error dice el motivo concreto y la página, por ejemplo
«1 imagen no es válida (página 3 de 4). La imagen llegó cortada (incompleta).». Se ve en Descargas y en
el aviso, se puede reintentar, y la cola sigue con los demás. Si la descarga se corta antes (cuando falta
más de un tercio), solo se nombran las páginas que llegaron a comprobarse.

**Rendimiento.** La comprobación lee la cabecera y el final del archivo (en JPEG recorre los segmentos
hasta el tamaño); no decodifica. Las optimizaciones de M1.2 (3 imágenes a la vez por capítulo, límites
por fuente, reutilización de la caché) no cambian. Prueba: 300 comprobaciones de una imagen de 8 MB en
menos de 1 s en la máquina de pruebas. No es una medición en el teléfono.

**Pruebas (§5), 12:** `AutoDownloadsTest.complementoM2_failedAutomaticChapterIsRetriedSpacedAndBounded`
(1-4: capítulo automático con error, recuperación al desaparecer el 404, reintentos acotados si el error
sigue, error separado de «en cola» en el desglose) y `DownloadImagesM2Test` (5-12: HTTP 200 con una web o
un JSON, imagen vacía, imágenes cortadas o rotas en varios formatos, formatos válidos, imagen válida
reutilizada de la caché y copia rota que se vuelve a pedir, CBZ solo con todas las imágenes válidas,
rendimiento de la comprobación, las demás descargas siguen). Las pruebas anteriores que servían bytes
inventados como «imagen» sirven ahora imágenes con estructura válida (`TestImages`).

**Incidencia del hilo (§6).** Ver el apartado 5.

**Niveles.** Implementado y probado automáticamente. **Pendiente** en el teléfono: ver un capítulo
automático con error en el desglose de la ficha y el detalle con «Último intento».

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

## 4. Lector: modos, doble página, controles y final de capítulo (§7-§11)

### 4.1 Modo automático y Mieruko-chan (§7)

**Causa de Mieruko-chan.** «Automático» solo miraba el idioma original de la obra. Las obras abiertas
desde una extensión no lo tienen, así que caían en el último recurso: scroll vertical. Un manga japonés
se abría así en vertical. No se ha comprobado en el teléfono con esa obra concreta: es la causa que
explica el síntoma en el código.

**Ahora** (`AutoMode.decide`, sin ninguna regla por título), por orden:

1. La fuente indica que es una tira vertical (webtoon, «long strip»): vertical.
2. El formato fiable de la obra: la corrección manual del usuario, MyAnimeList, MangaDex y, por último,
   lo que diga la extensión (`FormatStore`, el mismo que usa la ficha). Manga: páginas de derecha a
   izquierda; manhwa y manhua: vertical.
3. El idioma original: japonés → páginas de derecha a izquierda; coreano o chino → vertical.
4. Sin datos fiables: vertical, y se dice que no hay datos fiables.

Nunca solo por el país ni por el título. En el menú del lector, bajo «Automático», se lee qué modo eligió
y por qué («Páginas (derecha a izquierda), porque la obra es un manga»). El modo que el usuario elige para
una obra se guarda para esa obra (como antes) y manda sobre «Automático».

### 4.2 Ajustes del lector (§9, §15-§17, §22)

Menú del lector → **Ajustes del lector…**: una hoja con modo, doble página, ajuste de la página,
orientación, brillo y pantalla completa. Cada cambio se guarda en el nivel elegido arriba:

- **Solo ahora:** mientras el lector siga abierto (también al pasar de capítulo); no se guarda.
- **Esta obra:** se guarda para la obra (con su identidad, como el modo).
- **General:** para todas las obras.

Manda el nivel más concreto: solo ahora > esta obra > general > valor por defecto. En cada ajuste pone de
dónde sale el valor actual («Ahora: de esta obra») y un botón para quitarlo y volver al siguiente nivel.
Brillo y pantalla completa son solo generales o de la sesión. Los valores por defecto son los de antes
(una página, ajustar a la pantalla, orientación del móvil, brillo del sistema, barras con el menú): nada
cambia si no se toca.

| Ajuste | Opciones | Alcance |
|---|---|---|
| Doble página | Una página / Dos en horizontal / Dos siempre | Solo en los modos de páginas |
| Ajuste de la página | Pantalla / Ancho / Alto / Tamaño original | Modos de páginas (el vertical va al ancho, como antes) |
| Orientación | Automática / Vertical / Horizontal | Solo mientras el lector está abierto; al salir, la de antes |
| Brillo | El del sistema o uno propio (deslizador con vista previa) | Solo la ventana del lector; no cambia el brillo del sistema |
| Pantalla completa | Barras con el menú / Siempre ocultas | Solo en el lector |

### 4.3 Doble página (§8)

- Portada (primera página) sola; una página ancha (más ancha que alta, una doble ya unida) sola; la
  página anterior a una ancha, sola, para no emparejarla con la mitad de otra; la última, sola si queda
  impar.
- Respeta la dirección: de derecha a izquierda, la primera página del par va a la derecha.
- Cada mitad conserva sus acciones si falla (Reintentar página, Buscar alternativa, Diagnóstico).
- El progreso guarda la última página visible del par. Al cambiar de una a dos páginas (o al girar el
  móvil) se sigue en la misma página.
- Una página se reconoce como ancha al cargarla: hasta entonces se empareja y, si resulta ancha, se
  rehacen los pares sin saltar de página.

### 4.4 Controles y final de capítulo (§9-§11)

- Los toques en los laterales pasan página; el toque central muestra u oculta el menú. **Nunca** se cambia
  de capítulo por un toque o un deslizamiento en el borde: se llega a la tarjeta de fin y desde ella se
  elige.
- **Vertical:** tras la última imagen, una tarjeta «Fin del capítulo» con:
  - si consta como leído («Leído») o el botón «Marcar como leído» si no (el criterio de leído de
    `ReadTracking` no cambia);
  - el siguiente capítulo y cómo está, según lo que hay de verdad: «Descargado: se abre sin conexión.»,
    «Precargado: sus N imágenes están listas.», «Precargando: X de N imágenes listas.» o «Se cargará al
    abrirlo.» (se actualiza cada 2 s), con el botón «Siguiente capítulo»; si no hay más, «Estás al día: no hay más capítulos en esta fuente por ahora.» o,
    solo si la fuente dice que la obra está finalizada, «La obra está finalizada: este es el último
    capítulo disponible en esta fuente.»;
  - «Capítulo anterior» y «Volver a la ficha».
- **Páginas:** la misma tarjeta, en una página propia después de la última, sin taparla. Un toque hacia
  atrás desde la tarjeta vuelve a la última página. El menú inferior ya no aparece solo al llegar al
  final.
- «Siguiente capítulo» usa el mismo `openNext` de siempre (progreso, precarga y marcado sin cambios).

### 4.5 Pruebas

`ReaderModesM2Test` (decisión automática por formato, idioma y etiquetas, sin título; capas de ajustes;
pares de doble página; textos de la tarjeta de fin) y `ReaderDoublePageTest` (lector de páginas en doble
página de derecha a izquierda: pares, panorámica sola, tarjeta de fin y vuelta atrás desde ella, sin
cambio de capítulo por toques) y `ReaderEndCardM2Test` (lector vertical real: la tarjeta tras la última imagen,
leer hasta ella marca el capítulo, los bordes no cambian de capítulo, «Siguiente capítulo», «Estás al día» en el
último y «Marcar como leído» en modo manual). Las pruebas del lector anteriores (páginas negras, progreso,
restauración, precarga, fluidez, leídos, fin de capítulo) siguen pasando.

**Niveles.** Implementado y probado automáticamente. **Pendiente** en el teléfono: abrir Mieruko-chan
desde la extensión y ver «Páginas (derecha a izquierda)», doble página en horizontal, la tarjeta de fin en
los dos modos, orientación y brillo.

### 4.6 Marcadores y notas (§13-§14)

**Marcadores.** En el lector, el icono del marcador de la barra superior guarda la página que se ve; si ya
está marcada, la desmarca. En la lectura vertical guarda también la altura dentro de la página, porque una
tira larga puede medir varias pantallas. Dos marcadores en la misma página a menos del 5 % de su alto son
el mismo: no se duplica. Cada marcador guarda:

- la obra, la fuente y el capítulo;
- el número y el título del capítulo, para mostrarlo aunque la fuente ya no esté;
- la página, cuántas tenía el capítulo y la altura;
- una nota opcional y las fechas.

**Dónde se ven.** Menú del lector → «Marcadores y notas…», y en la ficha el botón «Marcadores y notas: N
marcadores · M notas», que solo aparece si hay alguno. La lista muestra, por ejemplo, «Cap. 12 · Página 5
de 30 (hacia el 40 % de la página)» y la nota. Tocar un marcador lo abre en su página y altura. Cada
marcador se edita (su nota) y se borra uno a uno, con confirmación.

**Cambio de fuente.** Un marcador se queda en la fuente y el capítulo donde se creó: no se traslada a otra
fuente, porque los números de página no tienen por qué coincidir. Desde el lector de otra fuente de la
misma obra, se abre en la suya («En otra fuente (se abre en la suya)»).

**Notas de capítulo.** En la misma hoja, «Nota del capítulo» escribe, cambia o, dejándola vacía, borra la
nota del capítulo abierto. En la ficha se ven todas las notas de la obra, se pueden cambiar o borrar, y al
tocar una se abre su capítulo. Son texto privado, de hasta 4000 caracteres. No son reseñas (M3).

**Lo que no hacen.** Crear, abrir, editar o borrar un marcador o una nota no marca nada como leído, no
cambia el progreso y no envía nada a MyAnimeList ni a ninguna fuente. Abrir un marcador es como abrir ese
capítulo desde la ficha: lo leído sigue leído. Todo es local y funciona sin conexión.

**Sin retrasar la apertura.** Los marcadores y notas del capítulo se consultan justo después de mostrar sus
páginas, no antes. La medición antes/después (`docs/m2-rendimiento.md` §1.2) encontró que esperarlos añadía
unos 40 ms a pasar a un capítulo precargado; con el cambio queda como en v1.0.120. Un marcador puesto en ese
mismo instante no se pierde: la obra se consulta entonces si hace falta.

**Datos.** Base de datos v23, que solo añade dos tablas (`bookmarks` y `chapter_notes`). Van en las copias
de seguridad sin cambiar el número de formato. Al restaurar se añaden los que falten y, de los que ya
están, gana el cambiado más tarde. Una copia anterior, sin marcadores, se restaura igual.

**Pruebas.** `BookmarksM2Test`:

- crear, no duplicar, nota, ir y borrar uno a uno sin tocar el progreso ni lo leído (19);
- altura en una tira larga y vuelta a ella desde la ficha y desde el lector (20);
- cambio de fuente sin trasladar (21);
- notas de capítulo (22);
- copias de seguridad, ida y vuelta, sin duplicar, sin pisar lo más nuevo y con copias anteriores (26);
- migración 22 → 23.

`BookmarksSheetTest` cubre la hoja (abrir, marcar, nota, borrar con confirmación) y el diálogo de nota.

La fecha de cada marcador se escribe siempre en español («15 dic 2026, 6:51»): antes salía con el idioma
del sistema de pruebas («Dec 15, 2026»), visto al hacer las capturas.

**Niveles.** Implementado y probado automáticamente. **Pendiente** en el teléfono.

### 4.7 Orientación, zoom, brillo, pantalla completa y ajustes en las copias (§15-§17, §22)

**Orientación (§15).** Automática (la del móvil), Vertical u Horizontal; general o por obra. Solo se aplica a
la ventana de Shiori mientras el lector está abierto: al salir del lector vuelve la de antes, y la
orientación del sistema (el bloqueo de rotación del móvil) no se toca. Girar el móvil no recrea la pantalla
(la actividad atiende el giro ella misma), así que no se pierde la posición; en doble página «en
horizontal» se pasa de una a dos páginas sin saltar de página (§4.3).

**Zoom y ajuste (§16).**

- **Páginas:** zoom con dos dedos y doble toque, como antes, y los cuatro ajustes (pantalla, ancho, alto,
  tamaño original). Ninguno deforma la página: se mantiene la proporción.
- **Vertical (nuevo):** con dos dedos se amplía, hasta 3×, alrededor del punto pellizcado. Ampliada, un
  dedo mueve la vista por la página; al llegar arriba o abajo, el gesto sigue desplazando la lista, con su
  inercia. Ese avance cuenta como lectura del usuario, igual que arrastrar sin zoom (el capítulo se marca
  como leído con el mismo criterio).
- **Zoom y capítulo leído:** con zoom, la posición guardada, la última página vista y «se ve el final del
  capítulo» se calculan con lo que muestra la vista ampliada, no con toda la lista. Ampliar la parte de arriba
  de la última página, o llegar al borde de la imagen ampliada, no da el capítulo por terminado: hace falta
  ver el borde inferior de la última página. Antes de este cambio, con la última página entera en la
  pantalla, bastaba ampliarla para que contara como vista entera. Sin zoom, las cuentas son las de siempre. Abajo a la derecha aparece «Quitar zoom (2,0×)» para volver a la vista normal; al cambiar de
  capítulo o de modo se vuelve a la vista normal. Sin zoom, desplazar y tocar funcionan exactamente igual que antes.
- **Límite del zoom vertical:** amplía lo que ya está dibujado; no vuelve a cargar ni a decodificar las
  imágenes (misma memoria, ninguna descarga más). Las páginas se cargan a su resolución, con el ancho de la
  pantalla como máximo. Una imagen más estrecha que la pantalla (lo habitual en las tiras) se ve ampliada
  con todo su detalle. Una más ancha se ve con el detalle de ese ancho, y al ampliarla puede verse algo
  menos nítida que el original. No se ha cambiado la resolución con la que se cargan las páginas.

**Brillo y pantalla completa (§17).**

- **Brillo:** el del sistema o uno propio, con vista previa al mover el deslizador. Solo afecta a la
  ventana del lector; el brillo del sistema no cambia, y al salir vuelve el del sistema.
- **Pantalla completa:** las barras del sistema se ven con el menú del lector o están siempre ocultas. Aun
  ocultas, se pueden mostrar deslizando desde el borde, y salir del lector (atrás o gesto) funciona
  siempre. Al salir se vuelven a mostrar. Mientras se lee, la pantalla no se apaga sola.

**Tres niveles y copias (§22).**

- **Niveles:** Solo ahora, Esta obra y General, como en §4.2.
- **Desde Ajustes:** Ajustes → Lector → «Doble página, ajuste, orientación, brillo y pantalla completa»
  abre los mismos ajustes en su nivel general. El modo de lectura general sigue en su lista de siempre: es
  la misma preferencia, no un duplicado.
- **Copias de seguridad:** los ajustes generales y los de cada obra van en las copias completas, como el
  resto de ajustes. La caché del lector es propia de cada móvil y no viaja. «Solo ahora» no se guarda.
- **Restaurar en otro móvil:** si la obra tiene allí otra identidad (porque ya existía), sus ajustes se
  pasan a esa obra. Si esa obra ya tenía un ajuste propio, se respeta.

**Pruebas.**

- `ReaderViewM2Test`:
  - orientación solo mientras se lee y vuelta a la de antes (8);
  - zoom vertical: pellizco, desplazamiento y toques sin zoom, mover ampliado y quitar zoom, y las cuentas
    del zoom (9);
  - brillo propio y del sistema, y vuelta al salir (10);
  - pantalla completa (11);
  - con zoom solo cuenta lo que muestra la vista ampliada: posición, última página y final (9 y 16).
- `ReaderDoublePageTest`: una página a la vez, de derecha a izquierda y de izquierda a derecha, con toques y
  deslizando, en los dos sentidos (1 y 2).
  La prueba del zoom encontró un fallo de la primera versión (subida a la rama en `56de259`, no publicada).
  Los gestos y la capa ampliada estaban en la misma lista, y tras ampliar los toques ya no llegaban a los
  gestos del zoom: un dedo movía la lista, no la vista ampliada. Ahora los gestos van en una caja que no se
  amplía y la lista ampliada va dentro, recortada a la pantalla. Con este cambio la prueba pasa.
- `BookmarksM2Test.t26_backupsKeepReaderSettings`: ajustes generales y por obra en la copia, traslado a
  otra identidad, se respeta lo del móvil y la caché no viaja (26).
- `ReaderModesM2Test`: niveles y valores por defecto (6).

**Niveles.**

- **Implementado y probado automáticamente:** todo lo anterior. Los gestos se han probado con toques
  simulados en Robolectric.
- **Pendiente en el teléfono:** el pellizco real en una tira larga, el giro con doble página, y el brillo y
  las barras en Android 16.

## 5. Incidencia: error de hilo en `ReaderBlackPagesTest` (complemento §6)

**Qué pasó.** Una vez, en la revisión de M1.2, `pagesComeBackAfterScrollingAwayInBothDirections` falló con
`CalledFromWrongThreadException` («Only the original thread that created a view hierarchy can touch its
views»). No se volvió a reproducir.

**Qué dice la traza guardada.** El hilo que tocó la vista fue `DefaultDispatcher-worker-5`, un hilo de
fondo. Lo que hacía era el **reloj de fotogramas de la prueba** (`TestMonotonicFrameClock.performFrame`):
aplicaba los cambios de una recomposición (quitar un elemento de la lista al desplazarse), y eso pide
medir de nuevo la vista. Es decir, el fotograma entero se ejecutó en un hilo de fondo.

**Por qué.** La prueba usaba la API v1 de pruebas de Compose (`createComposeRule`). Esa versión ejecuta los
efectos con un despachador «sin confinar»: cuando una corrutina vuelve de otro hilo, sigue en ese hilo.
La página del lector carga la imagen y la trocea en hilos de fondo (`withContext(Dispatchers.IO/Default)`)
y vuelve al hilo de la composición. En la prueba, a veces se quedaba en el de fondo y, si en ese momento
tocaba un fotograma, el fotograma se hacía allí.

**¿Es de la app o de la prueba?** Se revisó la app sin darlo por supuesto:

- Las corrutinas de la página (`produceState` en `VerticalPage`) se ejecutan en la app con el despachador
  principal de Compose: al volver de un hilo de fondo, siempre vuelven al principal.
- Los fotogramas de la app los da el reloj de Android (Choreographer), en el hilo principal.
- Desde un hilo de fondo la página solo escribe su estado de carga («Decodificando…»). Compose admite
  escribir estado desde cualquier hilo: el cambio se aplica después en el hilo principal. No toca vistas.
- El registro de tiempos de carga (`PageTrace`) está sincronizado.
- No hay ninguna otra operación de interfaz fuera del hilo principal en el lector.

Conclusión: la causa está en el entorno de la prueba, no en la app. Eso coincide con que nadie ha visto
ese error en el teléfono, pero **no se ha comprobado en el teléfono**.

**Corrección (solo en la prueba).** `ReaderBlackPagesTest` usa ahora la API v2 de pruebas de Compose
(`junit4.v2.createComposeRule`, incluida en la versión de Compose que ya se usaba): las corrutinas vuelven
siempre al hilo de la prueba. La app no cambia. La clase se ha ejecutado 3 veces seguidas sin fallos con
la v2 (12 de 12 cada vez); la prueba que falló pasa en todas. Además, la prueba del límite de tiempo
(`aPageThatNeverArrivesBecomesAnErrorAfterTheLimit`, que falló 2 veces de unas 5 durante M2) ya no depende
de que la página cancelada termine antes del último fotograma.

**Estado.** Causa identificada con la traza y corregida en la prueba. Se sigue vigilando en las
ejecuciones siguientes. Las demás pruebas de Compose usan todavía la v1; no han dado este error y no se
cambian sin una causa.

## 6. Incidencia: fallo intermitente de `ExtensionStabilityTest` (no es del lector)

**Qué pasó.** En la primera ejecución completa final de M2 (702 pruebas), falló una:
`ExtensionStabilityTest.oldOrLateCrashesDoNotStartSafeMode` (comprueba que dos cierres recientes, que no
fueron al abrir la app, no activan el modo seguro). La prueba es de la etapa A (v1.0.54) y nadie la ha
cambiado en M2.

**Repeticiones.** La clase sola, 3 veces seguidas: 31 de 31 cada vez. La suite completa, 2 veces más: 702
pruebas, 0 fallos. Es decir, 1 fallo en 3 ejecuciones completas y ninguno aislada.

**Causa probable, sin confirmar.** El modo seguro y el registro de cierres son globales del proceso, y
cada prueba con la app de Robolectric vuelve a instalar el registro de cierres encima del anterior. Si un
hilo que quedó de otra prueba lanza una excepción no capturada justo mientras corre esta, se anota como
un tercer cierre con el reloj simulado de la prueba y el modo seguro se activa. No ha quedado traza de esa
excepción (el informe de esa clase se sobrescribió al repetirla), así que **no está comprobado**.

**Qué se ha hecho.** Nada en la app ni en la prueba: cambiar la prueba sin saber la causa podría ocultar
un problema real. Queda **pendiente**: si vuelve a fallar, guardar el informe XML de esa ejecución para ver
la excepción y el hilo.

**Seguimiento en M3.** Investigado en `docs/m3-biblioteca-avanzada.md` §1.6: en las pruebas, el registro de
cierres se encadenaba una vez por cada app creada y un mismo cierre se anotaba varias veces (comprobado); ya
cuenta una vez. La prueba informa ahora de los cierres anotados y de la excepción si vuelve a fallar.
