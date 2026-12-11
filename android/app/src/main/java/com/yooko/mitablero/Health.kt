package com.yooko.mitablero

import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/** Revisa los ajustes del teléfono que hacen falta para que avisos y widgets lleguen a tiempo (pensado en Xiaomi / HyperOS). */
object Health {
    val xiaomi: Boolean get() = listOf(Build.MANUFACTURER, Build.BRAND).any { it.equals("xiaomi", true) || it.equals("poco", true) || it.equals("redmi", true) }

    private fun batteryOk(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    private fun bgDataOk(ctx: Context) = ctx.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED

    /** Inicio automático de Xiaomi: no hay forma oficial de leerlo; se intenta con la de MIUI y si no, se recuerda si ya lo abriste. */
    private fun autostart(ctx: Context): Boolean? = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        (m.invoke(ops, 10008, ctx.applicationInfo.uid, ctx.packageName) as Int) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { null }

    fun json(ctx: Context): JSONObject {
        val sp = Store.prefs(ctx); val items = JSONArray()
        fun add(id: String, title: String, desc: String, ok: Boolean, need: Boolean, always: Boolean = false) =
            items.put(JSONObject().put("id", id).put("title", title).put("desc", desc).put("ok", ok).put("need", need).put("always", always))
        val notif = Alarms.canNotify(ctx)
        add("notif", "Permiso de notificaciones", if (notif) "Listo." else "Sin esto no te llega ningún aviso.", notif, true)
        add("exact", "Alarmas a la hora exacta", if (Alarms.exactOk(ctx)) "Listo: los avisos llegan al minuto." else "Sin esto los avisos pueden llegar tarde.", Alarms.exactOk(ctx), true)
        add("battery", "Batería sin restricciones", if (batteryOk(ctx)) "Listo." else "Android puede dormir la app y retrasar avisos y widgets.", batteryOk(ctx), true)
        if (xiaomi) {
            val a = autostart(ctx); val aOk = a ?: sp.getBoolean("fix_autostart", false)
            add("autostart", "Inicio automático (Xiaomi)", if (a == null) "Actívalo para Mi Tablero. Xiaomi no deja revisarlo, así que confírmalo tú." else if (a) "Listo." else "Sin esto, al reiniciar el celular no se programan tus avisos.", aOk, true, true)
            val mOk = sp.getBoolean("fix_miui_battery", false)
            add("miui_battery", "Ahorro de batería de Xiaomi", "En Mi Tablero elige \"Sin restricciones\"." + if (mOk) " (ya lo abriste)" else "", mOk, false, true)
        }
        add("bgdata", "Datos en segundo plano", if (bgDataOk(ctx)) "Listo." else "El ahorro de datos no deja que los widgets se pongan al día con la app cerrada.", bgDataOk(ctx), false)
        return JSONObject().put("notif", notif).put("items", items)
    }

    fun fix(a: Activity, id: String) {
        val pkg = a.packageName
        val sp = Store.prefs(a).edit()
        fun go(vararg intents: Intent): Boolean { for (i in intents) try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (e: Exception) { }; return false }
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        when (id) {
            "notif" -> if (Build.VERSION.SDK_INT >= 33 && a is MainActivity && !a.shouldShowNotifRationaleDenied()) a.askNotifications()
                else go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg), details)
            "exact" -> if (Build.VERSION.SDK_INT >= 31) go(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$pkg")), details)
            "battery" -> go(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), details)
            "autostart" -> { sp.putBoolean("fix_autostart", true)
                go(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")), details) }
            "miui_battery" -> { sp.putBoolean("fix_miui_battery", true)
                go(Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
                    .putExtra("package_name", pkg).putExtra("package_label", a.getString(R.string.app_name)), details) }
            "bgdata" -> go(Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.parse("package:$pkg")), details)
        }
        sp.apply()
    }

    /** Si falta algo importante, avisa con una notificación (máximo cada 3 días). */
    fun maybeWarn(ctx: Context) {
        val bad = json(ctx).getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.getBoolean("ok") && it.getBoolean("need") && it.getString("id") != "notif" } }
        if (bad.isEmpty()) return
        val sp = Store.prefs(ctx); val now = System.currentTimeMillis()
        if (now - sp.getLong("warnAt", 0) < 3 * 86_400_000L) return
        sp.edit().putLong("warnAt", now).apply()
        Alarms.notify(ctx, 900, App.CH_SYSTEM, "A Mi Tablero le falta${if (bad.size > 1) "n ${bad.size} ajustes" else " un ajuste"}",
            "Tócame para arreglarlo y que tus avisos y widgets lleguen a tiempo.", bad.map { "• " + it.getString("title") }, "settings:notif")
    }
}
