package com.yooko.mitablero

import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Lo que la página (index.html) puede pedirle a Android. Solo nuestra página local lo ve:
 * la WebView nunca abre sitios de afuera (esos se mandan al navegador).
 */
class Bridge(private val a: MainActivity) {
    private val ctx = a.applicationContext
    private var pushJob: Job? = null

    /** Cada cambio en la app llega aquí (~¼ s después): se guarda y los widgets y alarmas se ponen al día al instante. */
    @JavascriptInterface fun onState(json: String) {
        Store.save(ctx, json)
        pushJob?.cancel()
        pushJob = App.scope.launch {
            delay(60)
            Widgets.updateAll(ctx)
            Alarms.scheduleAll(ctx)
        }
    }

    @JavascriptInterface fun setAuth(uid: String, refresh: String, email: String) {
        Store.setAuth(ctx, uid, refresh, email)
        if (uid.isEmpty()) Widgets.refresh(ctx)
    }

    @JavascriptInterface fun ready() { a.runOnUiThread { a.onPageReady() } }
    @JavascriptInterface fun googleSignIn() { a.runOnUiThread { a.startGoogleSignIn() } }
    @JavascriptInterface fun setBars(color: String, dark: Boolean) { a.runOnUiThread { a.setBars(color, dark) } }
    private var healthAt = 0L; private var healthCache = ""
    @JavascriptInterface fun health(): String {
        val now = System.currentTimeMillis()
        if (now - healthAt > 3000 || healthCache.isEmpty()) { healthCache = Health.json(ctx).toString(); healthAt = now }
        return healthCache
    }
    @JavascriptInterface fun fix(id: String) { healthAt = 0; a.runOnUiThread { Health.fix(a, id) } }
    @JavascriptInterface fun testNotif() {
        a.runOnUiThread {
            if (!Alarms.canNotify(ctx)) { Health.fix(a, "notif"); return@runOnUiThread }
            Alarms.notify(ctx, 999, App.CH_REMIND, "Mi Tablero", "Así se verán tus avisos. Llegan aunque no tengas internet.", emptyList(), "dash")
        }
    }
    @JavascriptInterface fun dataUsage(): String = DataUsage.today(ctx).toString()
    @JavascriptInterface fun setNetPaused(v: Boolean) { Store.setPaused(ctx, v) }
    @JavascriptInterface fun wbSync(json: String) { try { Wb.sync(ctx, json) } catch (e: Exception) { } }
    @JavascriptInterface fun wbStopAlarm() { Wb.stopAlarm(ctx) }
    @JavascriptInterface fun wbRinging(): Boolean = Wb.ringing(ctx)
    @JavascriptInterface fun alarmSound(): String = AlarmSound.json(ctx)
    @JavascriptInterface fun setAlarmSound(id: String) { if (!id.startsWith("uri:")) AlarmSound.set(ctx, id) }
    @JavascriptInterface fun pickAlarmSound() { a.runOnUiThread { a.pickAlarmSound() } }
    @JavascriptInterface fun previewAlarm(id: String) { a.runOnUiThread { AlarmSound.preview(ctx, if (id == "cur") AlarmSound.id(ctx) else id) } }
    @JavascriptInterface fun stopAlarmPreview() { a.runOnUiThread { AlarmSound.stopPreview() } }
    @JavascriptInterface fun update(): String = Updater.json(ctx)
    /** Descarga la APK nueva y abre el instalador; avisa el avance a la página con TB_updProgress(n): 0-100, -1 error, -2 falta permiso. */
    @JavascriptInterface fun installUpdate() { App.scope.launch { Updater.install(a) { p -> a.jsPublic("window.TB_updProgress&&TB_updProgress($p)") } } }
    @JavascriptInterface fun checkUpdate() { App.scope.launch { Updater.check(ctx, true); a.jsPublic("window.TB_resume&&TB_resume()") } }
    @JavascriptInterface fun reloadWeb() { a.reloadWeb() }
    @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
    @JavascriptInterface fun openUrl(url: String) {
        if (!url.startsWith("https://")) return
        a.runOnUiThread { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { } }
    }

    /** Cambia el ícono del celular (y del botón de Inicio, que lo hace la página). */
    @JavascriptInterface fun setIcon(glyph: String, color: Int) {
        val ok = listOf("brain", "bolt", "rocket", "star", "flame", "heart", "leaf", "target")
        if (glyph !in ok || color !in 0..7) return
        val want = "${a.packageName}.L_${glyph}_$color"
        val pm = a.packageManager
        val all = ok.flatMap { g -> (0..7).map { "${a.packageName}.L_${g}_$it" } }
        pm.setComponentEnabledSetting(ComponentName(a.packageName, want), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        for (n in all) if (n != want) {
            val cn = ComponentName(a.packageName, n)
            if (pm.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /** Respaldos y archivos: se guardan en la carpeta Descargas del celular. */
    @JavascriptInterface fun saveFile(name: String, mime: String, b64: String): Boolean = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        val safe = name.replace(Regex("[^\\w.\\- ]"), "_").take(120)
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe); put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Mi Tablero")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Mi Tablero").apply { mkdirs() }
            File(dir, safe).writeBytes(bytes)
        }
        true
    } catch (e: Exception) { false }
}
