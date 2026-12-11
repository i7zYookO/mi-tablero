# Mi Tablero

App personal (PWA) de proyectos, tareas, hábitos e ideas.

- Funciona sin internet: la app se guarda en el teléfono (`sw.js`) y los datos en Firestore con copia local.
- Los cambios se suben solos cuando vuelve la señal.
- Entrar con Google; cada cuenta solo ve lo suyo (`firestore.rules`).
- Notificaciones: `scripts/reminders.mjs`, corrido cada 15 min por `.github/workflows/reminders.yml`.
  Usa el secreto del repositorio `FIREBASE_SA` (llave de cuenta de servicio de Firebase). Nunca subas esa llave al código.

## Archivos
- `index.html`: toda la app.
- `firebase-config.js`: datos públicos del proyecto de Firebase y la clave VAPID.
- `vendor/`: Firebase 13.2.0 (compat), copiado para que abra sin internet.
- `icons/`: ícono de cerebro.

Al cambiar `index.html` los teléfonos toman la versión nueva al abrir con internet.
Si cambias otros archivos, sube el número de `V` en `sw.js`.

## App de Android (APK)
- Carpeta `android/` (Kotlin). La interfaz es este mismo `index.html`, metido dentro del APK (abre al instante y sin internet).
  Lo nativo: widgets (calendario del mes y de la semana, Tus áreas, todas las tareas), notificaciones locales
  (resumen de la mañana, cierre del día y recordatorios con día y hora), datos usados por hora, cortar/reanudar conexión,
  ícono del celular y revisión de ajustes del teléfono (batería, inicio automático de Xiaomi, alarmas exactas).
- Entrar con Google: la app abre Chrome en `apk-login.html` y regresa con el permiso solo a esta app (paquete `com.yooko.mitablero`).
- Se compila con `.github/workflows/android.yml`. Al fusionar a `main` publica la versión en Releases como `MiTablero.apk`.
  Descarga directa: https://github.com/i7zYookO/mi-tablero/releases/latest/download/MiTablero.apk
- Firma: secretos `ANDROID_KEYSTORE` (la llave en base64) y `SIGN_PASS`. No cambies la llave: si cambia, la app nueva no se instala encima.
- Con la APK instalada, `scripts/reminders.mjs` ya no manda avisos web a esa cuenta (`nativeNotif`), para no llegar doble.
