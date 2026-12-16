package com.yooko.mitablero

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.WebResourceResponse
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizaciones:
 * 1) La APK nueva (cambios de Android): se revisa al abrir la app (máx. cada 15 min). Con un toque se descarga
 *    y se abre el instalador de Android (Android no deja instalar en silencio fuera de la Play Store).
 * 2) La página (index.html): se baja sola de GitHub y se usa en lugar de la que trae la APK. Así los cambios
 *    de la app llegan sin reinstalar. Mismo origen (appassets…), así que tus datos guardados no cambian.
 */
object Updater {
    const val REPO = "i7zYookO/mi-tablero"
    const val LATEST = "https://github.com/$REPO/releases/latest/download/MiTablero.apk"
    private const val EVERY = 15 * 60_000L

    private fun get(url: String, accept: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "MiTablero-Android")
        if (accept != null) c.setRequestProperty("Accept", accept)
        return c
    }

    fun check(ctx: Context, force: Boolean = false) {
        val sp = Store.prefs(ctx); val now = System.currentTimeMillis()
        if (Store.paused(ctx) || (!force && now - sp.getLong("updAt", 0) < EVERY)) return
        sp.edit().putLong("updAt", now).apply()
        val c = get("https://api.github.com/repos/$REPO/releases/latest", "application/vnd.github+json")
        try {
            if (c.responseCode == 200) {
                val tag = JSONObject(c.inputStream.bufferedReader().readText()).optString("tag_name")
                val code = tag.substringAfterLast('.').toIntOrNull()
                if (code != null) sp.edit().putInt("updCode", code).putString("updName", tag.removePrefix("v")).apply()
            }
        } catch (e: Exception) { } finally { c.disconnect() }
        try { checkWeb(ctx) } catch (e: Exception) { }
    }

    fun json(ctx: Context): String {
        val sp = Store.prefs(ctx); val o = JSONObject()
        if (sp.getInt("updCode", 0) > BuildConfig.VERSION_CODE) o.put("version", sp.getString("updName", "")).put("url", LATEST).put("install", true)
        if (sp.getBoolean("webNew", false)) o.put("web", true)
        return if (o.length() == 0) "" else o.toString()
    }

    // ---------- 1) instalar la APK nueva con un toque ----------
    @Volatile var progress = -1
    fun install(a: Activity, onProgress: (Int) -> Unit) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            // la primera vez Android pide permitir "instalar apps desconocidas" para Mi Tablero
            a.runOnUiThread {
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName))) } catch (e: Exception) { }
            }
            onProgress(-2); return
        }
        if (progress >= 0) return
        progress = 0; onProgress(0)
        val dir = File(a.cacheDir, "apk").apply { mkdirs() }
        val f = File(dir, "MiTablero.apk"); val tmp = File(dir, "descarga.tmp")
        var c: HttpURLConnection? = null
        try {
            c = get(LATEST)
            if (c.responseCode != 200) throw Exception("http " + c.responseCode)
            val total = c.contentLengthLong
            c.inputStream.use { inp -> tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var n: Int; var got = 0L; var last = -1
                while (inp.read(buf).also { n = it } >= 0) {
                    out.write(buf, 0, n); got += n
                    if (total > 0) { val p = (got * 100 / total).toInt(); if (p != last) { last = p; progress = p; onProgress(p) } }
                }
            } }
            if (tmp.length() < 500_000) throw Exception("archivo incompleto")
            f.delete(); tmp.renameTo(f)
            val uri = FileProvider.getUriForFile(a, a.packageName + ".files", f)
            a.runOnUiThread {
                try {
                    a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { }
            }
            onProgress(100)
        } catch (e: Exception) { tmp.delete(); onProgress(-1) } finally { c?.disconnect(); progress = -1 }
    }

    // ---------- 2) la página se actualiza sola ----------
    private val WEB_FILES = listOf("index.html", "firebase-config.js")
    private fun webDir(ctx: Context) = File(ctx.filesDir, "webupd")

    /** Si instalaste otra APK, lo que se bajó antes puede ser más viejo que lo que trae: se descarta. */
    private fun webValid(ctx: Context): Boolean {
        val sp = Store.prefs(ctx)
        if (sp.getInt("webApk", 0) != BuildConfig.VERSION_CODE) { webDir(ctx).deleteRecursively(); sp.edit().remove("webSha").remove("webNew").putInt("webApk", BuildConfig.VERSION_CODE).apply(); return false }
        return File(webDir(ctx), "index.html").exists()
    }

    private fun checkWeb(ctx: Context) {
        webValid(ctx)
        val sp = Store.prefs(ctx)
        val c = get("https://api.github.com/repos/$REPO/commits/main", "application/vnd.github.sha")
        val sha = try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText().trim() else null } catch (e: Exception) { null } finally { c.disconnect() }
        if (sha == null || !Regex("^[0-9a-f]{40}$").matches(sha)) return
        val have = sp.getString("webSha", null) ?: BuildConfig.WEB_SHA
        if (sha == have) return
        val tmp = File(ctx.filesDir, "webupd.tmp").apply { deleteRecursively(); mkdirs() }
        for (name in WEB_FILES) {
            val d = get("https://raw.githubusercontent.com/$REPO/$sha/$name")
            try {
                if (d.responseCode != 200) { tmp.deleteRecursively(); return }
                File(tmp, name).outputStream().use { o -> d.inputStream.use { it.copyTo(o) } }
            } catch (e: Exception) { tmp.deleteRecursively(); return } finally { d.disconnect() }
        }
        // que de verdad sea la app (no una página de error) antes de usarla
        val idx = File(tmp, "index.html").readText()
        if (idx.length < 100_000 || !idx.contains("TableroNative") || !idx.trimEnd().endsWith("</html>")) { tmp.deleteRecursively(); return }
        val dir = webDir(ctx); dir.deleteRecursively(); tmp.renameTo(dir)
        sp.edit().putString("webSha", sha).putBoolean("webNew", true).putInt("webApk", BuildConfig.VERSION_CODE).apply()
    }

    fun webApplied(ctx: Context) { Store.prefs(ctx).edit().putBoolean("webNew", false).apply() }

    /** Para la WebView: si hay una versión bajada de un archivo, se usa esa; si no, la que trae la APK. */
    fun serve(ctx: Context, path: String): WebResourceResponse? {
        val name = path.removePrefix("web/")
        if (name !in WEB_FILES || !webValid(ctx)) return null
        val f = File(webDir(ctx), name); if (!f.exists()) return null
        if (name == "index.html") webApplied(ctx)
        val mime = if (name.endsWith(".html")) "text/html" else "application/javascript"
        return WebResourceResponse(mime, "utf-8", FileInputStream(f))
    }
}
