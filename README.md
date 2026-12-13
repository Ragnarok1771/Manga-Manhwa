<p align="center"><img src="docs/img/logo.png" width="96" alt="Logo de Shiori"></p>

# Shiori

*Shiori (栞) significa «marcapáginas» en japonés.*

App de Android para leer manga, manhwa y manhua **en español**, con biblioteca, calendario de
publicaciones, avisos de capítulos nuevos y descargas. Sin cuentas obligatorias ni anuncios.

**[Descargar la última versión](https://github.com/Ragnarok1771/Manga-Manhwa/releases/latest)** (archivo `.apk`, Android 8.0 o posterior)

<p>
<img src="docs/img/calendario.png" width="220" alt="Calendario">
<img src="docs/img/ficha-publicacion.png" width="220" alt="Ficha: publicación">
<img src="docs/img/repositorios-lista.png" width="220" alt="Repositorios">
</p>

*Capturas con datos de ejemplo.*

## Qué hace

- **Explorar y buscar** en MangaDex y en las extensiones que instales (compatibles con Mihon), solo con
  capítulos en español, juntando la misma obra de varias fuentes.
- **Biblioteca** con estados (Leyendo, Plan para leer, Pausado, Completado, Abandonado), historial y
  estadísticas.
- **Lector** de páginas o vertical continuo, que recuerda dónde te quedaste, con precarga y búsqueda de
  alternativa si un capítulo falla.
- **Calendario** con el día previsto de cada obra y de dónde sale (Manual, Habitual, Estimada,
  Provisional), y **avisos** de capítulos nuevos, uno por capítulo.
- **Descargas** manuales y **automáticas por obra**, para leer sin conexión.
- **MyAnimeList** opcional, y estado de publicación de **MangaUpdates** (sin cuenta).
- **Copias de seguridad** automáticas y restauración sin perder nada.

Lista completa: [todas las funciones](docs/usuario/funciones.md).

## Empezar

1. [Instala el APK](docs/usuario/instalacion.md).
2. Añade un repositorio de extensiones si quieres leer de otras webs además de MangaDex: Shiori no
   trae ninguno. [Guía para añadirlo a mano](docs/usuario/extensiones-y-repositorios.md#añadir-un-repositorio-a-mano).
3. Busca obras en Explorar, añádelas a la Biblioteca y elige su estado.

## Guías

- [Extensiones y repositorios](docs/usuario/extensiones-y-repositorios.md) — seguridad, proveedores autorizados y criterios
- [Calendario y avisos](docs/usuario/calendario-y-avisos.md)
- [Preguntas frecuentes](docs/usuario/preguntas-frecuentes.md)
- [Privacidad y seguridad](docs/usuario/privacidad-y-seguridad.md)
- [Limitaciones conocidas](docs/usuario/limitaciones.md)
- [Historial de versiones](docs/usuario/historial-de-versiones.md)

## Documentación técnica

Informes, auditorías y planificación: [docs](docs/README.md). Compilar: [docs/desarrollo.md](docs/desarrollo.md).

## Créditos

Contenido de [MangaDex](https://mangadex.org) (API pública); las traducciones son de los grupos que
aparecen en cada capítulo. Datos de publicación de [MangaUpdates](https://www.mangaupdates.com). La API
para extensiones (`eu.kanade.tachiyomi.*`, extensions-lib 1.6) está adaptada de
[Mihon](https://github.com/mihonapp/mihon) bajo licencia Apache 2.0. App personal, sin fines comerciales.
