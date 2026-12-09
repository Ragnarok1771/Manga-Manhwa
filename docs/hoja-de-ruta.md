# Hoja de ruta de Shiori

Estado de las auditorías y de cada corrección: `docs/auditoria-v1.0.37.md` (primera) y
`docs/auditoria-v1.0.51.md` (segunda). Aquí, lo aprobado para fases posteriores. **Nada de esto se
implementa hasta que lo autorice el usuario.** Este documento no sustituye al documento maestro, que
aún no se ha empezado.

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
   entregada en la v1.0.60. Detalle en `docs/auditoria-v1.0.51.md`. **Pendiente de la comprobación en
   el móvil y de la aprobación.**
4. Después, solo con aprobación, la etapa C. El documento maestro tampoco se empieza todavía.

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

## Etapa B.1: entregada en la v1.0.60 (pendiente de aprobación)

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

## Etapa C: búsqueda, cobertura y proveedores por obra (pendiente de autorización)

- Recuperar una página que falla desde otro proveedor de la misma obra: **aprobado para la etapa C**
  (no se ha empezado).

- **C1. Capítulos reales.** Clasificar: narrativos normales, decimales narrativos, especiales,
  historias secundarias, avisos, comunicados, reseñas, anuncios, duplicados y desconocidos. Los avisos
  y comunicados no cuentan como capítulos; los decimales no se excluyen solos; los desconocidos se
  conservan marcando la duda. Tener en cuenta volúmenes, ediciones, capítulos divididos y faltantes.
  Aplicarlo también a disponibilidad, estadísticas, progreso importado y avisos. Hoy `ChapterReport`
  solo distingue entradas y duplicados, y `MalSync.locate()`/`findInExtensions()` miran sobre todo el
  número máximo y paran en la primera fuente que alcanza el progreso.
- **C2. Mejor proveedor.** Separar «encontrar rápido una fuente» de «comparar cobertura». Comparar
  por: capítulo que se necesita, capítulos narrativos únicos, último narrativo, huecos, idioma,
  edición, estabilidad y preferencias. No recomendar por tener un número máximo mayor o más avisos.
  Nunca cambiar de proveedor sin avisar.
- **C3. Comparador en la ficha.** Ver las fuentes ya vinculadas, comparar su cobertura y cambiar sin
  repetir la búsqueda: fecha de la última comprobación, último capítulo narrativo, cantidad, extras,
  avisos y estado, cuando haya datos fiables. Sin consultas masivas desde Explorar (caché y bajo
  demanda). Se conservan identidad, estado, valoración, historial y progreso.
- **C4. Búsquedas coherentes.** Unificar lo que comparten la búsqueda de una obra y la masiva; revisar
  límites de variantes, títulos alternativos y candidatos; usar los títulos y alias guardados; no
  depender de MangaDex para los títulos traducidos; un tiempo agotado no prueba que la obra no exista;
  decir cuándo la búsqueda quedó incompleta; confirmación manual ante coincidencias dudosas; no fusionar
  obras distintas, secuelas, novelas ni remakes por parecido. Casos de regresión (con proveedores
  controlados y datos ficticios): I Killed the Main Player, The Horizon, The Legend of the Northern
  Blade, Land of the Lustrous, Latna Saga, The Novel's Extra, Campo de Batalla Superhumano y 86.
- **C5. Diagnóstico de fuentes.** En `SourceDiagnostics.kt` la fuente activa se excluye de las
  coincidencias y puede decir que ninguna extensión encontró la obra. Distinguir: coincidencia en la
  fuente actual, en otras, candidatos con otro título, sin resultados, fuentes no consultadas, errores y
  tiempos agotados. Corregir «Fuente activa: ?» (viene de `DetailViewModel.diagnose`, que solo
  reconoce MangaDex o una obra de extensión). Documentar en I Killed the Main Player la diferencia
  entre la fuente anterior (MangaDex, 8 capítulos en español) y la actual (Mangas.in, 142 entradas
  numeradas 1–141 cuyas últimas son «Capítulo 141: Reseña» y «Capítulo 140.1: Aviso»).
- **C6. Copias de seguridad.** Refrescar la lista al volver del gestor de archivos si se borraron o
  cambiaron archivos; comprobar que quedan 3 automáticas sin tocar manuales ni protegidas; revisar el
  conflicto de restauraciones de formato 3 en que una referencia externa puede quedar asociada a obras
  distintas. No borrar ni fusionar datos dudosos automáticamente. La copia protegida que no se podía
  restaurar (informe del usuario sobre la v1.0.51) entra aquí.
- **C8. Agrupar obras repetidas (como en Repisa).** Una sola tarjeta para la misma obra en varios
  proveedores, eligiendo la mejor versión y dejando elegir otra. Solo se agrupan equivalencias
  **confirmadas** (identidad, MAL, MangaDex, títulos alternativos verificados); **nunca solo por
  parecido del título**. «86: Operation High School» (y otros spin-offs, secuelas, novelas o remakes)
  queda separada de la obra principal «86». No destructivo: se puede deshacer y no borra referencias.
- **C9. Comparar la cobertura real.** Contar capítulos narrativos únicos, sin avisos ni comunicados,
  conservando los decimales narrativos; mostrar la fecha de comprobación y los huecos. Recomendar la
  fuente con mejor cobertura (p. ej. 102 frente a 100 capítulos reales) explicando por qué, y **nunca
  sustituir en silencio** la fuente que eligió el usuario. Relacionado con C1–C3.
- **C7. Notificaciones.** `checkUpdates()` revisa solo la fuente activa: documentarlo y conservar los
  avisos. No avisar de comunicados como capítulos nuevos. Mantener la deduplicación sin impedir avisos
  futuros de la misma obra. Calendario, hiatus y temporadas quedan para sus fases.

## Propuestas del usuario (9-12-2026)

- Número de capítulos en las tarjetas y ocultar obras sin capítulos o sin portada: **hechos en la
  etapa B** (B7), con el recuento que da el proveedor; contar solo capítulos reales es C1.
- Unir obras repetidas como en Repisa: **etapa C** (C8), con las reglas de arriba.

## Errores conocidos (sin corregir todavía)

- Los recuentos de capítulos incluyen avisos, reseñas o comunicados si el proveedor los publica como
  capítulos (p. ej. I Killed the Main Player en Mangas.in: «Capítulo 141: Reseña»). Etapa C (C1).
- «Fuente activa: ?» en el diagnóstico de capítulos de algunas fichas. Etapa C (C5).
- Una copia protegida que no se podía restaurar (informe sobre la v1.0.51). Etapa C (C6).
- Obras de cómic occidental en fuentes que no indican el formato: quedan «Sin clasificar» y se ven en
  el modo por defecto hasta que el usuario marca la fuente o corrige la obra (o activa «Ocultar formato
  desconocido»). Shiori lo propone, pero no lo decide solo.
- Páginas enormes (más de ancho de pantalla × 16 384 píxeles) se siguen reduciendo, mucho menos desde la
  v1.0.60 (se decodifican por partes); el diagnóstico de calidad lo indica. En el modo de páginas (no
  vertical) se cargan como antes.
- Carga lenta de algunos capítulos: falta reproducirla.
- Mieruko-chan: posible sentido de lectura incorrecto (sin investigar).
- Algunas extensiones fallan por la web (caída, Cloudflare, cambios): se ven en Extensiones con su
  motivo; no es un fallo de Shiori (p. ej. Comiwa, «Error de la fuente» al leer la ficha).
- Tras actualizar a la v1.0.56, la primera apertura carga las extensiones una vez (se crea el índice).

## Aprobado para fases posteriores

### Fichas y capítulos

- **Ordenar capítulos** y **localizar el capítulo actual**, en todas las fichas: **adelantados y hechos
  en la etapa B.1** (v1.0.60).

### Descargas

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
- Mieruko-chan: posible sentido de lectura incorrecto (sin investigar).

### Documento maestro

- Mejoras estéticas y funciones del documento maestro: no se empiezan hasta cerrar la auditoría ni
  hasta que el usuario lo pida.

### GitHub

- Revisión posterior de las versiones publicadas en GitHub: qué versiones se quedan; durante el
  desarrollo no se borra ninguna.
