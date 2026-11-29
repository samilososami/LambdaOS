# Nombre de emparejamiento y errores de spam a 5 ms (2026-11-29)

## Nombre Bluetooth editable

- Nuevo ajuste en **Ajustes → Bluetooth**: nombre visible al emparejar, por defecto **LambdaOperator**.
- Persistencia: `SharedPreferences("appearance")` clave `pairing_name`; se aplica con
  `BluetoothAdapter.setName()` al guardar y en cada `onResume` (el controlador puede perderlo si se
  apaga Bluetooth o se reinicia el stack).
- Botón **Restaurar LambdaOperator**; validación 1–32 caracteres sin saltos de línea/NUL.
- Verificado en el S10 con la pantalla desbloqueada: `Ajustes → Bluetooth` muestra el nombre actual,
  el campo editable y los botones. Se cambió a `LambdaTest`, se guardó (verificado en
  `dumpsys bluetooth_manager`) y se restauró a `LambdaOperator`.
- Versión `0.2.0-operator.54` (versionCode 74), APK sha256
  `8ecaadc6e80477058cf43a23c53ceb7bf1a9db50f17a2a9e2c163d6a55dcfdba`.

## Errores `too_many_advertisers` a 5 ms

Evidencia de trabajos reales en Core:

- `bluetooth.spam` con `android_fastpair`, modelo `DCE9EA`: 2 errores
  `too_many_advertisers fast pair DCE9EA`, 674 anuncios enviados, cancelado por el usuario.
- `bluetooth.spam` con `samsung_buds`, IDs `EE7A0C` y `9D1700`: 3 errores
  `too_many_advertisers samsung buds …`, 871 anuncios, cancelado.
- Otras sesiones a 5 ms terminaron con 0 errores y miles de anuncios; es intermitente.

Causa: a 5 ms el `startAdvertising`/`stopAdvertising` se solapa con el callback asíncrono del stack;
el controlador responde `ADVERTISE_FAILED_TOO_MANY_ADVERTISERS` (saturación de instancias), sobre todo
en perfiles con scan response (Samsung Buds) o Fast Pair. No es un fallo del payload ni del perfil.

Cambios:

- `too_many_advertisers` deja de contar para el aborto por errores consecutivos: se registra, se espera
  250 ms (100 ms en ráfaga) y se reintenta; el resto de errores sigue el umbral existente.
- La UI explica el error y recomienda 20 ms; la nota de configuración ya no promete 5 ms sin errores.
- Prueba activa posterior (10 s por perfil, 5 ms): `samsung_buds` 334 anuncios/0 errores;
  `android_fastpair` 338 anuncios/0 errores.
- Recomendación: 20 ms sigue siendo el valor conservador; 5 ms ahora funciona con el asentamiento
  añadido, pero sigue siendo el modo de estrés.


## Cierre 2026-11-29 (mañana)

- Spam a 5 ms tras el ajuste: `samsung_buds` 10 s → 334 anuncios, 0 errores; `android_fastpair`
  10 s → 338 anuncios, 0 errores. El `too_many_advertisers` residual desapareció en estas pruebas.
- Se añadió un asentamiento de 20 ms efectivos para ticks <20 ms y un registro de **todos** los
  callbacks de advertising, no solo el último; `stopActive()` los detiene todos. Esto también cubre
  el advertiser huérfano que dejó popups de Buds en el S23U: apagar/encender Bluetooth del S10 los
  paró, y ahora el cierre de la app/job limpia todos los callbacks.
- Shield: tras reactivar el Bluetooth interno, el GATT BR/EDR volvió a responder (PSM 31), así que el
  `Connection refused` anterior era transitorio; RFCOMM de Android TV Remote sigue sin conectar.
