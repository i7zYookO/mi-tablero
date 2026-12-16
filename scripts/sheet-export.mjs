// Copia tus datos de Mi Tablero a una hoja de Google y aplica los cambios que un asistente
// (Claude, Duet…) escriba en la pestaña "Cambios". Lo corre GitHub Actions (.github/workflows/sheet.yml).
// Reglas: NUNCA borra nada de tu tablero (solo agrega o edita) y solo escribe si en la app está prendido
// Ajustes › Perfil › Asistentes. La hoja: reescribe sus propias pestañas; de "Cambios" solo llena Estado y Resultado.
// El repo es público y sus logs también: nunca imprimir tus datos, solo conteos.
import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { JWT } from "google-auth-library";

const sa = JSON.parse(process.env.FIREBASE_SA || "{}");
if (!sa.project_id) { console.log("Falta el secreto FIREBASE_SA"); process.exit(0); }
const SHEET = (process.env.SHEET_ID || "").trim();
const FORCE = process.env.GITHUB_EVENT_NAME && process.env.GITHUB_EVENT_NAME !== "schedule";
const COPY_EVERY = 55 * 60e3;   // copia completa ~cada hora (cuida la cuota gratis de lecturas de Firestore)
initializeApp({ credential: cert(sa) });
const db = getFirestore();
db.settings({ ignoreUndefinedProperties: true });
const auth = new JWT({ email: sa.client_email, key: sa.private_key, scopes: ["https://www.googleapis.com/auth/spreadsheets"] });

async function api(path, method = "GET", body) {
  const { token } = await auth.getAccessToken();
  const r = await fetch("https://sheets.googleapis.com/v4/spreadsheets/" + SHEET + path, {
    method, headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" }, body: body && JSON.stringify(body) });
  if (!r.ok) {
    const t = await r.text();
    if (r.status === 403 && /SERVICE_DISABLED|has not been used|is disabled/i.test(t)) console.log("Falta activar Google Sheets API en el proyecto", sa.project_id);
    else if (r.status === 403 || r.status === 404) console.log("La hoja no está compartida como Editor con:", sa.client_email);
    throw new Error("Sheets " + r.status);
  }
  return r.json();
}

// ---------- fechas en tu zona ----------
const DOWN = ["domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado"];
function parts(tz, d = new Date()) {
  const p = Object.fromEntries(new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23", weekday: "short" })
    .formatToParts(d).map(x => [x.type, x.value]));
  return { key: `${p.year}-${p.month}-${p.day}`, hm: `${p.hour}:${p.minute}`, wd: ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"].indexOf(p.weekday) };
}
const dayOf = (ms, tz) => ms ? parts(tz, new Date(ms)).key : "";
const stamp = (ms, tz) => { if (!ms) return ""; const p = parts(tz, new Date(ms)); return p.key + " " + p.hm; };
const addDays = (k, n) => new Date(Date.parse(k + "T12:00:00Z") + n * 864e5).toISOString().slice(0, 10);
const cell = v => v == null ? "" : typeof v === "number" ? v : String(v).slice(0, 45000);
const yes = b => b ? "sí" : "";

// ---------- hábitos (misma lógica que la app y reminders.mjs) ----------
const scheduled = (h, wd) => { const w = Array.isArray(h.dow) && h.dow.length ? h.dow : null; return !w || w.includes((wd + 6) % 7); };
function weekDone(h, today, wd) { let n = 0; for (let i = 0; i <= (wd + 6) % 7; i++) if (h.days && h.days[addDays(today, -i)]) n++; return n; }
function needsToday(h, today, wd) {
  if (h.archived || !scheduled(h, wd) || (h.days && h.days[today]) || (h.skip && h.skip[today])) return false;
  if (Array.isArray(h.dow) && h.dow.length) return true;
  return weekDone(h, today, wd) < Math.min(7, Math.max(1, Number(h.target) || 7));
}
const DOWL = ["L", "M", "X", "J", "V", "S", "D"];

const COLLS = ["projects", "items", "habits", "steps", "journal", "money", "quotes"];
async function readAll(ref) {
  const snaps = await Promise.all(COLLS.map(n => ref.collection(n).get()));
  return Object.fromEntries(COLLS.map((n, i) => [n, snaps[i].docs.map(d => ({ id: d.id, ...d.data() }))]));
}

// ---------- pestañas de la copia ----------
function buildTabs(D, tz) {
  const now = parts(tz), today = now.key;
  const pname = Object.fromEntries(D.projects.map(p => [p.id, p.name || "(sin nombre)"]));
  const proj = id => id ? (pname[id] || "(proyecto borrado)") : "Personal";
  const tasks = D.items.filter(i => i.kind === "task" || i.kind === "event");
  const openT = tasks.filter(t => !t.done).sort((a, b) => (a.due || "9999").localeCompare(b.due || "9999"));
  const doneT = tasks.filter(t => t.done).sort((a, b) => (b.doneAt || b.updatedAt || 0) - (a.doneAt || a.updatedAt || 0));
  const tState = t => t.done ? "hecha" : t.due && t.due < today ? "VENCIDA" : t.due === today ? "vence hoy" : "pendiente";
  const tabTareas = [["Estado", "Tipo", "Área", "Tarea", "Nota", "Vence", "Recordatorio", "Creada", "id"],
    ...[...openT, ...doneT].map(t => [tState(t), t.kind === "event" ? "evento" : "tarea", proj(t.project), t.text, t.note, t.due, (t.remindAt || "").replace("T", " "), dayOf(t.createdAt, tz), t.id])];

  const projs = D.projects.slice().sort((a, b) => (a.archived ? 1 : 0) - (b.archived ? 1 : 0) || (a.nextDue || "9999").localeCompare(b.nextDue || "9999"));
  const tabProy = [["Proyecto", "Siguiente paso", "Vence", "Paso empezado", "Pasos hechos", "Archivado"],
    ...projs.map(p => [p.name, p.next, p.nextDue, stamp(p.nextAt, tz), D.steps.filter(s => s.project === p.id && !s.cancelled).length, yes(p.archived)])];

  const tabPasos = [["Fecha", "Proyecto", "Paso", "Resultado", "Nota"],
    ...D.steps.slice().sort((a, b) => (b.at || 0) - (a.at || 0)).map(s => [stamp(s.at, tz), proj(s.project), s.text, s.cancelled ? "cancelado" : "hecho", s.note])];

  const last14 = Array.from({ length: 14 }, (_, i) => addDays(today, i - 13));
  const habits = D.habits.slice().sort((a, b) => (a.archived ? 1 : 0) - (b.archived ? 1 : 0) || (a.order ?? 0) - (b.order ?? 0));
  const hToday = h => h.days && h.days[today] ? (h.kind === "time" ? `hecho (${h.days[today] * 15} min)` : "hecho") : h.skip && h.skip[today] ? "saltado hoy" : needsToday(h, today, now.wd) ? "PENDIENTE" : "no toca hoy";
  const tabHab = [["Hábito", "Hoy", "Esta semana", "Últimos 14 días (X hecho, - saltado, · no)", "Días", "Meta", "Recordatorio", "Archivado"],
    ...habits.map(h => [h.name, h.archived ? "" : hToday(h), weekDone(h, today, now.wd),
      last14.map(d => h.days && h.days[d] ? "X" : h.skip && h.skip[d] ? "-" : "·").join(""),
      Array.isArray(h.dow) && h.dow.length ? h.dow.map(i => DOWL[i]).join("") : `${Math.min(7, Math.max(1, Number(h.target) || 7))}/semana`,
      h.kind === "time" ? [h.goalDay && h.goalDay + " min/día", h.goalWeek && h.goalWeek + " min/semana"].filter(Boolean).join(", ") : "",
      h.remind, yes(h.archived)])];

  const ideas = D.items.filter(i => i.kind === "idea").sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
  const tabIdeas = [["Fecha", "Proyecto", "Idea", "id"], ...ideas.map(i => [stamp(i.createdAt, tz), i.project ? proj(i.project) : "", i.text, i.id])];

  const journal = D.journal.slice().sort((a, b) => b.id.localeCompare(a.id));
  const weekTxt = w => !w ? "" : Object.entries(w).map(([k, v]) => k + ": " + (Array.isArray(v) ? v.filter(Boolean).join(" / ") : v)).filter(s => !/: $/.test(s)).join("\n");
  const tabDiario = [["Fecha", "Puntaje", "Diario", "Review semanal"], ...journal.map(j => [j.id, j.score, j.text, weekTxt(j.week)])];

  const money = D.money.slice().sort((a, b) => (b.date || "").localeCompare(a.date || "") || (b.createdAt || 0) - (a.createdAt || 0));
  const tabDinero = [["Fecha", "Tipo", "Cantidad", "Categoría", "Nota"], ...money.map(m => [m.date, m.type === "in" ? "ingreso" : "gasto", Number(m.amount) || 0, m.cat, m.note])];

  const tabFrases = [["Frase", "Autor"], ...D.quotes.map(q => [q.text, q.author])];

  // resumen: lo que Claude revisa primero
  const pendH = D.habits.filter(h => needsToday(h, today, now.wd));
  const overdue = openT.filter(t => t.due && t.due < today), dueToday = openT.filter(t => t.due === today);
  const stepsToday = D.projects.filter(p => !p.archived && p.next && p.nextDue && p.nextDue <= today);
  const jToday = D.journal.find(j => j.id === today);
  const mToday = D.money.filter(m => m.date === today);
  const month = today.slice(0, 7), mMonth = D.money.filter(m => (m.date || "").startsWith(month));
  const sum = (a, t) => a.filter(m => m.type === t).reduce((s, m) => s + (Number(m.amount) || 0), 0);
  const list = a => a.length ? a.join("\n") : "nada";
  const tabResumen = [
    ["Mi Tablero · copia automática para Claude. No edites estas pestañas (se reescriben solas); para pedir cambios usa la pestaña Cambios.", ""],
    ["Actualizado", `${today} ${now.hm} (${DOWN[now.wd]}, hora de ${tz})`],
    ["", ""],
    ["Hábitos pendientes hoy", list(pendH.map(h => h.name))],
    ["Tareas vencidas", list(overdue.map(t => `${t.text} (${proj(t.project)}, vencía ${t.due})`))],
    ["Tareas que vencen hoy", list(dueToday.map(t => `${t.text} (${proj(t.project)})`))],
    ["Siguientes pasos de proyecto (para hoy o atrasados)", list(stepsToday.map(p => `${p.name}: ${p.next}${p.nextDue < today ? " (atrasado, " + p.nextDue + ")" : ""}`))],
    ["Siguientes pasos de todos los proyectos activos", list(D.projects.filter(p => !p.archived && p.next).map(p => `${p.name}: ${p.next}${p.nextDue ? " (vence " + p.nextDue + ")" : ""}`))],
    ["Recordatorios próximos", list(openT.filter(t => (t.remindAt || "") >= today).sort((a, b) => a.remindAt.localeCompare(b.remindAt)).slice(0, 15).map(t => `${t.remindAt.replace("T", " ")} · ${t.text}`))],
    ["Diario de hoy", jToday && jToday.text ? "escrito" : "NO escrito"],
    ["Dinero registrado hoy", mToday.length ? `${mToday.length} movimiento(s): gastos $${sum(mToday, "out")}, ingresos $${sum(mToday, "in")}` : "nada registrado"],
    ["Dinero del mes", `gastos $${sum(mMonth, "out")}, ingresos $${sum(mMonth, "in")}`],
    ["", ""],
    ["Totales", `${openT.length} tareas abiertas · ${D.projects.filter(p => !p.archived).length} proyectos activos · ${D.habits.filter(h => !h.archived).length} hábitos · ${ideas.length} ideas · ${journal.length} días de diario`],
  ];

  const TABS = [["Resumen", tabResumen], ["Tareas", tabTareas], ["Proyectos", tabProy], ["Pasos hechos", tabPasos], ["Hábitos", tabHab],
    ["Ideas", tabIdeas], ["Diario", tabDiario], ["Dinero", tabDinero], ["Frases", tabFrases]];
  return [...TABS, ["Ayuda cambios", AYUDA]];
}

// ---------- pestaña Cambios: lo que escribe el asistente ----------
const CAMBIOS_HEAD = ["Acción", "Texto", "Nuevo texto", "Proyecto", "Fecha", "Recordar", "Cantidad", "Nota", "Estado", "Resultado"];
const ACCIONES = ["tarea", "evento", "completar", "descompletar", "reagendar", "editar", "paso", "completar-paso", "habito", "diario", "dinero", "idea", "frase", "proyecto"];
const AYUDA = [
  ["Cómo pedir cambios a Mi Tablero (para asistentes)", "", ""],
  ["Escribe una fila nueva en la pestaña Cambios. Llena Acción y las columnas que diga abajo. Deja Estado y Resultado vacíos: el sistema los llena (✓ hecho o ✗ error). Se aplica en unos 10 minutos. Nunca se borra nada. Si la app tiene apagado Ajustes › Perfil › Asistentes, no se aplica.", "", ""],
  ["Fechas: AAAA-MM-DD, hoy, mañana o +N (días). Recordar: AAAA-MM-DD HH:MM. Para elegir una tarea, hábito o proyecto basta con su nombre (o una parte única) o su id.", "", ""],
  ["Acción", "Columnas que usa", "Ejemplo"],
  ["tarea", "Texto (obligatorio), Proyecto (vacío = personal), Fecha, Recordar, Nota, Cantidad = prioridad alta|media|baja", "tarea · Pagar la luz · Fecha: mañana"],
  ["evento", "Texto, Fecha (obligatoria), Recordar, Nota", "evento · Dentista · 2026-12-20 · Recordar 2026-12-20 09:00"],
  ["completar / descompletar", "Texto = cuál tarea", "completar · Pagar la luz"],
  ["reagendar", "Texto = cuál tarea o evento, Fecha = nueva fecha", "reagendar · Pagar la luz · +2"],
  ["editar", "Texto = cuál tarea, evento o idea. Solo cambia lo que llenes: Nuevo texto, Proyecto, Fecha, Recordar, Nota", "editar · Pagar la luz · Nuevo texto: Pagar luz y agua"],
  ["paso", "Proyecto, Texto = siguiente paso, Fecha (opcional). Solo si el proyecto no tiene paso en curso", "paso · Proyecto: Tesis · Escribir la intro"],
  ["completar-paso", "Proyecto, Nota = cómo salió (opcional)", "completar-paso · Proyecto: Tesis"],
  ["habito", "Texto = nombre del hábito, Cantidad = bloques de 15 min en hábitos de tiempo (vacío = 1, 0 = desmarcar), Fecha (vacío = hoy)", "habito · Leer · Cantidad: 2"],
  ["diario", "Texto = párrafo que se agrega a la nota de hoy", "diario · Hoy terminé el reporte"],
  ["dinero", "Cantidad = monto (+ ingreso, sin signo o - gasto), Texto = concepto, Nota = categoría, Fecha (vacío = hoy)", "dinero · Tacos · Cantidad: 120 · Nota: Comida"],
  ["idea", "Texto, Proyecto (opcional)", "idea · App para el gym"],
  ["frase", "Texto, Nota = autor", "frase · Hecho es mejor que perfecto"],
  ["proyecto", "Texto = nombre del proyecto nuevo", "proyecto · Tienda en línea"],
];

const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
const norm = s => String(s ?? "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").trim();
class Oops extends Error {}
const oops = m => { throw new Oops(m); };
function findBy(list, q, field, filter = () => true) {
  q = String(q || "").trim(); if (!q) oops("Falta decir cuál (columna Texto).");
  const xs = list.filter(filter), byId = xs.find(x => x.id === q); if (byId) return byId;
  const n = norm(q), exact = xs.filter(x => norm(x[field]) === n); if (exact.length === 1) return exact[0];
  const part = xs.filter(x => norm(x[field]).includes(n)); if (part.length === 1) return part[0];
  if (!part.length) oops(`No encontré «${q}».`);
  oops(`«${q}» coincide con varios: ` + part.slice(0, 5).map(x => `${x[field]} (${x.id})`).join(", "));
}

async function applyChanges(ref, prefs, D, rows, who) {
  const tz = prefs.tz || "America/Hermosillo", today = () => parts(tz).key;
  const date = v => {
    const s = norm(v); if (!s) return null;
    if (s === "hoy") return today(); if (s === "manana") return addDays(today(), 1);
    if (/^\+\d+$/.test(s)) return addDays(today(), Number(s.slice(1)));
    if (/^\d{4}-\d{2}-\d{2}$/.test(s)) return s;
    oops(`Fecha inválida «${v}» (usa AAAA-MM-DD, hoy, mañana o +N).`);
  };
  const remind = v => { const s = String(v || "").trim().replace(" ", "T"); if (!s) return null; if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(s)) oops("Recordar va como AAAA-MM-DD HH:MM."); return s; };
  const project = q => findBy(D.projects, q, "name", p => !p.archived);
  const log = [];
  async function put(coll, doc, what) {
    const { id, ...data } = doc;
    await ref.collection(coll).doc(id).set({ ...data, by: who, byAt: Date.now() });   // documento completo, como la app
    const list = D[coll], i = list.findIndex(x => x.id === id); if (i >= 0) list[i] = doc; else list.push(doc);
    log.push({ at: Date.now(), who, what });
    return what;
  }
  const A = {
    async tarea(r, kind = "task") {
      const text = r.texto || oops("Falta el Texto.");
      const p = kind === "task" && r.proyecto ? project(r.proyecto) : null, due = date(r.fecha);
      if (kind === "event" && !due) oops("Un evento necesita Fecha.");
      const prio = { alta: 1, media: 2, baja: 3 }[norm(r.cantidad)] || 2;
      return put("items", { id: "i-" + uid(), project: p ? p.id : "", kind, text, note: r.nota || "", done: false, due, prio, createdAt: Date.now(), remindAt: remind(r.recordar) },
        (kind === "event" ? "agregó el evento «" : "agregó la tarea «") + text + "»");
    },
    evento: r => A.tarea(r, "event"),
    async completar(r, v = true) {
      const t = findBy(D.items, r.texto, "text", i => i.kind === "task");
      return put("items", { ...t, done: v, doneAt: v ? Date.now() : null }, (v ? "completó «" : "desmarcó «") + t.text + "»");
    },
    descompletar: r => A.completar(r, false),
    async reagendar(r) {
      const t = findBy(D.items, r.texto, "text", i => i.kind === "task" || i.kind === "event"), due = date(r.fecha) || oops("Falta la Fecha nueva.");
      return put("items", { ...t, due }, "reagendó «" + t.text + "» al " + due);
    },
    async editar(r) {
      const t = findBy(D.items, r.texto, "text", i => ["task", "event", "idea"].includes(i.kind)), ch = {};
      if (r["nuevo texto"]) ch.text = r["nuevo texto"];
      if (r.nota) ch.note = r.nota;
      if (r.fecha) ch.due = date(r.fecha);
      if (r.recordar) ch.remindAt = remind(r.recordar);
      if (r.proyecto && t.kind !== "event") ch.project = norm(r.proyecto) === "personal" ? "" : project(r.proyecto).id;
      if (!Object.keys(ch).length) oops("No dijiste qué cambiar (Nuevo texto, Proyecto, Fecha, Recordar o Nota).");
      return put("items", { ...t, ...ch }, "editó «" + t.text + "» (" + Object.keys(ch).join(", ") + ")");
    },
    async paso(r) {
      const p = project(r.proyecto || oops("Falta el Proyecto.")), text = r.texto || oops("Falta el Texto del paso.");
      if (p.next) oops(`${p.name} ya tiene un paso en curso: «${p.next}». Usa completar-paso primero.`);
      return put("projects", { ...p, next: text, nextAt: Date.now(), nextAtt: [], nextDue: date(r.fecha), updatedAt: Date.now() }, "puso el siguiente paso de " + p.name + ": «" + text + "»");
    },
    async "completar-paso"(r) {
      const p = project(r.proyecto || r.texto || oops("Falta el Proyecto.")); if (!p.next) oops(p.name + " no tiene paso en curso.");
      await put("steps", { id: "s-" + uid(), project: p.id, text: p.next.slice(0, 500), note: r.nota || "", at: Date.now(), startedAt: p.nextAt || null, att: p.nextAtt || [], due: p.nextDue || null }, "completó el paso «" + p.next + "» de " + p.name);
      await put("projects", { ...p, next: "", nextAt: null, nextAtt: [], nextDue: null, updatedAt: Date.now() }, "dejó " + p.name + " listo para el siguiente paso");
      return "completó el paso «" + p.next + "»";
    },
    async habito(r) {
      const h = findBy(D.habits, r.texto, "name", x => !x.archived), k = date(r.fecha) || today();
      const n = String(r.cantidad ?? "").trim() === "" ? 1 : Number(r.cantidad); if (!(n >= 0)) oops("Cantidad inválida.");
      const days = { ...(h.days || {}) }, skip = { ...(h.skip || {}) };
      if (n > 0) { days[k] = h.kind === "time" ? n : 1; delete skip[k]; } else delete days[k];
      return put("habits", { ...h, days, skip }, n > 0 ? `marcó ${h.name}${h.kind === "time" ? " (" + n * 15 + " min)" : ""} el ${k}` : `desmarcó ${h.name} el ${k}`);
    },
    async diario(r) {
      const text = r.texto || oops("Falta el Texto."), k = today(), cur = D.journal.find(j => j.id === k);
      const ps = (cur && Array.isArray(cur.parts) ? cur.parts : cur && cur.text ? [{ at: cur.createdAt || Date.now(), text: cur.text, att: [] }] : []).concat([{ at: Date.now(), text, att: [] }]);
      return put("journal", { ...(cur || { id: k, createdAt: Date.now(), score: null, week: null }), parts: ps, text: ps.map(p => p.text).filter(Boolean).join("\n\n"), att: cur && cur.att || [], updatedAt: Date.now() }, "escribió en tu diario de hoy");
    },
    async dinero(r) {
      const raw = String(r.cantidad ?? "").trim(), amount = Math.abs(Number(raw.replace(/[$,\s]/g, "")));
      if (!(amount > 0)) oops("Falta la Cantidad (monto).");
      const type = raw.startsWith("+") ? "in" : "out";
      return put("money", { id: "g-" + uid(), type, amount, cat: r.nota || "Otros", note: r.texto || "", date: date(r.fecha) || today(), createdAt: Date.now() },
        (type === "in" ? "registró un ingreso de $" : "registró un gasto de $") + amount + (r.texto ? " (" + r.texto + ")" : ""));
    },
    async idea(r) {
      const text = r.texto || oops("Falta el Texto."), p = r.proyecto ? project(r.proyecto) : null;
      return put("items", { id: "i-" + uid(), kind: "idea", done: false, createdAt: Date.now(), text, project: p ? p.id : "", att: [] }, "anotó la idea «" + text + "»");
    },
    async frase(r) {
      const text = r.texto || oops("Falta el Texto.");
      return put("quotes", { id: "q-" + uid(), text, author: r.nota || "", createdAt: Date.now(), updatedAt: Date.now() }, "agregó una frase");
    },
    async proyecto(r) {
      const name = r.texto || oops("Falta el nombre (Texto).");
      if (D.projects.some(p => !p.archived && norm(p.name) === norm(name))) oops("Ya existe un proyecto con ese nombre.");
      return put("projects", { id: "p-" + uid(), name, icon: "folder", color: "#2f7fd1", order: D.projects.length + 1, next: "", updatedAt: Date.now() }, "creó el proyecto " + name);
    },
  };
  const out = [];   // [fila, estado, resultado]
  for (const { n, r } of rows) {
    const a = norm(r["accion"]).replace(/\s+/g, "-").replace(/^habito$/, "habito");
    try {
      if (prefs.agentsOn !== true) oops("El acceso de asistentes está apagado en la app (Ajustes › Perfil › Asistentes).");
      const fn = A[a] || oops(`No conozco la acción «${r["accion"]}». Mira la pestaña Ayuda cambios.`);
      out.push([n, "✓ hecho " + stamp(Date.now(), tz), await fn(r)]);
    } catch (e) {
      if (!(e instanceof Oops)) console.error("fila", n, "error inesperado:", e.message);
      out.push([n, "✗ error " + stamp(Date.now(), tz), e instanceof Oops ? e.message : "Error inesperado, revisa el formato."]);
    }
  }
  if (log.length) {   // bitácora que la app muestra en Ajustes › Asistentes
    const cur = Array.isArray(prefs.agentLog) ? prefs.agentLog : [];
    await ref.update({ agentLog: cur.concat(log).slice(-30) });
  }
  return { out, applied: log.length };
}

// ---------- principal ----------
// tu usuario: si hay varios, el que tiene más datos
const users = (await db.collection("users").get()).docs;
if (!users.length) { console.log("No hay usuarios"); process.exit(0); }
let best = null;
for (const u of users) {
  const n = (await u.ref.collection("items").count().get()).data().count + (await u.ref.collection("habits").count().get()).data().count;
  if (!best || n > best.n) best = { u, n };
}
const ref = best.u.ref, prefs = best.u.data() || {}, tz = prefs.tz || "America/Hermosillo";

if (!SHEET) {
  const T = buildTabs(await readAll(ref), tz);
  console.log("Datos leídos bien:", T.map(([t, r]) => t + ":" + (r.length - 1)).join(" "));
  console.log("Aún no hay hoja (SHEET_ID). Para conectarla, comparte la hoja como Editor con:", sa.client_email);
  process.exit(0);
}

// pestañas que falten (nunca borra pestañas)
const NAMES = ["Resumen", "Cambios", "Tareas", "Proyectos", "Pasos hechos", "Hábitos", "Ideas", "Diario", "Dinero", "Frases", "Ayuda cambios"];
const meta = await api("?fields=sheets.properties(sheetId,title)");
const have = new Set(meta.sheets.map(s => s.properties.title));
const missing = NAMES.filter(t => !have.has(t));
if (missing.length) {
  const res = await api(":batchUpdate", "POST", { requests: missing.map(title => ({ addSheet: { properties: { title, index: NAMES.indexOf(title), gridProperties: { frozenRowCount: 1 } } } })) });
  if (missing.includes("Cambios")) {
    const sid = res.replies[missing.indexOf("Cambios")].addSheet.properties.sheetId;
    await api("/values/'Cambios'!A1?valueInputOption=RAW", "PUT", { values: [CAMBIOS_HEAD] });
    await api(":batchUpdate", "POST", { requests: [
      { setDataValidation: { range: { sheetId: sid, startRowIndex: 1, startColumnIndex: 0, endColumnIndex: 1 }, rule: { condition: { type: "ONE_OF_LIST", values: ACCIONES.map(v => ({ userEnteredValue: v })) }, strict: false, showCustomUi: true } } },
      { repeatCell: { range: { sheetId: sid, startRowIndex: 0, endRowIndex: 1 }, cell: { userEnteredFormat: { textFormat: { bold: true } } }, fields: "userEnteredFormat.textFormat.bold" } },
    ] });
  }
}

// 1) cambios pendientes: filas con Acción y sin Estado
const got = await api("/values:batchGet?ranges=" + encodeURIComponent("'Cambios'!A1:J") + "&ranges=" + encodeURIComponent("'Resumen'!D1"));
const [cv, lastV] = got.valueRanges.map(v => v.values || []);
const head = (cv[0] || CAMBIOS_HEAD).map(norm), col = Object.fromEntries(head.map((h, i) => [h, i]));
const pending = [];
cv.slice(1).forEach((row, i) => {
  const r = Object.fromEntries(Object.entries(col).map(([h, j]) => [h, String(row[j] ?? "").trim()]));
  if (r["accion"] && !r["estado"]) pending.push({ n: i + 2, r });
});
let D = null, applied = 0;
if (pending.length) {
  D = await readAll(ref);
  const res = await applyChanges(ref, prefs, D, pending, "duet");
  applied = res.applied;
  const ci = col["estado"] ?? 8, letter = i => String.fromCharCode(65 + i);
  await api("/values:batchUpdate", "POST", { valueInputOption: "RAW", data: res.out.map(([n, st, msg]) => ({ range: `'Cambios'!${letter(ci)}${n}:${letter(ci + 1)}${n}`, values: [[st, msg]] })) });
  console.log("cambios:", res.out.length, "filas,", applied, "escrituras");
}

// 2) copia completa: si hubo cambios, si la corriste a mano, o si ya pasó ~1 hora
const last = Number((lastV[0] || [])[0]) || 0;
if (!applied && !FORCE && Date.now() - last < COPY_EVERY) { console.log("sin copia (la última fue hace", Math.round((Date.now() - last) / 60e3), "min)"); process.exit(0); }
if (!D || applied) D = await readAll(ref);
const TABS = buildTabs(D, tz);
await api("/values:batchClear", "POST", { ranges: TABS.map(([t]) => `'${t}'`) });
await api("/values:batchUpdate", "POST", { valueInputOption: "RAW", data: [
  ...TABS.map(([t, rows]) => ({ range: `'${t}'!A1`, values: rows.map(r => r.map(cell)) })),
  { range: "'Resumen'!C1:D1", values: [["última copia (uso interno):", Date.now()]] },
] });
console.log("hoja actualizada", new Date().toISOString(), TABS.map(([t, r]) => t + ":" + (r.length - 1)).join(" "));
