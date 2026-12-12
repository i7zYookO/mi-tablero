package com.yooko.mitablero

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * El sonido de la alarma de los workflows. Android fija el sonido de cada canal de notificación al crearlo,
 * así que cada sonido tiene su propio canal: al cambiarlo se usa (o se crea) el canal de ese sonido.
 * Opciones: "sys" (la alarma del celular, la de siempre), "t01"…"t12" (los de la app) o uno que elijas del celular.
 */
object AlarmSound {
    const val COUNT = 12
    private val ATTR = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var preview: Ringtone? = null
    private val main = Handler(Looper.getMainLooper())

    fun id(ctx: Context): String = Store.prefs(ctx).getString("alarmSound", "sys") ?: "sys"

    fun json(ctx: Context): String {
        val p = Store.prefs(ctx)
        return JSONObject().put("id", id(ctx)).put("title", p.getString("alarmTitle", "") ?: "").toString()
    }

    private fun uriOf(ctx: Context, id: String): Uri? = when {
        id.matches(Regex("t\\d\\d")) -> Uri.parse("android.resource://${ctx.packageName}/raw/alarm_${id.substring(1)}")
        id.startsWith("uri:") -> Uri.parse(id.substring(4))
        else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
    }

    /** Canal que corresponde al sonido elegido; se crea si hace falta. El de "sys" es el canal de siempre. */
    fun channel(ctx: Context): String {
        val id = id(ctx)
        if (id == "sys") return App.CH_WB_ALARM
        val ch = App.CH_WB_ALARM + "_" + (if (id.startsWith("uri:")) "c" + Integer.toHexString(id.hashCode()) else id)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(ch) == null) {
            nm.createNotificationChannel(NotificationChannel(ch, "Alarma de workblocks", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Suena al terminar cada estación, hasta que la detengas"
                setSound(uriOf(ctx, id), ATTR)
                enableVibration(true); vibrationPattern = longArrayOf(0, 600, 400, 600); setBypassDnd(true)
            })
        }
        return ch
    }

    fun set(ctx: Context, id: String, title: String = "") {
        val ok = id == "sys" || id.startsWith("uri:") || id.matches(Regex("t(0[1-9]|1[0-2])"))
        if (!ok) return
        Store.prefs(ctx).edit().putString("alarmSound", id).putString("alarmTitle", title).apply()
        val keep = channel(ctx)
        // quita los canales de sonidos que ya no usas (solo son ajustes de sonido, no hay datos)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.notificationChannels.filter { it.id.startsWith(App.CH_WB_ALARM + "_") && it.id != keep }.forEach { nm.deleteNotificationChannel(it.id) }
    }

    /** Escuchar unos segundos el sonido (para los del celular; los de la app los toca la página). */
    fun preview(ctx: Context, id: String) {
        stopPreview()
        val r = try { RingtoneManager.getRingtone(ctx, uriOf(ctx, id)) } catch (e: Exception) { null } ?: return
        r.audioAttributes = ATTR
        preview = r; try { r.play() } catch (e: Exception) { }
        main.postDelayed({ stopPreview() }, 4000)
    }

    fun stopPreview() { main.removeCallbacksAndMessages(null); try { preview?.stop() } catch (e: Exception) { }; preview = null }

    fun titleOf(ctx: Context, uri: Uri): String = try { RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx) ?: "Sonido del celular" } catch (e: Exception) { "Sonido del celular" }
}
