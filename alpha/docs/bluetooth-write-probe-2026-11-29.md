# Write probe GATT (2026-11-29)

## Para qué sirve

El probe no intenta “controlar la tele”. Responde a una pregunta distinta: **¿el dispositivo acepta
una escritura sin autenticación?** Es la diferencia entre saber qué hay detrás de una puerta y saber
si la puerta está abierta. Un `Write Response 0x13` demuestra que el endpoint acepta el frame; el
efecto depende del protocolo propietario y no se puede afirmar sin ingeniería inversa u observación.
Para el escáner es un hallazgo accionable: “superficie de escritura sin auth”, no “exploit”.

## Contrato

- `bluetooth.write_probe` (`snapshot_id`, `address`, `characteristic_uuid`, `authorized`).
- Solo BLE, objetivo conectable de un `bluetooth.ble_scan` de menos de 5 minutos.
- Busca la characteristic por UUID, exige `PROPERTY_WRITE` o `WRITE_NO_RESPONSE`, y envía **un único
  byte `0x00`** con `WRITE_TYPE_DEFAULT`. Sin reintentos, fuzzing, notificaciones ni descriptores.
- Devuelve `write_status`, `bytes`, `pairing_possible` y cambio de bond.
- La UI muestra un botón **Write probe · UUID** solo para characteristics escribibles encontradas por
  `bluetooth.audit_target`, con confirmación explícita. No se ejecuta nada al abrir el informe.
- Efecto declarado: `single_zero_byte_gatt_write_probe`.

## Estado

- `0.2.0-operator.56` (versionCode 76), APK sha256
  `6249b6a66b6465cb3c91e5686e8b6fef9c6824c0830f8a46841d334037cffab7`.
- Catálogo: 37 herramientas; `bluetooth.write_probe` exige `authorized=true` (rechazo verificado).
- La escritura real se probó fuera de la app contra el SHIELD (`0x9997`, Write Response `0x13`, sin
  cambio observable). No se ha ejecutado el probe BLE de la app contra Govee/GBK para no escribir en
  esos dispositivos sin autorización específica.
