package com.yooko.mitablero

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Copia ligera de tus datos para widgets y notificaciones.
 * La fuente de verdad es la app (y la nube); esto solo se lee. Nunca se borra nada de la nube desde aquí.
 */
object Store {
    private val lock = Any()
    @Volatile private var cache: JSONObject? = null
    @Volatile private var cacheStamp = 0L

    private fun file(ctx: Context) = File(ctx.filesDir, "state.json")

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("tablero", Context.MODE_PRIVATE)

    /** Guarda de forma atómica: primero a un archivo temporal y luego lo cambia de nombre. */
    fun save(ctx: Context, json: String) {
        synchronized(lock) {
            val f = file(ctx)
            val tmp = File(ctx.filesDir, "state.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(f)) { f.writeText(json); tmp.delete() }
            cache = null
        }
    }

    fun snapshot(ctx: Context): JSONObject? {
        synchronized(lock) {
            val f = file(ctx)
            if (!f.exists()) return null
            val c = cache
            if (c != null && cacheStamp == f.lastModified()) return c
            return try {
                JSONObject(f.readText()).also { cache = it; cacheStamp = f.lastModified() }
            } catch (e: Exception) { null }
        }
    }

    fun pending(ctx: Context): Int = snapshot(ctx)?.optInt("pending", 0) ?: 0

    fun paused(ctx: Context): Boolean = prefs(ctx).getBoolean("netPaused", false)
    fun setPaused(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("netPaused", v).apply() }

    // ---- sesión (token de actualización de Firebase, cifrado con una llave que nunca sale del teléfono) ----
    fun setAuth(ctx: Context, uid: String, refresh: String, email: String) {
        val e = prefs(ctx).edit()
        if (uid.isEmpty()) {
            e.remove("uid").remove("rt").remove("email").remove("idt").remove("idtExp")
        } else {
            e.putString("uid", uid).putString("email", email)
            if (refresh.isNotEmpty()) Secure.enc(refresh)?.let { e.putString("rt", it) }
        }
        e.apply()
    }
    fun uid(ctx: Context): String? = prefs(ctx).getString("uid", null)
    fun refreshToken(ctx: Context): String? = prefs(ctx).getString("rt", null)?.let { Secure.dec(it) }
    fun saveRefreshToken(ctx: Context, rt: String) { Secure.enc(rt)?.let { prefs(ctx).edit().putString("rt", it).apply() } }
}

object Secure {
    private const val ALIAS = "tablero_llave"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return g.generateKey()
    }
    fun enc(s: String): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    } catch (e: Exception) { null }
    fun dec(s: String): String? = try {
        val p = s.split(":")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)))
    } catch (e: Exception) { null }
}
