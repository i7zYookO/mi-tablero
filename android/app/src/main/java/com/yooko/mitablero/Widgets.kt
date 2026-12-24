package com.yooko.mitablero

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.lazy.itemsIndexed
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as Fixed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Colores de los widgets: siguen el tema claro/oscuro del celular y el color que elegiste en la app. */
private object C {
    val surface = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF12151B))
    val cell = ColorProvider(day = Color(0xFFF0F1F5), night = Color(0xFF1A1E26))
    val fg = ColorProvider(day = Color(0xFF161922), night = Color(0xFFECEEF3))
    val empty = ColorProvider(day = Color(0xFFD3D7E0), night = Color(0xFF3A4150))
    val muted = ColorProvider(day = Color(0xFF5D6475), night = Color(0xFF9AA1B2))
    val bad = Fixed(Color(0xFFE5484D))
    val warn = Fixed(Color(0xFFE59E0B))
    val white = Fixed(Color.White)
}

private fun accentOf(m: Model?): Int = Model.parseColor(m?.s?.optString("accent")?.trim(), 0xFF1F6F5C.toInt())

fun navIntent(ctx: Context, nav: String): Intent =
    Intent(ctx, MainActivity::class.java).setData(Uri.parse("tablero:nav/" + Uri.encode(nav)))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
private fun open(ctx: Context, nav: String): Action = actionStartActivity(navIntent(ctx, nav))

object Widgets {
    /** Cada widget se actualiza buscando sus ids por SU receptor, así nunca se pinta uno con el contenido de otro. */
    suspend fun updateAll(ctx: Context) {
        val am = AppWidgetManager.getInstance(ctx); val gm = GlanceAppWidgetManager(ctx)
        val pairs = listOf(MonthWidgetReceiver::class.java to MonthWidget(), WeekWidgetReceiver::class.java to WeekWidget(),
            AreasWidgetReceiver::class.java to AreasWidget(), TasksWidgetReceiver::class.java to TasksWidget(),
            HabitsWidgetReceiver::class.java to HabitsWidget())
        for ((rc, w) in pairs) {
            val ids = try { am.getAppWidgetIds(ComponentName(ctx, rc)) } catch (e: Exception) { IntArray(0) }
            for (id in ids) try { w.update(ctx, gm.getGlanceIdBy(id)) } catch (e: Exception) { }
        }
    }
    fun refresh(ctx: Context) { App.scope.launch { updateAll(ctx.applicationContext) } }
}

private suspend fun loadModel(ctx: Context): Model? = withContext(Dispatchers.IO) { Model.load(ctx) }

@Composable
private fun Empty(ctx: Context, msg: String) {
    Box(GlanceModifier.fillMaxSize().background(C.surface).cornerRadius(20.dp).padding(14.dp).clickable(open(ctx, "dash")), contentAlignment = Alignment.Center) {
        Text(msg, style = TextStyle(color = C.muted, fontSize = 13.sp, textAlign = TextAlign.Center))
    }
}

// ---------------- calendario (mes y semana) ----------------
class MonthWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val m = loadModel(context); val f = Model.filter(context)
        provideContent { CalendarView(context, m, f, false) }
    }
}
class WeekWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val m = loadModel(context); val f = Model.filter(context)
        provideContent { CalendarView(context, m, f, true) }
    }
}

@Composable
private fun CalendarView(ctx: Context, m: Model?, f: Filter, week: Boolean) {
    if (m == null) { Empty(ctx, "Abre Mi Tablero una vez para ver aquí tu calendario."); return }
    val today = LocalDate.now(); val mode = if (week) "week" else "month"
    val acc = accentOf(m)
    val cells = ArrayList<LocalDate?>()
    val title: String
    if (week) {
        val mon = today.minusDays((today.dayOfWeek.value - 1).toLong())
        for (i in 0..6) cells.add(mon.plusDays(i.toLong()))
        val sun = mon.plusDays(6)
        title = "${mon.dayOfMonth}" + (if (mon.month != sun.month) " " + Model.MES[mon.monthValue - 1] else "") + " – ${sun.dayOfMonth} " + Model.MES[sun.monthValue - 1]
    } else {
        val first = today.withDayOfMonth(1)
        repeat(first.dayOfWeek.value - 1) { cells.add(null) }
        for (d in 1..today.lengthOfMonth()) cells.add(first.withDayOfMonth(d))
        while (cells.size % 7 != 0) cells.add(null)
        title = Model.MESL[today.monthValue - 1].replaceFirstChar { it.uppercase() } + " " + today.year
    }
    val rows = cells.size / 7
    val size = LocalSize.current
    val rowH = (size.height.value - 58f) / rows
    val pills = (((rowH - 17f) / 13f).toInt()).coerceIn(0, if (week) 8 else 4)
    val off = !(f.habits && f.tasks && f.personal && f.steps)
    Column(GlanceModifier.fillMaxSize().background(C.surface).cornerRadius(20.dp).padding(6.dp).clickable(open(ctx, "cal:$mode:$today"))) {
        Row(GlanceModifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = TextStyle(color = C.fg, fontSize = 14.sp, fontWeight = FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
            Image(ImageProvider(if (off) R.drawable.w_eyeoff else R.drawable.w_eye), contentDescription = "Qué mostrar",
                colorFilter = ColorFilter.tint(if (off) Fixed(Color(acc)) else C.muted),
                modifier = GlanceModifier.size(32.dp).padding(6.dp).clickable(actionStartActivity(Intent(ctx, FilterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))))
        }
        Row(GlanceModifier.fillMaxWidth()) {
            for (w in listOf("L", "M", "M", "J", "V", "S", "D"))
                Text(w, style = TextStyle(color = C.muted, fontSize = 10.sp, textAlign = TextAlign.Center), modifier = GlanceModifier.defaultWeight())
        }
        for (r in 0 until rows) {
            Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                for (c in 0..6) {
                    val d = cells[r * 7 + c]
                    if (d == null) Spacer(GlanceModifier.defaultWeight())
                    else DayCell(ctx, m.day(d, f), d == today, d.isBefore(today), mode, pills, acc, GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

@Composable
private fun DayCell(ctx: Context, di: DayInfo, isToday: Boolean, past: Boolean, mode: String, pills: Int, acc: Int, mod: GlanceModifier) {
    Box(mod.fillMaxHeight().padding(1.dp)) {
        Column(GlanceModifier.fillMaxSize().background(if (isToday) Fixed(Color(acc).copy(alpha = .18f)) else C.cell).cornerRadius(7.dp)
            .padding(horizontal = 2.dp, vertical = 1.dp).clickable(open(ctx, "cal:$mode:${di.date}"))) {
            Text(di.date.dayOfMonth.toString(), style = TextStyle(color = if (isToday) Fixed(Color(acc)) else if (past) C.muted else C.fg,
                fontSize = 11.sp, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium))
            var left = pills
            if (di.habT > 0 && left > 0) {
                val ok = di.habN == di.habT
                Pill("${di.habN}/${di.habT}", if (ok) Color(acc) else Color(0xFF7A8190), false); left--
            }
            val ev = di.entries
            val show = if (ev.size > left) (left - 1).coerceAtLeast(0) else left
            for (e in ev.take(show)) Pill(e.text, if (e.late && !e.done) Color(0xFFE5484D) else Color(e.color), e.done)
            if (ev.size > show && left > 0) Text("+${ev.size - show}", style = TextStyle(color = C.muted, fontSize = 9.sp))
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, done: Boolean) {
    Text(text, maxLines = 1, style = TextStyle(color = C.white, fontSize = 9.sp, textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None),
        modifier = GlanceModifier.fillMaxWidth().padding(top = 1.dp).background(Fixed(if (done) color.copy(alpha = .5f) else color)).cornerRadius(3.dp).padding(horizontal = 2.dp))
}

// ---------------- tus áreas ----------------
class AreasWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val m = loadModel(context)
        provideContent { AreasView(context, m) }
    }
}

@Composable
private fun AreasView(ctx: Context, m: Model?) {
    if (m == null) { Empty(ctx, "Abre Mi Tablero una vez para ver aquí tus áreas."); return }
    val acc = Fixed(Color(accentOf(m))); val areas = m.areas()
    Column(GlanceModifier.fillMaxSize().background(C.surface).cornerRadius(20.dp).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text("Tus áreas", style = TextStyle(color = C.fg, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.fillMaxWidth().padding(start = 2.dp, bottom = 4.dp).clickable(open(ctx, "areas")))
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(areas, itemId = { it.view.hashCode().toLong() }) { a ->
                Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(open(ctx, a.view)), verticalAlignment = Alignment.CenterVertically) {
                    Box(GlanceModifier.size(34.dp).background(Fixed(Color(accentOf(m)).copy(alpha = .15f))).cornerRadius(11.dp), contentAlignment = Alignment.Center) {
                        Image(ImageProvider(a.icon), contentDescription = null, colorFilter = ColorFilter.tint(acc), modifier = GlanceModifier.size(19.dp))
                    }
                    Spacer(GlanceModifier.width(10.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(a.name, maxLines = 1, style = TextStyle(color = C.fg, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                        Text(a.sub, maxLines = 1, style = TextStyle(color = if (a.bad) C.bad else C.muted, fontSize = 11.sp))
                    }
                    Text(a.big, maxLines = 1, style = TextStyle(color = if (a.bad) C.bad else C.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

/** Título del widget con un número al lado y, si se pide, el botón "+" para agregar sin buscar en la app. */
@Composable
private fun Head(ctx: Context, title: String, sub: String, nav: String, acc: Color, plus: String?) {
    Row(GlanceModifier.fillMaxWidth().padding(start = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight().clickable(open(ctx, nav))) {
            Text(title, maxLines = 1, style = TextStyle(color = C.fg, fontSize = 15.sp, fontWeight = FontWeight.Bold))
            Text(sub, maxLines = 1, style = TextStyle(color = C.muted, fontSize = 11.sp))
        }
        if (plus != null) Box(GlanceModifier.size(38.dp).background(Fixed(acc)).cornerRadius(13.dp).clickable(open(ctx, plus)), contentAlignment = Alignment.Center) {
            Image(ImageProvider(R.drawable.w_plus), contentDescription = "Agregar tarea",
                colorFilter = ColorFilter.tint(if (acc.luminance() > .45f) Fixed(Color(0xFF161922)) else C.white), modifier = GlanceModifier.size(20.dp))
        }
    }
}

// ---------------- hábitos de hoy ----------------
class HabitsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val m = loadModel(context)
        provideContent { HabitsView(context, m) }
    }
}

@Composable
private fun HabitsView(ctx: Context, m: Model?) {
    if (m == null) { Empty(ctx, "Abre Mi Tablero una vez para ver aquí tus hábitos."); return }
    val acc = Color(accentOf(m)); val xs = m.habitsToday(); val n = xs.count { it.done }
    Column(GlanceModifier.fillMaxSize().background(C.surface).cornerRadius(20.dp).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Head(ctx, "Tus hábitos", if (xs.isEmpty()) "Crea el primero" else "$n hecho${if (n == 1) "" else "s"} hoy", "habits", acc, null)
        LazyColumn(GlanceModifier.fillMaxSize()) {
            itemsIndexed(xs, itemId = { i, _ -> i.toLong() }) { _, h ->
                Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(open(ctx, "habits")), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight()) {
                        Text(h.name, maxLines = 1, style = TextStyle(color = if (h.done) C.muted else C.fg, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                        Text(h.sub, maxLines = 1, style = TextStyle(color = if (h.done) Fixed(acc) else C.muted, fontSize = 11.sp))
                    }
                    // últimos 7 días, hoy al final
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        for (d in h.week) Box(GlanceModifier.padding(start = 4.dp)) {
                            Box(GlanceModifier.size(9.dp).background(if (d == 1) Fixed(acc) else if (d == 0) C.empty else C.cell).cornerRadius(5.dp)) {}
                        }
                    }
                }
            }
        }
    }
}

// ---------------- todas las tareas ----------------
/** Una línea de la lista: título de grupo o tarea. */
private class Line(val head: String?, val t: TaskRow?)
class TasksWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val m = loadModel(context)
        provideContent { TasksView(context, m) }
    }
}

@Composable
private fun TasksView(ctx: Context, m: Model?) {
    if (m == null) { Empty(ctx, "Abre Mi Tablero una vez para ver aquí tus tareas."); return }
    val acc = Color(accentOf(m)); val xs = m.tasks()
    val rows = ArrayList<Line>(); var g = -1
    for (t in xs) { if (t.group != g) { g = t.group; rows.add(Line(Model.GROUPS[g], null)) }; rows.add(Line(null, t)) }
    Column(GlanceModifier.fillMaxSize().background(C.surface).cornerRadius(20.dp).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Head(ctx, "Tus tareas", if (xs.isEmpty()) "Nada pendiente" else "${xs.size} pendiente${if (xs.size == 1) "" else "s"}", "tasks", acc, "new:task")
        if (xs.isEmpty()) {
            Box(GlanceModifier.fillMaxSize().clickable(open(ctx, "tasks")), contentAlignment = Alignment.Center) {
                Text("Todo al día. Toca + para agregar algo.", style = TextStyle(color = C.muted, fontSize = 13.sp))
            }
        } else LazyColumn(GlanceModifier.fillMaxSize()) {
            items(rows, itemId = { (it.head ?: it.t!!.id).hashCode().toLong() }) { r ->
                val t = r.t
                if (t == null) Text(r.head!!, style = TextStyle(color = if (r.head == Model.GROUPS[0]) C.bad else C.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.fillMaxWidth().padding(start = 2.dp, top = 6.dp, bottom = 2.dp))
                else Box(GlanceModifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    // la tira de la izquierda es el color de la tarea; el punto de la derecha, su importancia
                    Row(GlanceModifier.fillMaxWidth().background(C.cell).cornerRadius(10.dp).clickable(open(ctx, "task:" + t.id)), verticalAlignment = Alignment.CenterVertically) {
                        Box(GlanceModifier.width(5.dp).height(44.dp).background(Fixed(Color(t.color)))) {}
                        Column(GlanceModifier.defaultWeight().padding(horizontal = 9.dp, vertical = 5.dp)) {
                            Text(t.text, maxLines = 2, style = TextStyle(color = C.fg, fontSize = 13.sp))
                            Text(t.sub, maxLines = 1, style = TextStyle(color = if (t.late) C.bad else if (t.today) Fixed(acc) else C.muted, fontSize = 11.sp))
                        }
                        if (t.prio < 3) Box(GlanceModifier.padding(end = 11.dp)) {
                            Box(GlanceModifier.size(9.dp).background(if (t.prio == 1) C.bad else C.warn).cornerRadius(5.dp)) {}
                        }
                    }
                }
            }
        }
    }
}

class MonthWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = MonthWidget() }
class WeekWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = WeekWidget() }
class AreasWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = AreasWidget() }
class TasksWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TasksWidget() }
class HabitsWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = HabitsWidget() }
