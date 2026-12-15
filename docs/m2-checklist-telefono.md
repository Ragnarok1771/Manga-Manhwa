# M2: lista de comprobación en el teléfono

Nada de M2 está comprobado todavía en un teléfono. Todo lo que sigue está probado automáticamente (ver
[m2-matriz-pruebas.md](m2-matriz-pruebas.md)), pero solo el teléfono dice si funciona de verdad. Marca cada
punto al comprobarlo. Si algo falla en el lector: menú → *Diagnóstico* → *Copiar*, y pégalo en el informe.

Antes de empezar:

- [ ] Actualizar **encima** de la versión instalada (no desinstalar): la base de datos pasa de v21 a v23
      sola, sin perder nada. Comprobar después que la Biblioteca, el progreso y las descargas siguen igual.
- [ ] Hacer una copia de seguridad manual antes de probar (Ajustes → Copias de seguridad).

## 1. Lector: modos y controles

- [ ] Abrir **Mieruko-chan** desde la extensión con «Automático»: se abre en páginas de derecha a
      izquierda, y el menú de modo dice por qué («porque la obra es un manga»).
- [ ] Un manhwa con «Automático»: vertical, con su motivo.
- [ ] Páginas de derecha a izquierda: un toque a la izquierda avanza, a la derecha retrocede; deslizar
      también. De izquierda a derecha, al revés.
- [ ] Ningún toque ni deslizamiento en el borde cambia de capítulo: se llega a la tarjeta de fin.
- [ ] Cambiar el modo para una obra y comprobar que otra obra conserva el suyo.

## 2. Doble página, ajuste y orientación

- [ ] Doble página «en horizontal»: con el móvil en horizontal, dos páginas; la portada y las páginas
      anchas, solas; en manga, la primera del par a la derecha.
- [ ] Girar el móvil en mitad de un capítulo: se sigue en la misma página, sin saltar.
- [ ] Los cuatro ajustes de página (pantalla, ancho, alto, tamaño original) no deforman la página.
- [ ] Orientación «Horizontal» para una obra: al salir del lector vuelve la de antes; el bloqueo de
      rotación del sistema no cambia.

## 3. Zoom vertical (aceptado provisionalmente hasta 3×)

- [ ] **Nitidez de textos pequeños**: ampliar un bocadillo pequeño en una tira larga. ¿Se lee bien? Anotar
      si alguna página (sobre todo las más anchas que la pantalla) se ve borrosa al ampliar.
- [ ] **Desplazamiento de imágenes ampliadas**: con zoom, un dedo mueve la vista en todas direcciones, sin
      saltos ni temblores.
- [ ] **Continuidad del desplazamiento vertical**: ampliada, al llegar arriba o abajo de la vista se sigue
      avanzando por el capítulo con suavidad (también con un gesto rápido).
- [ ] **Ausencia de páginas negras**: ampliar, moverse y volver a la vista normal varias veces; ninguna
      página queda en negro.
- [ ] **Conservación del progreso**: leer con zoom, salir y volver: se vuelve a la misma página.
- [ ] **Consumo de memoria**: leer un capítulo largo ampliando a menudo; la app no se cierra ni se vuelve
      lenta (Diagnóstico muestra la memoria usada).
- [ ] **Zoom y finalización automática**: ampliar la parte de arriba de la última página y llegar al
      borde de la imagen ampliada **no** marca el capítulo como leído; ver el borde inferior de la última
      página, sí (con el criterio «Automático»).
- [ ] «Quitar zoom (2,0×)» vuelve a la vista normal; al cambiar de capítulo vuelve sola.
- [ ] Sin zoom, desplazar y tocar funcionan exactamente como antes.

## 4. Brillo y pantalla completa

- [ ] Brillo propio: cambia solo en el lector, con vista previa; al salir vuelve el del sistema; el
      ajuste de brillo del móvil no cambia (Android 16).
- [ ] Pantalla completa «Siempre ocultas»: las barras no aparecen al tocar; deslizar desde el borde las
      muestra; atrás y el gesto de volver funcionan; al salir del lector vuelven las barras.
- [ ] La pantalla no se apaga sola mientras se lee.

## 5. Final de capítulo

- [ ] Vertical: tras la última imagen, la tarjeta «Fin del capítulo» sin tapar la última página, con
      «Leído» si se leyó hasta ahí, el siguiente capítulo y si está descargado o precargado.
- [ ] Páginas: la tarjeta va en una página propia; un toque hacia atrás vuelve a la última página.
- [ ] En el último capítulo: «Estás al día…» (o «La obra está finalizada…» si la fuente lo dice).
- [ ] «Marcar como leído» en la tarjeta (tras un salto al final) lo marca; no se marca solo.

## 6. Marcadores y notas

- [ ] El icono del marcador guarda la página; tocarlo otra vez la desmarca.
- [ ] En una tira larga, el marcador vuelve a la misma altura dentro de la página.
- [ ] Nota en un marcador y nota del capítulo; editarlas y borrarlas (con confirmación).
- [ ] En la ficha, «Marcadores y notas» lista todo y abre cada uno en su sitio.
- [ ] Nada de lo anterior marca capítulos como leídos ni cambia el progreso.

## 7. Ajustes en tres niveles y copias

- [ ] «Solo ahora» no se guarda al salir; «Esta obra» solo afecta a esa obra; «General» a todas.
- [ ] Ajustes → Lector → «Doble página, ajuste…» abre los generales.
- [ ] Copia de seguridad completa y restaurarla (si es posible en otro móvil): vuelven los ajustes del
      lector, los marcadores y las notas, sin duplicados; la caché del lector no viaja.

## 8. Descargas con error (cierre funcional de M1.2 y complemento)

- [ ] Un capítulo con imágenes que no existen (como el 191 de Monte Hua) queda «con error», con el motivo
      y las páginas, nunca como descargado; el aviso lleva al capítulo.
- [ ] «Reintentar» uno o todos los fallidos; lo ya bajado se reutiliza.
- [ ] Un fallido de una obra con descarga automática se reintenta solo, espaciado, y para tras el límite.
- [ ] El desglose al reactivar la descarga automática muestra los fallidos aparte.
- [ ] Un capítulo descargado abre sin conexión y todas sus páginas se ven.

## 9. Regresiones que siguen abiertas

No se dan por resueltas solo porque no aparezcan. Anotar cada una como «vista» o «no vista en N días de
uso normal»:

- [ ] **Páginas negras** al volver a páginas ya vistas o tras pasar un rato en segundo plano.
- [ ] **Tirones en sesiones largas** (por ejemplo, 50 capítulos seguidos de un manhwa).
- [ ] **Capítulos que no quedan como leídos** al terminarlos leyendo.
- [ ] **Rendimiento real de la precarga**: con Wi-Fi, el capítulo siguiente abre al momento; la tarjeta
      de fin dice «Precargado».
- [ ] **Descargas automáticas de publicaciones futuras**: un capítulo nuevo de una obra con descarga
      automática se baja solo cuando sale.
