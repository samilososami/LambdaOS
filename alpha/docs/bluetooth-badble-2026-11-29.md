# BadBLE en LambdaOS (2026-11-29)

## Qué es

Una ficha **BadBLE** en el tab Bluetooth de Operator: el S10 se registra como **teclado HID
Bluetooth** y escribe un payload **DuckyScript** en un host que el usuario ya ha emparejado y
seleccionado. Es el equivalente integrado de BadUSB/Rubber Ducky, pero por Bluetooth.

## Cómo lo hace NetHunter

`yesimxev/badbt` (BadBT) usa un perfil **BlueZ HID** en Linux: `btk_server.py` registra un perfil
SDP, abre L2CAP 17/19 y `ducky.py` envía reports; requiere root, `bluetoothd` con `--noplugin=input`
y un kernel/entorno NetHunter. LambdaOS no necesita esa pila: usa la API pública
`BluetoothHidDevice` de Android, sin root y sin shell.

## Implementación

- `BadBle.java`: `BluetoothHidDevice.registerApp` con descriptor de teclado boot, callback de
  conexión, parser DuckyScript y reports de 8 bytes (modificadores + hasta 6 teclas).
- `BadBleUi.java`: ficha con estado, **nombre BadBLE editable dentro de la propia herramienta**
  (por defecto `LambdaBLE`), activación del teclado HID, hosts emparejados con refresco automático
  al emparejar/conectar, botón de visibilidad 120 s, editor de payload con **sugerencias grises** de
  DuckyScript y **delay entre teclas configurable (5–200 ms)**, confirmación y parada. Al salir se
  restaura el nombre global.
- DuckyScript soportado: `STRING`, `DELAY`/`WAIT`, `DEFAULT_DELAY`, `REM`/`#`, `ENTER`, `TAB`,
  `ESC`, `SPACE`, `BACKSPACE`, `DELETE`, `HOME`, `END`, `PAGEUP`, `PAGEDOWN`, flechas, `F1–F12`,
  modificadores `CTRL/SHIFT/ALT/GUI` y combinaciones (p. ej. `GUI r`).
- Límites: 8 KiB de payload, 600 líneas, 120 s, delay 5–200 ms (18 ms por defecto; para más, `WAIT`); nada de background:
  el S10 debe estar en primer plano y el host ya emparejado. No hay pairing silencioso.

## Estado y prueba

- - `0.2.0-operator.94` (versionCode 114), APK sha256
  `524dc954efb9559b5bd58297485cb932226dc023eac21fb3853b9c86c8add2cb`.
- Verificado: la ficha abre, registra el perfil HID (`Teclado HID activo`), el PC descubre el S10
  como `LambdaOperator` y aparece el botón de visibilidad.
- **Pendiente**: validar una inyección de teclas real en el host (el puente Core se probó con `WAIT`,
  sin teclas). El S23U ya aparece como host y el pairing funciona; si se usó el nombre antiguo, hay
  que olvidar `LambdaOperator` y emparejar `LambdaBLE`.
- El perfil HID se desregistra al salir de la ficha; el host debe confiar en el S10 y el usuario
  debe mantener la pantalla abierta.

## Puente Core (2026-11-29)

- `bluetooth.badble` (`snapshot_id`, `address`, `payload`, `delay_ms` 5–200, `name`, `authorized`).
- Core valida el snapshot y que el host esté emparejado; el job usa el mismo `BadBle`/HID, con
  primer plano de CoreService, wake lock y parada por job.
- Verificado con el S23U: `WAIT 100` completado; `WAIT 6000` mostró la notificación
  `Bluetooth BadBLE · LambdaBLE · <host>` con **Detener**, y `cancel` dejó el job en `cancelled`.
- No crea pairing; el host debe estar emparejado y autorizado. La ficha de Operator sigue siendo la
  vía para elegir host/payload y ver el estado en pantalla.

## Conexión iniciada desde el S10 (2026-11-29)

- La ficha muestra cada host como `emparejado` o `conectado` y permite iniciar la conexión HID
  desde el S10 tocando el host; también permite desconectarla.
- Core añade `bluetooth.badble_status` (hosts emparejados + conectados), `bluetooth.badble_connect`
  y `bluetooth.badble_disconnect`. La sesión de `connect` vive fuera del executor único de Core
  (para no bloquear `status`/`run`) y se anuncia con una notificación **BadBLE conectado** con
  acción **Desconectar**.
- El estado de conexión se comparte entre los procesos `:core` y principal mediante un marcador
  pequeño en `filesDir`; así CLI y UI ven el mismo host conectado.
- Probado: conexión S10 → S23U desde la UI y desde `lambda-cli connect s23u`, estado `[connected]`
  en `lambda-cli status`, y desconexión cruzada: CLI desconecta la UI por broadcast y la UI pide a
  CoreService que cierre la sesión.

## Security fix

- The custom `BADBLE_DISCONNECT_UI` action uses a separate **non-exported** receiver; the exported
  receiver remains only for system Bluetooth broadcasts. An external app can no longer inject the
  disconnect action.

## Ajuste de fiabilidad

- El runner espera 900 ms tras conectar antes de enviar la primera tecla; evita perder los primeros
  reports mientras el host termina de montar el HID. Además, cada tecla se mantiene pulsada al menos
  12 ms aunque el intervalo configurado sea 5 ms, para que el host la muestree.
- El CLI ya no escanea para un host emparejado: envía directamente con `--host`; `snapshot_id` es
  opcional y solo se valida si se aporta.
- Regresión corregida: se había perdido la validación de `bluetooth.badble` al añadir los comandos
  de conexión; `snapshot_id` volvía a rechazarse.

## Doble ejecución

- `lambda-cli` deduplica hosts por dirección antes de ejecutar y `BadBle` solo permite un runner por
  conexión; ya no se repite el payload en el mismo host.

## Latencia del payload

- El CLI omite `scan_all` cuando se usa `--host`; el job BadBLE mide ~2 s y el comando completo
  ~5,5 s incluyendo arranque ADB. `status` directo ~1,3 s.

## Web CLI approval

- `web_cli_request` / `web_cli_status` show a high-priority S10 notification:
  `El ordenador conectado solicita acceder a CLI web`, labelled client and declared origin.
- `web_submit` requires the approved request id and a per-request token; unapproved/mismatched
  submissions return `web_cli_not_authorized` / `web_cli_token_mismatch`.
- Client/origin are stripped of control characters and shown as declared origin, not verified identity.

## Full-screen web consent

- `WebCliAuthActivity` is the LEX-style full-screen prompt: client and declared origin, `Permitir`
  / `Denegar`, and it disappears on decision. It is started from the WebUSB page with `am start`.
- `web_submit` requires the approval id and token; unapproved requests are rejected in Core.
- The notification remains only as a fallback if `am start` cannot open the Activity.
