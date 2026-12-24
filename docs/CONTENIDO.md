# Agregar contenido a la colección sin actualizar la app

La colección tiene dos partes: lo que viene en `index.html` y los lotes de `mee/catalogo.json`. La app revisa ese archivo al abrir y suma lo nuevo sola: sin APK nueva y sin recargar. Al publicar solo archivos de `mee/` no se arma ninguna APK.

## Reglas
- Nada de suerte: cada cosa se consigue en la tienda (`"S"`), al llegar a un nivel (`"L30"`) o con un logro que ya existe (`"B:Nombre"`).
- Un lote nuevo va **al final** de `lotes`. Lo publicado no se quita, no se reordena y no cambia de clave.
- Sin emojis. Mejor fotos reales, texturas y dibujos con formas de la naturaleza.
- Solo material de uso libre (CC0, Unsplash). Se anota en `mee/CREDITOS.md`.
- Los paquetes de sonido se agregan solo por este archivo, nunca en medio de la lista `PACKS`.
- Un archivo de `mee/` nunca cambia de contenido con el mismo nombre: los aparatos guardan la copia. Si cambia, ponle otro nombre.

## Forma
```json
{ "id": "2026-12-24", "n": "Invierno", "cosas": [ { "id": "th:nevada", "n": "Nevada", "r": 1, "how": "S", "color": ["…"] } ] }
```
`r` es la rareza, de 0 a 5. En la tienda cuestan 40, 80, 160, 320, 700 y 1500 monedas.

| Clave | Qué es | Qué lleva |
|---|---|---|
| `ph:` `pe:` | foto o personaje | archivo `mee/a/<clave>.webp`, 256×256 |
| `fr:` | marco | `svg`: contenido de un viewBox 100×100, dejando libre el centro (radio 35) |
| `ti:` | título | solo el nombre |
| `th:` | colores de la app | `color`: fondo, tarjeta y acento en claro, y los mismos en oscuro |
| `bg:f-` | fondo de foto | `mee/b/<clave sin f->.webp` y su miniatura en `mee/a/` (o `mini` con el nombre de otra) |
| `bg:` | fondo dibujado | `svg` completo en negro, `mide` (ancho en px si se repite, 0 si cubre todo), `pos:"abajo"` opcional |
| `bt:` `cd:` `an:` | botones, tarjetas, transición | `css` con `[data-bt=clave],[data-btp=clave]{…}` (igual con `cd` y `an`) |
| `ck:` | efecto al completar | `svg` de un viewBox 10×10 y `color` (lista) |
| `pk:` | paquete de sonidos | `mee/s/<clave>-` + `coin check trash pencil toggle win` + `.mp3` |

## Antes de publicar
`node scripts/catalogo.mjs` revisa claves, archivos, contraste de los colores y que no se haya quitado nada. Además hay que ver cada cosa en pantalla, en claro y en oscuro.
