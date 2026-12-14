# Extensiones y repositorios

## Qué son

- Una **extensión** es un pequeño programa que sabe leer una web concreta. Shiori es compatible con las
  extensiones de Mihon (extensions-lib 1.6) y solo muestra sus fuentes en español.
- Un **repositorio** es una lista de extensiones publicada por terceros (un archivo `index.min.json` o
  `index.pb`), con la llave con la que firma sus extensiones.

**Shiori no trae, no recomienda ni revisa ningún repositorio.** Que una dirección sea válida no
significa que el repositorio sea seguro ni que esté autorizado. Añade solo los que conozcas.

<p align="center"><img src="../img/capturas/extensiones.webp" width="300" alt="Extensiones › Primeros pasos"></p>

## Añadir un repositorio a mano

1. Ajustes → Extensiones (o el botón **+** de Inicio).
2. En «Añadir un repositorio», pega la dirección (suele terminar en `index.min.json`). Opcionalmente,
   ponle un nombre para reconocerlo.
3. Pulsa **Comprobar y añadir**. Antes de pedir nada, Shiori comprueba la dirección:
   - tiene que ser `https://` (los repositorios sin cifrar no se añaden);
   - tiene que tener dominio, sin espacios, y no ser el archivo `.apk` de una extensión.
4. Al leerlo, Shiori dice qué ofrece: cuántas extensiones tienen fuentes en español, cuántas son solo
   para adultos y si publica su llave de firma (sin llave no se puede instalar nada de él).
5. Añadir un repositorio **no instala nada**: tú eliges qué extensiones instalar, una a una o «Instalar
   todas» con confirmación.

<p align="center"><img src="../img/capturas/repositorios.webp" width="300" alt="Repositorios añadidos (repositorio de ejemplo)"></p>

Cada repositorio se puede renombrar (lápiz), marcar como favorito (estrella: si dos ofrecen la misma
extensión, gana el favorito) o quitar (papelera; lo ya instalado sigue funcionando).

## Exportar e importar la lista

«Exportar lista» guarda en un archivo tus repositorios (con su nombre, favorito y llave), las
extensiones instaladas y los idiomas elegidos; «Importar lista» lo recupera en otro móvil. Al importar
se vuelve a comprobar cada dirección (solo `https://`) y su llave: si la llave cambió desde la copia,
ese repositorio no se añade. Las extensiones nunca van dentro del archivo: se vuelven a descargar y se
comprueba su firma.

## Seguridad, permisos y compatibilidad

<p align="center"><img src="../img/capturas/repositorios-seguridad.webp" width="300" alt="Seguridad y compatibilidad"></p>

- Cada extensión se instala solo si está firmada con la llave que publica su repositorio; las
  actualizaciones, con la misma llave que la versión instalada.
- Las extensiones no se instalan como aplicaciones de Android ni reciben permisos propios: se guardan
  en la carpeta privada de Shiori y se ejecutan dentro de ella (sin root ni Shizuku).
- Si una extensión falla, se aísla sin cerrar la app; tras varios cierres seguidos Shiori arranca en
  **modo seguro**, sin ejecutar extensiones.
- Algunas webs dejan de funcionar o cambian sin aviso; el estado de cada extensión se ve en «Instaladas».

## Proveedores autorizados y criterios

| Proveedor | Para qué | Cómo |
|---|---|---|
| MangaDex | Lectura y catálogo | API pública, sin cuenta |
| MyAnimeList | Seguimiento y metadatos (tipo, estado, capítulos) | API oficial con el Client ID de Shiori; la cuenta es opcional |
| MangaUpdates | Estado de publicación y capítulos de la obra original | API pública, sin cuenta; se cita la fuente, se espacian las peticiones y se guarda en caché |
| AniList | — | **No se consulta**: sus condiciones no permiten usar su API en apps de listas o seguimiento sin autorización. Se pedirá si se integra (M6) |
| Repositorios de extensiones | Lectura desde otras webs | Solo los que añade el usuario |

Criterios: solo datos públicos y servicios que lo permiten; ningún repositorio predeterminado sin una
justificación verificable; ninguna cuenta nueva obligatoria; ningún componente se descarga ni se
instala sin que lo pidas.
