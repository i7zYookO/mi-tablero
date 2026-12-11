package com.yooko.mitablero

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        channels()
        Sync.schedulePeriodic(this)
    }

    private fun channels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SUMMARY, "Resúmenes del día", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "El resumen de la mañana y el aviso del final del día"
        })
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Recordatorios", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Los recordatorios con día y hora que pones en tareas, eventos y hábitos"
        })
        nm.createNotificationChannel(NotificationChannel(CH_SYSTEM, "Ajustes de la app", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Avisos cuando a tu celular le falta un ajuste para que todo llegue a tiempo"
        })
    }

    companion object {
        const val CH_SUMMARY = "resumen"
        const val CH_REMIND = "recordatorios"
        const val CH_SYSTEM = "sistema"
        /** Trabajo en segundo plano de la app (guardar, widgets, alarmas). */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
