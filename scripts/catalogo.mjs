// Revisa mee/catalogo.json antes de publicarlo: node scripts/catalogo.mjs [referencia de git, por defecto origin/main]
// Sale con error si algo rompería la colección de alguien: claves repetidas, archivos que faltan, colores que no se leen
// o cosas ya publicadas que se quitaron o cambiaron de clave.
import { readFileSync, existsSync, statSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const bad = [];
const err = (id, t) => bad.push(`${id}: ${t}`);
const cat = JSON.parse(readFileSync(join(root, "mee/catalogo.json"), "utf8"));
const app = readFileSync(join(root, "index.html"), "utf8");
if (cat.v !== 1 || !Array.isArray(cat.lotes)) throw new Error("El catálogo debe ser {v:1, lotes:[…]}");

// lo que ya trae la app: claves de la colección y nombres de logros
const base = new Set([...app.matchAll(/\["([a-z]{2}:[a-z0-9-]+)","[a-z]{2}",\d,/g)].map(m => m[1]));
const KINDS = /^(ph|pe|fr|ti|th|bg|bt|cd|an|ck|pk):[a-z0-9-]+$/;
const SOUNDS = ["coin", "check", "trash", "pencil", "toggle", "win"];

const lum = h => { const [r, g, b] = [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16) / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4); return .2126 * r + .7152 * g + .0722 * b; };
const con = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + .05) / (y + .05); };
const file = (id, p, max) => { const f = join(root, "mee", p); if (!existsSync(f)) err(id, "falta el archivo mee/" + p); else if (statSync(f).size > max * 1024) err(id, `mee/${p} pesa más de ${max} KB`); };
const svgOk = (id, s) => { if (typeof s !== "string" || !s.includes("<")) err(id, "le falta su dibujo (svg)"); else if (/<script|\son\w+=|javascript:|https?:\/\/(?!www\.w3\.org)/i.test(s)) err(id, "el dibujo trae código o enlaces de afuera"); else if (s.length > 40000) err(id, "el dibujo es demasiado grande"); };

const seen = new Set(), lots = new Set();
for (const l of cat.lotes) {
  if (!/^\d{4}-\d{2}-\d{2}(-[a-z0-9]+)?$/.test(l.id || "") || !l.n) err(l.id || "lote", "el lote necesita id con fecha y nombre (n)");
  if (lots.has(l.id)) err(l.id, "lote repetido"); lots.add(l.id);
  for (const x of l.cosas || []) {
    const id = x.id || "(sin id)";
    if (!KINDS.test(id)) { err(id, "clave no válida"); continue; }
    if (seen.has(id)) err(id, "repetida en el catálogo"); if (base.has(id)) err(id, "ya existe en la app"); seen.add(id);
    if (!x.n || x.n.length > 32) err(id, "nombre vacío o de más de 32 letras");
    if (/\p{Extended_Pictographic}/u.test(x.n)) err(id, "sin emojis en el nombre");
    if (!Number.isInteger(x.r) || x.r < 0 || x.r > 5) err(id, "rareza (r) de 0 a 5");
    if (!/^(S|L\d+|B:.+)$/.test(x.how || "")) err(id, "how debe ser S, L<nivel> o B:<logro>");
    if (/^B:/.test(x.how) && !app.includes(`["${x.how.slice(2)}",`)) err(id, "ese logro no existe en la app");
    const t = id.slice(0, 2), k = id.slice(3);
    if (t === "ph" || t === "pe") file(id, `a/${k}.webp`, 60);
    if (t === "bg" && k.startsWith("f-")) { file(id, `b/${k.slice(2)}.webp`, 220); file(id, `a/${x.mini || k.slice(2)}.webp`, 60); }
    else if (t === "bg" || t === "fr" || t === "ck") svgOk(id, x.svg);
    if (t === "pk") for (const s of SOUNDS) file(id, `s/${k}-${s}.mp3`, 80);
    if (/^(bt|cd|an)$/.test(t)) {
      const at = `[data-${t}=${k}]`, css = x.css || "";
      if (!css.includes(at)) err(id, `su css debe usar ${at}`);
      if (!css.includes(`[data-${t}p=${k}]`)) err(id, `falta la muestra [data-${t}p=${k}]`);
      if (/@import|https?:|expression\(|<\//i.test(css)) err(id, "el css no puede traer nada de afuera");
      if ((css.match(/{/g) || []).length !== (css.match(/}/g) || []).length) err(id, "css con llaves sin cerrar");
    }
    if (t === "th") {
      const c = x.color || [];
      if (c.length !== 6 || c.some(h => !/^#[0-9a-f]{6}$/i.test(h))) { err(id, "color: 6 tonos #rrggbb (fondo, tarjeta y acento en claro; los mismos en oscuro)"); continue; }
      for (const [m, bg, sf, ac] of [["claro", ...c.slice(0, 3)], ["oscuro", ...c.slice(3)]]) {
        if (con(ac, sf) < 4.5) err(id, `el acento no se lee sobre la tarjeta en ${m} (${con(ac, sf).toFixed(1)}, mínimo 4.5)`);
        if (con(ac, bg) < 4) err(id, `el acento no se lee sobre el fondo en ${m} (${con(ac, bg).toFixed(1)})`);
      }
    }
  }
}
// lo ya publicado no se quita, no cambia de lugar ni de forma de conseguirse
const ref = process.argv[2] || "origin/main";
let prev = null;
try { prev = JSON.parse(execFileSync("git", ["show", ref + ":mee/catalogo.json"], { cwd: root, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] })); } catch { }
if (prev) prev.lotes.forEach((l, i) => {
  const n = cat.lotes[i];
  if (!n || n.id !== l.id) return err(l.id, "los lotes publicados no se quitan ni se reordenan: agrega el nuevo al final");
  for (const x of l.cosas) { const y = n.cosas.find(q => q.id === x.id); if (!y) err(x.id, "ya estaba publicada y se quitó"); else if (y.how !== x.how || y.r !== x.r) err(x.id, "ya estaba publicada: no cambies how ni r"); }
});
if (bad.length) { console.error(bad.length + " problemas:\n- " + bad.join("\n- ")); process.exit(1); }
console.log(`Catálogo correcto: ${cat.lotes.length} lote(s), ${seen.size} cosas.`);
