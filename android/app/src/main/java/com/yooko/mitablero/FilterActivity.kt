package com.yooko.mitablero

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle

/** El "ojo" de los widgets de calendario: elige qué se ve (solo cambia los widgets, no la app). */
class FilterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = Store.prefs(this)
        val keys = arrayOf("wf_habits", "wf_tasks", "wf_personal", "wf_steps")
        val names = arrayOf("Hábitos", "Tareas de proyecto", "Tareas personales y eventos", "Pasos de proyecto")
        val on = BooleanArray(4) { sp.getBoolean(keys[it], true) }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("¿Qué mostrar en el calendario?")
            .setMultiChoiceItems(names, on) { _, i, v -> on[i] = v }
            .setPositiveButton("Listo") { _, _ ->
                val e = sp.edit(); keys.forEachIndexed { i, k -> e.putBoolean(k, on[i]) }; e.apply()
                Widgets.refresh(applicationContext)
            }
            .setNegativeButton("Cancelar", null)
            .setOnDismissListener { finish() }
            .show()
    }
}
