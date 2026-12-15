# Hoja de ruta de Shiori

Estado de las auditorías y de cada corrección: `docs/auditoria-v1.0.37.md` (primera),
`docs/auditoria-v1.0.51.md` (segunda) y `docs/auditoria-v1.0.62.md` (tercera, con la revisión de la v1.0.74). El documento maestro está en `docs/documento-maestro.md`. Aquí, lo aprobado para fases posteriores. **Nada de esto se
implementa hasta que lo autorice el usuario.** Este documento no sustituye al documento maestro
(empezado con la aprobación de la v1.0.80).

## Siguiente paso

1. **Etapa A** (estabilidad de extensiones): entregada en la v1.0.54, comprobada en el móvil y
   **aprobada**, con sus limitaciones documentadas.
2. **Etapa B** (rendimiento, búsqueda, formatos, +18, calidad y Biblioteca): entregada en la v1.0.56 y
   aprobada provisionalmente; las **correcciones de cierre** (falsos 0 capítulos, estados y recuentos
   de extensiones, comprobación colectiva, formatos y +18, lector, Explorar y tarjetas de Biblioteca)
   van en la v1.0.58. Detalle en `docs/auditoria-v1.0.51.md`. **Pendiente de la comprobación en el
   móvil y de la aprobación del cierre.**
3. **Etapa B.1** (lector, actualización de Biblioteca, progreso sin conexión, reintento de páginas,
   formatos, +18, etiquetas e imágenes largas; y, **adelantados** por decisión del usuario, el orden de
   capítulos, localizar el actual, el selector de capítulos del lector y el rediseño de Descargas):
   entregada en la v1.0.60 y **aprobada**.
4. **Etapa C** (criterio de leído, MyAnimeList, +18 de tres modos, obras equivalentes, búsquedas
   coherentes, capítulos reales, comparación de fuentes, capítulo alternativo, diagnóstico, copias y
   avisos): entregada en la v1.0.62. Detalle en `docs/auditoria-v1.0.51.md` y `docs/capitulos.md`.
   Tercera auditoría externa recibida.
5. **Correcciones de cierre de la etapa C** (una sola compilación autorizada): novelas e incompatibles
   fuera del comparador y de MyAnimeList, agrupación con confirmación, precarga de capítulos y
   lentitud, alternativa desde una página, cobertura (partes decimales, partidos, tomos, idiomas),
   MyAnimeList rápido o comparando, «Nuevo» hasta medianoche, navegación rápida, +18 con etiquetas
   genéricas y selector alineado; icono nuevo. Entregadas en la v1.0.74. Detalle en
   `docs/auditoria-v1.0.62.md`.
6. **Cierre funcional de la etapa C** (revisión de la v1.0.74, una sola actualización): cada fuente se
   juzga por sus propios datos (novelas), registro único de avisos, MyAnimeList como referencia de
   metadatos, +18 solo por lo sexual, selector +18 compacto, precarga acotada, «Ampliar búsqueda» y
   correcciones del usuario en las copias. Entregada en la v1.0.80. Detalle en
   `docs/auditoria-v1.0.62.md`. **Etapa C aprobada funcionalmente** (revisión externa de la v1.0.80,
   8,8/10). Siguen pendientes las comprobaciones de abajo.
7. **Documento maestro empezado** (`docs/documento-maestro.md`): bloques M1 a M11 y auditoría final.
   Solo está autorizado **M1 (descargas automáticas por obra)**; se hará cuando haya uso disponible, y
   el trabajo se detiene al terminarlo. No se empieza M2 sin aprobación.
8. **Inicio del documento maestro autorizado** (13-12-2026), en este orden: **fase previa a M1**
   (Anexo I: tirones del lector y capítulos que no quedaban leídos; ver `docs/fase-previa-m1.md`),
   **M1** (descargas automáticas) y **M1.1** (Anexo II: calendario, publicaciones y avisos; requisitos en
   `docs/documento-maestro.md`). Cada uno con su compilación. Al terminar M1.1 se detiene el trabajo; no
   se empieza M2 sin aprobación.
   - Fase previa: entregada (compilación propia). Pendiente de comprobar en el móvil.
   - M1: implementado, con las 17 pruebas de aceptación automáticas (`docs/m1-descargas-automaticas.md`).
     Pendiente de comprobar en el móvil.
   - M1.1: implementado, con las 30 pruebas de aceptación automáticas (`docs/m1-1-calendario.md`).
     Pendiente de comprobar en el móvil. Trabajo detenido aquí: M2 no empieza sin aprobación.
   - **Cierre correctivo de M1.1** (revisión de la v1.0.87): Calendario vacío tras actualizar
     corregido (día anterior como provisional, revisión prioritaria), importación de fechas históricas,
     niveles de confianza, estado de MangaUpdates (AniList no: requiere autorización), revisión al pasar a
     Leyendo, gestor de repositorios y README/guías de usuario. Base de datos v19. 25 pruebas de regresión
     y 5 de avisos, simuladas. Detalle y comprobaciones pendientes en el móvil: `docs/m1-1-calendario.md`
     §16. Implementado y probado automáticamente; **pendiente de verificar en el dispositivo**, igual que
     lo pendiente de la fase previa y de M1. M2 no empieza sin aprobación.
9. **Revisión de la v1.0.89** (autorizada en un solo mensaje, con M10 y M11 adelantados): fechas con su
   precisión (domingo y jueves ya no se desplazan), corrección de historiales, Calendario con semana
   pasada, hoy y semanas siguientes, sin «No se siguen», búsqueda ampliada de fechas, cuatro fallos del
   registro de capítulos leídos, bienvenida y centro de tutoriales (107 temas), capturas reales y README
   nuevo. Base de datos v20 (solo añade). Detalle, requisitos y comprobaciones para el móvil:
   `docs/revision-v1.0.89.md`.
   - Implementado y probado automáticamente (pruebas d01–d18, e01–e06, `v1089_*`, tutoriales y README).
   - «Capítulos pendientes» de la descarga automática: verificado en el dispositivo por el usuario.
   - **Pendiente de comprobación en el teléfono:** fechas del Calendario, el lector (el caso concreto del
     usuario no se reprodujo), descarga automática de publicaciones futuras, tutoriales y bienvenida.
   - La prueba de fluidez de 50 capítulos queda pendiente durante el uso normal.
   - M10 y M11 quedan adelantados para las funciones actuales; en adelante, mantener tutoriales y
     documentación al día. Trabajo detenido aquí: **M2 no empieza sin autorización.**
10. **M1.2** (revisión de la v1.0.97, con los anexos de Play Protect y de auditoría integral del lector):
    descargas más rápidas (simulado: 46 → 97 capítulos/min), un aviso por lote con
    Pausar/Reanudar/Cancelar y ajustes de avisos, páginas negras y precarga del lector, diagnóstico
    integral, actualizador con huella SHA-256, insignia del README y tutoriales (110 temas). Detalle:
    `docs/m1-2-descargas-y-lector.md` y `docs/play-protect.md`.
    - Implementado y probado automáticamente (26 pruebas de aceptación, 30 del lector, precarga).
    - **Pendiente de verificar en el teléfono:** todo lo de M1.2 (lista en §11 de su informe) y lo que
      seguía pendiente de M1.1 y de la v1.0.89.
    - Play Protect: no resuelto; se comprueba en la próxima actualización real.
    - Trabajo detenido aquí: **M2 no empieza sin autorización.**
11. **Cierre correctivo de M1.2** (revisión de la v1.0.111): borrar todo de una obra o de Shiori ofrece
    desactivar la descarga automática; reactivar permite recuperar lo borrado (solo de esa obra) con un
    desglose que coincide con lo que se pone en cola y modalidad por obra (base de datos v21, sin
    migraciones destructivas); concurrencia de borrado y reconciliación bajo un cerrojo; fichas que se ven
    al momento con datos y lista guardados (marcados como tales); actualizador con huella SHA-256 en tres
    estados, redirecciones solo HTTPS y firma desde Android 8; tutoriales (114 temas). Detalle:
    `docs/m1-2-cierre.md`.
    - Implementado y probado automáticamente (30 pruebas de aceptación y pruebas de diálogos).
    - **Pendiente de verificar en el teléfono:** lista en §7 de su informe.
    - Play Protect: limitación externa; el usuario decidió no registrarse como desarrollador por ahora.
    - Trabajo detenido aquí: **M2 no empieza sin autorización.**

12. **M2: lector avanzado** (con el cierre funcional de M1.2 y el complemento tras la auditoría de la
    v1.0.120): descargas con error y motivo, reintentos espaciados, validación de imágenes y de CBZ (base
    de datos v22); modo automático explicado, doble página, ajuste de página, orientación, brillo,
    pantalla completa, zoom vertical, tarjeta de fin, ajustes en tres niveles; marcadores y notas (base de
    datos v23); tutoriales (122 temas). Detalle: `docs/m2-lector-avanzado.md`, `docs/m2-matriz-pruebas.md`
    y `docs/m2-rendimiento.md`.
    - Implementado y probado automáticamente (36 pruebas de la matriz y las del complemento).
    - **Pendiente de verificar en el teléfono:** todo M2 (lista de comprobación en la entrega) y lo que
      seguía pendiente de bloques anteriores.
    - Regresiones que siguen **abiertas** hasta comprobarlas en el teléfono: páginas negras, tirones en
      sesiones largas, capítulos que no quedan leídos, rendimiento de la precarga y descargas automáticas
      de publicaciones futuras.
    - Trabajo detenido aquí: **M3 no empieza sin autorización.**

13. **M3: biblioteca avanzada, valoraciones y reseñas** (con las correcciones iniciales de M2): «Quitar zoom» y
    gestos con zoom en los modos de páginas, memoria de los capítulos fallidos, descargas fallidas antiguas;
    organización de la Biblioteca (recuentos, búsqueda por alternativos, filtros, orden, tarjetas); Historial y
    Resumen; valoraciones rápida y avanzada con pesos (base de datos v24); reseñas con spoilers y quitar obras de
    Shiori, de MyAnimeList o de los dos, conservando los datos (base de datos v25); copias; tutoriales (131
    temas). Detalle: `docs/m3-biblioteca-avanzada.md`, `docs/m3-matriz-pruebas.md`,
    `docs/m3-checklist-telefono.md` y `docs/m3-novedades.md`.
    - Implementado y probado automáticamente (36 pruebas de la matriz y las pedidas al aprobar M3-5).
    - **Pendiente de verificar en el teléfono:** todo M3 (guía en `docs/m3-checklist-telefono.md`).
    - Regresiones que siguen **abiertas** hasta comprobarlas en el teléfono: páginas negras, tirones en
      sesiones largas, capítulos que no quedan leídos, rendimiento de la precarga y descargas automáticas
      de publicaciones futuras.
    - Trabajo detenido aquí: **M4 no empieza sin autorización expresa.**

### Comprobaciones pendientes de la etapa C (no se borran)

- MyAnimeList sin cuenta conectada contra el servicio real (la compilación publicada recibe el Client
  ID del secreto `MAL_CLIENT_ID` de GitHub; falta ver en el móvil «Datos de MyAnimeList» en la
  información técnica de una ficha).
- Rendimiento de la precarga en sesiones largas.
- Pérdida del Wi-Fi durante la precarga.
- «Ampliar búsqueda» de la alternativa de página.
- Restaurar una copia con correcciones manuales.
- Avisos durante un periodo largo.

Verificado en el móvil por el usuario (v1.0.80): Berserk y Vagabond fuera de «Solo +18» y visibles
con el +18 excluido (búsqueda exhaustiva); selector +18 compacto; aviso de fuentes con una cantidad
sospechosa de capítulos; avisos de «Lector Omnisciente».

## Etapa B: entregada en la v1.0.56 (pendiente de aprobación)

Orden seguido (punto 14.8 de la autorización): motor → carga diferida, cachés y concurrencia →
modalidades y gestión de fuentes → formatos incompatibles → clasificación → +18 → calidad y tarjetas
→ vista de Biblioteca → pruebas de rendimiento y regresión → publicación.

- **B1–B2.** Índice de extensiones (se listan sin ejecutar su código), inicialización bajo demanda
  (3 a la vez), desactivadas nunca ejecutan código, cachés con límite, Explorar carga una vez y
  muestra los resultados según llegan, consultas con concurrencia limitada y cancelación.
- **B3.** Rápida / Ampliada (por defecto) / Exhaustiva (solo a petición); prioridades por fuente
  (principal, secundaria, normal, excluida) en Ajustes, guardadas y en las copias; recuento de fuentes
  (con resultados, sin resultados, con error, sin respuesta, pendientes). Extensiones: buscador,
  filtro por estado y activar/desactivar en bloque con confirmación.
- **B4–B5.** Formatos Manga / Manhwa / Manhua / Formato incompatible / Sin clasificar; cómics
  occidentales y novelas fuera de Explorar y Descubrir; clasificación guardada en la identidad;
  corrección manual en la ficha; opción de ocultar formato desconocido.
- **B6.** +18 Equilibrado (por defecto) / Estricto / +18 activado; se corrige la fuga de obras adultas
  sin etiqueta explícita.
- **B7.** Tarjetas uniformes (portada, título, formato, capítulos del proveedor o «Sin comprobar»,
  proveedor) y cuatro filtros de calidad independientes (0 capítulos confirmados, encendido por
  defecto).
- **B8.** Biblioteca en 2, 3 (por defecto) o 4 columnas o en lista; Ajustes → Biblioteca →
  Visualización y botón rápido; se guarda y va en las copias. (Cumple, para la Biblioteca, el punto
  «Cuadrículas» de «Biblioteca y vistas»; Explorar y Descubrir siguen pendientes.)
- **B9.** Pruebas de rendimiento simuladas con 5, 10, 25, 50, 100 y 210 extensiones (antes y después).
- **Correcciones de cierre (v1.0.58).** BC1 falsos «0 capítulos» (consultas solapadas de ficha y
  capítulos); BC2 «Operativa con fallos», recuento de fuentes explicado («¿Qué fuentes?») y las que se
  recuperan vuelven a las búsquedas; BC3 comprobación colectiva; BC4 fuentes de formato incompatible o
  mixtas (propuestas, confirma el usuario), correcciones de formato en las copias y portadas difuminadas
  mientras se comprueba el +18; BC5–BC6 lector vertical sin saltos y sin reducir tiras largas, con
  diagnóstico de calidad; BC7 Explorar conserva la posición y busca las portadas que faltan; BC8
  tarjetas de Biblioteca alineadas en 2/3/4 columnas.

## Etapa B.1: entregada en la v1.0.60 (aprobada)

- Lector: vuelve al capítulo, la página y la altura dentro de la página aunque Android cierre la app;
  abrir un capítulo o llevarlo al final de golpe no lo da por leído; las relecturas no bajan nada.
- Biblioteca: actualización a mano que siempre termina (tiempos máximos, cancelar, mensaje final),
  sin peticiones repetidas y por fuente.
- Progreso sin conexión compartido entre Biblioteca y Descargas.
- Reintentar página: operación real (sin caché; luego, lista de páginas nueva), con motivo y estado.
- Adelantados: orden de capítulos y localizar el actual en todas las fichas, selector de capítulos en
  el lector y Descargas en lista o cuadrícula que abre la ficha de la obra.
- Formatos por etiquetas explícitas (novelas, cómics occidentales; adaptaciones ilustradas se quedan);
  difuminado +18 solo mientras se comprueba; etiquetas de Biblioteca que caben en 2/3/4 columnas;
  tiras de más de 16 384 px decodificadas por partes.

## Etapa C: entregada en la v1.0.62 (pendiente de comprobación y de la tercera auditoría)

Autorizada el 9-12-2026 en el orden C.0 → C.4. Lo que se pidió (C1–C9 de la propuesta anterior) y
dónde quedó:

- **C.0** Criterio de leído en tres modos, sin tiempo mínimo; MyAnimeList (preferencias, vincular no
  es añadir, coincidencias dudosas por confirmar, envío de pendientes; `docs/myanimelist.md`); selector
  +18 Excluir / Todos / Solo +18; etiquetas de Biblioteca proporcionales.
- **C1 Capítulos reales: hecho** (C.2). Clasificador por metadatos; los avisos no cuentan como
  capítulos, nuevos, últimos ni leídos. Se aplica a disponibilidad, recuentos, progreso, MyAnimeList y
  avisos. Reglas en `docs/capitulos.md`.
- **C2 Mejor proveedor y C9 cobertura real: hechos** (C.2). Recomendación con reglas explícitas y
  motivo; «Mejor comprobada» si faltan fuentes; nunca se cambia sola. La comparación se ve **antes de
  vincular** (§19), con estados progresivos y sin ceros falsos.
- **C3 Comparador en la ficha: hecho** (C.2). «Fuentes de esta obra».
- **C4 Búsquedas coherentes: hecho** (C.1). Mismas consultas en la búsqueda de una obra, MyAnimeList
  y el diagnóstico; los tiempos agotados no prueban que la obra no exista.
- **C5 Diagnóstico: hecho** (C.3–C.4), con «Fuente activa» por su nombre.
- **C6 Copias: hecho** (C.3–C.4). Conflictos de formato 3 separados e informados, lista que se relee,
  retención solo de automáticas y recuperación de la copia protegida.
- **C7 Avisos: hecho** (C.3). La etiqueta «Nuevo» hasta las 00:00 se hizo en las correcciones de
  cierre (`docs/auditoria-v1.0.62.md` §9). Avisos también desde las fuentes vinculadas (no solo la
  activa): **pendiente** para la fase de avisos (§12 de la tercera auditoría).
- **C8 Agrupar obras repetidas: hecho en Explorar** (C.1), solo con equivalencias confirmadas.
- **Recuperar un capítulo que falla desde otro proveedor: hecho** (C.3), entre las fuentes ya
  vinculadas a la obra.

## Propuestas del usuario (9-12-2026)

- Número de capítulos en las tarjetas y ocultar obras sin capítulos o sin portada: **hechos en la
  etapa B** (B7); desde la etapa C cuentan solo los capítulos de la historia.
- Unir obras repetidas como en Repisa: **hecho en la etapa C** (C.1) para Explorar, con las reglas de
  arriba. En la Biblioteca cada obra ya es una sola tarjeta por su identidad.

## Errores conocidos (sin corregir todavía)

Corregidos en la etapa C (pendientes de comprobar en el móvil): recuentos con avisos o reseñas,
«Fuente activa: ?» y la copia protegida que no se podía restaurar.

Corregidos en las correcciones de cierre (pendientes de comprobar en el móvil): novela recomendada,
140.1/140.2 contados como capítulos distintos, lentitud creciente al pasar de capítulo, sin
alternativa desde una página, «Nuevo» que desaparecía al abrir la ficha, obra de la pantalla anterior
abierta al cambiar rápido de pestaña, Berserk y Vagabond como +18 y selector +18 desalineado.
Corregidos en el cierre funcional (v1.0.80, pendientes de comprobar en el móvil): novela vinculada
dada por buena («I Killed the Main Player»), avisos que no llegaban si otra vía encontraba antes los
capítulos («Lector Omnisciente», «Cómo criar villanos»), Berserk y Vagabond como +18 por etiquetas de
madurez, precarga que recordaba todo lo leído y búsqueda de alternativa que no decía cuánto había
revisado.
Corregidos en M1.1 (pendientes de comprobar en el móvil): Calendario con obras Completadas, Abandonadas,
de «Plan para leer» o finalizadas con todo traducido; obras activas en «Sin día fijo» porque su fuente
no da fechas; aviso que no llegaba si se abría la ficha antes de la revisión; avisos no enviados sin
decir por qué. Causa del aviso perdido del sábado 12-12-2026 sin confirmar: lo dirá el diagnóstico de
publicaciones de la obra (ver `docs/m1-1-calendario.md` §1).
Limitaciones que quedan: ver `docs/auditoria-v1.0.62.md`.

- Un capítulo de novela sin marca en su título no se distingue por los datos de la fuente (se puede
  marcar a mano).
- Sustituir una sola página por la de otra fuente: experimental, no se hace (se abre el capítulo
  entero en la otra fuente).

- Un aviso publicado con un título de capítulo normal («Capítulo 141») no se puede distinguir solo con
  los datos de la fuente.

- Obras de cómic occidental en fuentes que no indican el formato: quedan «Sin clasificar» y se ven en
  el modo por defecto hasta que el usuario marca la fuente o corrige la obra (o activa «Ocultar formato
  desconocido»). Shiori lo propone, pero no lo decide solo.
- Páginas enormes (más de ancho de pantalla × 16 384 píxeles) se siguen reduciendo, mucho menos desde la
  v1.0.60 (se decodifican por partes); el diagnóstico de calidad lo indica. En el modo de páginas (no
  vertical) se cargan como antes.
- **Tirones intermitentes al desplazar un manhwa** (Anexo I): causas encontradas y corregidas en la fase
  previa a M1 (repintado del lector en cada fotograma, precarga que decodificaba y tiraba las imágenes,
  páginas altas duplicadas en memoria, alto provisional, competencia con descargas). **Sin medir en el
  móvil**: sigue abierto hasta que se compruebe; si persiste, el diagnóstico del lector ya mide la
  fluidez en el teléfono y pasa a M2. Detalle en `docs/fase-previa-m1.md`. En M2 se repitió la medición
  simulada antes/después (`docs/m2-rendimiento.md`); sigue abierto hasta medirlo en el teléfono.
- Capítulos que no quedaban leídos al terminarlos (Anexo I): corregido en la fase previa a M1,
  pendiente de comprobar en el móvil. Revisado otra vez en M1.2 (sin regresión nueva encontrada).
- **Páginas negras al volver a una página ya vista** (anexo de M1.2, P0): causa probable corregida
  (páginas troceadas sin guardar en memoria y aviso de carga fuera de la vista), con pruebas que miran lo
  que se dibuja. **Sigue abierto** hasta comprobarlo en el teléfono; si pasa, *Diagnóstico* → *Copiar*.
- **Precarga menos eficaz** (anexo de M1.2): regresiones confirmadas en simulación (listas caducadas,
  inicio tardío, parada al primer fallo) y corregidas; sin medir en el teléfono.
- Una página que quedó en error a la vista no se reintenta sola al volver la conexión (se pulsa
  *Reintentar página* o se pasa por ella otra vez): a propósito, para no reintentar en bucle.
- **Aviso de Play Protect en cada actualización:** ver `docs/play-protect.md`. No resuelto.
- Carga lenta de algunos capítulos: la lentitud creciente entre capítulos se corrigió en la v1.0.62+
  (peticiones sin cancelar); si sigue lenta una fuente concreta, el diagnóstico del lector da las cifras.
- Mieruko-chan: posible sentido de lectura incorrecto. Investigado en M2: «Automático» solo miraba el
  idioma original, que las obras de extensión no traen, y caía en vertical. Corregido (fuente, formato e
  idioma, nunca por título); pendiente de comprobar en el móvil con esa obra.
- Algunas extensiones fallan por la web (caída, Cloudflare, cambios): se ven en Extensiones con su
  motivo; no es un fallo de Shiori (p. ej. Comiwa, «Error de la fuente» al leer la ficha).
- Tras actualizar a la v1.0.56, la primera apertura carga las extensiones una vez (se crea el índice).

## Aprobado para fases posteriores

### Fichas y capítulos

- **Ordenar capítulos** y **localizar el capítulo actual**, en todas las fichas: **adelantados y hechos
  en la etapa B.1** (v1.0.60).

### Descargas

- Descargas automáticas por obra (obra completa o capítulos pendientes, solo Wi-Fi, pausas por
  conexión y espacio, exclusiones manuales, copias): **hechas en M1** (`docs/m1-descargas-automaticas.md`).
- Abrir la ficha desde Descargas (también sin internet), filtro «Solo descargados», número y tamaño,
  borrar por capítulo o por obra: **adelantados y hechos en la etapa B.1** (v1.0.60), junto con la
  vista de lista o cuadrícula de 2/3/4 columnas.

### Biblioteca y vistas

- Cuadrículas de 2, 3 o 4 columnas y vista de lista (3 columnas por defecto): **hecho para la
  Biblioteca en la etapa B**.
- Personalización independiente por pantalla para Explorar y Descubrir (en Ajustes y con un botón
  rápido; se guarda y va en las copias): pendiente.
- Etiqueta «Nuevo» hasta las 00:00 (hora local) del día siguiente; no desaparece al abrir, leer ni
  reiniciar; es distinta del número de capítulos pendientes.
- Corregir a mano el formato de una obra (manga, manhwa, manhua): **hecho en la etapa B** (ficha).
- Quitar una obra de forma independiente: solo de Shiori, solo de MyAnimeList o de las dos (nunca
  borrado remoto automático).

### Valoraciones, colecciones y descubrimiento

- Valoraciones propias de las obras.
- Colecciones (agrupar obras a gusto del usuario).
- Descubrimiento inteligente (recomendaciones a partir de lo leído).
- AniList como alternativa o complemento de MyAnimeList.

### Estadísticas y objetivos

- Estadísticas de lectura.
- Objetivos de lectura.

### Calendario y avisos

- Calendario inteligente: obras sin día de publicación conocido, pausas, temporadas, obra terminada
  o cancelada.
- Avisos avanzados: nuevas temporadas, regreso de hiatus, traducciones nuevas, fuente encontrada para
  obras sin fuente; tipos y frecuencia configurables, horas de silencio, historial de avisos y enlace
  directo. Nunca inventar eventos.

### Personalización

- Personalización de la apariencia y de las pantallas (además de las cuadrículas y vistas de arriba).

### Lectura

- Todas las funciones de lectura aprobadas en los mensajes originales (se detallarán en el documento
  maestro). El selector de capítulos dentro del lector se adelantó a la etapa B.1 (hecho).

### Fuentes

- Independencia completa de MangaDex (las etapas B y C avanzan en ello).
- Optimizar el sistema de fuentes: primera parte hecha en la etapa B; carga lenta de algunos
  capítulos (falta reproducirla).
- Ajustes propios de cada extensión y resolver el bloqueo de Cloudflare desde la app.
- Mieruko-chan: posible sentido de lectura incorrecto. Investigado en M2: «Automático» solo miraba el
  idioma original, que las obras de extensión no traen, y caía en vertical. Corregido (fuente, formato e
  idioma, nunca por título); pendiente de comprobar en el móvil con esa obra.

### Documento maestro

- Empezado tras aprobar la etapa C: orden de bloques, requisitos de M1 (descargas automáticas), M10
  (bienvenida y centro de tutoriales) y M11 (presentación en GitHub) en `docs/documento-maestro.md`.
  Todo lo de esta sección «Aprobado para fases posteriores» sigue vigente y se reparte en esos bloques.

### Propuestas del usuario aprobadas con la v1.0.80

1. Descargas automáticas por obra, estilo Spotify → **M1**.
2. Bienvenida inicial y centro completo de tutoriales → **M10**.
3. Rediseño público del repositorio de GitHub → **M11**.

### GitHub

- Revisión posterior de las versiones publicadas en GitHub: qué versiones se quedan; durante el
  desarrollo no se borra ninguna.
- Presentación pública del repositorio para usuarios nuevos: ver M11 en `docs/documento-maestro.md`.
