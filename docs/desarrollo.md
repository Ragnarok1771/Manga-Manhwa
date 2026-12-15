# Compilar y publicar Shiori (desarrollo)

## Compilar

Requiere JDK 21 y el SDK de Android (plataforma 37.1).

```bash
./gradlew assembleRelease          # APK en app/build/outputs/apk/release/
./gradlew testDebugUnitTest        # tests
./gradlew testDebugUnitTest -DliveTests=true   # incluye prueba contra la API real de MangaDex
```

GitHub Actions compila en cada push. En `main`, si están configurados los secretos de firma
(`KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`),
publica una Release `v1.0.<n>` con el APK (las antiguas se borran a mano con Actions → «Limpiar versiones»). Después, otro trabajo instala ese APK en un emulador Android y ejecuta la extensión de prueba («sonda»).
Con el secreto `MAL_CLIENT_ID` (Client ID de una app registrada en MyAnimeList, tipo "Android",
con redirección `shiori://mal-callback`) se activa la conexión con MyAnimeList; sin él, Ajustes lo indica.

## Antes de publicar: tutoriales y documentación

Regla permanente (detalle en [documento-maestro.md](documento-maestro.md)): cada cambio visible actualiza su
tema en `app/src/main/java/com/mangamanhwa/app/data/tutorials/Tutorials.kt` (uno por funcionalidad, sin
duplicados de versiones antiguas), el índice público `docs/usuario/tutoriales.md`, el manual de `docs/usuario/`,
el README y las capturas. Un rediseño sustancial sube la `revision` del tema y explica el cambio en `changes`
(se señala como «Actualizado» sin perder el progreso); un retoque no la cambia. `TutorialsTest` comprueba
contenido, capturas, accesos directos, búsqueda, progreso y que el índice público coincide con la app.

## Fuente de contenido


[MangaDex](https://mangadex.org) mediante su API pública. Las traducciones son de los grupos de
scanlation que aparecen en cada capítulo. App personal, sin anuncios ni fines comerciales.

