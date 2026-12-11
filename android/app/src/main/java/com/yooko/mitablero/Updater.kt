package com.yooko.mitablero

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Revisa (máximo cada 6 horas) si hay una versión nueva del APK publicada en GitHub. */
object Updater {
    const val LATEST = "https://github.com/i7zYookO/mi-tablero/releases/latest/download/MiTablero.apk"
    fun check(ctx: Context) {
        val sp = Store.prefs(ctx); val now = System.currentTimeMillis()
        if (Store.paused(ctx) || now - sp.getLong("updAt", 0) < 6 * 3_600_000L) return
        val c = URL("https://api.github.com/repos/i7zYookO/mi-tablero/releases/latest").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 8000; c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) return
            val tag = JSONObject(c.inputStream.bufferedReader().readText()).optString("tag_name")
            val code = tag.substringAfterLast('.').toIntOrNull() ?: return
            sp.edit().putLong("updAt", now).putInt("updCode", code).putString("updName", tag.removePrefix("v")).apply()
        } catch (e: Exception) { } finally { c.disconnect() }
    }
    fun json(ctx: Context): String {
        val sp = Store.prefs(ctx)
        return if (sp.getInt("updCode", 0) > BuildConfig.VERSION_CODE) JSONObject().put("version", sp.getString("updName", "")).put("url", LATEST).toString() else ""
    }
}
