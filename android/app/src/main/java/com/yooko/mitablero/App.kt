package com.yooko.mitablero

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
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
        nm.createNotificationChannel(NotificationChannel(CH_OVERDUE, "Tareas vencidas", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Cada 2 días, lo que se te pasó: para completarlo o reagendarlo"
        })
        nm.createNotificationChannel(NotificationChannel(CH_WB_RUN, "Workblocks en curso", NotificationManager.IMPORTANCE_LOW).apply {
            description = "La estación en curso y el tiempo que le queda"; setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_WB_ALARM, "Alarma de workblocks", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Suena al terminar cada estación, hasta que la detengas"
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true); vibrationPattern = longArrayOf(0, 600, 400, 600); setBypassDnd(true)
        })
        nm.createNotificationChannel(NotificationChannel(CH_SYSTEM, "Ajustes de la app", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Avisos cuando a tu celular le falta un ajuste para que todo llegue a tiempo"
        })
    }

    companion object {
        const val CH_SUMMARY = "resumen"
        const val CH_REMIND = "recordatorios"
        const val CH_OVERDUE = "vencidas"
        const val CH_SYSTEM = "sistema"
        const val CH_WB_RUN = "wb_curso"
        const val CH_WB_ALARM = "wb_alarma"
        /** Trabajo en segundo plano de la app (guardar, widgets, alarmas). */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
