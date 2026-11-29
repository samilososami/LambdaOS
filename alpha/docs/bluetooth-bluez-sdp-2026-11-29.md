# BlueZ SDP en el Vulnerability test (2026-11-29)

Primera integración de BlueZ en el escáner, sin shell arbitrario y sin chroot completo.

## Diseño

- Nueva herramienta Core **`bluetooth.sdp`** (`snapshot_id`, `address`, `authorized`).
- Core valida que el snapshot sea `bluetooth.classic_scan`, que tenga menos de 5 minutos y que la
  dirección exista en él. La ejecuta el worker root `RadioWarden`, no la app.
- El worker solo ejecuta el binario fijo `/data/local/tmp/sdptool -i hci0 browse <address>`; la
  dirección se valida y no hay argumentos libres ni shell.
- Resultado: `services[]` con `handle`, `name` y `uuids`, más `raw` acotado y `scope`. La UI lo
  muestra en el job; en el diálogo de un equipo Classic aparece **SDP BlueZ**.
- Efecto declarado: `classic_sdp_query_via_bluez`; timeout 25 s; wake lock 120 s.

## Prueba en el S10

- Worker `RadioWarden` arrancado desde `app_process`; `sdptool` estático en `/data/local/tmp`.
- `bluetooth.classic_scan` → SHIELD; `bluetooth.sdp` → `completed`, **7 servicios**:
  GATT (`0x1801`), GAP (`0x1800`), AV Remote Control Target (`0x110c`), A2DP Source (`0x110a`),
  AV Remote (`0x110e`), ATT `0x9999` y Android TV Remote (`cbbfe0e2-f7f3-4206-84e0-84cbb3d09dfc`).
- La app instalada es `0.2.0-operator.55` (versionCode 75), sha256
  `c5ee08458ea951532f6fe08f46b34e105c5484f261c659ce42cf4dd9a1b7d4ef`.
- Requisito de desarrollo: el worker root debe estar vivo; en ROM habrá que empaquetar `sdptool` y
  arrancar el worker de forma persistente (ver TO-DO).

## Límites

- Solo SDP/Classic; no incluye GATT BR/EDR, RFCOMM ni pairing. `sdptool` no sustituye a BlueZ
  completo.
- `sdptool` se apoya en `hci0` del BT500; si el dongle no está, el tool falla con error explícito.
- El parser agrupa por `Service RecHandle` y solo toma UUIDs de `Service Class ID List`.
