#!/usr/bin/env node
/* Herramienta para asistentes (Claude, Duet…): leer y agregar/editar en Mi Tablero en tiempo real.
   Usa la "llave" que se genera en la app (Ajustes › Perfil › Asistentes › Llave). Nunca borra nada.

   La llave se busca en: variable TABLERO_LLAVE, archivo de TABLERO_LLAVE_FILE,
   /mnt/project-files/agente/llave.txt o ~/.tablero-llave.
   Quién firma los cambios: --como claude|duet (o variable TABLERO_AGENTE; por defecto "claude").

   Uso:  node scripts/tablero.mjs <comando> [...]
     resumen                                   lo de hoy: vencidas, para hoy, pasos, hábitos, diario, dinero
     listar <tareas|proyectos|habitos|pasos|diario|dinero|ideas|frases> [--todo]
     ver <coleccion> <id>                      un documento completo (JSON)
     tarea "título" [--proyecto NOMBRE] [--fecha AAAA-MM-DD|hoy|mañana] [--nota TXT] [--prioridad alta|media|baja] [--recordar AAAA-MM-DDTHH:MM]
     evento "título" --fecha AAAA-MM-DD [--recordar AAAA-MM-DDTHH:MM] [--nota TXT]
     completar <id|texto>      ·  descompletar <id|texto>  ·  reagendar <id|texto> <fecha>
     paso <proyecto> "texto" [--fecha F]       pone el siguiente paso de un proyecto
     completar-paso <proyecto> ["nota"]        registra el paso en curso como hecho
     habito <nombre> [bloques] [--fecha F]     marca un hábito (en los de tiempo, bloques de 15 min; 0 = desmarcar)
     diario "texto"                            agrega un párrafo a la nota de hoy
     dinero <+monto|-monto> "concepto" [--cat CATEGORIA] [--fecha F]
     idea "texto"  ·  frase "texto" [--autor A]
     proyecto "nombre" [--color #RRGGBB]
     editar <coleccion> <id> campo=valor [campo=valor…]   (valor en JSON si se puede: true, 3, "x", null)
*/
import fs from "node:fs";
import os from "node:os";

const argv = process.argv.slice(2);
const flags = {}, pos = [];
for (let i = 0; i < argv.length; i++) {
  const a = argv[i];
  if (a.startsWith("--")) { const k = a.slice(2); const v = argv[i + 1] && !argv[i + 1].startsWith("--") ? argv[++i] : true; flags[k] = v; }
  else pos.push(a);
}
const WHO = String(flags.como || process.env.TABLERO_AGENTE || "claude").toLowerCase();
const die = m => { console.error("✗ " + m); process.exit(1); };

function readKey() {
  let k = process.env.TABLERO_LLAVE || "";
  const files = [process.env.TABLERO_LLAVE_FILE, "/mnt/project-files/agente/llave.txt", os.homedir() + "/.tablero-llave"].filter(Boolean);
  for (const f of files) { if (k) break; try { k = fs.readFileSync(f, "utf8"); } catch (e) {} }
  k = (k || "").trim();
  if (!k.startsWith("TB1.")) die("No encontré la llave. Genérala en la app: Ajustes › Perfil › Asistentes › Llave.");
  try { return JSON.parse(Buffer.from(k.slice(4).replace(/-/g, "+").replace(/_/g, "/"), "base64").toString("utf8")); }
  catch (e) { die("La llave no es válida."); }
}
const K = readKey();
const FS = `https://firestore.googleapis.com/v1/projects/${K.p}/databases/(default)/documents`;
const BASE = `users/${K.u}`;
let TOKEN = "";
async function token() {
  if (TOKEN) return TOKEN;
  const r = await fetch(`https://securetoken.googleapis.com/v1/token?key=${K.k}`, {
    method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: K.r })
  });
  const j = await r.json();
  if (!r.ok) die("No pude entrar con la llave (" + (j.error && j.error.message || r.status) + "). Genera una nueva en la app.");
  TOKEN = j.id_token; return TOKEN;
}
// ---------- Firestore <-> JSON ----------
function toV(v) {
  if (v === null || v === undefined) return { nullValue: null };
  if (typeof v === "boolean") return { booleanValue: v };
  if (typeof v === "number") return Number.isInteger(v) ? { integerValue: String(v) } : { doubleValue: v };
  if (typeof v === "string") return { stringValue: v };
  if (Array.isArray(v)) return { arrayValue: { values: v.map(toV) } };
  return { mapValue: { fields: Object.fromEntries(Object.entries(v).filter(([, x]) => x !== undefined).map(([k, x]) => [k, toV(x)])) } };
}
function fromV(v) {
  if ("nullValue" in v) return null;
  if ("booleanValue" in v) return v.booleanValue;
  if ("integerValue" in v) return Number(v.integerValue);
  if ("doubleValue" in v) return v.doubleValue;
  if ("stringValue" in v) return v.stringValue;
  if ("timestampValue" in v) return v.timestampValue;
  if ("arrayValue" in v) return (v.arrayValue.values || []).map(fromV);
  if ("mapValue" in v) return Object.fromEntries(Object.entries(v.mapValue.fields || {}).map(([k, x]) => [k, fromV(x)]));
  return null;
}
async function api(path, opt = {}) {
  const r = await fetch(`${FS}/${path}`, { ...opt, headers: { authorization: "Bearer " + await token(), "content-type": "application/json", ...(opt.headers || {}) } });
  if (r.status === 404) return null;
  const j = await r.json();
  if (!r.ok) die("Firestore: " + (j.error && j.error.message || r.status));
  return j;
}
async function getDoc(path) { const j = await api(`${BASE}/${path}`); return j ? Object.fromEntries(Object.entries(j.fields || {}).map(([k, v]) => [k, fromV(v)])) : null; }
async function list(coll) {
  const out = {}; let pt = "";
  do {
    const j = await api(`${BASE}/${coll}?pageSize=300${pt ? "&pageToken=" + encodeURIComponent(pt) : ""}`);
    for (const d of (j && j.documents) || []) out[d.name.split("/").pop()] = Object.fromEntries(Object.entries(d.fields || {}).map(([k, v]) => [k, fromV(v)]));
    pt = j && j.nextPageToken;
  } while (pt);
  return out;
}
// ---------- permiso, firma y bitácora ----------
let PREFS = null;
async function prefs() { if (!PREFS) PREFS = (await getDoc("")) || {}; return PREFS; }
async function canWrite() { const p = await prefs(); if (p.agentsOn !== true) die("El acceso de asistentes está apagado en la app (Ajustes › Perfil › Asistentes)."); }
const LOG = [];
async function setDoc(coll, id, data, what) {
  await canWrite();
  const body = { ...data, by: WHO, byAt: Date.now() };
  delete body.id;
  await api(`${BASE}/${coll}/${encodeURIComponent(id)}`, { method: "PATCH", body: JSON.stringify({ fields: toV(body).mapValue.fields }) });
  LOG.push({ at: Date.now(), who: WHO, what });
  console.log("✓ " + what);
}
async function flushLog() {
  if (!LOG.length) return;
  const p = await prefs(); const log = (Array.isArray(p.agentLog) ? p.agentLog : []).concat(LOG).slice(-30);
  await api(`${BASE}?updateMask.fieldPaths=agentLog`, { method: "PATCH", body: JSON.stringify({ fields: { agentLog: toV(log) } }) });
}
// ---------- fechas (en la zona horaria del usuario) ----------
async function tz() { const p = await prefs(); return p.tz || "America/Mexico_City"; }
async function todayKey(off = 0) {
  const f = new Intl.DateTimeFormat("en-CA", { timeZone: await tz(), year: "numeric", month: "2-digit", day: "2-digit" });
  return f.format(new Date(Date.now() + off * 86400000));
}
async function dateArg(v) {
  if (!v || v === true) return null;
  const s = String(v).toLowerCase();
  if (s === "hoy") return todayKey(0);
  if (s === "mañana" || s === "manana") return todayKey(1);
  if (/^\+\d+$/.test(s)) return todayKey(Number(s.slice(1)));
  if (!/^\d{4}-\d{2}-\d{2}$/.test(s)) die("Fecha inválida: " + v + " (usa AAAA-MM-DD, hoy, mañana o +N)");
  return s;
}
async function dayKeyOf(ms) { return new Intl.DateTimeFormat("en-CA", { timeZone: await tz(), year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date(ms)); }
const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
const PRIO = { alta: 1, media: 2, baja: 3 };
const norm = s => String(s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").trim();
function findBy(map, q, field = "text", filter = () => true) {
  if (map[q] && filter(map[q])) return [q, map[q]];
  const n = norm(q), xs = Object.entries(map).filter(([, x]) => filter(x));
  const exact = xs.filter(([, x]) => norm(x[field]) === n); if (exact.length === 1) return exact[0];
  const part = xs.filter(([, x]) => norm(x[field]).includes(n));
  if (part.length === 1) return part[0];
  if (!part.length) die(`No encontré "${q}".`);
  die(`"${q}" coincide con varios:\n` + part.slice(0, 10).map(([id, x]) => `  ${id}  ${x[field]}`).join("\n"));
}
async function projectByName(q) { const ps = await list("projects"); return findBy(ps, q, "name", p => !p.archived); }

// ---------- comandos ----------
const cmd = norm(pos[0] || "ayuda");
const C = {
  async resumen() {
    const [tk, items, projects, habits, journal, money] = [await todayKey(), await list("items"), await list("projects"), await list("habits"), await list("journal"), await list("money")];
    const open = Object.entries(items).filter(([, i]) => i.kind === "task" && !i.done && (!i.project || (projects[i.project] && !projects[i.project].archived)));
    const pn = i => i.project ? " · " + projects[i.project].name : "";
    const late = open.filter(([, i]) => i.due && i.due < tk), now = open.filter(([, i]) => i.due === tk);
    console.log(`Hoy ${tk}`);
    console.log(`\nVencidas (${late.length}):`); late.forEach(([id, i]) => console.log(`  ${id}  ${i.text}${pn(i)} (venció ${i.due})`));
    console.log(`\nPara hoy (${now.length}):`); now.forEach(([id, i]) => console.log(`  ${id}  ${i.text}${pn(i)}`));
    const steps = Object.entries(projects).filter(([, p]) => !p.archived && p.next);
    console.log(`\nSiguientes pasos (${steps.length}):`); steps.forEach(([id, p]) => console.log(`  ${p.name}: ${p.next}${p.nextDue ? " (vence " + p.nextDue + ")" : ""}`));
    const hs = Object.values(habits).filter(h => !h.archived);
    console.log(`\nHábitos hoy:`); hs.forEach(h => { const v = h.days && h.days[tk]; console.log(`  ${v ? "✓" : "·"} ${h.name}${h.kind === "time" ? " — " + ((typeof v === "number" ? v : 0) * 15) + " min" : ""}`); });
    console.log(`\nDiario de hoy: ${journal[tk] ? "escrito" : "pendiente"}`);
    const mv = Object.values(money).filter(m => m.date === tk);
    console.log(`Dinero hoy: ${mv.length ? mv.map(m => (m.type === "in" ? "+" : "-") + m.amount + " " + (m.cat || "")).join(", ") : "sin movimientos"}`);
  },
  async listar() {
    const what = norm(pos[1]), all = !!flags.todo;
    const map = { tareas: "items", proyectos: "projects", habitos: "habits", pasos: "steps", diario: "journal", dinero: "money", ideas: "items", frases: "quotes" };
    const coll = map[what]; if (!coll) die("Qué listar: " + Object.keys(map).join(", "));
    const xs = await list(coll), projects = coll === "items" || coll === "steps" ? await list("projects") : {};
    for (const [id, x] of Object.entries(xs).sort((a, b) => String(a[1].due || a[1].date || a[0]).localeCompare(String(b[1].due || b[1].date || b[0])))) {
      if (what === "tareas") { if (x.kind !== "task" && x.kind !== "event") continue; if (x.done && !all) continue;
        console.log(`${id}  ${x.done ? "✓" : "·"} ${x.kind === "event" ? "📅 " : ""}${x.text}${x.project && projects[x.project] ? " · " + projects[x.project].name : ""}${x.due ? " · " + x.due : ""}`); }
      else if (what === "ideas") { if (x.kind === "idea") console.log(`${id}  ${x.text}`); }
      else if (what === "proyectos") { if (!x.archived || all) console.log(`${id}  ${x.name}${x.next ? " → " + x.next : ""}`); }
      else if (what === "habitos") console.log(`${id}  ${x.name} (${x.kind === "time" ? "por tiempo" : "palomita"})`);
      else if (what === "pasos") console.log(`${id}  ${x.cancelled ? "✗" : "✓"} ${x.text}${projects[x.project] ? " · " + projects[x.project].name : ""}`);
      else if (what === "diario") console.log(`${id}  ${String(x.text || "").slice(0, 100).replace(/\n/g, " ")}`);
      else if (what === "dinero") console.log(`${id}  ${x.date} ${x.type === "in" ? "+" : "-"}${x.amount} ${x.cat || ""} ${x.note || ""}`);
      else console.log(`${id}  ${x.text || x.name || ""}`);
    }
  },
  async ver() { const coll = pos[1], id = pos[2]; if (!coll || !id) die("ver <coleccion> <id>"); console.log(JSON.stringify(await getDoc(`${coll}/${id}`), null, 2)); },
  async tarea(kind = "task") {
    const text = pos[1]; if (!text) die(`${kind === "event" ? "evento" : "tarea"} "título"`);
    let project = ""; if (flags.proyecto && kind === "task") project = (await projectByName(flags.proyecto))[0];
    const due = await dateArg(flags.fecha); if (kind === "event" && !due) die("Un evento necesita --fecha");
    const remindAt = flags.recordar ? String(flags.recordar) : null;
    if (remindAt && !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(remindAt)) die("--recordar va como AAAA-MM-DDTHH:MM");
    const id = "i-" + uid();
    await setDoc("items", id, { project, kind, text, note: flags.nota ? String(flags.nota) : "", done: false, due, prio: PRIO[norm(flags.prioridad)] || 2, createdAt: Date.now(), remindAt },
      (kind === "event" ? "agregó el evento «" : "agregó la tarea «") + text + "»");
    if (project) await touch(project);
    console.log("  id: " + id);
  },
  async evento() { return C.tarea("event"); },
  async completar(v = true) {
    const items = await list("items"); const [id, it] = findBy(items, pos[1] || die("¿Cuál?"), "text", i => i.kind === "task");
    await setDoc("items", id, { ...it, done: v, doneAt: v ? Date.now() : null }, (v ? "completó «" : "desmarcó «") + it.text + "»");
    if (it.project) await touch(it.project);
  },
  async descompletar() { return C.completar(false); },
  async reagendar() {
    const items = await list("items"); const [id, it] = findBy(items, pos[1] || die("¿Cuál?"), "text", i => i.kind === "task" || i.kind === "event");
    const due = await dateArg(pos[2] || flags.fecha); if (!due) die("¿A qué fecha?");
    await setDoc("items", id, { ...it, due }, "reagendó «" + it.text + "» al " + due);
  },
  async paso() {
    const [pid, p] = await projectByName(pos[1] || die("paso <proyecto> \"texto\"")); const text = pos[2] || die("Falta el texto del paso");
    if (p.next) die(`${p.name} ya tiene un paso en curso: «${p.next}». Complétalo primero (completar-paso).`);
    await setDoc("projects", pid, { ...p, next: text, nextAt: Date.now(), nextAtt: [], nextDue: await dateArg(flags.fecha), updatedAt: Date.now() }, "puso el siguiente paso de " + p.name + ": «" + text + "»");
  },
  async "completar-paso"() {
    const [pid, p] = await projectByName(pos[1] || die("completar-paso <proyecto>")); if (!p.next) die(p.name + " no tiene paso en curso.");
    await setDoc("steps", "s-" + uid(), { project: pid, text: p.next.slice(0, 500), note: pos[2] || "", at: Date.now(), startedAt: p.nextAt || null, att: p.nextAtt || [], due: p.nextDue || null }, "completó el paso «" + p.next + "» de " + p.name);
    await setDoc("projects", pid, { ...p, next: "", nextAt: null, nextAtt: [], nextDue: null, updatedAt: Date.now() }, "dejó " + p.name + " listo para el siguiente paso");
  },
  async habito() {
    const hs = await list("habits"); const [id, h] = findBy(hs, pos[1] || die("habito <nombre> [bloques]"), "name", x => !x.archived);
    const k = (await dateArg(flags.fecha)) || await todayKey(); const n = pos[2] !== undefined ? Number(pos[2]) : 1;
    if (!(n >= 0)) die("Bloques inválidos");
    const days = { ...(h.days || {}) }, skip = { ...(h.skip || {}) };
    if (n > 0) { days[k] = h.kind === "time" ? n : 1; delete skip[k]; } else delete days[k];
    await setDoc("habits", id, { ...h, days, skip }, n > 0 ? `marcó ${h.name}${h.kind === "time" ? " (" + n * 15 + " min)" : ""} el ${k}` : `desmarcó ${h.name} el ${k}`);
  },
  async diario() {
    const text = pos[1] || die("diario \"texto\""); const k = await todayKey(); const cur = await getDoc("journal/" + k);
    const parts = (cur && Array.isArray(cur.parts) ? cur.parts : (cur && cur.text ? [{ at: cur.createdAt || Date.now(), text: cur.text, att: [] }] : [])).concat([{ at: Date.now(), text, att: [] }]);
    await setDoc("journal", k, { ...(cur || { createdAt: Date.now(), score: null, week: null }), parts, text: parts.map(p => p.text).filter(Boolean).join("\n\n"), att: [], updatedAt: Date.now() }, "escribió en tu diario de hoy");
  },
  async dinero() {
    const raw = pos[1] || die("dinero <+monto|-monto> \"concepto\""); const amount = Math.abs(Number(String(raw).replace(/[$,]/g, "")));
    if (!(amount > 0)) die("Monto inválido"); const type = String(raw).trim().startsWith("+") ? "in" : "out";
    await setDoc("money", "g-" + uid(), { type, amount, cat: flags.cat ? String(flags.cat) : "Otros", note: pos[2] || "", date: (await dateArg(flags.fecha)) || await todayKey(), createdAt: Date.now() },
      (type === "in" ? "registró un ingreso de $" : "registró un gasto de $") + amount + (pos[2] ? " (" + pos[2] + ")" : ""));
  },
  async idea() { const text = pos[1] || die("idea \"texto\""); await setDoc("items", "i-" + uid(), { kind: "idea", done: false, createdAt: Date.now(), text, project: "", att: [] }, "anotó la idea «" + text + "»"); },
  async frase() { const text = pos[1] || die("frase \"texto\""); await setDoc("quotes", "q-" + uid(), { text, author: flags.autor ? String(flags.autor) : "", createdAt: Date.now(), updatedAt: Date.now() }, "agregó una frase"); },
  async proyecto() {
    const name = pos[1] || die("proyecto \"nombre\""); const ps = await list("projects");
    await setDoc("projects", "p-" + uid(), { name, icon: "folder", color: /^#[0-9a-f]{6}$/i.test(flags.color || "") ? flags.color : "#2f7fd1", order: Object.keys(ps).length + 1, next: "", updatedAt: Date.now() }, "creó el proyecto " + name);
  },
  async editar() {
    const coll = pos[1], id = pos[2]; if (!coll || !id || pos.length < 4) die("editar <coleccion> <id> campo=valor …");
    const cur = await getDoc(`${coll}/${id}`); if (!cur) die("No existe " + coll + "/" + id);
    const patch = {}; for (const kv of pos.slice(3)) { const i = kv.indexOf("="); if (i < 1) die("Usa campo=valor"); const k = kv.slice(0, i), v = kv.slice(i + 1); try { patch[k] = JSON.parse(v); } catch (e) { patch[k] = v; } }
    await setDoc(coll, id, { ...cur, ...patch }, "editó " + (cur.text || cur.name || id) + " (" + Object.keys(patch).join(", ") + ")");
  },
  async ayuda() { console.log(fs.readFileSync(new URL(import.meta.url), "utf8").split("*/")[0].replace(/^#!.*\n\/\*/, "")); }
};
async function touch(pid) { const p = await getDoc("projects/" + pid); if (p) await api(`${BASE}/projects/${pid}?updateMask.fieldPaths=updatedAt`, { method: "PATCH", body: JSON.stringify({ fields: { updatedAt: toV(Date.now()) } }) }); }

const fn = C[cmd] || C[pos[0]];
if (!fn) die("Comando desconocido: " + pos[0] + ". Usa: node scripts/tablero.mjs ayuda");
await fn();
await flushLog();
