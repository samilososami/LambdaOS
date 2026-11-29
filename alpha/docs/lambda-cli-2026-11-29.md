# lambda-cli — fase 1 (2026-11-29)

Cliente Python **interactivo** que actúa como puente ADB → Lambda Core. No reimplementa lógica: usa
`content call` y las herramientas tipadas de Core. Al ejecutar `lambda-cli` sin argumentos entra en
un REPL con banner, autodetección de serial y prompt `lambda-cli>`; también acepta un comando único
para scripts.

## Uso

```bash
LAMBDA_SERIAL=192.168.1.146:5555 alpha/scripts/lambda-cli status
LAMBDA_SERIAL=... lambda-cli bluetooth.badble discoverable
LAMBDA_SERIAL=... lambda-cli bluetooth.badble select s23u
LAMBDA_SERIAL=... lambda-cli bluetooth.badble --host s23u --payload "STRING hola\nENTER"
LAMBDA_SERIAL=... lambda-cli bluetooth.badble --host s23u --payload LambduckyScript.txt
LAMBDA_SERIAL=... lambda-cli bluetooth.badble --payload "WAIT 2000"
```

- `--keys-interval` 5–200 ms; por defecto **5 ms**.
- `--payload` literal admite `\n`; si es un `.txt` se busca en `/sdcard/DuckyScript`.
- Ruta absoluta con `/` para archivos externos.
- `select` guarda las direcciones en `~/.config/lambda-cli/badble.json`; `status` marca el host
  seleccionado con `*` y muestra `[connected]` si el S10 mantiene una conexión HID.
- `connect <host>` inicia la conexión desde el S10; `disconnect` la detiene. No crea pairing.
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
- `lambda-cli` está instalado en `/usr/bin/lambda-cli` y `/usr/local/bin/lambda-cli`; el fuente es
  `alpha/scripts/lambda-cli` y depende de `adb` en el host. Funciona como `kali` y como root
  (`sudo lambda-cli`) sin ruta absoluta.
- Web (WebUSB, reutilizando `LexAdb`) queda como fase 1b; compartirá el mismo contrato de comandos.

## Terminal y latencia

- El REPL usa `readline`: historial persistente en `~/.config/lambda-cli/history`, flechas ↑/↓,
  `Ctrl+A` inicio de línea, `Ctrl+K` borra la línea, `Tab` autocompleta comandos y `clear` limpia
  la pantalla.
- `status` consulta `badble_status` directamente por RPC, sin crear un job; medido ~1,3 s incluyendo
  arranque de Python/ADB.
- `--host` ya no hace `scan_all`: usa el host emparejado directamente. `snapshot_id` es opcional.
- `lambda-cli` deduplica hosts y el motor HID bloquea runners dobles.

## Editor de payloads (fase 2 inicial)

- `lambda-cli editor [host...]` o `bluetooth.badble --payload` sin valor abre el editor a pantalla
  completa. El buffer compartido se guarda en `~/.config/lambda-cli/editor.txt`.
- `^R` ejecuta contra el host seleccionado/indicado; la consola ocupa el panel derecho (~30 %) y
  se redibuja con cada estado del job, no solo al terminar.
- `^S` guarda con diálogo de nombre en `/sdcard/DuckyScript`; `^I`/Tab abre el navegador de archivos,
  con filtro y rutas que empiezan por `/`; `^K` borra la línea; `^Z`/`^Y` undo/redo; `^X` sale.
- `Ctrl-E` en el navegador abre un archivo para editarlo; `Enter` lo importa como buffer nuevo.
- El editor es una primera versión curses: portapapeles del terminal (`Ctrl+Shift+C/V`) y
  `Ctrl+Enter` no se pueden distinguir de forma fiable; se usa `Ctrl-E` para editar. El modo raw
  permite que `^S`/`^K` lleguen a curses sin que el terminal los intercepte. `Ctrl+C`
  cancela el diálogo de guardado. Los guardados quedan restringidos a `/sdcard/DuckyScript`.

## Web CLI

- `https://lambdaos.samilososami.com/cli` (WebUSB, sin backend).
- Al conectar USB, Core pide autorización en el S10 con una notificación:
  `El ordenador conectado solicita acceder a CLI web`; el navegador espera a `allowed`.
- La terminal web es genérica: `status`, `tools`, `run <tool>`, `hosts`, y el editor DuckyScript.

## Web CLI (Core generic)

- `https://lambdaos.samilososami.com/cli` uses WebUSB and the same Core tools.
- `status`, `tools`, `run <tool> [--key value]`; `hosts`/`select`/`connect` remain BadBLE shortcuts.
- Web submissions use `web_submit` with an approval id/token; the S10 displays the authorization
  notification before the browser is allowed to call Core.
