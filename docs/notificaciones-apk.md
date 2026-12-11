# Notificaciones para la APK nativa (pendiente)

Especificación que dio YookO el 11 de diciembre de 2026 para cuando la app se migre a APK nativa (Kotlin).
No se implementa en la versión web; se usa como guía para la app nativa.

## Texto original

> Las notificaciones que existirán son las del resumen mañanero y el recordatorio del final del dia, las fechas limite no son notificación, solo son para enlistarlas en los resúmenes mañanero y final del dia, si una tarea o X cosa genera una notificación independiente, es porque se especifico en su ventana emergente el recordatorio de fecha y hora. En el recordatorio mañanero solamente se recordaran las tareas personales, de proyecto y siguientes pasos. En el del final del dia se enlistara TODO: Los habitos del dia correspondiente que no se completaron; Tareas personales, de proyecto y siguientes pasos que se vencen ese dia; Si no se hizo la nota del diario también recordarla ahí; Si no se hizo ningún movimiento de dinero en finanzas también recordarlo ahí, y si si se hizo, poner cuanto se gasto / ingreso ese dia

## Resumen

Solo hay dos notificaciones fijas, más los recordatorios que el usuario ponga a mano.

1. **Resumen de la mañana**
   - Tareas personales.
   - Tareas de proyecto.
   - Siguientes pasos.
2. **Aviso del final del día** (lista todo lo pendiente del día)
   - Hábitos del día que no se completaron.
   - Tareas personales, de proyecto y siguientes pasos que vencen ese día.
   - La nota del diario, si no se escribió.
   - Finanzas: si no hubo ningún movimiento, recordarlo; si hubo, decir cuánto se gastó / ingresó ese día.
   - Al tocarla abre Inicio en "Tus áreas".
3. **Recordatorios independientes**: solo cuando en la ventana de una tarea, evento u otra cosa se puso un recordatorio con fecha y hora.

Reglas:
- Las fechas límite **no** generan notificación por sí solas; solo se enlistan en los dos resúmenes.
- Cada notificación fija se puede prender o apagar y cambiar de hora (Ajustes › Notificaciones).
