# Limitaciones conocidas

- Las fechas previstas son estimaciones a partir de lo publicado; ningún calendario oficial se
  consulta todavía (la marca «Confirmada» queda para cuando lo haya).
- Si una fuente no da la fecha de sus capítulos y ninguna fuente vinculada en español la da, la obra
  queda en «Sin día fijo» hasta tener publicaciones nuevas.
- AniList no se consulta (sus condiciones exigen autorización para apps de listas o seguimiento).
- MangaUpdates solo se usa con una identidad suficiente (mismo título y formato, y a ser posible
  autor); si hay varias obras con el mismo título, no se elige ninguna.
- Las extensiones dependen de webs de terceros que pueden cambiar o caer sin aviso.
- Android puede retrasar las revisiones en segundo plano (ahorro de batería).
- Algunas comprobaciones (fluidez del lector vertical en sesiones largas, registro de capítulos leídos
  y avisos en el móvil real) están pendientes de verificar en dispositivo: ver la
  [hoja de ruta interna](../hoja-de-ruta.md).
- El lector avanzado (M2: doble página, ajustes, orientación, brillo, pantalla completa, zoom vertical,
  tarjeta de fin, marcadores y notas) está probado automáticamente, no todavía en el teléfono.
- La biblioteca avanzada (M3: pestañas, filtros, orden, Historial, Resumen, valoraciones, reseñas y quitar obras)
  está probada automáticamente, no todavía en el teléfono.
- Las valoraciones y reseñas de Shiori son privadas y locales: no se envían a MyAnimeList ni a ningún sitio, y
  no se sincronizan entre móviles más que con las copias de seguridad. La puntuación de la comunidad de
  MyAnimeList no se muestra ni se usa.
- Quitar varias obras a la vez («Gestionar lista») solo las quita de Shiori. Para quitar una obra de tu lista de
  MyAnimeList, se hace de una en una desde su ficha, y necesita conexión.
- Borrar todos los datos de una obra no se puede deshacer, salvo restaurando una copia de seguridad anterior.
  Se conservan su identidad y su vínculo con MyAnimeList, para que no se duplique si vuelves a ella.
- El tiempo leyendo, las rachas y el mapa de actividad del Resumen se guardan por día, no por obra: borrar los
  datos de una obra no los cambia.
- El zoom vertical amplía lo que ya está dibujado: no vuelve a cargar las imágenes. Una página más ancha que
  la pantalla se carga con el ancho de la pantalla, así que ampliada puede verse algo menos nítida que el
  original (las tiras, más estrechas, se ven con todo su detalle). Llega hasta 3×.
- Un marcador se queda en la fuente donde se creó: no se traslada a otra, porque los números de página no
  coinciden con seguridad entre fuentes.
- Los tutoriales describen la versión con la que se instalan; las capturas que incluyen usan obras
  ficticias de demostración.
- Las descargas no usan un servicio en primer plano: Android puede pausar una descarga larga en segundo
  plano y la retoma después sola. El aviso de progreso es una notificación normal, que en Android 14 o
  posterior se puede apartar aunque siga descargando (el progreso se sigue viendo en Descargas).
- Al pausar, el capítulo que estaba a medias vuelve a empezar al reanudar (los terminados se conservan).
- Si una fuente no tiene algunas imágenes de un capítulo (por ejemplo, contesta 404), Shiori no puede
  completarlo desde esa fuente: queda «con error» con las páginas que faltan, nunca como descargado. No
  rellena las páginas con las de otra fuente (los números de página no coinciden con seguridad entre
  ediciones) ni cambia de fuente sola. Las automáticas se reintentan solas unas pocas veces, espaciadas.
- La velocidad de descarga depende de cada fuente y de la red; las mejoras se midieron con una fuente
  simulada, no en el teléfono.
- La lista de capítulos guardada para abrir las fichas al momento está en la caché de la app: Android
  puede borrarla si necesita espacio (entonces la ficha espera a la fuente, como antes). Solo se guarda la
  última lista de cada fuente vista desde esta versión; las mejoras de apertura se midieron con una fuente
  simulada, no en el teléfono.
- Si GitHub no publica la huella SHA-256 de una versión, esa comprobación no se puede hacer: Shiori lo dice
  y comprueba igualmente el paquete, la versión y la firma.
- **Google Play Protect** puede pedir analizar cada versión nueva de Shiori. Es una limitación externa: no
  depende del código de la app, no se ha registrado Shiori como desarrollador (decisión del usuario) y no
  hay nada que lo esquive. Detalle en [play-protect.md](../play-protect.md).
