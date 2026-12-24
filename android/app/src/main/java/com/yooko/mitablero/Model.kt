package com.yooko.mitablero

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

data class Entry(val text: String, val color: Int, val kind: String, val done: Boolean, val late: Boolean)
class DayInfo(val date: LocalDate, val entries: List<Entry>, val habN: Int, val habT: Int)
data class Area(val view: String, val icon: Int, val name: String, val big: String, val sub: String, val bad: Boolean)
data class TaskRow(val id: String, val text: String, val color: Int, val sub: String, val late: Boolean, val today: Boolean, val prio: Int, val group: Int)
data class HabitRow(val key: String, val name: String, val done: Boolean, val sub: String, val week: List<Int>)
data class Filter(val habits: Boolean = true, val tasks: Boolean = true, val personal: Boolean = true, val steps: Boolean = true)
data class Reminder(val key: String, val at: LocalDateTime, val title: String, val body: String, val nav: String)
data class Summary(val title: String, val text: String, val lines: List<String>)

/** Las mismas cuentas que hace la app web (calendario, áreas, tareas y resúmenes), hechas en el teléfono. */
class Model(val s: JSONObject, val today: LocalDate = LocalDate.now()) {
    private val zone = ZoneId.systemDefault()
    private val tk = today.toString()
    private fun o(k: String) = s.optJSONObject(k) ?: JSONObject()
    val projects = o("projects"); val items = o("items"); val habits = o("habits"); val steps = o("steps")
    val journal = o("journal"); val money = o("money"); val prefs = o("prefs")

    private fun list(x: JSONObject): List<Pair<String, JSONObject>> {
        val r = ArrayList<Pair<String, JSONObject>>(); val it = x.keys()
        while (it.hasNext()) { val k = it.next(); x.optJSONObject(k)?.let { r.add(k to it) } }
        return r
    }
    private val itemList by lazy { list(items) }
    private val habitList by lazy { list(habits).map { it.second }.filter { !it.optBoolean("archived") }
        .sortedWith(compareBy<JSONObject>({ it.optDouble("order", 99.0) }, { it.optLong("createdAt") })) }
    private val stepList by lazy { list(steps).map { it.second } }
    private val projList by lazy { list(projects) }

    // ---------- utilidades ----------
    fun str(x: JSONObject, k: String): String = if (!x.has(k) || x.isNull(k)) "" else x.optString(k, "")
    private fun proj(id: String): JSONObject? = if (id.isEmpty()) null else projects.optJSONObject(id)
    private fun colorOf(p: JSONObject?): Int = parseColor(p?.let { str(it, "color") }, 0xFF5B5BD6.toInt())
    /** Color de una tarea o evento: el que le pusiste a mano; si no, el de su proyecto, el de personales o el de eventos. */
    private fun itemColor(it: JSONObject): Int {
        val p = proj(str(it, "project"))
        return parseColor(str(it, "color"), if (p != null) colorOf(p) else if (str(it, "kind") == "event") EVENT else PERSONAL)
    }
    private fun isPersonal(it: JSONObject) = str(it, "kind") == "task" && str(it, "project").isEmpty()
    private fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    private fun prio(it: JSONObject): Int { val p = it.optInt("prio", 2); return if (p in 1..3) p else 2 }

    private fun dow(h: JSONObject): List<Int>? {
        val a = h.optJSONArray("dow") ?: return null
        val r = (0 until a.length()).map { a.optInt(it, -1) }.filter { it in 0..6 }
        return r.ifEmpty { null }
    }
    private fun wdi(d: LocalDate) = d.dayOfWeek.value - 1 // lunes = 0
    private fun sched(h: JSONObject, d: LocalDate) = dow(h)?.contains(wdi(d)) ?: true
    private fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false; is Boolean -> v; is Number -> v.toDouble() != 0.0; is String -> v.isNotEmpty(); else -> true
    }
    private fun has(h: JSONObject, k: String) = truthy(h.optJSONObject("days")?.opt(k))
    private fun skipped(h: JSONObject, k: String) = truthy(h.optJSONObject("skip")?.opt(k))
    private fun startOf(h: JSONObject): LocalDate { val c = h.optLong("createdAt", 0); return if (c > 0) dateOf(c) else today }
    private fun tgt(h: JSONObject): Int = dow(h)?.size ?: h.optInt("target", 7).let { if (it <= 0) 7 else it.coerceIn(1, 7) }

    /** Hábito que hoy falta (igual que el aviso de la web): le toca, no está hecho ni marcado con X, y no llevas la meta de la semana. */
    fun needsToday(h: JSONObject, d: LocalDate = today): Boolean {
        val k = d.toString()
        if (h.optBoolean("archived") || !sched(h, d) || has(h, k) || skipped(h, k)) return false
        if (dow(h) != null) return true
        val mon = d.minusDays(wdi(d).toLong()); var n = 0
        var x = mon; while (!x.isAfter(d)) { if (has(h, x.toString())) n++; x = x.plusDays(1) }
        return n < tgt(h)
    }

    // ---------- calendario ----------
    fun day(d: LocalDate, f: Filter): DayInfo {
        val k = d.toString(); val ev = ArrayList<Entry>()
        for ((_, it) in itemList) {
            val kind = str(it, "kind"); val due = str(it, "due"); val pid = str(it, "project"); val text = str(it, "text")
            if (kind == "event" && pid.isEmpty() && due == k) { if (f.personal) ev.add(Entry(text, itemColor(it), "personal", false, false)); continue }
            if (kind != "task" || due != k) continue
            val done = it.optBoolean("done")
            if (pid.isEmpty()) { if (f.personal) ev.add(Entry(text, itemColor(it), "personal", done, !done && k < tk)); continue }
            val p = proj(pid) ?: continue
            if (!f.tasks || p.optBoolean("archived")) continue
            ev.add(Entry(text, itemColor(it), "tasks", done, !done && k < tk))
        }
        if (f.steps) {
            for (st in stepList) {
                val at = st.optLong("at", 0); if (at <= 0 || dateOf(at) != d) continue
                val p = proj(str(st, "project")) ?: continue; if (p.optBoolean("archived")) continue
                ev.add(Entry(str(st, "text"), colorOf(p), "steps", true, st.optBoolean("cancelled")))
            }
            for ((_, p) in projList) {
                if (p.optBoolean("archived")) continue
                if (str(p, "next").isNotEmpty() && str(p, "nextDue") == k) ev.add(Entry(str(p, "next"), colorOf(p), "steps", false, k < tk))
            }
        }
        var n = 0; var t = 0
        if (f.habits) for (h in habitList) { if (startOf(h).isAfter(d) || !sched(h, d)) continue; t++; if (has(h, k)) n++ }
        return DayInfo(d, ev, n, t)
    }

    // ---------- tus áreas (igual que Inicio) ----------
    fun areas(): List<Area> {
        val hs = habitList.filter { sched(it, today) }; val hDone = hs.count { has(it, tk) }
        val personal = itemList.map { it.second }.filter { isPersonal(it) }
        val op = personal.filter { !it.optBoolean("done") }; val lt = op.count { str(it, "due").let { d -> d.isNotEmpty() && d < tk } }
        val live = projList.filter { !it.second.optBoolean("archived") }
        val openProj = itemList.map { it.second }.filter { str(it, "kind") == "task" && !it.optBoolean("done") && proj(str(it, "project")) != null }
        val ideas = itemList.map { it.second }.filter { str(it, "kind") == "idea" }
        val lastIdea = ideas.maxOfOrNull { it.optLong("createdAt", 0) } ?: 0
        val sun = today.dayOfWeek == DayOfWeek.SUNDAY
        val j = journal.optJSONObject(tk)
        val jOk = if (sun) (j?.optInt("w", 0) ?: 0) == 1 else j != null
        val mv = moneyList()
        val bal = mv.sumOf { if (it.first == "in") it.second else -it.second }
        val monthOut = mv.filter { it.third.startsWith(tk.substring(0, 7)) && it.first == "out" }.sumOf { it.second }
        val dueNow = itemList.map { it.second }.filter { str(it, "kind") == "task" && !it.optBoolean("done") && (proj(str(it, "project")) != null || isPersonal(it)) && str(it, "due").let { d -> d.isNotEmpty() && d <= tk } }
        val late = dueNow.count { str(it, "due") < tk }
        return listOf(
            Area("habits", R.drawable.w_repeat, "Hábitos", if (hs.isNotEmpty()) "$hDone/${hs.size}" else "—",
                if (hs.isNotEmpty()) (if (hDone == hs.size) "completos hoy" else "hechos hoy") else if (habitList.isNotEmpty()) "hoy no toca" else "crea el primero", false),
            Area("tasks", R.drawable.w_tasks, "Tareas", op.size.toString(),
                if (lt > 0) "$lt vencida${if (lt > 1) "s" else ""}" else if (op.isNotEmpty()) "pendientes" else "todo al día", lt > 0),
            Area("home", R.drawable.w_folder, "Proyectos", live.size.toString(), "${openProj.size} tareas pendientes", false),
            Area("ideas", R.drawable.w_bulb, "Ideas", ideas.size.toString(), if (lastIdea > 0) "última " + ago(lastIdea) else "anota la primera", false),
            Area("journal", if (sun) R.drawable.w_cal else R.drawable.w_book, if (sun) "Review semanal" else "Diario", if (jOk) "Hecho" else "Pendiente",
                if (jOk) (if (sun) "semana revisada" else "nota de hoy lista") else (if (sun) "hoy toca revisar tu semana" else "escribe la nota de hoy"), !jOk),
            Area("money", R.drawable.w_cash, "Finanzas", money(bal), if (mv.isNotEmpty()) "gastado en ${MESL[today.monthValue - 1]} ${money(monthOut)}" else "anota tus gastos", bal < 0),
            Area("today", R.drawable.w_cal, "Para hoy", dueNow.size.toString(),
                if (late > 0) "$late vencida${if (late > 1) "s" else ""}" else if (dueNow.isNotEmpty()) "tareas" else "nada vence hoy", late > 0)
        )
    }

    /** (tipo, cantidad, fecha) de cada movimiento válido. */
    private fun moneyList(): List<Triple<String, Double, String>> = list(money).mapNotNull { (_, x) ->
        val a = x.opt("amount"); val d = str(x, "date")
        if (a !is Number || !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d)) null else Triple(str(x, "type"), a.toDouble(), d)
    }

    // ---------- todas las tareas ----------
    fun tasks(): List<TaskRow> {
        val xs = itemList.filter { (_, it) ->
            str(it, "kind") == "task" && !it.optBoolean("done") &&
                (str(it, "project").isEmpty() || proj(str(it, "project"))?.optBoolean("archived") == false)
        }.sortedWith(compareBy<Pair<String, JSONObject>>({ groupOf(str(it.second, "due")) }, { str(it.second, "due").ifEmpty { "9999" } }, { prio(it.second) }, { it.second.optLong("createdAt") }))
        return xs.map { (id, it) ->
            val p = proj(str(it, "project")); val due = str(it, "due")
            val di = dueTxt(due)
            val parts = ArrayList<String>()
            if (di != null) parts.add(di)
            parts.add(p?.let { str(it, "name") } ?: "Personal")
            TaskRow(id, str(it, "text"), itemColor(it), parts.joinToString(" · "),
                due.isNotEmpty() && due < tk, due == tk, prio(it), groupOf(due))
        }
    }

    /** Los mismos grupos que la pantalla de Tareas: vencidas, hoy, mañana, 7 días, más adelante y sin fecha. */
    private fun groupOf(due: String): Int {
        val d = try { LocalDate.parse(due) } catch (e: Exception) { return 5 }
        val n = java.time.temporal.ChronoUnit.DAYS.between(today, d)
        return when { n < 0 -> 0; n == 0L -> 1; n == 1L -> 2; n <= 7 -> 3; else -> 4 }
    }

    // ---------- hábitos de hoy ----------
    /** Cada hábito con sus últimos 7 días (el último es hoy): 1 hecho, 0 no hecho, -1 no tocaba. */
    fun habitsToday(): List<HabitRow> = habitList.filter { !startOf(it).isAfter(today) }.map { h ->
        val week = (6 downTo 0).map { i ->
            val d = today.minusDays(i.toLong())
            if (has(h, d.toString())) 1 else if (d.isBefore(startOf(h)) || !sched(h, d)) -1 else 0
        }
        val done = has(h, tk)
        HabitRow(str(h, "name"), str(h, "name"), done,
            if (done) "Hecho" else if (skipped(h, tk)) "Hoy no se pudo" else if (!sched(h, today)) "Hoy no toca" else "Pendiente", week)
    }.sortedBy { if (it.sub == "Pendiente") 0 else if (it.done) 2 else 1 }

    fun dueTxt(due: String): String? {
        val d = try { LocalDate.parse(due) } catch (e: Exception) { return null }
        val n = java.time.temporal.ChronoUnit.DAYS.between(today, d)
        return when {
            n < 0 -> if (n == -1L) "Venció ayer" else "Venció ${d.dayOfMonth} ${MES[d.monthValue - 1]}"
            n == 0L -> "Hoy"; n == 1L -> "Mañana"
            else -> "${DOW[d.dayOfWeek.value % 7]} ${d.dayOfMonth} ${MES[d.monthValue - 1]}"
        }
    }

    // ---------- notificaciones ----------
    private fun name() = str(prefs, "name").trim()

    /** Mañana: tareas personales, de proyecto y siguientes pasos. */
    fun morning(): Summary {
        val lines = ArrayList<String>()
        val open = itemList.map { it.second }.filter { str(it, "kind") == "task" && !it.optBoolean("done") }
        val evs = itemList.map { it.second }.filter { str(it, "kind") == "event" && str(it, "project").isEmpty() && str(it, "due") == tk }
        val per = open.filter { isPersonal(it) && str(it, "due").let { d -> d.isNotEmpty() && d <= tk } }.sortedBy { str(it, "due") }
        val pro = open.filter { val p = proj(str(it, "project")); p != null && !p.optBoolean("archived") && str(it, "due").let { d -> d.isNotEmpty() && d <= tk } }.sortedBy { str(it, "due") }
        val nexts = projList.map { it.second }.filter { !it.optBoolean("archived") && str(it, "next").isNotEmpty() }.sortedByDescending { it.optLong("updatedAt") }
        if (evs.isNotEmpty()) lines.add(HEAD + "Eventos")
        for (e in evs) lines.add("• " + str(e, "text") + (str(e, "remindAt").substringAfter("T", "").let { if (it.isNotEmpty()) " · $it" else "" }))
        if (per.isNotEmpty()) lines.add(HEAD + "Tareas personales")
        for (t in per) lines.add("• " + str(t, "text") + (if (str(t, "due") < tk) " (vencida)" else ""))
        if (pro.isNotEmpty()) lines.add(HEAD + "Tareas de proyectos")
        for (t in pro) lines.add("• " + str(t, "text") + " · " + str(proj(str(t, "project"))!!, "name") + (if (str(t, "due") < tk) " (vencida)" else ""))
        if (nexts.isNotEmpty()) lines.add(HEAD + "Siguientes pasos")
        for (p in nexts) lines.add("• " + str(p, "next") + " · " + str(p, "name") + str(p, "nextDue").let { if (it.isEmpty()) "" else if (it < tk) " (vencido)" else if (it == tk) " (hoy)" else "" })
        val nT = per.size + pro.size + evs.size
        val parts = ArrayList<String>()
        parts.add(if (nT > 0) "$nT pendiente${if (nT > 1) "s" else ""} para hoy" else "Nada vence hoy")
        if (nexts.isNotEmpty()) parts.add("${nexts.size} paso${if (nexts.size > 1) "s" else ""} en curso")
        val nm = name()
        return Summary("Buenos días" + (if (nm.isNotEmpty()) ", $nm" else ""), parts.joinToString(" · "), lines)
    }

    /** Fin del día: hábitos sin hacer, lo que vence hoy, diario y dinero del día. */
    fun evening(): Summary {
        val lines = ArrayList<String>(); var pend = 0
        val hs = habitList.filter { needsToday(it) && !startOf(it).isAfter(today) }
        if (hs.isNotEmpty()) { pend += hs.size; lines.add(HEAD + "Hábitos sin marcar"); for (h in hs) lines.add("• " + str(h, "name")) }
        val dueT = itemList.map { it.second }.filter { str(it, "kind") == "task" && !it.optBoolean("done") && str(it, "due") == tk &&
            (isPersonal(it) || proj(str(it, "project"))?.optBoolean("archived") == false) }
        val nx = projList.map { it.second }.filter { !it.optBoolean("archived") && str(it, "next").isNotEmpty() && str(it, "nextDue") == tk }
        if (dueT.isNotEmpty() || nx.isNotEmpty()) lines.add(HEAD + "Vence hoy")
        for (t in dueT) { pend++; lines.add("• " + str(t, "text") + (proj(str(t, "project"))?.let { " · " + str(it, "name") } ?: "")) }
        for (p in nx) { pend++; lines.add("• " + str(p, "next") + " · " + str(p, "name")) }
        lines.add(HEAD + "Tu registro")
        val sun = today.dayOfWeek == DayOfWeek.SUNDAY; val j = journal.optJSONObject(tk)
        val jOk = if (sun) (j?.optInt("w", 0) ?: 0) == 1 else j != null
        if (!jOk) { pend++; lines.add(if (sun) "• Te falta la review de la semana" else "• Te falta la nota del diario de hoy") }
        val mv = moneyList().filter { it.third == tk }
        if (mv.isEmpty()) lines.add("• No registraste movimientos de dinero hoy")
        else {
            val out = mv.filter { it.first == "out" }.sumOf { it.second }; val inn = mv.filter { it.first == "in" }.sumOf { it.second }
            lines.add("• Hoy gastaste ${money(out)}" + (if (inn > 0) " e ingresaste ${money(inn)}" else ""))
        }
        val txt = if (pend == 0) "¡Día completo! Todo al corriente." else "Te queda${if (pend > 1) "n" else ""} $pend pendiente${if (pend > 1) "s" else ""} de hoy"
        return Summary("Cierre del día", txt, lines)
    }

    /** Tareas (personales y de proyecto) y siguientes pasos con fecha límite que ya pasó y no se completaron. */
    fun overdue(): List<String> {
        val r = ArrayList<Pair<String, String>>()
        for ((_, it) in itemList) {
            if (str(it, "kind") != "task" || it.optBoolean("done")) continue
            val due = str(it, "due"); if (due.isEmpty() || due >= tk) continue
            val p = proj(str(it, "project"))
            if (str(it, "project").isNotEmpty() && (p == null || p.optBoolean("archived"))) continue
            r.add(due to "• " + str(it, "text") + (p?.let { " · " + str(it, "name") } ?: "") + " (" + (dueTxt(due) ?: due) + ")")
        }
        for ((_, p) in projList) {
            val d = str(p, "nextDue")
            if (!p.optBoolean("archived") && str(p, "next").isNotEmpty() && d.isNotEmpty() && d < tk)
                r.add(d to "• " + str(p, "next") + " · " + str(p, "name") + " (" + (dueTxt(d) ?: d) + ")")
        }
        return r.sortedBy { it.first }.map { it.second }
    }

    /** Solo lo que tiene día y hora puesto a mano: tareas, eventos y hábitos con hora de recordatorio. */
    fun reminders(from: LocalDateTime, days: Long): List<Reminder> {
        val r = ArrayList<Reminder>(); val until = from.plusDays(days)
        for ((id, it) in itemList) {
            val kind = str(it, "kind"); if ((kind != "task" && kind != "event") || it.optBoolean("done")) continue
            val ra = str(it, "remindAt"); if (ra.isEmpty()) continue
            val at = try { LocalDateTime.parse(ra) } catch (e: Exception) { continue }
            if (at.isBefore(from) || at.isAfter(until)) continue
            val note = str(it, "note").take(140)
            r.add(Reminder("t:$id:$ra", at, str(it, "text"), note.ifEmpty { if (kind == "event") "Recordatorio de tu evento." else "Recordatorio de tu tarea." }, "task:$id"))
        }
        for (h in habitList) {
            val rm = str(h, "remind"); if (!Regex("^\\d{1,2}:\\d{2}$").matches(rm)) continue
            val t = try { LocalTime.parse(rm.padStart(5, '0')) } catch (e: Exception) { continue }
            var d = from.toLocalDate()
            while (!d.isAfter(until.toLocalDate())) {
                val at = d.atTime(t)
                if (!at.isBefore(from) && !at.isAfter(until) && sched(h, d)) {
                    r.add(Reminder("h:" + str(h, "name") + ":" + d, at, str(h, "name"), "Toca hoy. Márcalo cuando lo hagas.", "habits")); break
                }
                d = d.plusDays(1)
            }
        }
        return r.sortedBy { it.at }
    }

    /** ¿Sigue vigente este recordatorio con los datos de ahora? (si ya la palomeaste, no suena) */
    fun stillDue(key: String): Boolean {
        if (key.startsWith("t:")) {
            val id = key.removePrefix("t:").substringBefore(":"); val ra = key.substringAfter("t:$id:")
            val it = items.optJSONObject(id) ?: return false
            return !it.optBoolean("done") && str(it, "remindAt") == ra
        }
        if (key.startsWith("h:")) {
            val nm = key.removePrefix("h:").substringBeforeLast(":")
            val d = try { LocalDate.parse(key.substringAfterLast(":")) } catch (e: Exception) { return true }
            val h = habitList.firstOrNull { str(it, "name") == nm } ?: return false
            return !has(h, d.toString()) && !skipped(h, d.toString())
        }
        return true
    }

    companion object {
        val PERSONAL = Color.parseColor("#8b5cf6")
        val EVENT = Color.parseColor("#0e9fb0")
        /** Marca de título de sección dentro de las líneas de una notificación (se pinta en negritas). */
        const val HEAD = "§"
        val GROUPS = arrayOf("Vencidas", "Hoy", "Mañana", "Próximos 7 días", "Más adelante", "Sin fecha")
        val MES = arrayOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
        val MESL = arrayOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
        val DOW = arrayOf("dom", "lun", "mar", "mié", "jue", "vie", "sáb")
        fun parseColor(c: String?, def: Int): Int = try { if (c != null && Regex("^#[0-9a-fA-F]{6}$").matches(c)) Color.parseColor(c) else def } catch (e: Exception) { def }
        fun money(n: Double): String {
            val f = NumberFormat.getNumberInstance(Locale("es", "MX"))
            val a = Math.abs(n); f.minimumFractionDigits = if (a % 1 != 0.0) 2 else 0; f.maximumFractionDigits = 2
            return (if (n < 0) "-" else "") + "$" + f.format(a)
        }
        fun ago(ts: Long): String {
            val s = (System.currentTimeMillis() - ts) / 1000
            return when { s < 60 -> "ahora"; s < 3600 -> "hace ${s / 60} min"; s < 86400 -> "hace ${s / 3600} h"
                else -> { val d = s / 86400; if (d == 1L) "ayer" else "hace $d días" } }
        }
        fun filter(ctx: android.content.Context): Filter {
            val p = Store.prefs(ctx)
            return Filter(p.getBoolean("wf_habits", true), p.getBoolean("wf_tasks", true), p.getBoolean("wf_personal", true), p.getBoolean("wf_steps", true))
        }
        fun load(ctx: android.content.Context): Model? = Store.snapshot(ctx)?.let { Model(it) }
    }
}
