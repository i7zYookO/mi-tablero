package com.yooko.mitablero

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

/** Notificaciones hechas en el teléfono: llegan a su hora aunque no haya internet. */
object Alarms {
    private const val ACTION = "com.yooko.mitablero.ALARM"

    fun canNotify(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }
    fun exactOk(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun pi(ctx: Context, type: String, key: String, extra: (Intent) -> Unit = {}): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION).setData(Uri.parse("tablero://alarma/" + Uri.encode(type + "|" + key)))
            .putExtra("type", type).putExtra("key", key)
        extra(i)
        return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun set(ctx: Context, at: LocalDateTime, p: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (exactOk(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
    }

    private fun nextAt(hhmm: String, def: String): LocalDateTime {
        val t = try { LocalTime.parse(hhmm.padStart(5, '0')) } catch (e: Exception) { LocalTime.parse(def) }
        val now = LocalDateTime.now(); var at = LocalDate.now().atTime(t)
        if (!at.isAfter(now)) at = at.plusDays(1)
        return at
    }

    private fun plus30(hhmm: String): String = try { LocalTime.parse(hhmm.padStart(5, '0')).plusMinutes(30).toString() } catch (e: Exception) { "06:30" }

    /** Vuelve a programar todo con los datos de ahora. Se llama al cambiar algo, al prender el teléfono y cada medianoche. */
    @Synchronized fun scheduleAll(ctx: Context) {
        val prefs = Store.prefs(ctx); val am = ctx.getSystemService(AlarmManager::class.java)
        val old = prefs.getStringSet("alarms", emptySet())!!.toMutableSet()
        val now = HashSet<String>()
        fun add(type: String, key: String, at: LocalDateTime, extra: (Intent) -> Unit = {}) {
            set(ctx, at, pi(ctx, type, key, extra)); now.add("$type|$key")
        }
        // medianoche: cambia el día en los widgets y se reprograma todo
        add("midnight", "m", LocalDate.now().plusDays(1).atStartOfDay().plusSeconds(5))
        val m = Model.load(ctx)
        if (m != null) {
            val p = m.prefs
            if (p.optBoolean("notifOn", true)) {
                if (p.optBoolean("morningOn", true)) add("morning", "m", nextAt(m.str(p, "morning"), "06:00"))
                if (p.optBoolean("eveningOn", true)) add("evening", "e", nextAt(m.str(p, "evening"), "20:45"))
                // tareas vencidas: se revisa cada día 30 min después del resumen de la mañana; avisa si pasaron 2 días desde la última vez
                if (p.optBoolean("overdueOn", true)) add("overdue", "o", nextAt(plus30(m.str(p, "morning")), "06:30"))
                for (r in m.reminders(LocalDateTime.now(), 8).take(60)) add("remind", r.key, r.at) { it.putExtra("title", r.title).putExtra("body", r.body).putExtra("nav", r.nav) }
            }
        }
        // los que pospusiste con el botón de la notificación (se guardan para que sobrevivan a un reinicio)
        val sn = snoozed(ctx); val keep = JSONObject(); val t0 = System.currentTimeMillis()
        for (k in sn.keys().asSequence().toList()) {
            val o = sn.optJSONObject(k) ?: continue; val at = o.optLong("at"); if (at <= t0) continue
            keep.put(k, o)
            add("later", k, LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), ZoneId.systemDefault())) { it.putExtra("title", o.optString("title")).putExtra("body", o.optString("body")).putExtra("nav", o.optString("nav")) }
        }
        prefs.edit().putString("snooze", keep.toString()).apply()
        for (k in old - now) {
            val (type, key) = k.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            am.cancel(pi(ctx, type, key))
        }
        prefs.edit().putStringSet("alarms", now).apply()
    }

    private fun snoozed(ctx: Context): JSONObject = try { JSONObject(Store.prefs(ctx).getString("snooze", "{}")!!) } catch (e: Exception) { JSONObject() }

    /** Botón "Posponer 1 h" de un recordatorio. */
    @Synchronized fun snooze(ctx: Context, key: String, i: Intent) {
        val s = snoozed(ctx)
        s.put(key, JSONObject().put("at", System.currentTimeMillis() + 3_600_000L).put("title", i.getStringExtra("title") ?: "Recordatorio")
            .put("body", i.getStringExtra("body") ?: "").put("nav", i.getStringExtra("nav") ?: "dash"))
        Store.prefs(ctx).edit().putString("snooze", s.toString()).commit()
        ctx.getSystemService(NotificationManager::class.java).cancel(i.getIntExtra("nid", 0))
    }

    fun remindId(key: String) = 2000 + (key.hashCode() and 0x3fffffff) % 100000

    fun remind(ctx: Context, key: String, title: String, body: String, nav: String) {
        val id = remindId(key)
        val later = pi(ctx, "snooze", key) { it.putExtra("title", title).putExtra("body", body).putExtra("nav", nav).putExtra("nid", id) }
        notify(ctx, id, App.CH_REMIND, title, body, emptyList(), nav, R.drawable.w_bell,
            listOf(Notification.Action.Builder(null, "Posponer 1 h", later).build(),
                Notification.Action.Builder(null, "Abrir", openIntent(ctx, nav, id)).build()))
    }

    private fun accent(ctx: Context) = Model.parseColor(Store.snapshot(ctx)?.optString("accent"), 0xFF1F6F5C.toInt())

    /** Círculo del color de tu app con el dibujo del aviso (el sol, la luna, la campana…). */
    private fun badge(ctx: Context, icon: Int, color: Int): Bitmap {
        val n = 128; val bm = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(bm)
        c.drawCircle(n / 2f, n / 2f, n / 2f, Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color })
        val light = android.graphics.Color.luminance(color) > .45f
        ctx.getDrawable(icon)?.mutate()?.let { it.setTint(if (light) 0xFF161922.toInt() else -1); it.setBounds(34, 34, n - 34, n - 34); it.draw(c) }
        return bm
    }

    /** El texto largo con los títulos de cada parte en negritas. */
    private fun rich(text: String, lines: List<String>): CharSequence {
        val b = SpannableStringBuilder(text)
        for (l in lines) {
            val h = l.startsWith(Model.HEAD); b.append(if (h) "\n\n" else "\n")
            val s = b.length; b.append(l.removePrefix(Model.HEAD))
            if (h) b.setSpan(StyleSpan(Typeface.BOLD), s, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    fun openIntent(ctx: Context, nav: String, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).setData(Uri.parse("tablero:nav/" + Uri.encode(nav)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun notify(ctx: Context, id: Int, channel: String, title: String, text: String, lines: List<String>, nav: String,
               icon: Int = R.drawable.w_check, actions: List<Notification.Action> = emptyList()) {
        if (!canNotify(ctx)) return
        val col = accent(ctx)
        val b = Notification.Builder(ctx, channel)
            .setSmallIcon(icon).setLargeIcon(badge(ctx, icon, col))
            .setContentTitle(title).setContentText(text)
            .setContentIntent(openIntent(ctx, nav, id))
            .setAutoCancel(true)
            .setCategory(if (channel == App.CH_REMIND) Notification.CATEGORY_REMINDER else Notification.CATEGORY_EVENT)
            .setColor(col).setShowWhen(true)
        for (a in actions) b.addAction(a)
        if (lines.isNotEmpty()) b.setStyle(Notification.BigTextStyle().bigText(rich(text, lines)))
        try { ctx.getSystemService(NotificationManager::class.java).notify(id, b.build()) } catch (e: SecurityException) { }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val res = goAsync()
        App.scope.launch {
            try { handle(ctx.applicationContext, intent) } catch (e: Exception) { } finally {
                try { Alarms.scheduleAll(ctx.applicationContext) } catch (e: Exception) { }
                res.finish()
            }
        }
    }

    private suspend fun handle(ctx: Context, intent: Intent) {
        val type = intent.getStringExtra("type") ?: return
        val key = intent.getStringExtra("key") ?: ""
        DataUsage.sample(ctx)
        when (type) {
            "midnight" -> { Widgets.updateAll(ctx); Health.maybeWarn(ctx) }
            "morning", "evening" -> {
                // si la app está cerrada, primero trae lo último de la nube (máx. 8 s; si no hay señal, usa lo guardado)
                withTimeoutOrNull(8000) { Sync.refresh(ctx) }
                val m = Model.load(ctx) ?: return
                if (!m.prefs.optBoolean("notifOn", true)) return
                val s = if (type == "morning") m.morning() else m.evening()
                Alarms.notify(ctx, if (type == "morning") 1001 else 1002, App.CH_SUMMARY, s.title, s.text, s.lines, if (type == "morning") "dash" else "areas",
                    if (type == "morning") R.drawable.w_sun else R.drawable.w_moon)
                Widgets.updateAll(ctx)
            }
            "overdue" -> {
                withTimeoutOrNull(8000) { Sync.refresh(ctx) }
                val m = Model.load(ctx) ?: return
                if (!m.prefs.optBoolean("notifOn", true) || !m.prefs.optBoolean("overdueOn", true)) return
                val xs = m.overdue(); if (xs.isEmpty()) return
                val sp = Store.prefs(ctx)
                val last = maxOf(m.prefs.optLong("overdueAt", 0L), sp.getLong("overdueLast", 0L))
                if (last > 0) {
                    val lastDay = java.time.Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()).toLocalDate()
                    if (java.time.temporal.ChronoUnit.DAYS.between(lastDay, LocalDate.now()) < 2) return
                }
                sp.edit().putLong("overdueLast", System.currentTimeMillis()).apply()
                val n = xs.size
                Alarms.notify(ctx, 1003, App.CH_OVERDUE, "Tienes $n tarea${if (n > 1) "s" else ""} vencida${if (n > 1) "s" else ""}",
                    "Complétala${if (n > 1) "s" else ""} o reagéndala${if (n > 1) "s" else ""}. Te lo recuerdo cada 2 días.", xs.take(12), "overdue", R.drawable.w_alert)
            }
            "snooze" -> Alarms.snooze(ctx, key, intent)
            "remind", "later" -> {
                val m = Model.load(ctx)
                if (m != null && (!m.prefs.optBoolean("notifOn", true) || !m.stillDue(key))) return
                Alarms.remind(ctx, key, intent.getStringExtra("title") ?: "Recordatorio", intent.getStringExtra("body") ?: "", intent.getStringExtra("nav") ?: "dash")
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val res = goAsync()
        App.scope.launch {
            try { Alarms.scheduleAll(ctx.applicationContext); Wb.reschedule(ctx.applicationContext); Widgets.updateAll(ctx.applicationContext); Sync.schedulePeriodic(ctx.applicationContext) }
            catch (e: Exception) { } finally { res.finish() }
        }
    }
}
