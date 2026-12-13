# Fase previa a M1 (Anexo I): lector

Autorizada con «SHIORI — Autorización de inicio de M1 y anexos complementarios», junto con M1 y
M1.1. Va en una compilación propia, antes de M1. Niveles de verificación usados aquí: **Implementado**,
**Probado automáticamente** (pruebas en el ordenador, con Robolectric), **Probado (simulado)**,
**Probado en emulador**, **Verificado en dispositivo** y **Pendiente de comprobación**. En este entorno
no hay emulador ni teléfono: nada de esta fase está probado en emulador ni verificado en el móvil.

## 1. Capítulos que no quedaban como leídos (prioridad, §5-8)

**Causa.** El lector solo daba por leído un capítulo cuando la primera página visible era la última y se
había llegado «sin saltos» comparando páginas seguidas. En el modo vertical, con varias páginas cortas a
la vista o con una tira muy larga, la última página casi nunca es la primera visible: se llegaba al final
leyendo y no contaba. Además, «Siguiente» no marcaba nada: abría el siguiente capítulo y el anterior se
quedaba sin marcar. Y el guardado podía llegar tarde y pisarse con otro.

**Corrección** (Implementado, Probado automáticamente):

- Final natural en el modo vertical = ver el borde inferior de la última página ya cargada (o que no
  pudo cargar), habiendo llegado desplazándose el propio usuario (`ChapterReadTracker`).
- Se distinguen: final natural, salto con la barra de páginas hasta el final, cambio con el selector de
  capítulos, salir a medias y «Siguiente» tras terminar. Solo el final natural y «Siguiente» después de
  haber visto la última página marcan el capítulo (sin tiempo mínimo y sin segunda confirmación).
- Tras un salto hay que avanzar de verdad (unas páginas) para que el final cuente como leído.
- Modo manual: nunca marca solo y nunca se activa por su cuenta.
- Páginas que no cargaron: no se da por leído; se ofrece marcarlo, diciendo cuántas faltaron.
- Guardado: local primero, en una cola ordenada (`ProgressWriter`), con un cerrojo en el repositorio;
  nunca se desmarca al releer, no se pisa con escrituras tardías, no se duplica y no espera a
  MyAnimeList (si MyAnimeList falla, lo local ya está guardado). Sobrevive a cerrar el lector enseguida.
- Capítulos antiguos que llegaron a su última página sin quedar marcados: la ficha lo dice y ofrece
  marcarlos (solo esos, y solo si se acepta). Nada se inventa.
- Pruebas de regresión en `ReaderProgressTest` (15 pruebas, varias con más de un escenario, incluido
  el guardado lento a propósito y 40 guardados a la vez) y `ReaderRestoreTest`. Lo que necesita el
  teléfono (forzar el cierre de la app, reiniciar el móvil, sin conexión real) queda pendiente de
  comprobación.

**Pendiente de comprobación en el móvil**: leer varios capítulos seguidos de un manhwa con «Siguiente» y
ver que todos quedan leídos; saltar al final con la barra y ver que no cuenta.

## 2. Tirones al desplazar tras una sesión larga (§3-4, §9-10)

**Síntoma (del usuario).** Pequeños tirones intermitentes al desplazar en vertical un manhwa, que
desaparecen solos al rato. Se vio en una obra leída desde el capítulo ~3-5 hasta el 65 con Shiori; no
está confirmado que fuera en una sola sesión ni que el número de capítulos sea la causa. Encaja con
trabajo que compite durante un rato con la página que se lee (p. ej. la precarga del capítulo siguiente
al acercarse al final, una descarga o el recolector de memoria) más que con algo que crece sin parar.

**Investigación (revisión del código; sin teléfono ni emulador aquí).** Causas encontradas, de más a
menos probables:

1. **El lector entero se repintaba casi en cada fotograma.** La posición dentro de la página (pasos de
   1 %) iba en el estado de la pantalla: en una tira larga cambiaba decenas de veces por segundo y cada
   cambio recomponía todo el lector (barras, lista, páginas visibles), además de guardar en el estado de
   Android tres valores y lanzar y cancelar una tarea. **Corregido**: la posición se guarda aparte; la
   pantalla solo cambia al cambiar de página. Prueba que falla con el código anterior:
   `scrollingInsideAPageDoesNotRecomposeTheReaderButIsSaved`.
2. **La precarga decodificaba cada imagen y la tiraba.** La precarga «solo al disco» (las páginas
   siguientes del capítulo y los capítulos siguientes) pedía la imagen a Coil sin caché de memoria, pero
   Coil la decodificaba entera igualmente: decenas de milisegundos de CPU y varios MB de memoria por
   página, justo al final de cada capítulo (cuando se precarga el siguiente), compitiendo con la página
   que se lee y llenando la memoria de basura que el recolector limpiaba mientras se desplazaba.
   **Corregido**: `DiskOnlyDecoder` descarga y guarda en el disco sin decodificar (prueba
   `prefetchDoesNotDecodeTheImage`).
3. **Las páginas altas ocupaban el doble.** Una página de más de 4 096 px se trocea en copias para
   dibujarla, pero la imagen entera seguía en la caché de memoria (inútil para dibujar) y echaba de ella
   a las páginas normales. **Corregido**: tras trocearla, la entera sale de la caché de memoria.
4. **Subida de imágenes a la GPU en el momento de dibujar.** Las páginas son imágenes en memoria
   normal (hacen falta para trocearlas); la primera vez que se dibujan se suben a la GPU, en el hilo de
   dibujo. **Mejorado**: `prepareToDraw()` adelanta esa subida en cuanto la página está lista.
5. **Altura provisional de las páginas.** Mientras una página no se ha cargado se reservaba el hueco de
   una página de manga (proporción 0,7); al cargar una de manhwa, mucho más alta, la lista se
   recolocaba. **Mejorado**: se reserva la proporción típica (mediana) de las páginas ya cargadas del
   capítulo (prueba `unknownPagesReserveTheTypicalHeightOfTheChapter`).
6. **Competencia con descargas y precarga.** **Corregido** con el orden del §9 (`ReaderPriority`): lo
   visible primero; luego las siguientes páginas del capítulo; luego la precarga de capítulos; y al
   final las descargas. Mientras se carga una página visible, la precarga y las descargas esperan (como
   mucho 3 s por paso) y siguen: no se detienen ni se desactivan.

Revisado y descartado como causa principal: crecimiento de lo que el lector recuerda (la información de
páginas se borra al cambiar de capítulo; la precarga y el registro están acotados; la caché de memoria
de Coil está limitada al 20 % de la memoria de la app), las claves de la lista (por posición, estables)
y el trabajo de disco en el hilo principal (las consultas a la caché ya iban en hilos de E/S).

No se ha bajado la calidad de imagen ni se ha desactivado la precarga.

**Mediciones.** Macrobenchmark, Perfetto y JankStats necesitan un dispositivo o emulador, que no hay en
este entorno: **no hay cifras de fotogramas medidas** y no se presentan cifras simuladas como si fueran
del móvil. Para medir en el propio teléfono se añadió al diagnóstico del lector (menú ⋮ → Calidad de la
página → Copiar) una sección de **fluidez** con FrameMetrics de Android (lo mismo que usa JankStats):
fotogramas, frecuencia de la pantalla, porcentaje con tirón (más del doble del plazo de un fotograma),
fotogramas muy lentos (≥ 50 ms), duración P50/P95/P99, y cuántos tirones coincidieron con la carga de una
página visible, con la precarga o con una descarga. También: tiempo de carga de las páginas visibles
(media y P95) y de dónde llegaron (memoria, disco o red), memoria nativa (imágenes), memoria de imágenes de Coil, veces y tiempo del recolector de
basura en la sesión, temperatura del móvil (y la más alta de la sesión), minutos y capítulos abiertos en la sesión, versión, modo de lectura, criterio de
leído, capítulo actual, páginas que no cargaron, ajustes y estado de la precarga, descarga en marcha,
veces que se cedió el paso al lector, guardados pendientes, último guardado y últimos pasos. Sin
direcciones completas, claves, credenciales ni contenido de las páginas.

**Estado: Implementado y Probado automáticamente; Pendiente de comprobación en el móvil.** El tirón no se
da por corregido hasta que el usuario lo compruebe: si sigue, el texto copiado del diagnóstico tras una
sesión larga dice si coincide con cargas, precarga, descargas o el recolector, y el problema sigue
abierto para M2.

Comprobación sugerida en el móvil: leer un manhwa largo de seguido (20+ capítulos con «Siguiente»), con
y sin descargas en marcha, con precarga 0, 1 y 2; si aparece un tirón, abrir el diagnóstico y copiarlo.

**Limitaciones.** La medición de fotogramas se hace en el propio teléfono y solo con el lector abierto.
El modo por páginas no avisa todavía de sus cargas visibles al orden de prioridad (solo el vertical,
donde se notaban los tirones).
