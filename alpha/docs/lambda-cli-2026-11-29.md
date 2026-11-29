# lambda-cli — fase 1 (2026-11-29)

Cliente Python mínimo que actúa como puente ADB → Lambda Core. No reimplementa lógica: usa
`content call` y las herramientas tipadas de Core.

## Uso

```bash
LAMBDA_SERIAL=USB_OR_WIFI_SERIAL alpha/scripts/lambda-cli status
LAMBDA_SERIAL=... alpha/scripts/lambda-cli bluetooth.badble discoverable
LAMBDA_SERIAL=... alpha/scripts/lambda-cli bluetooth.badble select s23u
LAMBDA_SERIAL=... alpha/scripts/lambda-cli bluetooth.badble --host s23u --payload "STRING hola\nENTER"
LAMBDA_SERIAL=... alpha/scripts/lambda-cli bluetooth.badble --host s23u --payload LambduckyScript.txt
LAMBDA_SERIAL=... alpha/scripts/lambda-cli bluetooth.badble --payload "WAIT 2000"
```

- `--keys-interval` 5–200 ms; por defecto **5 ms**.
- `--payload` literal admite `\n`; si es un `.txt` se busca en `/sdcard/DuckyScript`.
- Ruta absoluta con `/` para archivos externos.
- `select` guarda las direcciones en `~/.config/lambda-cli/badble.json`; `status` marca el host con `*`.
- `--payload` sin valor abrirá el editor en la fase 2.
- El CLI crea `/sdcard/DuckyScript/LambduckyScript.txt` si no existe (contenido `STRING Welcome from LambdaOS`).

## Pairing

`discoverable` lanza el diálogo del sistema y pide aceptar en el S10; el CLI **no puede aceptar el
diálogo** con la app actual. Para automatizarlo habría que instalar Lambda como app privilegiada
(`/system/priv-app` con `BLUETOOTH_PRIVILEGED` o integración de sistema) y confirmar el
`ACTION_PAIRING_REQUEST` de un host allowlisted.

## Estado

- Verificado con el S23U: `status` lista `s23u`, `select` lo marca, y `--payload LambduckyScript.txt`
  completó 21 pulsaciones con intervalo 5 ms.
- `lambda-cli` está en `alpha/scripts/lambda-cli`; depende de `adb` en el host.
- Web (WebUSB, reutilizando `LexAdb`) queda como fase 1b; compartirá el mismo contrato de comandos.
