# Revisión de la v1.0.89: correcciones finales, tutoriales y rediseño público

Documento interno de la entrega que responde a la revisión de la v1.0.89. Base: `ae63cf7` (v1.0.89).
Se mantienen todos los documentos y auditorías anteriores; este no sustituye a ninguno.

> **Actualización (M1.2):** lo pendiente de este documento sobre el lector (páginas negras, precarga,
> leídos y fluidez) se revisó en la auditoría integral del lector: `docs/m1-2-descargas-y-lector.md` §3–§5.
> La errata «69 informes» de su entrega (eran 68 XML) se corrige allí, §9.

Niveles de comprobación usados aquí (no se mezclan):

- **Implementado**: el código está en la compilación.
- **Probado automáticamente**: pruebas unitarias o de integración (Robolectric) en la máquina de desarrollo
  y en la integración continua.
- **Probado (simulado)**: probado con servicios simulados (MangaDex, extensiones y repositorios falsos).
- **Probado en emulador**: no hay emulador disponible en este entorno; **nada** de esta entrega se ha
  probado en emulador.
- **Verificado en dispositivo**: solo lo que el usuario ha comprobado en su teléfono.
- **Pendiente de comprobación**: falta verlo en el teléfono.

## 1. Fechas del Calendario (P0, §3) — causa y corrección

**Causa comprobada.** Las fuentes dan dos tipos de fecha: unas sin hora (`2026-12-13`) y otras con
instante exacto. La v1.0.89 trataba las dos como instante. Una fecha sin hora se leía como medianoche
UTC, y en America/Santiago (UTC−3) eso son las 21:00 del día anterior. Así:

- un domingo 13 pasaba a sábado 12, y el patrón semanal proponía el «sábado 19»;
- los jueves pasaban a miércoles.

**Corrección** (3faa8a3):

- Cada fecha guarda su precisión: fecha sin hora (día civil, que no cambia con la zona), instante con
  zona o desplazamiento, o fecha y hora sin zona.
- La precisión de una extensión se deduce de toda su lista de capítulos: si todas caen a medianoche
  exacta, son fechas sin hora.
- Ficha, lista de capítulos, Inicio, historial y Calendario usan la misma conversión
  (`PubDates`, prueba d09).
- Las pruebas d10–d12 usan como regresión los días de los ejemplos del usuario (domingo 13, jueves),
  sin excepciones por obra.

**Datos ya guardados (§4).** Las fechas antiguas se vuelven a leer en la revisión prioritaria y se
corrigen sin generar avisos ni descargas (d13). Las que no se pueden recuperar ceden ante fechas
verificadas o bajan la confianza (d14, d15). La programación manual se conserva (d16).

**Publicaciones reales frente a estimadas (§5).** El Calendario tiene tres partes:

- la semana pasada muestra lo publicado («Publicado»);
- hoy muestra lo disponible («Disponible») y lo esperado que aún no ha salido («Pendiente»);
- las tres semanas siguientes muestran lo previsto con su nivel de confianza.

«Oficial» pasa a llamarse «Confirmada» y queda reservado: hoy no se consulta ningún calendario oficial.

## 2. Búsqueda ampliada, aprendizaje y metadatos (§6–8)

- «Revisar programación» (o «Ampliar búsqueda de fechas» si no hay día) vuelve a leer la fuente activa
  y consulta por tandas las demás fuentes vinculadas, confirmadas, compatibles y en español, sin límite
  de tres (e01).
- Muestra las fuentes consultadas, las pendientes y el progreso. Si ninguna basta, ofrece «Buscar en
  otras fuentes», que no vincula nada por sí solo.
- Cuatro fechas sin patrón no se convierten en un día fijo (e02).
- Una importación que falla por la red queda como «pendiente de reintento», no como hecha. Se reintenta
  un número acotado de veces (e03, e04).
- Si los servicios de metadatos no responden, el Calendario sigue con lo que sabe (e05).
- MangaUpdates sigue como complemento y MyAnimeList como referencia preferente.
- **AniList no está integrado**: su API requiere autorización y no se ha eludido ese requisito.

## 3. «No se siguen» eliminado (§9) y avisos (§10)

- La sección desaparece del Calendario. El motivo de exclusión sigue en la sección «Publicación» de la
  ficha y en el diagnóstico (d17).
- Al cambiar el estado personal de una obra, su inclusión se actualiza en el acto (e06).
- No se borra ni se modifica ninguna obra de la Biblioteca.
- Los avisos mantienen el comportamiento aprobado (pruebas de M1.1 y de la revisión de la v1.0.87).
  Corregir fechas o reconstruir historiales no avisa.

## 4. Lector: capítulos que no quedaban leídos (P0, §11)

Se revisó de nuevo todo el recorrido: final vertical, imágenes largas, cambios de capítulo, «Siguiente»,
modos de finalización, persistencia, trabajos cancelados, escrituras tardías, vuelta desde segundo plano,
precarga y descargas automáticas. Fallos encontrados y corregidos (5c425ec):

1. **Volver un poco atrás tras terminar.** El capítulo quedaba guardado a mitad y se trataba como una
   relectura: «Continuar» volvía a abrir el capítulo ya terminado. Ahora, terminado en esta apertura, se
   queda guardado en su final (`finishedHere`). Una relectura real sí guarda su posición.
2. **Final no detectado tras reintentar una página.** La comprobación usaba la lista de páginas que había
   al abrir el capítulo. Si la última página cambiaba de dirección al reintentar, el final nunca contaba.
   Ahora usa la lista actual.
3. **Salto pendiente para siempre.** Tras un salto con la barra, el destino no se olvidaba al llegar. La
   lectura natural posterior seguía contando como salto, y «Siguiente» no marcaba. Ahora el salto se
   cierra al llegar a su destino; volver atrás y leer hasta el final vuelve a contar como lectura.
4. **Capítulo de una fuente alternativa.** Leer un capítulo de otra fuente sin confirmar creaba una obra
   fantasma y dejaba sin marcar el de la obra que se estaba leyendo. Ahora cuenta para la obra que se lee
   y marca también su capítulo de la fuente activa.
5. **Diagnóstico.** Cuando «Siguiente» no marca un capítulo, el diagnóstico dice por qué (salto, páginas
   que faltan, modo manual…).

Pruebas nuevas: las seis `v1089_*` de `ReaderProgressTest`, entre ellas escrituras retrasadas y cambios
de capítulo consecutivos. Se mantienen las anteriores (protección contra saltos, modo manual, páginas
fallidas, MyAnimeList caído).

**Importante: el fallo concreto que vio el usuario no se ha reproducido.** Los cuatro fallos de arriba son
causas posibles. Se corrigieron porque se pudieron reproducir, pero no hay prueba de que fuera
exactamente ese caso. Por eso **el problema sigue pendiente de comprobación en el teléfono**. Si vuelve a
pasar, el diagnóstico del lector ahora explica el motivo; conviene copiarlo.

## 5. Descargas automáticas y fluidez (§12–13)

- «Capítulos pendientes»: **verificado en el dispositivo por el usuario** (v1.0.89). No se ha cambiado.
- Descarga automática de publicaciones futuras: probada automáticamente. **Pendiente de comprobación en el
  teléfono.** Nueva prueba `v1089_simultaneousAutomaticDownloads`: cuatro obras a la vez, sin duplicados.
- Prueba de 50 capítulos seguidos: no se hace de forma artificial. **Pendiente durante el uso normal.** No
  se ha reducido la resolución ni se ha desactivado la precarga.

## 6. Bienvenida y centro de tutoriales (M10 adelantado, §14–20)

- **Bienvenida.** Se muestra solo en la primera instalación, con «Abrir tutoriales» u «Omitir». No vuelve
  a salir al reiniciar ni al actualizar (se distingue por la fecha de instalación frente a la de
  actualización).
- **Acceso permanente.** Tarjeta en Inicio y entrada en Ajustes. El centro funciona sin conexión: el texto
  está en la app y las capturas son recursos locales.
- **Contenido.** 107 temas en 12 categorías: primeros pasos, extensiones y repositorios, Explorar y
  búsqueda, Biblioteca, fuentes y comparaciones, lector, descargas, MyAnimeList y metadatos, Calendario y
  notificaciones, copias de seguridad, personalización y solución de problemas.
  - Hay búsqueda local y progreso por tema, que se puede reiniciar.
  - Cada tema tiene pasos y accesos directos a la pantalla correspondiente cuando existe.
  - 11 capturas reales de la app, guardadas en la propia app. Mientras se carga una, su hueco ya
    ocupa su tamaño, para que el texto y los botones de debajo no salten.
  - La relación completa está en `docs/usuario/tutoriales.md`, generada del mismo contenido de la app.
- **Nada no implementado se presenta como disponible.** La prueba t02 comprueba que AniList
  solo aparece como pendiente y que no se mencionan Descubrir ni las colecciones (bloques futuros).
- **Estética.** Tarjetas e iconos con la paleta del tema elegido. Con el tema por defecto se ve oscuro y
  rosa, y también funciona con los demás temas (t10).
- **Repositorios (§20).** El gestor de la v1.0.89 no se ha rediseñado. Hay un tema que explica cómo
  localizar y evaluar un repositorio. **No se incluye ningún repositorio recomendado**: no hay ninguno
  cuya seguridad, compatibilidad y condiciones de distribución se hayan podido comprobar, y el tutorial lo
  dice expresamente. Nada se instala solo.

## 7. README y documentación pública (M11 adelantado, §21–29)

- **README nuevo.** Incluye:
  - logotipo grande, nombre y frase, e indicadores discretos (Android 8.0+, español, Kotlin/Compose y
    versión dinámica);
  - botón destacado de descarga de la última versión y enlaces rápidos;
  - funciones en una tabla con iconos;
  - cuatro pasos de inicio, galería, tabla de documentación y créditos.
- **Capturas** de la app real, con el tema oscuro y rosa por defecto. Usan **obras ficticias de
  demostración**, con portadas dibujadas por la prueba `DemoTour` y un servidor simulado (`DemoServer`).
  No muestran datos personales ni la biblioteca del usuario. Las capturas antiguas, blancas y moradas, se
  han retirado.
- **Comprobado renderizado** con el HTML que genera GitHub y su hoja de estilos, en claro, oscuro y móvil
  (390 px):
  - no hay imágenes rotas;
  - las alineaciones son correctas;
  - se ven cuatro capturas por fila también en el móvil.
- **Enlaces.** La prueba `ReadmeLinksTest` comprueba los enlaces relativos y las imágenes del README y
  de `docs/`. Los enlaces externos (releases, MangaDex, MangaUpdates y Mihon) son direcciones fijas y no
  se comprueban de forma automática.
- **Repisa.** Su repositorio queda fuera del alcance de esta sesión y no se leyó. Se trabajó con los
  requisitos, como permite la especificación (§28).
- **Guías nuevas:** `docs/usuario/tutoriales.md` y `docs/usuario/hoja-de-ruta.md`. Se actualizaron las
  de Calendario, extensiones, instalación, limitaciones e historial de versiones.

## 8. Base de datos y migraciones

**Versión 20.** La migración 19 → 20 solo añade, y conserva todos los datos:

- `release_history.datePrecision` y `publishedDate`: precisión y día civil de cada fecha;
- `work_tracking.datesReviewedAt`, `historyStatus`, `historyAttempts`, `historyRetryAt` y `extendedAt`:
  revisión de fechas, estado y reintentos de la importación, y búsqueda ampliada;
- la tabla nueva `date_sources`: las fuentes consultadas por obra.

Probada en `MigrationV18Test`, `IdentityTest` y `LibraryTest`, desde la v1 hasta la v20. La copia previa
a la migración se mantiene como en versiones anteriores. Se añadieron preferencias nuevas (bienvenida
vista y progreso de tutoriales), pero ninguna preferencia existente cambia por sí sola.

## 9. Requisitos: completados y pendientes

| § | Requisito | Estado |
|---|---|---|
| 3 | Desfase de fechas | Implementado y probado automáticamente (d01–d12, d18). Pendiente de comprobación en el teléfono |
| 4 | Corrección de historiales | Implementado y probado automáticamente (d13–d16). Pendiente en el teléfono |
| 5 | Publicaciones reales y próximas | Implementado y probado (d10, d18, calendario). Pendiente en el teléfono |
| 6 | Búsqueda ampliada | Implementado y probado (simulado: e01, e02). Pendiente en el teléfono |
| 7 | Aprendizaje continuo y reintentos | Implementado y probado (e03, e04, d15) |
| 8 | Fuentes de metadatos | Sin cambios de alcance. AniList sigue sin integrar (requiere autorización) |
| 9 | Eliminar «No se siguen» | Implementado y probado (d17, e06) |
| 10 | Avisos | Se conserva lo aprobado. Las pruebas anteriores pasan |
| 11 | Capítulos sin marcar como leídos | 4 causas corregidas, con pruebas. **El caso del usuario no se reprodujo: pendiente en el teléfono** |
| 12 | Descargas automáticas | «Capítulos pendientes» verificado en el dispositivo. Publicaciones futuras pendientes en el teléfono |
| 13 | Fluidez (50 capítulos) | Pendiente durante el uso normal |
| 14–18 | Bienvenida, acceso y centro completo | Implementado y probado automáticamente (TutorialsTest, TutorialAccessTest) |
| 19 | Estética y temas | Implementado y probado (t10). Pendiente de verlo en el teléfono |
| 20 | Repositorios | Guía hecha. **Sin recomendaciones**, porque ninguna es verificable (razón documentada) |
| 21–27 | README y documentación pública | Hecho. Capturas reales con datos ficticios |
| 28 | Referencia de Repisa | No disponible en esta sesión. Se siguieron los requisitos |
| 29 | Verificación del README | Renderizado y revisado (claro, oscuro y móvil). Enlaces probados |
| 30 | Pruebas de fechas | `RevisionV1089Test` d01–d18 |
| 31 | Pruebas adicionales | e01–e06, `v1089_*` del lector, `v1089_simultaneousAutomaticDownloads`, `TutorialsTest`, `TutorialAccessTest` y `ReadmeLinksTest`. Las anteriores se mantienen |
| 33 | Conservación | Nombre, icono, identidad, progreso, MyAnimeList, MangaUpdates, descargas, precarga, avisos, copias, ABI, R8, modo seguro y contención: sin cambios. Ninguna migración destructiva |

Dos pruebas del Calendario fallaban según la hora a la que se ejecutaban: de madrugada, «hoy a las 12»
todavía no había llegado, y un lunes coincidía con el día manual de la prueba. Eran fallos de las
pruebas, no de la app. Se corrigieron para que no dependan de la hora ni del día.

Dos pruebas de los tutoriales fallaban a veces al ejecutar la suite entera. La causa era que una captura
se carga en segundo plano y, al aparecer, desplazaba lo de debajo. Esto sí afectaba a la app: el botón de
un tema podía moverse justo al tocarlo. Ahora el hueco de la captura se reserva desde el principio, y la
prueba espera a que la captura esté cargada.

En la primera compilación de publicación, la prueba del lector `slowPersistenceAndImmediateCloseLoseNothing`
se quedó colgada hasta el límite de 30 minutos. Antes había pasado en la rama y en local, y no se
reprodujo al repetirla 60 veces seguidas. La causa más probable está en las pruebas: al terminar cada
una se cerraba la base de datos mientras quedaban guardados lentos (retraso artificial de 400 ms)
encolados. En la app la base de datos no se cierra nunca, así que ese choque no puede darse. Ahora las
pruebas del lector esperan a que acaben todos los guardados antes de cerrarla. **Como no se reprodujo,
esta causa no está demostrada**; si vuelve a pasar, la integración continua lo mostrará.

## 10. Comprobaciones para el teléfono

1. **Calendario.** Una obra que se publica en domingo debe salir en domingo y no en sábado. Una de jueves
   debe salir en jueves. Comparar el día con la fecha de la lista de capítulos.
2. **Hoy.** Una obra que ha publicado hoy sale como «Disponible». Una que se esperaba hoy y aún no ha
   salido sale como «Pendiente». La semana pasada muestra lo publicado.
3. **«No se siguen»** ya no aparece. Las obras completadas o abandonadas no salen en el Calendario, y su
   ficha explica por qué.
4. **Revisar programación.** En una obra sin día fijo, comprobar que se ven las fuentes consultadas y el
   progreso.
5. **Lector.**
   - Leer hasta el final y pulsar «Siguiente»: el capítulo anterior queda leído.
   - Terminar un capítulo, volver un poco atrás y salir: «Continuar» no debe abrir otra vez ese capítulo.
   - Si alguno no se marca, abrir el diagnóstico del lector y copiar el motivo.
6. **Descargas automáticas.** Con una obra en «Capítulos pendientes», ver que el próximo capítulo publicado
   se descarga solo.
7. **Bienvenida.** Tras actualizar no debe salir. En una instalación nueva, si se puede, sale una vez, y
   «Omitir» la cierra para siempre.
8. **Tutoriales.** Abrirlos desde Inicio y desde Ajustes, en modo avión. Probar la búsqueda, un tema con
   captura y el acceso directo a una pantalla. Cambiar de tema y ver que el centro se adapta.
9. **README.** Mirarlo en GitHub desde el móvil, en modo claro y oscuro.
10. **Fluidez.** Durante el uso normal, avisar si hay tirones en sesiones largas.
