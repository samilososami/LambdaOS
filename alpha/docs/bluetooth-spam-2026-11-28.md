# Bluetooth spam en Lambda Operator — 2026-11-28

## Contexto

El tab Bluetooth de Operator incorpora un emisor de anuncios BLE falsos para pruebas en
dispositivos y entornos propios o con autorización explícita. Sustituye la idea registrada en
`IDEAS.md` y toma como referencia de protocolo el proyecto `ars2nb/blespam` (GPL-3.0): **no se ha
copiado código ni tablas**; los formatos de advertising son hechos de protocolo y la
implementación es Java propio del proyecto.

## Implementación

- Trabajo tipado `bluetooth.spam` en Lambda Core, ejecutado **en el proceso de la app** (la API
  Bluetooth lo requiere), con wake-lock acotado, `job.check()` por iteración y resultado/recibo.
- Perfiles: Apple Continuity (dispositivo, modal de acción, bloqueo de iOS, «no es tuyo»),
  Windows Swift Pair (normal y auriculares), Android Fast Pair, Samsung Buds/Watch, Xiaomi Quick
  Connect, Yandex, Vzhuh y payload propio (company id + hex).
- Rotación secuencial de perfiles; los perfiles Apple rotan modelo/acción cada 200 ms. Un
  advertising restart por tick, `startAdvertising` legacy, TX alto, no conectable, payloads ≤31
  bytes (el nombre de Swift Pair se trunca si hace falta; Samsung Buds añade el scan response de
  14 bytes de 0x0075).
- Parámetros: duración 10–1800 s, intervalo 80–2000 ms, nombre de dispositivo 1–20 caracteres,
  company id 0–65535 y hex ≤27 bytes para el perfil propio. Todo se valida también en Core.
- UI: tarjeta en el tab Bluetooth, selección múltiple de perfiles, campos de duración/intervalo/
  nombre/hex, confirmación de entorno autorizado, pantalla en ejecución con contador y errores,
  «Dejar en segundo plano» (el trabajo sigue en Core) y parada por notificación.

## Verificación en el S10 (2026-11-28)

- Permiso runtime `BLUETOOTH_ADVERTISE` concedido; Bluetooth ON.
- 20 s con Apple+Swift: **84 anuncios, 0 errores**, estado `completed`.
- 60 s cancelado: `cancelled`, outcome `stopped`, 59 anuncios.
- 10 s en .39: 48 anuncios, 0 errores; notificación «Bluetooth spam · 1 perfil» con «Detener».
- UI verificada por uiautomator (tarjeta y pantalla de configuración).

## Límites y pendientes

- La aparición de popups depende del dispositivo objetivo; falta verificarlo con iPhone, Android,
  Buds/Watch reales y el perfil Custom.
- Publicidad legacy (≤31 B); no se usa extended advertising en esta versión.
- El perfil Samsung Buds necesita el scan response; ya se envía, pendiente de ver en hardware.
- Sin persistencia entre reinicios ni arranque automático; duración siempre acotada.

## Ampliación 2026-11-28 (build 0.2.0-operator.43)

### Intervalo real medido (perfil no Apple)

| interval_ms | anuncios en 10 s | errores |
|---:|---:|---:|
| 5 | 782–810 | 0 |
| 10 | 580 | 0 |
| 15 | 429 | 0 |
| 20 | 346 | 0 |
| 40 | 203 | 0 |
| 80 | 111 | 0 |
| 150 | 63 | 0 |
| 250 | 39 | 0 |

- Los perfiles Apple rotan su modelo/acción cada **200 ms por diseño**; ignoran el intervalo y por eso 80/150/250 daban el mismo ritmo (~48 en 10 s).
- La ráfaga apenas cambia el ritmo en este controlador (el ACK llega rápido); se mantiene como opción para controladores lentos.
- Suelo probado: **5 ms sin errores de API**. Por debajo no se probó; a 5 ms el controlador puede no emitir cada reinicio, aunque el escaneo externo ve las identidades.

### Windows

- Nombre **fijo personalizable** o **aleatorio** (pool propio de 24 nombres) para Swift Pair normal y auriculares. Límites de payload: nombre ≤24 B (normal) y ≤15 B (auriculares) para no pasar de 31 B.

### Flood de nombres (estilo Momentum)

- Perfil `name_flood`: emite un nombre elegido como identidad BLE con Flags + Complete Local Name + UUID HID 0x1812 + TX power.
- Implementación Android: no se puede fijar una MAC arbitraria. Se abren hasta `flood_sets` (1–8) **advertising sets extendidos no anónimos**; el controlador asigna una **dirección privada nueva por set/reinicio**. Los sets anónimos se probaron primero y el escáner los veía con dirección `xx:xx:xx:xx:xx:xx`, inútiles para listar dispositivos; por eso el flood usa sets normales.
- Verificación externa (Intel AX201, `btmgmt find`): con 8 sets, **41 direcciones distintas** anunciando «LambdaFlood» en un solo escaneo; 8/8 sets iniciados, 0 errores. Con 4 sets, 4/4 y 75 reinicios en 20 s.
- Efecto colateral: para emitir el nombre, el trabajo renombra temporalmente el adaptador Bluetooth del teléfono y lo restaura al terminar (verificado: vuelve a «Galaxy S10»). Si el proceso muere a mitad, el nombre podría quedar cambiado.

### Mezclar perfiles

- La rotación es **secuencial**: con N perfiles, cada uno recibe 1/N de los reinicios; el total de anuncios no cambia, así que un tipo tarda más en repetirse pero se cubren más ecosistemas.
- El único paralelismo real son los advertising sets del flood (hasta 8 en este controlador); el resto comparte un solo advertiser.

## Corrección del flood y matriz de perfiles (build 0.2.0-operator.45)

- **Por qué no aparecía en el S23**: los sets del flood eran *no conectables* (y antes anónimos). Las listas de dispositivos de los móviles solo muestran anunciantes conectables; el escáner del PC sí los veía, el teléfono no. Ahora los sets se crean **conectables** (el builder rechaza conectable+escaneable: `IllegalStateException`; se captura y se cae a conectable solo).
- **Crash corregido**: la captura solo cubría `IllegalArgumentException`, así que el `IllegalStateException` del builder mataba `:core` al cargar `BleSpamJob`. Ahora se captura `RuntimeException` y hay fallback escalonado (conectable+escaneable → conectable → legacy → no conectable).
- Estado del flood tras el arreglo: 4 sets iniciados, 52 reinicios, **35 direcciones privadas distintas** vistas por `btmgmt`, 0 errores. Falta confirmar que One UI del S23 lista las identidades conectables.

### Matriz de perfiles (6 s cada uno, captura HCI con `btmon` + escaneo `btmgmt`)

| Perfil | Firma esperada | Apariciones | Job |
|---|---|---:|---|
| apple_device | Apple (76) | 80 | 0 errores |
| apple_action | Apple (76) | 80 | 0 errores |
| apple_crash | Apple (76) | 96 | 0 errores |
| apple_notyours | Apple (76) | 120 | 0 errores |
| windows_swift | Microsoft (6) | 56 | 0 errores |
| windows_swift_headphones | Microsoft (6) | 84 | 0 errores |
| android_fastpair | Service Data Google 0xFE2C | 93 | 0 errores |
| samsung_buds | Samsung (117) | 162 | 0 errores |
| samsung_watch | Samsung (117) | 73 | 0 errores |
| xiaomi | Xiaomi (911) | 108 | 0 errores |
| yandex | Yandex (2309) | 111 | 0 errores |
| vzhuh | Service UUID 0x1840 + company 0 | 66 + 66 | 0 errores |
| custom | company 4660 | 62 | 0 errores |
| name_flood | nombre «LambdaFlood» | 78 | 0 errores |

«Conjuntos» = anuncios simultáneos (cada set puede recibir su propia dirección); «ráfaga» = iniciar sin esperar el acuse del controlador.

## Limpieza y separación de la UI (build 0.2.0-operator.46)

- Wi-Fi: filtros **Todo / AP / Ataques / WPS**. «Todo» muestra las cinco fichas propias (WiFi enhancer, Punto de acceso, Handshake capture, Deauth, OneShot · WPS); «Ataques» deja Handshake capture y Deauth; «AP» y «WPS» abren su pantalla. Se eliminaron las fichas heredadas de auditoría (Escanear redes, Auditar seguridad, Mi conexión, Mapa de canales, Monitor de señal, Últimos resultados Android).
- Bluetooth: un único filtro **Todo** y dos fichas: **Bluetooth spam** (perfiles Apple/Windows/Android/Samsung/Xiaomi/Yandex/Vzhuh/Custom, nombre de Windows fijo o aleatorio, duración, intervalo, ráfaga) y **Bluetooth Flood** (nombre propio, duración, intervalo, **8 conjuntos fijos**; sin selector).
- La notificación distingue «Bluetooth spam» de «Bluetooth Flood» y muestra nombre y conjuntos en el detalle.
- Verificado en el S10: filtros y fichas correctos; flood con 8 conjuntos → 8/8 sets, 37 reinicios, 0 errores; notificación «Bluetooth Flood · LambdaFlood · 8 conjuntos».

## Ajustes de UI (build 0.2.0-operator.47)

- «Punto de acceso» abre ahora su propia pantalla (página `ap`), igual que WiFi enhancer; deja de renderizarse debajo de los filtros. El filtro AP del tab Wi-Fi muestra la ficha y desde ella se entra.
- Campos con tope: los inputs aplican `InputFilter.LengthFilter` en vez de aceptar texto y fallar al iniciar. Verificado en el S10: nombre del flood cortado a 20 caracteres, duración a 4 dígitos, intervalo a 4, company a 6, hex a 54, SSID de AP/enhancer a 32 y contraseñas a 63. La validación de bytes UTF-8 del SSID (≤32) se mantiene al lanzar para casos multibyte.

## Fast Pair por modelo y OneShot directo (build 0.2.0-operator.49)

- Nuevo argumento `fastpair_model` (6 hex) y selector en la UI cuando «Android Fast Pair» está activo: Aleatorio o uno de 15 IDs de depuración/registrados: Rickroll DCE9EA, Obama 7C6CDB, FBI E2106F, Free Robux 77FF67, Free VBucks AA187F, Boykisser F38C02, Tesla B37A62, Ryanair 005EF9, Foocorp Foophones 000008, Arduino 101 000047, Bisto CSR8670 0001F0, Anti-Spoof Test 00000A, Talking Sasquach 13B39D, ClownMaster AA1FE1, Flipper Zero D99CA1.
- Verificado con captura HCI: modelo DCE9EA → service data `dc e9 ea`, 27 reinicios, 0 errores. El nombre/imagen del popup los resuelve Android por model ID; no se pueden mezclar entre modelos.
- OneShot: eliminada la pantalla intermedia con «Abrir OneShot». La ficha (y el filtro WPS, que ahora muestra la ficha) abre directamente la pantalla real con «Buscar redes WPS» como página propia; el back vuelve a la lista sin reabrirla.

## Fast Pair: aleatorio con modelos raros y límites de Android (build 0.2.0-operator.50)

- El modo **Aleatorio** de Fast Pair ahora mezcla los modelos reales con los 15 IDs de depuración/raros (antes solo elegía productos reales, de ahí que solo salieran Pixel Buds y similares).
- Cada modelo se mantiene ~2 s antes de rotar: cambiar el model ID en cada tick (250 ms) dispara las heurísticas anti-spam de Android 13+ y reduce los popups.
- Nota en la UI: Android limita los popups de Fast Pair; tras descartar uno puede tardar minutos en volver a mostrarlo, y solo enseña nombre/imagen si Google reconoce ese model ID. No se puede eludir desde el payload.
- Verificado con captura HCI del aleatorio (12 s): aparecieron, entre otros, **Rickroll (DCE9EA)** y **Boykisser (F38C02)** además de productos reales.
- Prueba recomendada para nombres raros: seleccionar un modelo concreto (p. ej. Rickroll), pantalla desbloqueada, y esperar; repetir justo después suele no mostrar nada por el throttle del sistema.

## Herramientas de Core para lambdacli (build 0.2.0-operator.51)

Dos herramientas tipadas independientes, con el mismo motor:
- `bluetooth.spam` — anuncios por perfiles. Args: `profiles[]`, `duration_seconds`, `interval_ms`, `device_name?`, `name_mode?`, `burst?`, `fastpair_model?`, `custom_company?`, `custom_hex?`, `authorized:true`.
- `bluetooth.flood` — flood de nombres. Args: `device_name` (1–20), `duration_seconds` (10–1800, def. 120), `interval_ms` (5–2000, def. 250), `authorized:true`. Core normaliza a `profiles:["name_flood"]` y `flood_sets:8`; no hay selector de conjuntos.

Mapeo previsto para `lambda`:
```
lambda bluetooth spam --type fastpair --model random --timeout 120 --interval 250 --authorize
  → submit {tool:"bluetooth.spam", args:{profiles:["android_fastpair"], duration_seconds:120, interval_ms:250, authorized:true}}
lambda bluetooth spam --type apple --timeout 60 --authorize
  → profiles ["apple_device","apple_action","apple_crash","apple_notyours"]
lambda bluetooth flood --name LambdaFlood --timeout 120 --interval 250 --authorize
  → submit {tool:"bluetooth.flood", args:{device_name:"LambdaFlood", duration_seconds:120, interval_ms:250, authorized:true}}
```
Tipos: `apple` (4 perfiles), `swift`, `swift-headphones`, `fastpair` (con `--model <hex|random>`), `samsung`, `xiaomi`, `yandex`, `vzhuh`, `custom` (`--company`, `--hex`), `all`. Parar = `cancel {id}`; estado/progreso = `get`/`list`/`watch`. `lambda catalog` expone los esquemas.
