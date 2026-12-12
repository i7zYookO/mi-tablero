// Copia tus datos de Mi Tablero a una hoja de Google para que Claude los pueda leer.
// Lo corre GitHub Actions cada 15 minutos (.github/workflows/sheet.yml).
// SOLO LEE Firestore: aquí no hay ningún set/update/delete. Lo único que escribe es la hoja.
// El repo es público y sus logs también: nunca imprimir tus datos, solo conteos.
import { initializeApp, cert } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { JWT } from "google-auth-library";

const sa = JSON.parse(process.env.FIREBASE_SA || "{}");
if (!sa.project_id) { console.log("Falta el secreto FIREBASE_SA"); process.exit(0); }
const SHEET = (process.env.SHEET_ID || "").trim();
initializeApp({ credential: cert(sa) });
const db = getFirestore();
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

async function readAll(ref) {
  const names = ["projects", "items", "habits", "steps", "journal", "money", "quotes"];
  const snaps = await Promise.all(names.map(n => ref.collection(n).get()));
  return Object.fromEntries(names.map((n, i) => [n, snaps[i].docs.map(d => ({ id: d.id, ...d.data() }))]));
}

// elige tu usuario: si hay varios, el que tiene más datos
const users = (await db.collection("users").get()).docs;
if (!users.length) { console.log("No hay usuarios"); process.exit(0); }
let best = null;
for (const u of users) {
  const n = (await u.ref.collection("items").count().get()).data().count + (await u.ref.collection("habits").count().get()).data().count;
  if (!best || n > best.n) best = { u, n };
}
const prefs = best.u.data() || {}, tz = prefs.tz || "America/Hermosillo";
const D = await readAll(best.u.ref);
const now = parts(tz), today = now.key;
const pname = Object.fromEntries(D.projects.map(p => [p.id, p.name || "(sin nombre)"]));
const proj = id => id ? (pname[id] || "(proyecto borrado)") : "Personal";

// ---------- pestañas ----------
const tasks = D.items.filter(i => i.kind === "task" || i.kind === "event");
const openT = tasks.filter(t => !t.done).sort((a, b) => (a.due || "9999").localeCompare(b.due || "9999"));
const doneT = tasks.filter(t => t.done).sort((a, b) => (b.doneAt || b.updatedAt || 0) - (a.doneAt || a.updatedAt || 0));
const tState = t => t.done ? "hecha" : t.due && t.due < today ? "VENCIDA" : t.due === today ? "vence hoy" : "pendiente";
const tabTareas = [["Estado", "Tipo", "Área", "Tarea", "Nota", "Vence", "Recordatorio", "Creada"],
  ...[...openT, ...doneT].map(t => [tState(t), t.kind === "event" ? "evento" : "tarea", proj(t.project), t.text, t.note, t.due, (t.remindAt || "").replace("T", " "), dayOf(t.createdAt, tz)])];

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
const tabIdeas = [["Fecha", "Proyecto", "Idea"], ...ideas.map(i => [stamp(i.createdAt, tz), i.project ? proj(i.project) : "", i.text])];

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
  ["Mi Tablero · copia automática para Claude (solo lectura, no edites aquí: se reescribe cada 15 min)", ""],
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

if (!SHEET) {
  console.log("Datos leídos bien:", TABS.map(([t, r]) => t + ":" + (r.length - 1)).join(" "));
  console.log("Aún no hay hoja (SHEET_ID). Para conectarla, comparte la hoja como Editor con:", sa.client_email);
  process.exit(0);
}
// crea las pestañas que falten (nunca borra pestañas)
const meta = await api("?fields=sheets.properties(sheetId,title)");
const have = new Set(meta.sheets.map(s => s.properties.title));
const add = TABS.filter(([t]) => !have.has(t)).map(([title], i) => ({ addSheet: { properties: { title, index: i, gridProperties: { frozenRowCount: 1 } } } }));
if (add.length) await api(":batchUpdate", "POST", { requests: add });
// limpia solo nuestras pestañas y las vuelve a llenar
await api("/values:batchClear", "POST", { ranges: TABS.map(([t]) => `'${t}'`) });
await api("/values:batchUpdate", "POST", { valueInputOption: "RAW", data: TABS.map(([t, rows]) => ({ range: `'${t}'!A1`, values: rows.map(r => r.map(cell)) })) });
console.log("hoja actualizada", new Date().toISOString(), TABS.map(([t, r]) => t + ":" + (r.length - 1)).join(" "));
