# Novedades de M3 (v@@VER@@) — resumen para revisar

Versión anterior: v1.0.132 (M2). Esta versión trae la **biblioteca avanzada**: organización, Historial, Descargas y
Resumen, valoraciones, reseñas y quitar obras sin perder datos, más las correcciones de M2.

Lo de abajo está probado automáticamente, pero **todavía no en el teléfono**. Para comprobarlo, sigue
[m3-checklist-telefono.md](m3-checklist-telefono.md). Cada punto dice dónde está en Shiori y si es nuevo o ya
existía.

## 1. Funcionalidades nuevas

| Qué | Dónde está | Para qué sirve |
|---|---|---|
| **Valoración rápida** | Ficha de la obra › «Sin valorar en Shiori · Valorar» › «Rápida» | Una nota de 1 a 10 en medios puntos. Sale en la tarjeta (★ 8,5), en el orden, en los filtros y en el Resumen |
| **Valoración avanzada** | Misma hoja › «Avanzada» | Siete criterios (Historia, Personajes, Desarrollo narrativo, Arte, Construcción del mundo, Ritmo e Impacto emocional) con su peso y el desglose. Si falta un criterio, queda como borrador, sin nota |
| **Pesos de la valoración** | Ajustes › Biblioteca › «Pesos de la valoración avanzada» (o «Pesos…» en la hoja) | Cambiar cuánto cuenta cada criterio. Deben sumar 100 %. «Restablecer los originales». Las valoraciones ya hechas guardan sus pesos |
| **Reseñas** | Ficha › «Sin reseña · Escribir una reseña» (debajo de la valoración) | Título opcional y texto, con fecha de creación y de edición. Privada |
| **Spoilers en reseñas** | En el editor de la reseña, «Contiene spoilers» | La ficha oculta el título y el texto hasta pulsar «Mostrar». Se vuelven a ocultar al salir |
| **Quitar de Shiori, de MyAnimeList o de los dos** | Ficha › botón del estado (por ejemplo «Leyendo») › «Quitar…» | Antes de confirmar, dice qué se quita y qué se conserva. Si MyAnimeList falla, lo dice y ofrece «Reintentar MyAnimeList» o «Volver a añadir a Shiori» |
| **Borrar todos tus datos de una obra** | Ficha › «Quitar…» › casilla «Borrar también todos mis datos de esta obra» | Solo si lo marcas tú, con la lista de lo que se borra y una segunda confirmación. Solo afecta a esa obra |
| **Pestaña Resumen ampliada** | Biblioteca › Resumen › «Tu biblioteca» | Capítulos por leer, obras al día, obras sin dato, lo descargado, valoradas y media. Tocar un número abre esas obras |
| **Más filtros** | Biblioteca › «Más filtros» | Estado de publicación, capítulos pendientes, descargas, géneros (con todos los elegidos) y tu valoración. Cada filtro puesto se ve con su X |
| **Buscar en el Historial y filtrarlo** | Biblioteca › Historial | Por título, título alternativo o alias, y Todo / Terminados / A medias |
| **«Quitar zoom» en los modos de páginas** | Lector (manga y doble página) › botón abajo a la derecha | Vuelve al tamaño normal sin cambiar de página |
| **Tutoriales nuevos** (9) | Ajustes › Tutoriales y ayuda › Biblioteca | Resumen, Valoración rápida, Valoración avanzada, Pesos, Shiori y MyAnimeList: diferencias, Reseñas, Spoilers en reseñas, Quitar de Shiori, de MyAnimeList o de los dos, y Borrar todos tus datos de una obra. Ahora hay 131 temas |

## 2. Funcionalidades modificadas

| Qué | Dónde | Qué cambia |
|---|---|---|
| Menús de estado y de formato | Biblioteca, arriba | Dicen cuántas obras hay en cada opción, y se actualizan al momento |
| Búsqueda de la Biblioteca | Biblioteca › «Buscar en tu biblioteca» | También encuentra por títulos alternativos (de MyAnimeList y de las fuentes) y por tus alias, sin importar tildes ni mayúsculas |
| Orden | Biblioteca › botón de orden | Cada criterio en los dos sentidos («Título A–Z» / «Título Z–A»), con los nuevos «Última lectura», «Último capítulo conocido», «Capítulos pendientes», «Progreso» y «Tu valoración» (antes había 3 criterios, en un solo sentido). Lo desconocido va siempre al final. Se recuerda y va en las copias |
| Tarjetas de la Biblioteca | Biblioteca | Muestran tu valoración (★), «N por leer» y si hay capítulos descargados |
| Historial | Biblioteca › Historial | «Leído» sale del registro real de capítulos leídos, no de haber llegado a la última página. Los días van según tu hora local, con la hora en cada fila |
| Quitar varias obras («Gestionar lista») | Biblioteca › «Gestionar lista» | El aviso explica que se conserva todo y que MyAnimeList no cambia. «Importar mi lista» ya no vuelve a traer las obras que quitaste |
| Añadir y quitar obras | Ficha › botón del estado | Quitar se hace con «Quitar…», eligiendo de dónde |
| Copias de seguridad | Ajustes › Copias de seguridad | Incluyen valoraciones, pesos, reseñas y el orden de la Biblioteca. Al restaurar, gana lo más reciente y repetirlo no duplica. Las copias antiguas se siguen leyendo |
| Tutoriales actualizados | Centro de tutoriales | Salen como «Actualizado» si ya los habías completado: Zoom, Cuadrículas, listas y tarjetas, Búsqueda y filtros, Ordenamiento, Historial, Añadir y quitar obras, Importar la Biblioteca, Sincronización, Restaurar y Qué incluye y qué no |

## 3. Rediseños

- **Pestañas de Biblioteca:** siguen las cuatro (Biblioteca, Historial, Descargas, Resumen), con filtros en dos
  niveles (a la vista y «Más filtros») y chips de lo que está puesto.
- **Resumen:** «Tu biblioteca» arriba, con cifras que llevan a sus obras. Rachas, tiempo y mapa de actividad se
  conservan como estaban.

## 4. Errores corregidos

Una corrección interna, sin efecto en el teléfono: en las pruebas automáticas, un mismo cierre podía
contarse varias veces para el modo seguro (detalle en `m3-biblioteca-avanzada.md` §1.6).


| Error | Dónde se notaba |
|---|---|
| «Quitar zoom» no existía en los modos de páginas ni en doble página: el zoom solo se quitaba alejando con dos dedos | Lector de manga y doble página |
| Con una página ampliada, un arrastre largo que acababa cerca del borde pasaba de página sin querer | Lector de páginas con zoom |
| Al fallar un capítulo largo, guardar lo bajado ocupaba en memoria todas sus imágenes a la vez (hasta 119 MB medidos; ahora unos 9–24 MB) | Descargas con error |
| El detalle de una descarga con error de antes de M2 decía que la obra ya no tenía la descarga automática, aunque la tuviera | Descargas › detalle del capítulo |
| En Android 8 a 11, un capítulo en formato AVIF (o HEIF en Android 8) podía guardarse como descargado sin poder verse; ahora queda con error y su motivo. En tu Android 16 no cambia nada | Descargas |
| El Historial podía decir «Leído» de un capítulo no registrado como leído (y al revés) | Biblioteca › Historial |
| El filtro de formato podía no coincidir con el formato de la tarjeta | Biblioteca |
| El espacio de Descargas contaba archivos a medio escribir | Ajustes › Almacenamiento |
| «Tiempo leyendo» se cortaba («menos de 1»); ahora dice «< 1 min» | Resumen |
| Al volver una obra a tu lista de MyAnimeList, Shiori podía seguir creyendo que la habías quitado de allí | MyAnimeList (sincronización) |

## 5. Base de datos

Pasa de la v23 a la v25 al instalar encima, sin hacer nada. **Solo añade**: la tabla de valoraciones (v24), la de
reseñas y dos marcas en los vínculos con MyAnimeList (v25). No borra ni cambia nada de lo que ya tienes. Antes de
cambiarla se guarda una copia, como siempre.

## 6. Limitaciones conocidas

- Valoraciones y reseñas son locales y privadas: no se envían a MyAnimeList ni se sincronizan entre móviles, salvo
  con las copias de seguridad. La puntuación de la comunidad de MyAnimeList no se muestra.
- «Gestionar lista» quita varias obras solo de Shiori. Quitarlas de MyAnimeList se hace de una en una, con conexión.
- Borrar todos los datos de una obra no se puede deshacer, salvo restaurando una copia anterior.
- En las mediciones en el ordenador, abrir la Biblioteca tarda unos 13 ms más que en la v1.0.132, por los datos
  nuevos que muestra (títulos alternativos, valoraciones…). Buscar, filtrar y ordenar son igual o más rápidos. No
  se ha medido en el teléfono.

## 7. Pendiente de comprobar

- **Todo M3 en el teléfono** (guía: `m3-checklist-telefono.md`).
- Siguen **abiertos** desde M2, en uso prolongado: páginas negras, tirones, capítulos que no quedan como leídos,
  precarga y descargas automáticas de capítulos nuevos.
