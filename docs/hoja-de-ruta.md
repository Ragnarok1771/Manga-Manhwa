# Hoja de ruta de Shiori

Estado de las auditorías y de cada corrección: `docs/auditoria-v1.0.37.md` (primera) y
`docs/auditoria-v1.0.51.md` (segunda). Aquí, lo aprobado para fases posteriores. **Nada de esto se
implementa hasta que lo autorice el usuario.** Este documento no sustituye al documento maestro, que
aún no se ha empezado.

## Siguiente paso

1. **Etapa A** (estabilidad de extensiones): entregada en la v1.0.54 y comprobada por el usuario en
   su móvil (sonda OK; buscar «86» con MangaMillion y Comiwa ya no cierra la app). Pendiente de la
   evaluación del auditor.
2. Después, solo con su aprobación, la etapa B y luego la C.

## Etapa B: optimización y gestión de extensiones (pendiente de autorización)

- **B1. Carga diferida.** `ExtensionManager.reloadAllLocked()` carga todas las extensiones instaladas,
  también las que luego no se usan. Separar disponibles, instaladas, activadas, inicializadas,
  principales, secundarias y bajo demanda. Una extensión desactivada no ejecuta código al arrancar;
  se guarda lo necesario para listarla sin inicializarla.
- **B2. Recursos.** Límites de tamaño, caducidad y limpieza para las cachés de `MangaRepository` y
  `ExtensionCatalog` (hoy `ConcurrentHashMap` sin límite), sin tocar datos personales ni descargas.
  Concurrencia centralizada (búsquedas, fichas, capítulos, imágenes, actualizaciones) con prioridad
  para el lector, cancelación de consultas viejas y sin consultas masivas de capítulos desde Explorar.
  Revisar también los `runCatching` de Explorar y del repositorio que pueden tragarse la cancelación o
  errores graves (en la etapa A se corrigieron los de las fronteras con las extensiones).
- **B3. Modalidades de búsqueda:** rápida (fuentes prioritarias), ampliada (más las secundarias) y
  exhaustiva (todas las activadas y compatibles, con concurrencia limitada, resultados progresivos y
  cancelación). Decir cuántas respondieron, fallaron, quedaron pendientes o no encontraron nada, y
  separar fallos temporales de incompatibilidades.
- **B4. Filtrado de extensiones y obras.** Solo manga, manhwa y manhua. Excluir proveedores
  confirmados como solo cómic occidental o solo novela (no solo por el nombre); conservar los mixtos
  filtrando las obras ajenas. Mantener español, español latino y multilingües con contenido en
  español. El usuario puede clasificar o excluir fuentes. Ocultar o desactivar no borra referencias ni
  datos personales.
- **B5. Clasificación de formatos.** Revisar `ExtensionKind.fromNames()`, `guessOrigin()` y
  `ExtMetaStore`. Webtoon no implica Corea. Separar país, formato, tipo de publicación e idioma.
  Guardar la clasificación fiable en la identidad de la obra (no se pierde al cambiar de proveedor);
  la corrección manual del usuario manda. Manga, Manhwa, Manhua o «Sin clasificar»; nunca inventar.
- **B6. Filtro +18.** Mantener los tres estados (adulto, no adulto, desconocido) con clasificaciones
  fiables y etiquetas explícitas de los proveedores; romance, ecchi, violencia o gore no son
  pornografía. Opción de filtrado estricto para los desconocidos (no obligatoria). Biblioteca,
  Historial, Descargas y Lector siguen siendo excepción; los destacados principales, aptos para todos.
- **B7. Pruebas de rendimiento** con 5, 10, 25, 50, 100 y unas 200 extensiones simuladas o
  controladas: inicio, primer resultado, búsqueda total, memoria, peticiones simultáneas, cancelación,
  recuperación de errores, fluidez y consumo en operaciones largas. Sin sobrecargar proveedores reales
  ni prometer compatibilidad con todas las extensiones.
- Al terminar: versión independiente y esperar la aprobación.

## Etapa C: búsqueda, cobertura y proveedores por obra (pendiente de autorización)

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
- **C7. Notificaciones.** `checkUpdates()` revisa solo la fuente activa: documentarlo y conservar los
  avisos. No avisar de comunicados como capítulos nuevos. Mantener la deduplicación sin impedir avisos
  futuros de la misma obra. Calendario, hiatus y temporadas quedan para sus fases.

## Propuestas nuevas del usuario (9-12-2026, pendientes de aprobación)

- **Número de capítulos en las tarjetas de obras de extensiones** (las de MangaDex ya lo muestran).
  Ojo: averiguarlo exige consultar los capítulos de cada obra; encaja con B2 (sin consultas masivas
  desde Explorar: caché y bajo demanda) y con C1 (contar solo capítulos narrativos).
- **Ocultar obras sin capítulos o sin portada** en Explorar y en las búsquedas (sin tocar la
  biblioteca ni el historial).
- **Unir obras repetidas** (mismo título o títulos equivalentes, p. ej. dos «86») en una sola
  tarjeta, eligiendo la mejor versión y dejando elegir otra, como en el proyecto Repisa con los juegos
  repetidos en varias plataformas. Debe respetar C4: no unir secuelas, spin-offs, novelas ni remakes
  por parecido (por ejemplo, «86 Operation High School» o «86 Mahou Shoujo» no son la obra
  principal). Relacionado con C2 y C3.

## Aprobado para fases posteriores

### Fichas y capítulos

- **Ordenar capítulos** de forma ascendente o descendente (orden guardado por obra).
- **Localizar el capítulo actual**: desplaza la lista y resalta el capítulo donde se dejó la lectura,
  sin abrir el lector («Continuar leyendo» se queda).
- **Aclaración del usuario**: estos dos botones van en **todas las fichas de obras**, no solo en las
  descargadas, y funcionan igual se llegue desde Biblioteca, Descargas, Explorar, Historial o
  cualquier otra pantalla.

### Descargas

- Pulsar una obra en Descargas abre directamente su ficha (también sin internet).
- Filtro para ver solo los capítulos descargados.
- Mantener número y tamaño; borrar por capítulo o por obra.

### Biblioteca y vistas

- Cuadrículas de 2, 3 o 4 columnas y vista de lista (3 columnas por defecto).
- Personalización independiente por pantalla (Biblioteca, Explorar, Descubrir), en Ajustes →
  Apariencia y con un botón rápido; se guarda y va en las copias.
- Etiqueta «Nuevo» hasta las 00:00 (hora local) del día siguiente; no desaparece al abrir, leer ni
  reiniciar; es distinta del número de capítulos pendientes.
- Corregir a mano el formato de una obra (manga, manhwa, manhua) (ver también B5).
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
  maestro); ordenar capítulos y localizar el actual están arriba, en «Fichas y capítulos».

### Fuentes

- Independencia completa de MangaDex (las etapas B y C avanzan en ello).
- Optimizar el sistema de fuentes (etapa B); carga lenta de algunos capítulos (falta reproducirla).
- Ajustes propios de cada extensión y resolver el bloqueo de Cloudflare desde la app.
- Mieruko-chan: posible sentido de lectura incorrecto (sin investigar).

### Documento maestro

- Mejoras estéticas y funciones del documento maestro: no se empiezan hasta cerrar la auditoría ni
  hasta que el usuario lo pida.

### GitHub

- Revisión posterior de las versiones publicadas en GitHub: qué versiones se quedan; durante el
  desarrollo no se borra ninguna.
