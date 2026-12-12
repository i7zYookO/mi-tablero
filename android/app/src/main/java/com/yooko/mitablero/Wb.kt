package com.yooko.mitablero

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * Workblocks en Android: la notificación fija con el tiempo que queda (la cuenta regresiva la lleva el sistema,
 * no gasta batería) y la alarma al terminar cada estación, que suena hasta que la detienes, aunque la app esté cerrada.
 */
object Wb {
    private const val N_RUN = 3001
    private const val N_ALARM = 3002
    private const val ACT_FIRE = "com.yooko.mitablero.WB_FIN"
    private const val ACT_STOP = "com.yooko.mitablero.WB_STOP"

    private fun firePi(ctx: Context) = PendingIntent.getBroadcast(ctx, 31, Intent(ctx, WbReceiver::class.java).setAction(ACT_FIRE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun stopPi(ctx: Context) = PendingIntent.getBroadcast(ctx, 32, Intent(ctx, WbReceiver::class.java).setAction(ACT_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun state(ctx: Context): JSONObject? = Store.prefs(ctx).getString("wb", null)?.let { try { JSONObject(it) } catch (e: Exception) { null } }

    /** La página manda el estado del workflow cada vez que cambia. */
    fun sync(ctx: Context, json: String) {
        Store.prefs(ctx).edit().putString("wb", json).apply()
        apply(ctx, JSONObject(json))
    }

    fun reschedule(ctx: Context) { state(ctx)?.let { apply(ctx, it) } }

    private fun apply(ctx: Context, o: JSONObject) {
        val am = ctx.getSystemService(AlarmManager::class.java); val nm = ctx.getSystemService(NotificationManager::class.java)
        val s = o.optString("s"); val end = o.optLong("end")
        am.cancel(firePi(ctx))
        if (s == "run" && end > System.currentTimeMillis()) {
            try { am.setAlarmClock(AlarmManager.AlarmClockInfo(end, Alarms.openIntent(ctx, "wb", 3100)), firePi(ctx)) }
            catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, firePi(ctx)) }
        }
        if (s == "none" || s == "idle" || s.isEmpty()) { nm.cancel(N_RUN); return }
        showRun(ctx, o)
    }

    private fun showRun(ctx: Context, o: JSONObject) {
        if (!Alarms.canNotify(ctx)) return
        val s = o.optString("s"); val title = o.optString("title"); val name = o.optString("name"); val next = o.optString("next")
        val i = o.optInt("i") + 1; val total = o.optInt("total")
        val b = Notification.Builder(ctx, App.CH_WB_RUN).setSmallIcon(R.drawable.w_check).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(Alarms.openIntent(ctx, "wb", 3101)).setCategory(Notification.CATEGORY_PROGRESS)
            .setColor(Model.parseColor(Store.snapshot(ctx)?.optString("accent"), 0xFF1F6F5C.toInt()))
        when (s) {
            "run" -> b.setContentTitle("▶ $name").setContentText("$title · estación $i de $total")
                .setUsesChronometer(true).setChronometerCountDown(true).setWhen(o.optLong("end")).setShowWhen(true)
            "pause" -> b.setContentTitle("⏸ $name en pausa").setContentText("Quedan ${clock(o.optLong("left"))} · $title")
            "ready" -> b.setContentTitle("Siguiente: $name").setContentText("Toca para iniciarla · $title")
            "done" -> b.setContentTitle("✓ $title terminado").setContentText("Toca para finalizarlo o repetirlo")
            else -> return
        }
        try { ctx.getSystemService(NotificationManager::class.java).notify(N_RUN, b.build()) } catch (e: SecurityException) { }
    }

    /** Terminó la estación: suena la alarma (se repite hasta que la detengas) y la notificación fija dice qué sigue. */
    fun fire(ctx: Context) {
        val o = state(ctx) ?: return
        if (o.optString("s") != "run") return
        val name = o.optString("name"); val next = o.optString("next")
        val after = JSONObject(o.toString()).put("end", 0)
        if (next.isNotEmpty()) after.put("s", "ready").put("i", o.optInt("i") + 1).put("name", next).put("next", "")
        else after.put("s", "done")
        Store.prefs(ctx).edit().putString("wb", after.toString()).apply()
        showRun(ctx, after)
        if (!Alarms.canNotify(ctx)) return
        val n = Notification.Builder(ctx, AlarmSound.channel(ctx)).setSmallIcon(R.drawable.w_bell)
            .setContentTitle("⏰ Terminó $name")
            .setContentText(if (next.isNotEmpty()) "Siguiente: $next. Entra para iniciarla." else "¡Terminaste todo el workflow!")
            .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true)
            .setContentIntent(Alarms.openIntent(ctx, "wb", 3102)).setDeleteIntent(stopPi(ctx))
            .addAction(Notification.Action.Builder(null, "Detener alarma", stopPi(ctx)).build())
            .setFullScreenIntent(Alarms.openIntent(ctx, "wb", 3103), false)
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        try { ctx.getSystemService(NotificationManager::class.java).notify(N_ALARM, n) } catch (e: SecurityException) { }
    }

    fun stopAlarm(ctx: Context) { ctx.getSystemService(NotificationManager::class.java).cancel(N_ALARM) }
    fun ringing(ctx: Context): Boolean = try { ctx.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == N_ALARM } } catch (e: Exception) { false }

    private fun clock(ms: Long): String { val s = (ms + 999) / 1000; val h = s / 3600; val m = s % 3600 / 60
        return (if (h > 0) "$h:" + m.toString().padStart(2, '0') else "$m") + ":" + (s % 60).toString().padStart(2, '0') }

    class WbReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) { ACT_FIRE -> fire(ctx.applicationContext); ACT_STOP -> stopAlarm(ctx.applicationContext) }
        }
    }
}
