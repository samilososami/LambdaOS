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

- `0.2.0-operator.70` (versionCode 90), APK sha256
  `6e1bed05178bc84ca975c5613a32bab667d45f0801348b37bc239bdbc21e75c8`.
- Verificado: la ficha abre, registra el perfil HID (`Teclado HID activo`), el PC descubre el S10
  como `LambdaOperator` y aparece el botón de visibilidad.
- **Pendiente**: completar el pairing desde el host y validar la inyección real. El S23U veía el
  nombre antiguo; hay que olvidar el vínculo `LambdaOperator` y emparejar `LambdaBLE` con el HID
  activo y el S10 visible. No se envió ningún payload.
- El perfil HID se desregistra al salir de la ficha; el host debe confiar en el S10 y el usuario
  debe mantener la pantalla abierta.
