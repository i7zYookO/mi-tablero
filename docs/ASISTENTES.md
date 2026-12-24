# Acceso para asistentes (Claude, Duet…)

Un asistente con la **llave** puede ver, agregar y editar tus cosas del tablero, y los cambios
aparecen al momento en la app (web y Android). Nunca borra nada.

## 1. Sacar la llave
En la app: **Ajustes › Perfil › Asistentes (Claude y Duet) › Llave › Copiar llave**.
El interruptor de esa misma fila prende o apaga el acceso. Apagado, los asistentes no escriben.

La llave es tu sesión de Google de la app. Trátala como una contraseña: solo pégala en tus chats con tus asistentes
o guárdala en los archivos privados del proyecto (`/mnt/project-files/agente/llave.txt`).

## 2. Con la herramienta (Claude en este repo)
```
node scripts/tablero.mjs ayuda
node scripts/tablero.mjs resumen
node scripts/tablero.mjs tarea "Llamar al cliente" --fecha mañana --prioridad alta
node scripts/tablero.mjs completar "Llamar al cliente"
node scripts/tablero.mjs habito Ejercicio 2          # 2 bloques de 15 min hoy
node scripts/tablero.mjs diario "Hoy cerré 2 ventas"
node scripts/tablero.mjs dinero +500 "Pago de Valesius" --cat Valesius
node scripts/tablero.mjs --como duet idea "App de ventas"
```
No necesita instalar nada (Node 18 o más nuevo).

## 3. Sin la herramienta (cualquier asistente que haga peticiones HTTP)
La llave es `TB1.` + base64url de `{"k": apiKey, "p": projectId, "u": uid, "r": refreshToken}`.

1. Token (dura 1 hora):
   `POST https://securetoken.googleapis.com/v1/token?key={k}` con
   `grant_type=refresh_token&refresh_token={r}` (form-urlencoded) → `id_token`.
2. Leer/escribir con `Authorization: Bearer {id_token}` en
   `https://firestore.googleapis.com/v1/projects/{p}/databases/(default)/documents/users/{u}/…`
   - Colecciones: `items` (tareas, eventos, ideas), `projects`, `habits`, `steps`, `journal` (id = AAAA-MM-DD), `money`, `quotes`.
   - Ajustes en el documento `users/{u}`. Antes de escribir revisa que `agentsOn` sea `true`.
3. Reglas para no romper nada:
   - Escribe documentos **completos** (PATCH sin `updateMask` reemplaza todo): lee, cambia y vuelve a mandar.
   - Agrega `by` ("claude" o "duet") y `byAt` (milisegundos) a lo que escribas.
   - Después agrega `{at, who, what}` a `agentLog` en `users/{u}` (máximo 30) con `?updateMask.fieldPaths=agentLog`: la app lo muestra como aviso.
   - **Nunca borres** documentos.

### Formas de los datos
- Tarea: `{kind:"task", text, note, project:"" (personal) o id de proyecto, done, doneAt, due:"AAAA-MM-DD"|null, prio:1|2|3, remindAt:"AAAA-MM-DDTHH:MM"|null, createdAt, color:"#rrggbb"|null}` (`color` es opcional: sin él usa el color del proyecto o de personales)
- Evento: igual pero `kind:"event"` y `due` obligatorio.
- Idea: `{kind:"idea", text, project:"", done:false, att:[], createdAt}`
- Proyecto: `{name, icon, color, order, next, nextAt, nextDue, nextAtt:[], updatedAt}` (el siguiente paso vive en `next`).
- Paso hecho: en `steps`: `{project, text, note, at, startedAt, att:[], due, cancelled?}` y luego vaciar `next` del proyecto.
- Hábito: `{name, kind:"check"|"time", days:{"AAAA-MM-DD": 1 | nº de bloques de 15 min}, skip:{}, dow:[0..6]|null, target, goalDay, goalWeek, remind}`
- Diario: id = fecha, `{parts:[{at,text,att:[]}], text, att:[], score, week, createdAt, updatedAt}`
- Dinero: `{type:"in"|"out", amount, cat, note, date:"AAAA-MM-DD", createdAt}`
