package com.yooko.mitablero

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Cuántos datos de internet usa la app, por hora. Android lleva la cuenta de lo que usa cada app;
 * aquí se toma una "foto" del contador seguido (con la app abierta, cada minuto) y la diferencia
 * se anota en la hora actual, separando datos móviles y wifi.
 */
object DataUsage {
    private fun p(ctx: Context) = ctx.getSharedPreferences("datos", Context.MODE_PRIVATE)

    @Synchronized fun sample(ctx: Context) {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid); val tx = TrafficStats.getUidTxBytes(uid)
        if (rx < 0 || tx < 0) return
        val total = rx + tx
        val sp = p(ctx); val boot = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val lastBoot = sp.getLong("boot", 0); val last = sp.getLong("last", -1)
        val e = sp.edit()
        // si el teléfono se reinició, el contador empezó de cero
        val delta = if (last < 0 || Math.abs(boot - lastBoot) > 60_000 || total < last) 0L else total - last
        if (delta > 0) {
            val k = LocalDateTime.now().let { it.toLocalDate().toString() + "-" + it.hour.toString().padStart(2, '0') }
            val mobile = metered(ctx)
            e.putLong("$k-t", sp.getLong("$k-t", 0) + delta)
            if (mobile) e.putLong("$k-m", sp.getLong("$k-m", 0) + delta) else e.putLong("$k-w", sp.getLong("$k-w", 0) + delta)
        }
        e.putLong("last", total).putLong("boot", boot)
        // solo se guardan los últimos 3 días
        val cut = LocalDate.now().minusDays(3).toString()
        for (k in sp.all.keys) if (Regex("^\\d{4}-\\d{2}-\\d{2}-\\d{2}-[tmw]$").matches(k) && k.substring(0, 10) < cut) e.remove(k)
        e.apply()
    }

    private fun metered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || cm.isActiveNetworkMetered
    }

    fun today(ctx: Context): JSONObject {
        sample(ctx)
        val sp = p(ctx); val d = LocalDate.now().toString()
        val hours = JSONArray(); var t = 0L; var m = 0L; var w = 0L
        for (h in 0..23) {
            val k = d + "-" + h.toString().padStart(2, '0')
            val ht = sp.getLong("$k-t", 0); val hm = sp.getLong("$k-m", 0); val hw = sp.getLong("$k-w", 0)
            t += ht; m += hm; w += hw
            hours.put(JSONObject().put("t", ht).put("m", hm).put("w", hw))
        }
        return JSONObject().put("total", t).put("mobile", m).put("wifi", w).put("hours", hours)
            .put("note", "Cuenta todo lo que usa la app, también widgets y avisos en segundo plano. Lo que use con la app cerrada se anota en la hora en que vuelve a medir.")
    }
}
