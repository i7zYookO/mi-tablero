package com.yooko.mitablero

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var ready = false
    private val pendingJs = ArrayList<String>()
    private val main = Handler(Looper.getMainLooper())

    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var pendingPerm: PermissionRequest? = null

    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = fileCb; fileCb = null
        cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
    }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val cb = fileCb; fileCb = null
        cb?.onReceiveValue(if (ok && cameraUri != null) arrayOf(cameraUri!!) else null)
    }
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val p = pendingPerm; pendingPerm = null
        if (p != null) { if (ok) p.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else p.deny() }
    }
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        Store.prefs(this).edit().putBoolean("askedNotif", true).apply()
        js("window.TB_resume&&TB_resume()")
    }

    /** Elegir un sonido del celular para la alarma de los workflows (el selector de tonos de Android). */
    private val pickSound = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        @Suppress("DEPRECATION")
        val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (r.resultCode == RESULT_OK && uri != null) {
            AlarmSound.set(applicationContext, "uri:$uri", AlarmSound.titleOf(this, uri))
            js("window.TB_alarmSound&&TB_alarmSound()")
        }
    }
    fun pickAlarmSound() {
        val cur = AlarmSound.id(this).let { if (it.startsWith("uri:")) Uri.parse(it.substring(4)) else null }
        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE or RingtoneManager.TYPE_NOTIFICATION)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Sonido de la alarma")
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
        if (cur != null) i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, cur)
        try { pickSound.launch(i) } catch (e: Exception) { }
    }

    private val sampler = object : Runnable {
        override fun run() { App.scope.launch { DataUsage.sample(applicationContext) }; main.postDelayed(this, 60_000) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(this)
        web = WebView(this)
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bg = if (night) Color.parseColor("#0a0c10") else Color.parseColor("#f3f4f7")
        root.setBackgroundColor(bg); web.setBackgroundColor(bg)
        // la página va dentro de las barras del sistema y del teclado
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); WindowInsetsCompat.CONSUMED
        }

        // la página: la que se bajó sola de GitHub (si hay una más nueva) o la que trae la APK
        val assets = WebViewAssetLoader.AssetsPathHandler(this)
        val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/") { p -> Updater.serve(applicationContext, p) ?: assets.handle(p) }.build()
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            allowFileAccess = false; allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
            textZoom = 100
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web.addJavascriptInterface(Bridge(this), "TableroNative")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(req.url)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (u.host == "appassets.androidplatform.net") return false
                // todo lo de afuera se abre en el navegador, nunca dentro de la app
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null); fileCb = cb
                return try {
                    if (p.isCaptureEnabled && p.acceptTypes.any { it.startsWith("image") }) {
                        val dir = File(cacheDir, "camara").apply { mkdirs() }
                        val f = File(dir, "foto-${System.currentTimeMillis()}.jpg")
                        cameraUri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                        takePhoto.launch(cameraUri!!)
                    } else pickFiles.launch(p.createIntent())
                    true
                } catch (e: Exception) { fileCb = null; false }
            }
            override fun onPermissionRequest(r: PermissionRequest) {
                runOnUiThread {
                    if (r.origin.host != "appassets.androidplatform.net" || !r.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) { r.deny(); return@runOnUiThread }
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        r.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    else { pendingPerm = r; askMic.launch(Manifest.permission.RECORD_AUDIO) }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.TB_back&&TB_back())||''") { r -> if (r == null || r.trim('"').isEmpty()) moveTaskToBack(true) }
            }
        })
        handleIntent(intent)
        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        if (web.url == null) web.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")

        // la primera vez: pedir permiso de notificaciones
        if (Build.VERSION.SDK_INT >= 33 && !Store.prefs(this).getBoolean("askedNotif", false) && !Alarms.canNotify(this)) askNotifications()
        App.scope.launch { Alarms.scheduleAll(applicationContext); Updater.check(applicationContext) }
    }

    fun askNotifications() { if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) }
    /** Si ya lo negaste una vez, Android ya no muestra la ventanita: hay que ir a Ajustes. */
    fun shouldShowNotifRationaleDenied(): Boolean = Build.VERSION.SDK_INT >= 33 && Store.prefs(this).getBoolean("askedNotif", false) &&
        !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); web.saveState(outState) }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent) }

    private fun handleIntent(i: Intent?) {
        val d = i?.data ?: return
        if (d.scheme == "mitablero" && d.host == "auth") {
            val st = i.getStringExtra("st"); val idt = i.getStringExtra("idt")
            val want = Store.prefs(this).getString("signState", null)
            Store.prefs(this).edit().remove("signState").apply()
            if (st.isNullOrEmpty() || idt.isNullOrEmpty() || st != want) {
                js("window.TB_signInError&&TB_signInError('No se pudo confirmar la entrada. Toca Entrar con Google otra vez.')"); return
            }
            js("window.TB_signIn&&TB_signIn(" + JSONObject.quote(idt) + ")")
        } else if (d.scheme == "tablero" && d.schemeSpecificPart.startsWith("nav/")) {
            val nav = Uri.decode(d.schemeSpecificPart.removePrefix("nav/"))
            if (nav == "settings:notif") js("window.TB_nav&&TB_nav('settings:notif')")
            else js("window.TB_nav&&TB_nav(" + JSONObject.quote(nav) + ")")
        }
        i.data = null
    }

    /** Google no deja entrar desde dentro de una app: se abre Chrome con una página nuestra y vuelve aquí con el permiso. */
    fun startGoogleSignIn() {
        val b = ByteArray(24); SecureRandom().nextBytes(b)
        val st = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        Store.prefs(this).edit().putString("signState", st).apply()
        val url = Uri.parse("https://i7zyooko.github.io/mi-tablero/apk-login.html#st=$st")
        val i = Intent(Intent.ACTION_VIEW, url)
        try { startActivity(Intent(i).setPackage("com.android.chrome")) }
        catch (e: Exception) { try { startActivity(i) } catch (x: Exception) { js("window.TB_signInError&&TB_signInError('Instala o activa Google Chrome para entrar.')") } }
    }

    fun setBars(color: String, dark: Boolean) {
        val c = try { Color.parseColor(color) } catch (e: Exception) { return }
        root.setBackgroundColor(c); web.setBackgroundColor(c)
        WindowInsetsControllerCompat(window, root).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }

    fun onPageReady() {
        ready = true
        val xs = ArrayList(pendingJs); pendingJs.clear()
        for (x in xs) web.evaluateJavascript(x, null)
    }

    fun reloadWeb() { runOnUiThread { Updater.webApplied(applicationContext); web.reload() } }
    fun jsPublic(code: String) = js(code)
    private fun js(code: String) {
        runOnUiThread { if (ready) web.evaluateJavascript(code, null) else pendingJs.add(code) }
    }

    override fun onResume() {
        super.onResume(); visible = true
        main.post(sampler)
        if (ready) js("window.TB_resume&&TB_resume()")
        App.scope.launch { Updater.check(applicationContext); js("window.TB_resume&&TB_resume()") }
    }
    override fun onPause() {
        super.onPause(); visible = false
        main.removeCallbacks(sampler)
        App.scope.launch { DataUsage.sample(applicationContext) }
    }
    override fun onDestroy() { root.removeView(web); web.destroy(); super.onDestroy() }

    companion object { @Volatile var visible = false }
}
