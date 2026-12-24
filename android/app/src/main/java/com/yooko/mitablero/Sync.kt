package com.yooko.mitablero

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Cuando la app está cerrada: trae tus datos de la nube (solo lectura) para que widgets y avisos
 * estén al día aunque hayas cambiado algo desde la PC. Nunca escribe ni borra nada en la nube.
 */
object Sync {
    private const val API_KEY = "AIzaSyAsZIHjM1HiKlBMiID3slOuNqVPeOHDS5c"
    private const val PROJECT = "mi-tablero-2041e"
    private val mutex = Mutex()
    @Volatile private var idToken: String? = null
    @Volatile private var idExp = 0L

    fun schedulePeriodic(ctx: Context) {
        // cada hora, solo con wifi (para no gastar tus datos móviles)
        val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("nube", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** true si trajo datos nuevos. */
    suspend fun refresh(ctx: Context): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (Store.paused(ctx) || MainActivity.visible || !online(ctx)) return@withContext false
            // si en el teléfono hay cambios que aún no suben, lo del teléfono es lo más nuevo: no se toca
            if (Store.pending(ctx) > 0) return@withContext false
            val uid = Store.uid(ctx) ?: return@withContext false
            val tok = token(ctx) ?: return@withContext false
            try {
                val base = "users/$uid"
                val snap = JSONObject()
                val pr = doc(tok, base, listOf("morning", "evening", "morningOn", "eveningOn", "notifOn", "name")) ?: JSONObject()
                val old = Store.snapshot(ctx)
                snap.put("v", 1).put("at", System.currentTimeMillis()).put("pending", 0)
                snap.put("projects", coll(tok, "$base/projects", listOf("name", "color", "archived", "next", "nextDue", "updatedAt", "order")))
                snap.put("items", coll(tok, "$base/items", listOf("kind", "text", "project", "due", "done", "doneAt", "prio", "remindAt", "createdAt", "note", "color")))
                snap.put("habits", coll(tok, "$base/habits", null))
                snap.put("steps", coll(tok, "$base/steps", listOf("project", "text", "at", "cancelled")))
                val j = coll(tok, "$base/journal", listOf("week"))
                val jl = JSONObject(); for (k in j.keys()) { jl.put(k, JSONObject().put("w", if (hasWeek(j.optJSONObject(k)?.optJSONObject("week"))) 1 else 0)) }
                snap.put("journal", jl)
                snap.put("money", coll(tok, "$base/money", listOf("type", "amount", "date", "cat")))
                snap.put("prefs", JSONObject()
                    .put("morning", pr.optString("morning").ifEmpty { "06:00" }).put("evening", pr.optString("evening").ifEmpty { "20:45" })
                    .put("morningOn", pr.optBoolean("morningOn", true)).put("eveningOn", pr.optBoolean("eveningOn", true))
                    .put("notifOn", pr.optBoolean("notifOn", true)).put("name", old?.optJSONObject("prefs")?.optString("name") ?: pr.optString("name")))
                old?.optJSONObject("calFilter")?.let { snap.put("calFilter", it) }
                old?.optString("accent")?.let { snap.put("accent", it) }
                // por si la app se abrió mientras tanto y guardó algo más nuevo
                if (MainActivity.visible || Store.pending(ctx) > 0) return@withContext false
                Store.save(ctx, snap.toString())
                true
            } catch (e: Exception) { false }
        }
    }

    private fun hasWeek(w: JSONObject?): Boolean {
        if (w == null) return false
        for (k in listOf("good", "bad", "improve", "energy")) { val v = w.opt(k); if (v != null && v != JSONObject.NULL && v.toString().isNotEmpty() && v != false) return true }
        w.optJSONArray("next")?.let { for (i in 0 until it.length()) if (it.optString(i).isNotEmpty()) return true }
        val it = w.keys(); while (it.hasNext()) { val v = w.opt(it.next()); if (v is String && v.isNotBlank()) return true }
        return false
    }

    private fun token(ctx: Context): String? {
        val now = System.currentTimeMillis()
        idToken?.let { if (now < idExp - 60_000) return it }
        val rt = Store.refreshToken(ctx) ?: return null
        val c = URL("https://securetoken.googleapis.com/v1/token?key=$API_KEY").openConnection() as HttpURLConnection
        return try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(("grant_type=refresh_token&refresh_token=" + URLEncoder.encode(rt, "UTF-8")).toByteArray()) }
            if (c.responseCode != 200) {
                // 400 = la sesión se cerró o se revocó: hay que volver a entrar desde la app
                if (c.responseCode == 400) Store.prefs(ctx).edit().remove("rt").apply()
                return null
            }
            val r = JSONObject(c.inputStream.bufferedReader().readText())
            val nrt = r.optString("refresh_token"); if (nrt.isNotEmpty() && nrt != rt) Store.saveRefreshToken(ctx, nrt)
            idToken = r.optString("id_token"); idExp = now + r.optString("expires_in", "3600").toLong() * 1000
            idToken
        } catch (e: Exception) { null } finally { c.disconnect() }
    }

    private fun get(tok: String, path: String, q: String): JSONObject {
        val c = URL("https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents/$path$q").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 15000
            c.setRequestProperty("Authorization", "Bearer $tok")
            if (c.responseCode == 404) return JSONObject()
            if (c.responseCode != 200) throw IllegalStateException("http " + c.responseCode)
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }
    private fun mask(f: List<String>?) = f?.joinToString("") { "&mask.fieldPaths=" + URLEncoder.encode(it, "UTF-8") } ?: ""

    private fun coll(tok: String, path: String, fields: List<String>?): JSONObject {
        val out = JSONObject(); var page: String? = null
        do {
            val r = get(tok, path, "?pageSize=300" + mask(fields) + (page?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
            val docs = r.optJSONArray("documents") ?: JSONArray()
            for (i in 0 until docs.length()) {
                val d = docs.getJSONObject(i)
                out.put(d.getString("name").substringAfterLast('/'), fields(d.optJSONObject("fields")))
            }
            page = r.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return out
    }
    private fun doc(tok: String, path: String, fields: List<String>): JSONObject? {
        val r = get(tok, path, "?" + mask(fields).removePrefix("&"))
        return if (r.has("fields")) fields(r.optJSONObject("fields")) else null
    }

    private fun fields(f: JSONObject?): JSONObject {
        val o = JSONObject(); if (f == null) return o
        for (k in f.keys()) o.put(k, value(f.getJSONObject(k)))
        return o
    }
    private fun value(v: JSONObject): Any = when {
        v.has("stringValue") -> v.getString("stringValue")
        v.has("integerValue") -> v.getString("integerValue").toLongOrNull() ?: 0L
        v.has("doubleValue") -> v.getDouble("doubleValue")
        v.has("booleanValue") -> v.getBoolean("booleanValue")
        v.has("timestampValue") -> v.getString("timestampValue")
        v.has("mapValue") -> fields(v.getJSONObject("mapValue").optJSONObject("fields"))
        v.has("arrayValue") -> JSONArray().also { a -> v.getJSONObject("arrayValue").optJSONArray("values")?.let { for (i in 0 until it.length()) a.put(value(it.getJSONObject(i))) } }
        else -> JSONObject.NULL
    }
}

class SyncWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        DataUsage.sample(applicationContext)
        if (Sync.refresh(applicationContext)) { Widgets.updateAll(applicationContext); Alarms.scheduleAll(applicationContext) }
        Updater.check(applicationContext)
        DataUsage.sample(applicationContext)
        return Result.success()
    }
}
