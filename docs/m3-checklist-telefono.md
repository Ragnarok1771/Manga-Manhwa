# M3: guía de comprobación en el teléfono

Esta guía es para comprobar M3 en el Galaxy A53. Va aparte del informe técnico.

**Qué está ya probado y qué falta.** Todo lo de aquí tiene pruebas automáticas que pasan (ver
[m3-matriz-pruebas.md](m3-matriz-pruebas.md)). Esas pruebas no hace falta repetirlas. Pero nada de M3 está
comprobado todavía en un teléfono, y eso es lo que pide esta guía: lo que solo se ve con tus obras, tu red y tu
cuenta.

**Cómo usarla.**

- **A. Prioritarias** (unos 25 min). Lo mínimo para decidir si M3 vale.
- **B. Completas.** Todo lo nuevo o cambiado, por pantallas.
- **C. Regresión.** Lo que ya funcionaba y no debe haber cambiado.
- **D. Uso prolongado.** Fallos intermitentes que solo se ven con días de uso.

En cada punto, marca **Correcto**, **Error** o **Pendiente** y apunta lo que veas en *Observaciones*. Si algo
falla en el lector: menú → *Diagnóstico* → *Copiar*, y pégalo en las observaciones.

Las capturas son de la app real, pero con obras de ejemplo: los títulos y portadas no serán los tuyos.

## Antes de empezar

1. **Haz una copia de seguridad manual**: Ajustes › Copias de seguridad › «Hacer una copia ahora». Se guarda
   aparte y no se borra sola.
2. **Instala la versión nueva encima** de la que tienes. No desinstales, y nunca instales una versión anterior
   encima. La base de datos pasa sola de la v23 a la v25. Solo **añade** dos cosas (la tabla de valoraciones y
   la de reseñas) y dos marcas en los vínculos con MyAnimeList. No borra ni cambia nada.
3. **Para quitar o borrar, usa una obra de prueba.** Elige una que no te importe: por ejemplo, una que añadas
   desde Explorar solo para esto. No hace falta borrar datos importantes para comprobar nada.
4. **MyAnimeList.** Los puntos que cambian algo en tu lista de MyAnimeList están marcados como **opcionales:
   solo con tu autorización**. Si no quieres tocar tu lista, márcalos como *Pendiente*. Shiori nunca cambia tu
   lista de MyAnimeList por su cuenta, y ningún punto de esta guía lo hace sin que lo pidas tú.

---

## A. Comprobaciones prioritarias

### A1. Actualizar sin perder nada — *Modificada (base de datos v25)*

- **Dónde:** Instalar el APK encima de la versión v1.0.132 y abrir Shiori › Biblioteca.
- **Pasos:**
  1. Antes de actualizar, fíjate en 2 o 3 obras: su estado, por qué capítulo vas y si tienen descargas.
  2. Instala la versión nueva encima y ábrela.
  3. Mira esas obras en la Biblioteca, en su ficha y en Biblioteca › Descargas.
- **Resultado esperado:** Shiori abre sin avisos de error. Las mismas obras, en los mismos estados, con el mismo
  progreso y las mismas descargas. Tus ajustes siguen igual.
- **Es un fallo si:** falta alguna obra o algún capítulo leído; hay descargas que ya no se abren; se cambió algún
  ajuste; aparece un aviso de error de la base de datos; o Shiori se cierra al abrir.
- **Tiempo y condiciones:** 3 min. Con la copia del paso «Antes de empezar» hecha.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A2. Las cuatro pestañas y los filtros de la Biblioteca — *Nueva / modificada*

![Biblioteca con filtros](img/capturas/biblioteca-filtros.webp)

- **Dónde:** Pestaña Biblioteca (abajo). Arriba: Biblioteca, Historial, Descargas y Resumen.
- **Pasos:**
  1. Toca las cuatro pestañas de arriba y vuelve a Biblioteca.
  2. Abre el menú de estado («Todos los estados (N)»). Elige uno, por ejemplo «Leyendo».
  3. Toca «Más filtros» y elige «Con capítulos pendientes». Cierra.
  4. Toca «Quitar filtros».
- **Resultado esperado:** Las cuatro pestañas abren sin salir de Biblioteca, y no hay ninguna pestaña nueva
  abajo. El menú de estado dice cuántas obras hay en cada uno. Con los filtros puestos, la lista se reduce y
  debajo de «Más filtros» se ve cada filtro con su X. «Quitar filtros» vuelve a mostrarlas todas.
- **Es un fallo si:** el número de un estado no cuadra con las obras que salen al elegirlo; un filtro no se ve
  como puesto; «Quitar filtros» deja alguno puesto o borra lo escrito en la búsqueda; o desaparece alguna obra
  tuya sin ningún filtro puesto.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A3. Valoración rápida — *Nueva*

![Valoración rápida](img/capturas/ficha-valoracion-rapida.webp)

- **Dónde:** Ficha de una obra › «Sin valorar en Shiori · Valorar» (debajo del botón de estado y de «Continuar») ›
  pestaña «Rápida».
- **Pasos:**
  1. Pon 8,5 con el deslizador o con − y +, y pulsa «Guardar».
  2. Vuelve a la Biblioteca y busca la tarjeta de esa obra.
  3. Ordena por «Tu valoración» (botón de orden de la Biblioteca).
  4. Abre la pestaña Resumen.
- **Resultado esperado:** La ficha dice «Tu valoración en Shiori: 8,5». La tarjeta muestra «★ 8,5». Con el orden
  «Tu valoración», la obra sube, y las que no tienen valoración van al final. En el Resumen cuenta como valorada
  y entra en la media.
- **Es un fallo si:** la nota no aparece al momento; se guarda otra nota (por ejemplo 8 o 9); las obras sin
  valorar salen como 0 o al principio; o con MyAnimeList conectado cambia tu nota en MyAnimeList.
- **Tiempo y condiciones:** 3 min. Sin conexión también debe funcionar.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A4. Reseña con spoilers — *Nueva*

![Reseña con spoilers oculta](img/capturas/resena-spoiler.webp)

- **Dónde:** Ficha de una obra › «Sin reseña · Escribir una reseña» (debajo de tu valoración).
- **Pasos:**
  1. Escribe un título («Final») y un texto. Marca «Contiene spoilers». Pulsa «Guardar».
  2. Mira la ficha.
  3. Pulsa «Mostrar».
  4. Sal de la ficha y vuelve a entrar.
- **Resultado esperado:** Antes de «Mostrar», la ficha dice «Tu reseña (con spoilers)» y «Contiene spoilers: el
  título y el texto están ocultos». No se ve ni el título ni el texto. Con «Mostrar» aparecen los dos, con
  «Escrita el…». Al volver a la ficha, vuelven a estar ocultos.
- **Es un fallo si:** se ve el título o parte del texto antes de pulsar «Mostrar»; la reseña no se guarda; o al
  volver a entrar sigue a la vista.
- **Tiempo y condiciones:** 3 min. Sin conexión también.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A5. Quitar una obra solo de Shiori y volver a añadirla — *Nueva*

![Quitar una obra](img/capturas/quitar-obra.webp)

- **Dónde:** Ficha de la **obra de prueba** › botón de su estado (por ejemplo «Leyendo») › «Quitar…».
- **Pasos:**
  1. Antes, dale una valoración y lee o marca algún capítulo.
  2. En «Quitar…», elige «Solo de Shiori». Lee la lista de lo que se conserva y pulsa «Quitar».
  3. Mira la Biblioteca y el Resumen.
  4. Vuelve a abrir la obra (desde Explorar o el Historial) y guárdala otra vez en la Biblioteca.
- **Resultado esperado:** La obra sale de la Biblioteca y el Resumen tiene una menos. El Historial y las
  descargas siguen igual. Al guardarla otra vez, vuelve con su progreso, su valoración, su reseña y sus
  descargas.
- **Es un fallo si:** al volver a añadirla falta algo (progreso, valoración, reseña, marcadores, descargas); la
  casilla «Borrar también todos mis datos de esta obra» aparece marcada sin tocarla; o cambia algo en
  MyAnimeList.
- **Tiempo y condiciones:** 4 min. Con una obra de prueba.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A6. «Quitar zoom» en manga — *Corregida*

![Zoom en el lector](img/capturas/lector-zoom.webp)

- **Dónde:** Lector, en un manga en modo de páginas de derecha a izquierda.
- **Pasos:**
  1. Amplía una página con dos dedos.
  2. Oculta el menú con un toque en el centro.
  3. Pulsa el botón de abajo a la derecha, «Quitar zoom (2,0×)» (el número es el aumento).
- **Resultado esperado:** El botón aparece aunque el menú esté oculto. Al pulsarlo, la página vuelve a su
  tamaño normal sin cambiar de página ni de capítulo.
- **Es un fallo si:** el botón no aparece en este modo; al pulsarlo cambia la página o el capítulo; o se pierde
  el progreso.
- **Tiempo y condiciones:** 2 min. Con un manga en modo de páginas (no vertical).
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A7. Moverse por una página ampliada sin pasar de página — *Corregida*

- **Dónde:** Lector, manga de derecha a izquierda, página ampliada.
- **Pasos:**
  1. Amplía una página a 2× o 3×.
  2. Arrastra para recorrerla hasta los bordes, también con arrastres largos que acaben cerca del borde de la
     pantalla.
  3. Con la imagen ya en el borde, haz un deslizamiento largo y decidido hacia ese lado.
- **Resultado esperado:** Mientras quede imagen por ver, arrastrar solo mueve la vista. La página cambia solo
  con el deslizamiento largo desde el borde. En la última página lleva a la tarjeta de fin, no al capítulo
  siguiente.
- **Es un fallo si:** la página cambia mientras recorres la imagen ampliada; o se salta a otro capítulo sin
  pasar por la tarjeta de fin.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### A8. El Resumen cuadra con la Biblioteca — *Modificada*

![Resumen](img/capturas/resumen.webp)

- **Dónde:** Biblioteca › Resumen › «Tu biblioteca».
- **Pasos:**
  1. Mira el total de obras y lo de «Por estado».
  2. Toca «Capítulos pendientes» (o un estado).
  3. Compara con la Biblioteca.
- **Resultado esperado:** El total es el número de obras de tu Biblioteca, y cada obra cuenta una vez aunque la
  tengas en varias fuentes o vinculada a MyAnimeList. Al tocar un grupo, se abre la Biblioteca con solo ese
  filtro y salen esas mismas obras. Lo descargado abre Descargas.
- **Es un fallo si:** el total es mayor que el de la Biblioteca (obras contadas dos veces); un grupo abre obras
  distintas de las que cuenta; o «Sin dato» cuenta como 0 capítulos pendientes.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

---

## B. Comprobaciones completas

### Biblioteca

#### B1. Buscar por título alternativo o alias — *Modificada*

- **Dónde:** Biblioteca › «Buscar en tu biblioteca».
- **Pasos:** Escribe el título en inglés o en coreano de una obra que tengas guardada con otro título, o un alias
  que le hayas puesto. Pruébalo también sin tildes y en mayúsculas.
- **Resultado esperado:** Sale la obra.
- **Es un fallo si:** solo la encuentra por el título principal; o las tildes o las mayúsculas cambian el
  resultado.
- **Tiempo y condiciones:** 2 min. Con una obra vinculada a MyAnimeList o con títulos de su fuente.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B2. Más filtros combinados — *Nueva*

- **Dónde:** Biblioteca › «Más filtros».
- **Pasos:**
  1. Elige dos géneros.
  2. Elige «Estado de publicación», «Con descargas» y «Tu valoración: Nota 8 o más». Cierra.
  3. Quita uno de ellos con su X.
- **Resultado esperado:** Con dos géneros, solo salen las obras que tienen los dos. Los filtros se combinan entre
  sí, y la X quita solo ese. El botón dice «Más filtros (N)», con N el número de filtros puestos.
- **Es un fallo si:** con dos géneros salen obras que solo tienen uno; la X quita más de un filtro; o «Más filtros
  (N)» no cuadra con los filtros puestos.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B3. Orden con dirección, y recordado — *Modificada*

- **Dónde:** Biblioteca › botón de orden.
- **Pasos:**
  1. Elige «Título» y luego «Título Z–A».
  2. Cierra Shiori del todo (desde recientes) y ábrela.
- **Resultado esperado:** Se ordena de la Z a la A. Al volver a abrir Shiori, el orden sigue igual. Las obras sin
  dato (por ejemplo, sin último capítulo conocido) van siempre al final, en los dos sentidos.
- **Es un fallo si:** el orden se pierde al reabrir; o las obras sin dato salen al principio.
- **Tiempo y condiciones:** 2 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B4. Tarjetas: valoración, «por leer» y descargas — *Modificada*

![Biblioteca](img/capturas/biblioteca.webp)

- **Dónde:** Biblioteca, en cuadrícula y en lista (botón de visualización).
- **Pasos:** Mira una obra valorada, una con capítulos por leer y una con capítulos descargados.
- **Resultado esperado:** Bajo la portada: «★ 8,5» si está valorada, «N por leer» si te quedan capítulos y el
  icono de descarga si hay capítulos descargados. En lista: «N descargados».
- **Es un fallo si:** «por leer» no cuadra con el último capítulo de la fuente y el último que leíste; sale «0 por
  leer» en una obra sin fuente o sin dato; o los textos se cortan o se montan.
- **Tiempo y condiciones:** 2 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B5. Quitar varias a la vez («Gestionar lista») — *Modificada (texto del aviso)*

- **Dónde:** Biblioteca › «Gestionar lista» › elegir obras › icono de papelera («Quitar de la biblioteca»).
- **Pasos:** Elige dos obras de prueba, quítalas y lee el aviso antes de confirmar.
- **Resultado esperado:** El aviso explica que se conserva todo y que en MyAnimeList no cambia nada. Salen de la
  Biblioteca; su progreso, valoración y reseña siguen (se ve al volver a añadirlas).
- **Es un fallo si:** se borra algún dato; o cambia algo en MyAnimeList.
- **Tiempo y condiciones:** 3 min. Con obras de prueba.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Historial, Descargas y Resumen

#### B6. Historial: «Leído» real, búsqueda y filtro — *Modificada*

![Historial](img/capturas/historial.webp)

- **Dónde:** Biblioteca › Historial.
- **Pasos:**
  1. Busca un capítulo que terminaste y uno que dejaste a medias.
  2. Escribe un título en «Buscar en el historial».
  3. Prueba los filtros «Todo», «Terminados» y «A medias».
- **Resultado esperado:** El terminado dice «Leído» y el otro, la página («Pág. 5/30»). Las filas van por días
  (Hoy, Ayer y fechas), con la hora. La búsqueda encuentra también por título alternativo.
- **Es un fallo si:** dice «Leído» de un capítulo que la ficha no marca como leído (o al revés); los días no son
  los de tu hora local; o falta una lectura.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B7. Borrar del historial no toca nada más — *Modificada*

- **Dónde:** Biblioteca › Historial › X de una fila (o «Borrar todo»).
- **Pasos:** Quita una fila de una obra con capítulos leídos. Abre su ficha y el Resumen.
- **Resultado esperado:** Solo desaparece la fila. Los capítulos siguen leídos en la ficha, y los números del
  Resumen (capítulos leídos, rachas) no bajan.
- **Es un fallo si:** se desmarca algún capítulo; bajan los capítulos leídos del Resumen; o se borran
  marcadores, notas o descargas.
- **Tiempo y condiciones:** 2 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B8. Accesos del Resumen — *Nueva*

- **Dónde:** Biblioteca › Resumen.
- **Pasos:** Toca «Al día», «Sin dato», un formato, un género y lo descargado.
- **Resultado esperado:** Cada uno abre la Biblioteca con solo ese filtro (lo descargado abre Descargas), y salen
  tantas obras como decía el número.
- **Es un fallo si:** el número no cuadra con las obras que salen; o se queda puesto un filtro anterior.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Valoraciones

#### B9. Valoración avanzada y borrador — *Nueva*

![Valoración avanzada](img/capturas/ficha-valoracion.webp)

- **Dónde:** Ficha › tu valoración › pestaña «Avanzada».
- **Pasos:**
  1. Puntúa todos los criterios menos uno y pulsa «Guardar borrador».
  2. Vuelve, puntúa el que faltaba y guarda.
- **Resultado esperado:** Con uno sin puntuar, dice «Borrador: falta …» y no da nota (no cuenta como 0). Completa,
  da la media ponderada con hasta dos decimales y el desglose de cada criterio.
- **Es un fallo si:** el borrador da una nota; la nota no cuadra con el desglose; o se pierde lo puntuado al
  salir.
- **Tiempo y condiciones:** 4 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B10. Pesos — *Nueva*

![Pesos](img/capturas/valoracion-pesos.webp)

- **Dónde:** Ajustes › Biblioteca › «Pesos de la valoración avanzada» (o «Pesos…» en la hoja de valoración).
- **Pasos:**
  1. Sube un peso sin bajar otro.
  2. Ajusta hasta que sumen 100 % y guarda.
  3. Abre la obra que valoraste en B9.
  4. Pulsa «Restablecer los originales».
- **Resultado esperado:** Si no suman 100 %, dice cuánto falta o sobra y «Guardar» no se activa. Al cambiar los
  pesos generales, la valoración de B9 **no** cambia: guarda sus pesos. «Usar los pesos actuales en esta obra»
  la recalcula solo a ella. Restablecer vuelve a 25/20/15/15/10/10/5.
- **Es un fallo si:** se puede guardar sin sumar 100 %; o una valoración ya guardada cambia sola al cambiar los
  pesos generales.
- **Tiempo y condiciones:** 4 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B11. Rápida y avanzada en la misma obra — *Nueva*

- **Dónde:** Hoja de valoración de una obra que tenga las dos.
- **Pasos:** Cambia cuál es la «Principal». Luego quita la rápida (pide confirmación).
- **Resultado esperado:** La Biblioteca, el orden y el Resumen usan la principal, nunca una suma ni una media de
  las dos. Al quitar una, queda la otra.
- **Es un fallo si:** se suman o promedian las dos; o al quitar una se pierde la otra.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B12. Tu nota de MyAnimeList, aparte — *Nueva*

- **Dónde:** Ficha de una obra vinculada a MyAnimeList, con nota tuya allí.
- **Pasos:** Mira la sección de valoración. Valora en Shiori con otra nota. Después mira la obra en la web de
  MyAnimeList.
- **Resultado esperado:** La ficha muestra aparte «Tu nota en MyAnimeList: N/10 (aparte; Shiori no la cambia)». En
  la web de MyAnimeList, tu nota sigue igual.
- **Es un fallo si:** la nota de MyAnimeList cambia; o se usa como valoración de Shiori.
- **Tiempo y condiciones:** 3 min. Con la cuenta de MyAnimeList conectada. Solo lectura: no cambia nada allí.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Reseñas

#### B13. Editar y borrar una reseña — *Nueva*

![Escribir una reseña](img/capturas/ficha-resena.webp)

- **Dónde:** Ficha › tu reseña.
- **Pasos:**
  1. Ábrela y pulsa «Guardar» sin cambiar nada.
  2. Cambia el texto y guarda.
  3. Pulsa «Borrar» y confirma.
- **Resultado esperado:** Guardar sin cambios no añade «editada el…». Tras cambiar el texto sale «editada el…»
  con la fecha de hoy. Borrar pide confirmación y no toca la valoración ni nada más de la obra.
- **Es un fallo si:** la fecha de creación cambia; o al borrar la reseña se borra la valoración.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Quitar obras y borrar datos

#### B14. Quitar solo de MyAnimeList — *Nueva · opcional: solo con tu autorización*

- **Dónde:** Ficha de una **obra de prueba que esté en tu lista de MyAnimeList** › botón de su estado › «Quitar…»
  › «Solo de MyAnimeList».
- **Pasos:**
  1. Lee la ventana y pulsa «Quitar».
  2. Mira tu lista en la web de MyAnimeList.
  3. En Shiori: Ajustes › MyAnimeList › «Sincronizar ahora».
- **Resultado esperado:** Desaparece de tu lista de MyAnimeList (con su estado, capítulos y nota de allí). En
  Shiori todo sigue igual. Sincronizar no la vuelve a añadir.
- **Es un fallo si:** cambia algo en Shiori; la sincronización la vuelve a poner en tu lista; o se quita otra obra.
- **Tiempo y condiciones:** 4 min. Con conexión y la cuenta conectada. **Modifica tu lista de MyAnimeList**: hazlo
  solo si lo autorizas, con una obra que no te importe. Para devolverla, añádela de nuevo en MyAnimeList.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B15. Quitar de los dos sin conexión: resultado parcial — *Nueva · opcional: solo con tu autorización*

![Hecho solo en parte](img/capturas/quitar-parcial.webp)

- **Dónde:** Ficha de una obra de prueba en tu lista de MyAnimeList › «Quitar…» › «De los dos».
- **Pasos:**
  1. Pon el modo avión.
  2. Quita la obra.
  3. Quita el modo avión y pulsa «Reintentar MyAnimeList». (O, si prefieres no tocar MyAnimeList, pulsa «Volver
     a añadir a Shiori».)
- **Resultado esperado:** Sin conexión dice «Hecho solo en parte»: salió de Shiori, pero no de MyAnimeList, y
  explica por qué. No lo da por hecho. Con conexión, «Reintentar MyAnimeList» la quita de allí sin repetir lo de
  Shiori. «Volver a añadir a Shiori» la devuelve con todo.
- **Es un fallo si:** dice «Hecho» sin conexión; o el reintento hace algo más que quitarla de MyAnimeList.
- **Tiempo y condiciones:** 5 min. **Modifica tu lista de MyAnimeList** si pulsas «Reintentar MyAnimeList».
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B16. «Importar mi lista» no vuelve a traer lo que quitaste — *Nueva*

- **Dónde:** Ajustes › MyAnimeList › «Importar mi lista de MyAnimeList».
- **Pasos:** Después de A5 (obra quitada solo de Shiori y que sigue en tu lista de MyAnimeList), y **antes de volver
  a añadirla**, importa tu lista.
- **Resultado esperado:** Esa obra no vuelve a la Biblioteca, y el mensaje final dice que hay obras que quitaste
  de Shiori y no se han traído.
- **Es un fallo si:** la obra vuelve sola a la Biblioteca.
- **Tiempo y condiciones:** 3 min. Con la cuenta conectada. Solo lee tu lista: no cambia nada en MyAnimeList.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B17. Borrar todos los datos de una obra — *Nueva*

![Borrar todos los datos](img/capturas/quitar-borrar.webp)

- **Dónde:** Ficha de la **obra de prueba** › «Quitar…» › «Solo de Shiori» › casilla «Borrar también todos mis
  datos de esta obra».
- **Pasos:**
  1. Marca la casilla y lee la lista de lo que se borrará. Pulsa «Continuar» y confirma con «Borrar todo».
  2. Mira otra obra cualquiera.
  3. Vuelve a añadir la obra de prueba.
- **Resultado esperado:** La casilla empieza sin marcar y pide una segunda confirmación. Se borra solo lo de esa
  obra. Las demás obras siguen igual. Al volver a añadirla empieza limpia: sin progreso, valoración ni reseña.
  Tampoco se vuelven a marcar solos los capítulos que MyAnimeList ya tenía como leídos.
- **Es un fallo si:** se borra algo de otra obra; no pide la segunda confirmación; o al volver a añadirla
  reaparece algo de lo borrado.
- **Tiempo y condiciones:** 4 min. **Solo con una obra de prueba**: no se puede deshacer, salvo restaurando una
  copia.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Copias, cambio de fuente y conservación

#### B18. Copia y restauración con valoraciones y reseñas — *Modificada*

- **Dónde:** Ajustes › Copias de seguridad.
- **Pasos:**
  1. Con al menos una obra valorada y con reseña, pulsa «Hacer una copia ahora».
  2. Cambia la nota de esa obra.
  3. Restaura la copia («Restaurar»), y después restáurala otra vez.
  4. Lee el mensaje y mira la obra.
- **Resultado esperado:** El mensaje resume lo que se recuperó (por ejemplo, «1 valoración tuya recuperada» si
  faltaba). La nota que cambiaste después **no** se pisa: gana la más reciente. Restaurar dos veces no duplica nada. No empieza ninguna descarga
  y no se envía nada a MyAnimeList.
- **Es un fallo si:** se pierde la nota más reciente; aparecen reseñas o valoraciones repetidas; o empiezan
  descargas o cambios en MyAnimeList por restaurar.
- **Tiempo y condiciones:** 5 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B19. Restaurar una copia antigua devuelve una obra quitada — *Modificada*

- **Dónde:** Ajustes › Copias de seguridad › la copia de «Antes de empezar».
- **Pasos:** Después de A5 o de B17 (obra de prueba quitada), restaura la copia que hiciste antes de empezar.
- **Resultado esperado:** La obra vuelve a la Biblioteca con lo que tenía en la copia. Lo que cambiaste después
  en otras obras (valoraciones, reseñas, progreso) no se pisa. No empiezan descargas masivas ni se envía nada a
  MyAnimeList.
- **Es un fallo si:** se pierde algo más reciente que la copia; empiezan descargas; o cambia tu lista de
  MyAnimeList.
- **Tiempo y condiciones:** 4 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B20. Cambiar de fuente conserva valoración y reseña — *Modificada*

- **Dónde:** Ficha › icono de flechas («Buscar en otras fuentes») › elegir otra fuente.
- **Pasos:** En una obra valorada y con reseña, pásala a otra fuente.
- **Resultado esperado:** Siguen su valoración, su reseña, su progreso y su vínculo con MyAnimeList.
- **Es un fallo si:** se pierde la valoración o la reseña.
- **Tiempo y condiciones:** 3 min. Con la obra en más de una fuente.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Lector y descargas (correcciones de M2)

#### B21. «Quitar zoom» en doble página — *Corregida*

![Doble página](img/capturas/lector-doble.webp)

- **Dónde:** Lector en doble página (móvil en horizontal, si la doble página está «en horizontal»).
- **Pasos:** Amplía y pulsa «Quitar zoom».
- **Resultado esperado:** Vuelve a la vista normal, en el mismo par de páginas.
- **Es un fallo si:** no aparece el botón; o cambia de página.
- **Tiempo y condiciones:** 2 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### B22. Descargas con error de antes de M2 — *Corregida*

- **Dónde:** Biblioteca › Descargas › un capítulo «con error» que fallara con una versión anterior a M2 (si tienes
  alguno).
- **Pasos:** Abre su detalle. Pulsa reintentar.
- **Resultado esperado:** El detalle explica que hace falta reintentarlo una vez a mano. Tras ese reintento, si la
  obra tiene la descarga automática, se reintenta sola con esperas.
- **Es un fallo si:** dice que la obra ya no tiene la descarga automática cuando sí la tiene; o se reactivan
  solas todas las fallidas antiguas a la vez.
- **Tiempo y condiciones:** 3 min. Solo si tienes descargas fallidas de antes de M2. Si no, *Pendiente*.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

### Tutoriales

#### B23. Centro de tutoriales al día — *Modificada*

![Tutoriales](img/capturas/tutoriales.webp)

- **Dónde:** Ajustes › «Tutoriales y ayuda» (o el icono de birrete en Inicio) › Biblioteca.
- **Pasos:** Busca «Reseñas», «Quitar de Shiori, de MyAnimeList o de los dos», «Borrar todos tus datos de una
  obra», «Valoración rápida» y «Resumen».
- **Resultado esperado:** Están, con capturas, y describen lo que ves en la app. Los temas que ya habías
  completado y han cambiado (por ejemplo «Búsqueda y filtros» u «Ordenamiento») salen como «Actualizado». El
  resto conserva su estado de completado.
- **Es un fallo si:** un tutorial describe algo que no está en la app, o al revés; se perdió tu progreso de
  tutoriales; o sale una captura rota.
- **Tiempo y condiciones:** 5 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

---

## C. Regresión (lo que no debe haber cambiado)

#### C1. Leer y marcar capítulos — *Sin cambios*

- **Dónde:** Lector vertical (un manhwa) y de páginas (un manga).
- **Pasos:** Lee un capítulo entero y pasa al siguiente con «Siguiente capítulo».
- **Resultado esperado:** El capítulo queda como leído en la ficha y en el Historial. El siguiente se abre sin
  esperas raras.
- **Es un fallo si:** el capítulo no queda como leído; o hay páginas en negro que no se cargan.
- **Tiempo y condiciones:** 10 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### C2. Descargar y leer sin conexión — *Sin cambios*

- **Dónde:** Ficha › descargar un capítulo; luego modo avión y abrirlo.
- **Pasos:** Descarga un capítulo, pon el modo avión y léelo.
- **Resultado esperado:** Se descarga, sale en Biblioteca › Descargas y se lee sin conexión. El progreso se guarda.
- **Es un fallo si:** falla la descarga sin motivo; o no se abre sin conexión.
- **Tiempo y condiciones:** 5 min. Con Wi-Fi para descargar.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### C3. Sincronización normal con MyAnimeList — *Sin cambios*

- **Dónde:** Leer un capítulo de una obra vinculada; después, Ajustes › MyAnimeList.
- **Pasos:** Lee un capítulo y espera un minuto, o pulsa «Sincronizar ahora». Mira la obra en la web de MyAnimeList.
- **Resultado esperado:** El capítulo leído llega a MyAnimeList como siempre. Tu nota de allí no cambia.
- **Es un fallo si:** no se envía el progreso; o cambia tu nota de MyAnimeList.
- **Tiempo y condiciones:** 3 min. Envía el progreso como en versiones anteriores, que es lo que ya tenías
  autorizado.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### C4. Marcadores, notas, calendario y avisos — *Sin cambios*

- **Dónde:** Ficha › marcadores y notas; Calendario.
- **Pasos:** Abre un marcador que ya tenías. Mira el Calendario.
- **Resultado esperado:** El marcador lleva a su página. El Calendario muestra las mismas obras que antes.
- **Es un fallo si:** falta algún marcador o nota; o cambia el Calendario.
- **Tiempo y condiciones:** 3 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### C5. Explorar y +18 — *Sin cambios*

- **Dónde:** Explorar.
- **Pasos:** Busca una obra con el filtro +18 como lo tengas.
- **Resultado esperado:** Igual que antes. Ese filtro no oculta obras de tu Biblioteca.
- **Es un fallo si:** cambia el filtro; o desaparecen obras de tu Biblioteca.
- **Tiempo y condiciones:** 2 min.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

---

## D. Uso prolongado (abiertos desde M2)

Estos fallos solo se ven con días de uso. Siguen **abiertos**: no se dan por resueltos porque no hayan vuelto a
salir. Anota cualquier caso con la fecha, la obra y el capítulo, y, si es en el lector, el *Diagnóstico*
copiado.

#### D1. Páginas negras — *Abierta*

- **Dónde:** Lector, sobre todo en vertical con tiras largas.
- **Qué mirar:** Una página que se queda en negro y no aparece aunque esperes o vuelvas a ella.
- **Resultado esperado:** Ninguna página se queda en negro. Si una tarda, aparece sola en un instante.
- **Es un fallo si:** una página se queda en negro más de unos segundos, o al volver a ella.
- **Tiempo y condiciones:** Durante una o dos semanas de uso normal, con Wi-Fi y con datos.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D2. Tirones en sesiones largas — *Abierta*

- **Dónde:** Lector vertical, sesiones de más de 30 min.
- **Qué mirar:** Saltos o paradas al desplazar. *Diagnóstico* muestra la fluidez y la memoria.
- **Resultado esperado:** Desplazamiento suave también al final de una sesión larga.
- **Es un fallo si:** aparecen tirones repetidos, o la app se vuelve lenta con el tiempo.
- **Tiempo y condiciones:** Varias sesiones largas.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D3. Capítulos que no quedan como leídos — *Abierta*

- **Dónde:** Ficha, después de leer.
- **Qué mirar:** Capítulos terminados que la ficha no marca como leídos.
- **Resultado esperado:** Todo capítulo terminado (según tu criterio de Ajustes › Lector) queda como leído.
- **Es un fallo si:** falta alguno.
- **Tiempo y condiciones:** Uso normal durante días.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D4. Precarga del capítulo siguiente — *Abierta*

- **Dónde:** Lector, al pasar al siguiente capítulo.
- **Qué mirar:** Si el siguiente se abre al momento o tiene que cargar desde cero.
- **Resultado esperado:** Con la precarga activa (y Wi-Fi si está en «solo Wi-Fi»), las primeras páginas del
  siguiente ya están.
- **Es un fallo si:** siempre carga desde cero con la precarga activa.
- **Tiempo y condiciones:** Con Wi-Fi y con datos.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D5. Descargas automáticas de capítulos nuevos — *Abierta*

- **Dónde:** Una obra con descarga automática, cuando salga un capítulo nuevo.
- **Qué mirar:** Si el capítulo nuevo se descarga solo.
- **Resultado esperado:** Se descarga solo (según la conexión elegida) y avisa.
- **Es un fallo si:** no se descarga, o se descarga dos veces.
- **Tiempo y condiciones:** Necesita una publicación real; puede tardar días.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D6. Memoria con capítulos largos que fallan — *Corregida en M3, por comprobar*

- **Dónde:** Descargas, con un capítulo largo que falle (por ejemplo, de una fuente que corta imágenes).
- **Qué mirar:** Si Shiori va más lenta o se cierra mientras falla la descarga.
- **Resultado esperado:** Ni se cierra ni se vuelve lenta. El capítulo queda «con error» con su motivo.
- **Es un fallo si:** se cierra o se queda muy lenta.
- **Tiempo y condiciones:** Cuando ocurra. La mejora de memoria se midió en el ordenador, no en el teléfono.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**

#### D7. Biblioteca con muchas obras — *Modificada, por comprobar*

- **Dónde:** Biblioteca, con toda tu lista.
- **Qué mirar:** Al abrir la Biblioteca, buscar, filtrar y ordenar: si hay esperas o tirones.
- **Resultado esperado:** Responde al momento. Al volver de una ficha, la lista sigue en la misma posición.
- **Es un fallo si:** hay esperas visibles al buscar o al filtrar; o al volver de una ficha la lista vuelve arriba.
- **Tiempo y condiciones:** Uso normal. Las mediciones son del ordenador, no del teléfono.
- **Resultado:** ☐ Correcto · ☐ Error · ☐ Pendiente
- **Observaciones:**
