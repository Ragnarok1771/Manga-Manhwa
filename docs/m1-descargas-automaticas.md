# M1 — Descargas automáticas por obra

Requisitos en `docs/documento-maestro.md` (sección M1). Este documento explica cómo se ha hecho, qué
está probado y qué falta comprobar en el móvil.

## Estado

| Nivel | Estado |
|---|---|
| Implementado | Sí |
| Probado automáticamente | Sí: las 17 pruebas de aceptación y 3 más (`AutoDownloadsTest`), migraciones (`LibraryTest`, `IdentityTest`) y pantallas (`M1ScreensTest`) |
| Probado (simulado) | Sí: fuente simulada, red, Wi-Fi y espacio simulados (sin peticiones reales) |
| Probado en emulador | No: no hay emulador en el entorno de trabajo |
| Verificado en dispositivo | **Pendiente** |

## Cómo funciona

- **Base de datos v17** (migración 16→17, solo añade):
  - tabla `auto_downloads`: una fila por obra con la descarga automática activada. Si la obra no está
    en la biblioteca, guarda la fuente con la que se activó;
  - tabla `download_exclusions`: capítulos que el usuario quitó a mano;
  - columna `downloads.auto`: la fila la puso la descarga automática (0 en las descargas que ya había,
    que quedan como manuales).
- **Una sola cola**: se reutiliza `DownloadManager` y `DownloadWorker` (WorkManager). Nada de una
  segunda arquitectura. La descarga sigue cediendo el paso al lector (fase previa, `ReaderPriority`).
- **Estados de la cola**: pendiente, descargando, pausada (esperando conexión), pausada (falta
  espacio), completada y error. Se ven en Descargas, con la marca «Automática».
- **Qué se descarga** (`AutoDownloadPlan.select`):
  - solo capítulos del cómic de la fuente que manda: la activa de la biblioteca, o la guardada al
    activarla;
  - sin avisos, anuncios, reseñas, publicidad, capítulos de novela ni repetidos;
  - si dos grupos traducen el mismo número, se descarga uno (el grupo con más capítulos en la lista);
  - las partes de un capítulo partido se descargan todas: cuentan por número y parte;
  - con «Capítulos pendientes», se saltan los terminados, también los leídos en otra fuente con el
    mismo número (salvo las partes de un capítulo partido, que van por capítulo);
  - nunca lo ya descargado o en cola, ni lo excluido a mano.
- **Cuándo se pone en cola** (se reconcilia lo que falta):
  - al activarla en la ficha, con la lista que ya tiene la ficha (funciona también sin conexión: queda
    pausada hasta que la haya);
  - al abrir la ficha (lo publicado que se ve ahí también se descarga, aunque el aviso quede «visto»);
  - en cada revisión de la biblioteca: la periódica, la manual, Inicio o Calendario. El enganche es
    `MangaRepository.onChaptersChecked`, independiente del aviso y de las notificaciones;
  - en la revisión periódica, también las obras con descarga automática que no están en la biblioteca
    (no tienen avisos, pero sí descargas);
  - al cambiar la modalidad. Al pasar a «Capítulos pendientes» se quitan de la cola los terminados que
    aún no habían empezado;
  - al volver la conexión (trabajo `auto-downloads-resume`, con restricción de red: solo Wi-Fi si
    «Solo Wi-Fi» está activado).
- **Conexión**:
  - con «Solo Wi-Fi», una automática sin Wi-Fi no empieza, y si el Wi-Fi se pierde a mitad de un
    capítulo se pausa sin dejar nada a medias. Nunca usa datos móviles sin permiso. Las descargas
    manuales sí, porque las pidió el usuario;
  - si la conexión se corta del todo, una automática queda pausada (no en error). Android la reanuda
    cuando hay una red permitida.
- **Espacio**: con menos de 300 MB utilizables se pausa todo lo pendiente; se reanuda al liberar
  espacio (al borrar descargas, al abrir la app y en la revisión periódica). El espacio se mide con
  `StorageManager.getAllocatableBytes`, que cuenta la caché que Android puede liberar.
- **Reintentos acotados**: un error de la fuente queda en «Error» y no se reintenta solo en cada
  revisión. Se reintenta con «Reintentar fallidas».
- **Cambio de fuente**: lo pendiente de la fuente anterior se quita; lo descargado se conserva. Lo de
  la nueva fuente se pone en cola sin repetir números ya descargados. Nunca se mezclan traducciones.
- **Cancelar y borrar**:
  - desactivar la obra cancela sus automáticas pendientes; lo descargado y lo manual se conserva;
  - cancelar o borrar a mano un capítulo de una obra automática lo excluye, y no vuelve a bajarse
    solo hasta que el usuario lo pida;
  - leer un capítulo no borra su descarga.
- **Copias de seguridad**:
  - incluyen las obras con descarga automática, las exclusiones y las preferencias (modalidad y
    «Solo Wi-Fi»), sin cambiar el número de formato. Las copias anteriores se siguen leyendo;
  - no incluyen los archivos descargados;
  - al restaurar obras con descarga automática, no empieza nada hasta que el usuario lo confirma en
    Descargas («Empezar» o «Desactivarla»). Mientras espera, ninguna revisión pone nada en cola.
    Ese estado de espera es del móvil: no viaja en las copias.

## Interfaz

- **Ficha**: botón junto a «Orden» y «Localizar capítulo actual».
  - Icono propio (descarga en círculo), distinto del de descargar un capítulo.
  - Activada: relleno, en el color principal y con fondo tonal. Desactivada: de contorno y apagado.
  - La descripción accesible dice el estado: «Descarga automática activada. Desactivar» o «…
    desactivada. Activar».
  - Al activarla se confirma, mostrando la modalidad, cuántos capítulos entran ahora en cola (en
    negrita a partir de 20) y la conexión. Si la obra no está en la biblioteca, se avisa de que no
    tendrá notificaciones.
- **Ajustes › Descargas automáticas**: las dos modalidades, «Solo con Wi-Fi» (activado por defecto) y
  cuántas obras la tienen activada.
- **Descargas**: estado de cada capítulo en cola, marca «Automática» y aviso tras restaurar una copia.

## Pruebas automáticas (`AutoDownloadsTest`)

1. Activar y desactivar por obra (y ninguna activada en una instalación nueva).
2. Obra completa.
3. Capítulos pendientes (también lo leído en otra fuente; y el paso a obra completa).
4. Publicación futura detectada por la revisión periódica.
5. Publicación vista primero en la ficha.
6. Notificaciones desactivadas.
7. Reinicio de la app (la cola y la activación siguen en la base de datos).
8. Recuperación de la conexión (incluido activar sin conexión desde la ficha).
9. Pérdida del Wi-Fi: no se gastan datos móviles. Además, pérdida a mitad de un capítulo, sin
   archivos a medias.
10. Sin duplicados: dos grupos, varias revisiones, y descarga manual previa.
11. Falta de espacio y reanudación.
12. Capítulos partidos (con una parte ya leída).
13. Avisos y novelas excluidos.
14. Cancelación de las automáticas.
15. Las descargas manuales se conservan, y leer no borra.
16. Borrado manual sin redescarga.
17. Preferencias restauradas desde una copia real (`build` → `encode` → `decode` → `restoreData` en un
    móvil vacío), con confirmación previa.

Además: rechazar lo restaurado y cambio de fuente sin mezclar traducciones.

## Limitaciones

- No hay descarga instantánea: ocurre cuando Shiori detecta la novedad y Android deja ejecutar la
  tarea (la revisión periódica es cada 6 horas, con conexión).
- Las obras que no están en la biblioteca no tienen avisos. Sus capítulos nuevos se descargan en la
  revisión periódica o al abrir la ficha.
- «Respetar los límites de cada proveedor» se cumple con la cola de siempre: un capítulo cada vez, en
  orden, y las páginas una a una. No hay una lista de proveedores que prohíban descargar. Si una
  fuente falla, el capítulo queda en «Error».
- Un capítulo no cuenta como descargado hasta tener todas sus páginas (se escribe en un archivo
  temporal y solo se da por completado al final). Si un capítulo partido tiene una parte que la fuente
  no publica, esa parte no se puede descargar.

## Pendiente de comprobar en el móvil

- Activar en una obra de la biblioteca con muchos capítulos: confirmación, cola y avance.
- Perder el Wi-Fi durante una descarga automática: pausa sin datos móviles y reanudación al volver.
- Capítulo nuevo detectado por la revisión periódica con las notificaciones desactivadas.
- Reinicio del teléfono con descargas automáticas pausadas.
- Restaurar una copia con obras automáticas en otro móvil: aviso en Descargas antes de empezar.
- Fluidez del lector con descargas automáticas en marcha. El diagnóstico del lector cuenta cuántas
  veces cedió la descarga.
