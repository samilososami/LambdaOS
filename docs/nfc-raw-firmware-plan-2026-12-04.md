# Raw RF firmware project — plan and current map (2026-12-04)

Goal: give LambdaOS full internal control of the S3NRN82 RF front-end from an
app-padding payload, so that MIFARE card attacks that need crafted frames
(darkside, and any future parity-based work) can run on the phone itself,
without external readers.

This document records what is already in place, what the stock firmware exposes
and the staged plan. It complements `nfc-offline-worklog-2026-12-04.md`.

## What is already working

1. **Dedicated session harness** (`exploit/nfc_session.c`): writes an app image
   through the bootloader, triggers the CVE-2021-25464 signature-overflow
   redirect (decoy + smash), and then keeps `/dev/sec-nfc` open while serving a
   command REPL. Closing the fd powers the chip down and the bootloader
   refuses the modified image, so everything must stay in one process. The HAL
   and `com.android.nfc` must be stopped first and restored afterwards.
2. **Payload in app padding**: BL at file `0xfbe0` -> handler at `0x23068`
   (image offset == execution address on this chip). The handler implements:
   - `2f 28 06 05 <addr32> <len>` arbitrary memory **read**,
   - `2f 28 <5+n> 06 <addr32> <bytes>` arbitrary memory **write**
     (`exploit/nfc_rw_handler.s`, image `magic_rw_image.bin`).
3. **MIFARE mode in a session**: replay of the stock HAL vendor init from
   `/data/vendor/nfc/nci_log1` (13 x 256-byte `2f 22 fd` RFREG packets plus
   `2f 25/27`), then the vendor discovery map. The card activates as
   interface 0x80 / protocol 0x81.
4. **Full exchange visibility**: after any auth attempt the RF block at
   `0x40020000` exposes key, UID, `nt`, `nr_enc`, `ar_enc` and `at_enc`
   (byte-swapped words at offsets 0x58/0x60/0x64/0x6C/0x70/0x74). Validated
   with `mfkey32v2`: recovers the reader's key from successful and failed
   auths alike.
5. **Arbitrary write of RAM** verified (`0x20002A00` round-trip). The RF
   register block is **read-only** to the CPU; writes to the auth context or
   config registers do not persist.

## What the stock MIFARE data path looks like

The data-packet dispatcher is at **0x1DEB4**. It reads `payload[0]`:

- `0x40` (auth): builds the MIFARE frame `0x60`/`0x61` (key B flag from the
  high bit of `payload[2]`), maps sector -> block, copies the 6-byte key and
  calls the RF layer. Lengths accepted: 9 (key inline) and 3 (preloaded key).
- `0x10` (raw exchange): jumps to the raw handler at **0x1DF5A**.

The raw handler (0x1DF5A) gates the MIFARE opcode in `payload[1]`:

| opcode | meaning | length | action |
|---|---|---|---|
| 0x30 | read | 3 | send 2-byte frame (read + block) |
| 0xA0 | write | 3 | state 7 |
| 0xB0 | ? | 3 | state 11 |
| 0xC0/0xC1/0xC2 | ? | 3 | state 9 |
| 0x60/0x61 | AUTH | — | **not in the whitelist**; falls through to the generic path at 0x1DFB8, which sends len-1 raw bytes only when a mode byte (`r6`, read from a global) equals 2 |

The actual send wrapper used by these paths is **0x1E48C -> 0xA3AA**; the
4-argument RF send function is **0x431A** (buffer, length, flag, flag). The
front-end computes CRC and parity for frames sent this way.

Observed raw results before any patch: `10 30 04` works after an auth
(returns 16 data bytes + status); `10 60 04` returns `10 24 fd 00`;
`10 60 04 d1 3d` returns `10 04 00` (NAK byte 0x04); `10 61 04 09 24`
returns `10 b2` (rejected).

Update (raw AUTH test with the read/write payload): `10 60 04` after a MIFARE
activation is in fact transmitted and the card answers — each session returns
a different 2-byte payload (`10 09 9e 00`, `10 2b 22 00`), which lands in the
RAM RX buffer around `0x20000C24` (`00 10 2b 22 00 24 ...`). The RF auth
engine block (0x40020064/6C/70) stays zero, so the raw path does not use it.
The 4-byte nonce is being truncated to 2 bytes by the raw RX parser (the
`10 60 08` attempt returned a NAK, so the frame format/sequence still needs
work). Next RE target: the RX handler that builds the `10 ...` response for
raw frames, to obtain the full nonce and then the card's response.

Update 2 (two-step auth works): after the raw AUTH the RF session stays open
and a second raw frame is transmitted. `10 60 04` returns `10 <2 bytes> 00`,
and sending our own 8-byte challenge (`10 00 00 00 00 00 00 00 00`) gets a
NAK `10 04 00` from the card. That is the darkside primitive: we control the
challenge bytes and observe the card's answer.

Two problems remain:

1. The NCI raw response is truncated to 2 bytes, but the full packet sits in
   RAM at `0x20000C25` as `10 <nt4> <status>` (rawauth4 session showed
   `10 2b 22 00 24 00`, i.e. nt = `2b 22 00 24`). The response builder's length
   is the bug to fix.
2. After a raw AUTH (and especially after a challenge), the vendor channel
   often stops answering (`WR failed errno=85`): reads of `0x20000Cxx` and
   `deact`/`sel` get no response, so the session cannot repeat auth attempts.
   Sometimes a 16-byte read right after the AUTH works (rawauth4), so it is a
   state/lock issue, not a dead chip. Fixing this is required for an in-session
   darkside loop.

Current state after these tests: stock firmware restored, MIFARE legacy mode
re-enabled with the §4b procedure (RFREG + legacy mode in the log), original
ROM HAL, SELinux Enforcing, `mState=on`.

## Why darkside needs more than a whitelist patch

Darkside's leakage comes from the card's handling of **parity** on the
challenge. The stock front-end generates valid parity for transmitted bytes,
so sending crafted data alone is not enough: the attack needs control of the
parity bits (or equivalent bit-level TX). The research payload implemented
bit-level responses for card emulation (`sendNfcBitResponse`,
`cryptoParity`), which suggests the front-end can be driven at bit level; the
reader-side equivalent is the open question.

## Plan

**Phase A - map the RF send path (host-only RE).**
- Disassemble `0xA3AA`, `0x431A` and the RX handler that builds the NCI
  response for `0x10` frames; identify the CRC/parity/encryption flags and
  whether parity can be supplied per byte or per bit.
- Map the front-end control registers that the send path writes.

**Phase B - raw AUTH frame.**
- Patch the raw handler (0x1DF5A) to route `0x60/0x61` (and arbitrary
  opcodes) to the send path.
- Verify we can send `60 block` and receive the card's 4-byte `nt`; then send
  a full 8-byte challenge and read the card's response through the RF block
  or the raw response path.

**Phase C - parity control.**
- Determine whether the front-end supports explicit parity (bit-level TX or a
  parity override register). If not, evaluate whether the card's behavior is
  observable without invalid parity (timing/response oracle) before
  dismissing darkside.

**Phase D - darkside implementation.**
- Implement the darkside loop on the host side (Python/C on the phone):
  repeated auth attempts with crafted challenges/parity, observation of the
  card's response, key recovery. Reuse `crapto1`/`mfkey` code where possible.

## Safety and recovery

- Never write below flash 0x2000 (bootloader untouched).
- Stock app and signature are on the device (`s10_app.bin`,
  `nfc_write_fw_s10`); every session ends with a stock restore + HAL start,
  verified with `mState=on`.
- The chip powers down on fd close, so a modified image never survives a
  session; the bootloader re-verifies on the next power-up.
- The RF register block is read-only; no persistent state is modified by
  register writes.

## Files

- `exploit/nfc_session.c` - session harness + REPL (write/smash/init/act/auth/
  rd/wr/dump/replayw).
- `exploit/nfc_rw_handler.s`, `magic_rw_image.bin` - payload with read/write.
- `exploit/nfc_magic_handler.s`, `magic_image.bin` - read-only payload.
- `recovery/s10_app.bin`, `recovery/nfc_write_fw_s10` - stock restore.
- `exploit/sec_nfc.h` - ioctl/interface definitions.

## Update 3: RX buffer gives the full nonce; timing forces firmware-side auth

Register block map (from the send path at 0x1E48C -> 0xA3AA):

- `0x40020008`: TX bit length
- `0x40020010`: TX descriptor (`0x80005`)
- `0x4002005C`: control flags
- `0x40020100`: TX frame buffer (the frame plus CRC; the firmware copies it here)
- `0x40020200`: **RX buffer**

After a raw AUTH (`10 60 04`), the RX buffer starts with the card's answer.
The first two bytes match the truncated NCI response and the next two vary
per attempt, so the full 4-byte nonce is there: `a3 6f 14 60`, `75 34 6f 0f`,
`67 a9 5b 04`. The RAM packet at `0x20000C24` keeps only two bytes
(`10 <2> 00 24 00`; the diff between attempts is exactly those two bytes).

Host-side complete authentication (AUTH -> read RX -> compute challenge with
the reference Crypto1 -> send challenge) is rejected by the card with a NAK
(`10 04 00`). The firmware needs ~10 ms of settle time after the AUTH response
before it accepts another vendor command, so the host round trip exceeds the
card's authentication window. Differential order tests (nt BE/LE, challenge
BE/LE) all NAK, consistent with a timing failure rather than a wrong byte
order.

Conclusion: the authentication must be completed **inside the firmware**
(Crypto1 on the Cortex-M0 payload, challenge computed and transmitted in the
RF path right after the nonce arrives). That is the next phase of LambdaCoil.

Reference Crypto1 model validated with the C code (the Python port was buggy):
`state=init(key); word(uid^nt,0); word(nr_enc,1); ks=word(0,0);`
`ar_enc == ks ^ prng_successor(nt,64)`.

Device state after this phase: stock firmware restored, MIFARE legacy mode
re-enabled (RFREG upload confirmed), ROM HAL, SELinux Enforcing, `mState=on`.

## Update 4: C payload built, invocation contract blocks the next step

A C payload can be compiled for the Cortex-M0 with `arm-none-eabi-gcc` and
linked into the free FF gap right after the handler (`0x23180`, gap
`0x23068-0x23FFF`; the rest of the image up to `0x24BF9` is real app data and
must not be overwritten). Placement verified by reading physical flash:
`0x23180 + 0x2000 = 0x25180` returns `70 47 c0 46` (the compiled `bx lr`).

The handler hooks the BL at `0xFBE0`, which is **not a function entry**: it is
an internal call inside the vendor case at `0xFBDA`
(`bl 0x5752`, args r0 = frame+5, r1 = frame[4], r2 = sp). The caller then
builds the NCI response with `bl 0xF2EA` using the returned value and the
length written at `[sp]`. The existing magic/read/write branches bypass that
contract (they build their own response and tail-call `0x11A9D`), which works
for those commands, but a *new* branch (probe command 0x09/0x0A) crashes the
chip even without calling the payload. The payload location is not the issue;
the invocation/return path is.

Next step: either return to the caller with the registers/memory it expects
(r0 and `[sp]` set as `0x5752` would) instead of the tail call, or trigger the
payload from inside the proven read path through a magic address. Once the
call contract is fixed, the firmware-side auth (Crypto1 in the payload,
challenge sent in the RF path) follows.

Device state: stock restored, MIFARE re-enabled (RFREG), Enforcing, mState=on.

## Update 5: handler contract solved (delay), payload execution still blocked

Two findings from the probe-branch experiments:

1. **The response helpers need a settle delay.** A new vendor branch that
   answers without first doing some work (the writemagic branch did a flash
   write) crashes the chip. Inserting a busy-wait loop (~0x40000 iterations)
   before the response fixes it: the probe command then answers
   `4f 28 01 00`. Calling a stock firmware function (`0x11E65`) from the
   branch also works, so `blx` and the response path are fine.
2. **Executing the C payload from the FF gap faults.** The payload bytes are
   verified in physical flash (`0x25190` returns `70 47 c0 46`) and the
   handler's literal points at them, but `blx` to `0x23190` / `0x23200`
   crashes the chip (no response; the chip goes silent). The handler also
   grew to 292 bytes, so the payload must not be placed at `0x23180` any more
   (it overlapped the handler's tail in one test). Calls to firmware code
   addresses work; the suspected cause is the flash controller's executable
   window being limited to the app's declared region.

Next idea: **execute the payload from RAM**. Compile the C payload linked at a
RAM address (e.g. `0x20003000`), copy it there with the vendor write command
(`2f 28 <n> 06 <addr32> <bytes>`) and call that address from the handler.
SRAM execution is normally allowed on Cortex-M0; this sidesteps the flash
window. If RAM execution works, the firmware-side auth (Crypto1 + challenge
in the RF path) can be built on top.

Device state: stock restored, MIFARE re-enabled (RFREG), Enforcing, mState=on.

## Update 6: RAM execution attempts also crash

Writing the payload into RAM and calling it fails as well:

- `0x20003000` (write command `2f 28 09 06 00 30 00 20 70 47 c0 46`): the write
  command itself gets no response and the chip goes silent. The address is
  inside the app's live stack.
- `0x20003F00` (top of RAM): same crash on the write command. The top of RAM is
  used by the stack/IRQ frames.

The RAM write path itself is fine (it worked at `0x20002A00` earlier), so the
crash is caused by corrupting live stack/interrupt state, not by the write
mechanism.

Open hypotheses for the flash-gap execution failure: the flash controller's
executable window/remap, or the payload sector not being reliably written by
the update loop (the loop does not verify each packet's ack). Next experiments,
in order:

1. Verify in-session that the CPU can read the payload bytes at its execution
   address before calling (a read via the handler's read path reads physical
   addresses; a CPU-side `ldr` from the execution address would confirm the
   remap).
2. Test a direct `b` (branch) to the payload instead of `blx`, and a `bx lr`
   stub inside the handler's own region, to separate fetch permission from
   call/return issues.
3. If the flash window is the limit, find a scratch buffer the firmware
   reserves (e.g. inside the NCI command/response buffers) and copy the
   payload there at runtime from flash.

Device state: stock restored, MIFARE re-enabled (RFREG), Enforcing, mState=on.

## Update 7: write-ack experiment (reverted) and state

The image-write loop does not check each packet. Adding a retry exposed that the
packet responses are zero-length with the status in the first byte
(`01 00 00 00` on success); an over-eager retry sent duplicate packets and broke
the update flow (session ended with a failed write). The change was reverted.

If this line is pursued, the check must be: read the 4-byte response, test
`buf[0] & 0x7f == 0x01`, and wait properly for the response before deciding —
not `l >= 1`. The intermittent payload-write hypothesis is still unproven; the
same 4 KiB sector contains both the handler (works) and the payload (crashes
when executed), so a per-packet failure would have to be packet-specific.

Device state: stock restored, MIFARE re-enabled (RFREG, 54 log lines),
Enforcing, mState=on. `nfc_session.c` reverted to the known-good write path.

## Update 8: execution window and the raw-case hook design

The executable region ends where the handler ends (stubs at `0x2318C`, `0x23190`,
`0x23200`, `0x23800` all crash; the handler at `0x23068` runs). So all new code
must live **inside the handler's own bytes** (currently ~292 bytes).

Calling the stock send function `0x1E48C` cold from our vendor branch does not
work (`2f 28 02 0b 04` gets no response): the raw handler's case sets up state
that the call needs.

Design for the firmware auth (next session):

1. Hook the `BL 0x1E48C` at **`0x1E006`** (inside the raw case at `0x1E002`,
   args r0 = frame pointer, r1 = frame length). This runs in the raw handler's
   own context, where the send function is known to work.
2. The hook target must be inside the handler's executable region
   (`0x23068+`). Replace the current read/write handler with a minimal
   auth-only handler: entry dispatch + fallback + the auth routine.
3. The auth routine:
   - call the original `0x1E48C` with the AUTH frame (as the raw case does),
   - poll `0x40020200` for the 4-byte nonce,
   - compute `p64 = prng_successor(nt,64)` and the Crypto1 challenge
     (`init(key); word(uid^nt); ks1/word(nr); ks2/word(p64)`),
   - call `0x1E48C` again with the 8-byte challenge,
   - return to `0x1E00A`.
4. Results (nt, at_enc, status) can be read by the host through the **stock**
   command `2f 24 04 <addr32>` (8 bytes) or stored in a small buffer; dropping
   our read/write commands frees handler space for Crypto1.

Device state: stock restored, MIFARE re-enabled (RFREG), Enforcing, mState=on.

## Update 9: TX con paridad explícita (el primitivo de darkside ya existe en el chip)

Dos hallazgos que cambian el plan.

**1. `0x431A` no toca registros.** Es un wrapper: si r2==1 llama a `0x55C0(0x10000)`,
lee un global, llama al **envío RF real `0x9A64(buffer, len, flags)`** y espera
con `0x55DA(0x10000)`/`0x55DA(0x4000)`; luego sale por `0x3EA2`. Por eso
re-entrar en `0x431A` (o en su cuerpo) desde un hook es tan frágil: `0x9A64`
depende del contexto que prepara el handler raw.

Handler raw `0x1DF5A` (r0 = payload NCI completo, r1 = len, r4 = puntero de
estado):
- `[r4]==0` → **`0x1DFA2`: `bl 0x431A(payload+1, len-1, 1, 0)`** — envío
  síncrono del frame crudo (el de `10 60 04`).
- `[r0+1]` = opcode whitelist (`0x30/0xA0/0xB0/0xC0-C2`).
- `0x1E002`: envío por `0x1E48C(payload+1, len-1)` cuando el byte de modo
  global `r6==2`.

**2. El primitivo de TX a nivel de bit con paridad controlada está en
`source/functions.c`** (payload de investigación incluido en
`custom_firmware.bin`, `sendNfcParityResponse`/`sendNfcBitResponse`):

| Registro | Valor | Significado |
|---|---|---|
| `0x40020030` | `0xFFFFFFFF` | limpia estado RF |
| `0x400200A4` | `0xFFFFFFFF` | limpia estado RF |
| `0x40020008` | `len*9` | longitud TX **en bits** (9 bits por byte lógico) |
| `0x4002000C` | `0x01000000` | modo de trama |
| `0x40020004` | `|= 0x4000` | **controlador de paridad ON** (sin este bit, paridad/CRC automáticos) |
| `0x40020100` | bits | buffer TX como bitstream: 8 datos + 1 paridad, LSB-first |
| `0x40020010` | `0x80003` | dispara el envío |

`sendAck` (modo listen) usa el buffer `0x40021100`, `0x40020008 = 0x4000 |
(cryptoByte<<16)` y descriptor `0x80001` para respuestas de 4 bits. El mismo
fichero trae **Crypto1 completo en C** (`cryptoInit/GetBit/GetByte/GetWord`,
filtro `0xEC57E80A`, polinomios `0x29CE5C/0x870804`) y una **emulación de
MIFARE Classic 1K** (`TagState`: tagHeader, cryptoAuthState, parityRespData,
fuzzDropProb) con la paridad de las respuestas calculada como
`cryptoFilter(state1) ^ paridad(data)`.

Consecuencia: darkside ya no necesita el trampolín de `0x431A`; basta escribir
estos registros desde el handler para enviar un reto de 8 bytes con paridad
arbitraria. El único requisito es que el front-end esté en una sesión RF activa.

**Firmware de investigación y arranque.** `source/sec_s3nrn82_firmware.bin[300:]`
es **byte-idéntico** a `recovery/s10_app.bin`: `custom_firmware.bin` se
construyó sobre esta misma app. `recovery/custom_app.bin` (app + 3903 bytes de
parches de investigación; código nuevo en `0x229B4-0x23947`, hooks en `0xD0`,
`0x3E64`, `0x762C`, `0xF02C`, `0xF0E0`, `0x12116`, `0x12994`, `0x15582`,
`0x1559D`, `0x15674`, `0x15D98`, `0x19072`, `0x22634`) **no arranca** en el
móvil: tras el smash no responde ni al `init` (`22 01 02 01 00` sin respuesta).
Es el mismo resultado que la migración del 2026-12-04. Bisectar esos parches es
el camino para recuperar la emulación completa ya escrita.

**Handler de prueba del TX crudo.** `exploit/nfc_rawtx_handler.s` (232 B,
imagen `magic_rawtx_image.bin`, base `0x23068`):
- `2f 28 03+n 08 <nbits> <bits...>` TX con paridad explícita,
- `2f 28 03+n 0A <nbits> <bytes...>` TX con paridad automática,
- `2f 28 02 09` lee el buffer RX `0x40020200`.
Los tres responden con 16 bytes del buffer RX. Ensambla con
`arm-none-eabi-as -mcpu=cortex-m0 -mthumb`.

**Estado de la sesión (pendiente).** La reactivación MIFARE in-session es
frágil: con `init` solo, la tarjeta activa como T2T (proto 02); con
`init` + `replayw` del rfinit completo (36 líneas, incluida la primera línea
basura del log del HAL) el replay termina pero **no hay activación**;
con el rfinit "limpio" (sin las líneas que son notificaciones) el canal se
desincroniza (`RD ff ff len=255 (short)`) y la sesión muere. La prueba del TX
por registros quedó, por tanto, sin ejecutar. Siguiente intento: activar
MIFARE con la secuencia que ya funcionó el 2026-12-04 (ver worklog) y, en la
misma sesión, enviar `30 04` con `0x0A` y leer el RX; después `60 04` y el reto
con paridad invertida con `0x08`.

Estado del móvil al terminar: stock restaurado (`cmd5 len=0`), MIFARE
re-habilitado con el procedimiento §4b (`hal_vs_rfreg_update` #0x0C y
`Current Mifare Legacy mode : 1`), montajes revertidos, SELinux Enforcing,
`mState=on`.

### Nota de las sesiones del intento de TX (misma tarde)

Tres sesiones más, todas terminadas con stock restaurado y MIFARE re-habilitado:

- `init` + `replayw` completo: el replay termina (`41 03 00` = RF_DISCOVER_RSP)
  pero no hay activación; `act` devuelve -1.
- `init` + rfinit "limpio": el canal se desincroniza en la primera línea del
  replay (`RD ff ff len=255 (short)`).
- Smash → 3 x `2f 28 03 01 ff ff` → rfinit limpio: el replay completo va bien,
  pero si la tarjeta ya se ha activado (llega `61 05` con proto 02) el chip
  empieza a rechazar escrituras vendor con `errno=121` (EREMOTEIO). En otra
  pasada las 3 habilitaciones iniciales fallaron (`WR 6`) y el replay se
  aceptó igualmente: el estado tras el smash es una lotería de timing.

Conclusión operativa: hay que **subir el RFREG antes de que la discovery
encuentre la tarjeta** y no mandar `init` (que hace CORE_RESET y borra el RF
config). La prueba del TX por registros sigue pendiente; el siguiente intento
debe separar "configurar RF" de "armar discovery" en el tiempo (p. ej. armar
discovery con la tarjeta fuera del campo y acercarla después).

## Update 10: anatomía del firmware de investigación — mapa completo del port

`source/generate_firmware` es determinista: reconstruye `custom_firmware.bin`
(idéntico, sha `71aff06c...`) tomando `sec_s3nrn82_firmware.bin` (151.552 B
usados), `functions.bin` (payload, 3.988 B) y aplicando `relocations.txt` y
`function_pointers.txt`. El rebase de `build_custom_app.py` es correcto: el
payload aterriza en la **base 0x229B4** y los hooks encajan exactamente con
`function_pointers.txt`:

| Sitio (app) | Stock | Payload | Función |
|---|---|---|---|
| `0xD0` | `bl 0x238` | `bl 0x238F0` | `overrideStartup` (0xF3D) |
| `0x3E64` | `bl 0x9FB0` | `bl 0x22D90` | `potentialMemorySetup` (0x3DD) |
| `0xF02C` | `bl 0x572A` | `bl 0x238D8` | `overrideVersionNumber` (0xF25) |
| `0xF0E0` | `bl 0xFE74` | `bl 0x2378C` | `getArbitraryMemory` (0xDD9) |
| `0x190A4` | `bl 0x18EE6` | `bl 0x234B8` | `handleNfcRequest` (0xB05) |
| `0x15580` | `bl 0x5A6A` | `blx 0xFFC05654` | `overrideMainNfcInterrupt` (0xDC5), mal codificado |

(La base se deduce de que 0x238F0-0x238D8 = 0x18 = 0xF3D-0xF25; el resto sale
igual. `0x15580` quedó como `f0 f7 68 e0`, un **BLX ilegal en Cortex-M0**:
cualquier ejecución de esa ruta hace fault.)

Otros parches del research: `0x762C` (`cmp #0x93`→`#0x99`), `0x12116`,
`0x12994`, `0x1559D`, `0x15674`, `0x15D98` y `0x19072` (nops del camino 0xE0),
`0x22634` (tabla de datos).

**Pruebas de arranque (en sesión, tras el smash):**
- `custom_app.bin` completo: sin respuesta a `init` (`22 01 02 01 00`).
- Imagen A (solo se restaura el BL roto de `0x15580`): el chip ni siquiera
  acepta la escritura siguiente (i2c bloqueado).
- Imagen C (**todos los hooks revertidos, solo el payload en 0x229B4**): sin
  respuesta a `init`. El payload pisa 1.716 B de datos reales de la app
  (patrón `00 55 00 00`) y eso rompe el arranque por sí solo.

**Conclusión del port:** hay que recompilar `functions.c` para Cortex-M0 y
enlazarlo en el hueco FF `0x23068-0x23FFF` (3.988 B caben en 3.992), repuntar
los 6 hooks con BLs correctos y **remapear las llamadas al firmware**, porque
las direcciones del research no coinciden con nuestra app:
`initializeHardware` = 0x2225 (en nuestra app 0x2224 es un epílogo
`movs r0,#1; pop {r4,r5,r6,pc}`) y `nfcInterrupt` = 0x8EB1 (en la nuestra
0x8EB0 cae en mitad de una función). Varias están marcadas `NOT FOUND` en el
propio `functions.c`.

Estado del móvil: stock restaurado y MIFARE re-habilitado (§4b), Enforcing,
`mState=on`.

## Update 11: la prueba de TX crudo — el primitivo se ejecuta

Sesiones del cierre del 2026-12-04. Resultado en tres partes.

**1. El handler funciona.** `2f 28 01 09` (leer `0x40020200`) devuelve
`4f 28 11 00 <16 bytes>` en cuanto el canal está limpio, p. ej.
`00 cc 10 0e 9d 94 6b f9 6d 75 0e e6 cb 9c 92 6e 9d`. El contenido cambia
entre sesiones, así que el buffer es real.

**2. El TX por registros se ejecuta y el frame sale.** Con `0A <nbits> <bytes>`
(paridad automática) el handler escribe `0x40020030/A4/0C/04/08/10` y devuelve
los 16 bytes del RX. En estado T2T (sin RFREG) el frame `30 04` transmitido
provocó la **activación de la tarjeta** (`61 05`, UID `eb cc 66 65`): el frame
llegó físicamente al aire. Descriptor probado: `0x80003` (research, listen) y
`0x80005` (stock, reader); ambos transmiten sin fault.

**3. En modo MIFARE la tarjeta no contesta a `30 04`.** Tras el replay del
RFREG, el buffer RX queda estático entre lecturas (`08 b6 dd 65 24 ...`, solo
cambian 3-4 bytes de estado entre intentos), señal de que no entra trama nueva.
Hipótesis: el frame de nuestro handler no lleva lo que el camino stock añade
(cabecera/CRC/longitud en bits) o la tarjeta no está seleccionada en ese punto.
Para decidirlo hace falta comparar contra un intercambio stock conocido
(leer `0x40020200` justo después de un `10 30 04` que sí responde).

**Gotchas de transporte confirmados (importantes para la próxima sesión):**
- Tras el replay del RFREG la cola de respuestas lleva trama y media de retraso
  (acks `4f 28 01 00` del enable, `40 02 00 00` de los `20 02` del replay).
  Hay que **drenar ~12 tramas** (`rf 200` x12) antes de mandar comandos
  propios, o se leen respuestas viejas.
- `w <hex>` no lee la respuesta; hace falta `rf <ms>` detrás.
- El estado tras el smash sigue siendo una lotería: ~50% de las sesiones el
  chip se queda mudo en i2c (proceso en estado D). Matar, reescribir stock y
  reintentar.
- La receta que completa el replay es `init` + `replayw rfinit36.txt` completo
  (con la primera línea "basura" del log del HAL).

Estado del móvil: stock restaurado (`cmd5 len=0`), MIFARE re-habilitado
(`hal_vs_rfreg_update` #0x0C y `Mifare Legacy : 1`), montajes revertidos,
Enforcing, `mState=on`.

## Update 12: qué hace el camino stock que el nuestro no (volcado de registros)

Volcado de `0x40020000` (64 B), `0x40020100` (32 B) y `0x40020200` (32 B) justo
después de un intento de lectura stock, usando el handler de lectura:

- **`0x40020100` conserva el último frame transmitido, con CRC**: el discovery
  del firmware ya hace el SELECT a nivel RF; el buffer contenía
  `93 70 eb cc 66 65 24 29 16` = SELECT (0x93 0x70 + UID + BCC `24`) + CRC-A
  (`29 16`). Prueba de que el front-end transmite frames con CRC y de que la
  tarjeta está seleccionada a nivel RF antes de cualquier activación NCI.
- `0x40020008` (longitud TX) y `0x40020010` (descriptor) quedan **a cero tras el
  envío**: no se pueden leer "después"; habría que capturarlos en el momento
  del envío (hook).
- **La activación `61 05` es perezosa y la dispara el primer frame de datos**:
  en varias sesiones la provocó nuestro propio frame por registros
  (UID `eb cc 66 65`, SAK `08`, ATQA `04`), pero no siempre (una sesión de tres
  no la produjo). Es una carrera con el estado del discovery.
- **El buffer RX `0x40020200` no contiene la respuesta de la tarjeta en estas
  pruebas**: cabeza estable `08 b6 dd 65 24`, cola estable `92 6e bf` y solo
  4-8 bytes centrales cambian entre intentos. Con el camino stock sí aparecen
  ahí las respuestas (nonce del AUTH). Conclusión probable: el receptor del
  front-end no queda armado solo por escribir los registros de TX; el envío
  del camino stock hace algo más (estado/descriptor/armado de RX) que aún no
  replicamos.

Siguiente paso natural: capturar en el momento del envío lo que escribe
`0x9A64` (descriptor, longitud y flags) con un hook mínimo, en vez de leer los
registros después. Es el dato que falta para replicar el envío completo.

Estado del móvil: stock (`cmd5 len=0`), RFREG #0x0C + `Mifare Legacy : 1`,
montajes revertidos, Enforcing, `mState=on`.

## Update 13: llamar al envío stock desde nuestro contexto también crashea

Se añadió al handler el comando `0B <len> <bytes>` que llama directamente a
`0x9A64(buffer, len, 0)` (el envío real, con los mismos argumentos que usa el
handler raw). Resultado en dos sesiones: tras mandar el comando el chip deja de
responder (sin trama de respuesta y comandos posteriores muertos). Igual que
pasaba con `0x1E48C`: `0x9A64` depende del estado que prepara el handler raw
`0x1DF5A` antes de llamar; no es invocable desde el canal vendor.

El handler quedó con el comando `0B` y 264 B (límite 292).

**Siguiente diseño (sin probar):** pre-hook en `0x431A` que NO toque la pila:
- parchear los 4 primeros bytes con un `bl` al payload,
- el payload hace `push {r0-r7,lr}` (la misma instrucción que reemplaza),
  copia `[sp]`, `[sp,#4]`, `[sp,#8]`, `[sp,#12]` (buf, len, r2, r3) a un buzón
  en RAM y salta a `0x431E` (cuerpo original).
- Al no reescribir `[sp,#32]` (el pc guardado) ni re-entrar en el cuerpo desde
  cero, evita el modo de fallo de los trampolines anteriores.

Con eso se ven los argumentos reales de cada envío; para el descriptor de
`0x40020010` haría falta además capturar dentro de `0x9A64` justo antes del
store (el valor se limpia después del envío).

Estado del móvil: stock (`cmd5 len=0`), RFREG #0x0C + `Mifare Legacy : 1`,
montajes revertidos, Enforcing, `mState=on`.

## Update 14: la secuencia exacta del envío stock (y el comando lean)

Desensamblado completo de `0x9A64` (con literales resueltos). El envío stock:

1. copia el payload a `0x40020100` (o escribe cabecera `0xF0, len+1` y copia
   detrás si el 3er argumento == 1),
2. `0x40020008 = len * 8` (bits; no toca `0x40020030`, `0xA4`, `0x0C` ni `0x04`),
3. descriptor `0x40020010 = 0x80001 | flags` (`|2` o `|4` según ramas, `|0x40`
   en una rama de config), y
4. en una rama puntual hace `[0x40020100] |= 2` antes de disparar.

Nuestro handler escribía de más: `0x40020030=0xFFFFFFFF`, `0x400200A4=0xFFFFFFFF`
y `0x4002000C=0x01000000` son del modo listen del research y **pueden estar
desarmando el receptor**. Se añadió el comando `0x0c <nbytes> <bytes>` ("lean")
que replica solo los pasos 1-3 con descriptor `0x80005`, y se quitó el `0B`
(llamada a `0x9A64`, que crashea). Handler: 268 B de 292.

**Prueba (sesión MIFARE, tras replay + drenado):** el comando lean se ejecuta y
responde (`4f 28 11 00 …`), la tarjeta activa (`61 05`, UID `eb cc 66 65`,
SAK 08) — pero `0x40020200` sigue mostrando el bloque estático
(`08 b6 dd 65 24 …`, solo cambia el tramo central) y no aparece una trama de
respuesta. Queda por comprobar si en modo reader la respuesta va al buffer RAM
del firmware (`0x20000C24`, donde ya vimos la respuesta truncada del AUTH); la
sesión que lo iba a medir se quedó atascada en i2c.

Estado del móvil: stock (`cmd5 len=0`), RFREG #0x0C + `Mifare Legacy : 1`,
montajes revertidos, Enforcing, `mState=on`.

## Update 15: diagnóstico Codex — el envío probado es 0xA3AA, no 0x9A64

Revisión estática independiente (Codex) del camino de datos. Conclusión:

1. **El `10 30 04` que funciona NO pasa por `0x431A`**: tras cualquier auth
   vendor, el estado en RAM `0x20000490` es distinto de cero y el handler raw
   toma la rama whitelist (`0x1DFBE`) → **`0x1E48C` → `0xA3AA`**. `0x1E48E` es
   el único llamador no-discovery de `0xA3AA`.
2. **`0xA3AA` es el envío MIFARE probado** y hace un handshake completo que
   nuestro camino "lean" no hace:
   - `0xA3B0` → `0xB3CE`: limpia bits pegajosos de estado en `0x40020030`
     (bits 0,1,2,3,7,9) y bit 7 de `0x400200A4`;
   - `0xA3B4` → `0xB3A6`: pulso de bits 16-18 (`0x70000`) en `0x4002002C`;
   - `0xA3BC-0xA3C2`: **bit 0 de `0x4002005C` a 0**;
   - `0xA3C4-0xA3CC`: copia el frame a `0x40020100` (`0x21FEC` = memcpy);
   - `0xA3CE-0xA3D4`: **bit 30 (`0x40000000`) de `0x4002005C` a 1**;
   - `0xA3D6-0xA3E0`: `0x40020008 = len*8`, `0x40020010 = 0x80005`;
   - `0xA3E2-0xA39C`: espera el evento **`0x1000`** (TX-done) en RAM
     `0x20000B10` con `0xB530` (lo pone el estado RF en `0x7A5C`, lo limpia
     `0x7F8A`);
   - `0xA39E-0xA3A6`: `0xB3A6` otra vez y **bit 30 de `0x4002005C` a 0**.
3. Nuestro "lean" solo escribe longitud + descriptor: el front-end se queda en
   el estado post-discovery/recepción y el descriptor no se atiende como frame
   de reader. Por eso la tarjeta no ve un frame válido y `0x40020200` mantiene
   contenido viejo.
4. El descriptor correcto es `0x80005` (nada de `|2`, que es listen/9 bits con
   `0x40020004` bit 14). CRC y paridad los pone el front-end: el buffer solo
   lleva los bytes de datos, sin `0xF0` ni CRC. `0x21FEC` es memcpy; llamarlo
   no es necesario.
5. La respuesta se lee de `0x40020200`; la copia a RAM `0x20000C24` la hace
   `0xEDAE` vía `0x43B2`. La longitud real es `([0x200001C4]<<14)>>23` =
   bits 17:9 de `0x400200B4`.

**Parche propuesto para `nfc_rawtx_handler.s`**: que `0x0C` replique `0xA3AA`
(llamadas a `0xB3CE`/`0xB3A6`/`0xB530`/`0xB3A6`, bits de `0x4002005C`, longitud
y descriptor, espera acotada del evento `0x1000`, y lectura de `0x40020200`),
eliminando los comandos `0x08`/`0x0A` de listen para que quepa (~90 B más; el
handler está en 268/292). **Prueba barata previa**: llamar a
`0x431A(frame, len, 1, 0)` tal cual lo hace `0x1DFA2` — nunca se probó
directamente (solo se probaron `0x9A64` y `0x1E48C`).

Confianza: alta en el mecanismo (el camino que funciona es `0xA3AA`); media en
que esto explique todos los fallos previos. Sin verificar en dispositivo.

Estado del móvil: stock + MIFARE restaurados, Enforcing; el stack NFC quedó en
`turning on` tras el último wedge y necesita reinicio del teléfono.

### Update 15b: primera prueba del parche 0xA3AA — falla

Con el parche aplicado (handler de 252 B: solo `0x0C` réplica de `0xA3AA` y
`0x09` lectura de RX), la sesión arranca, el replay del RFREG completa, pero el
comando `0x0C` **no responde** (ni trama ni error): alguna de las llamadas
auxiliares (`0xB3CE`, `0xB3A6`, `0xB517` o `0xB530`) hace fault desde nuestro
contexto. Siguiente prueba barata: aislar cuál, con un comando por llamada
(una sesión por helper), o probar la llamada única
`0x431A(frame, len, 1, 0)` que incluye todo el setup.

Nota de estado: tras reiniciar el teléfono, el servicio NFC de Android no
arranca (`Can't find service: nfc`) y el teléfono sigue bloqueado; el HAL stock
no llegó a subir el RFREG. Hay que revisar el arranque del NFC en el móvil
antes de seguir con las sesiones.

### Update 15c: llamada directa a 0x431A — transmite y activa, pero el chip se cae

Handler reducido a `0x09` + `0x0C` (124 B); `0x0C` llama a
`0x431A(frame, len, 1, 0)` tal cual lo hace `0x1DFA2`. Resultado en sesión
MIFARE: tras el replay y el drenado, el comando escribe y **la tarjeta se
activa** (`61 05`, UID `eb cc 66 65`, SAK 08) — el frame sale al aire por el
camino bueno — pero no hay respuesta de 17 bytes del handler y el chip deja de
aceptar escrituras (`errno=85`) justo después. Es decir: 0x431A transmite,
pero al volver deja el contexto del canal vendor roto (o el chip queda ocupado
en el estado RF).

Siguiente paso: no llamar a 0x431A desde el handler, sino replicar su parte
útil sin el `0x55C0/0x55DA` de evento, o hacerlo desde un hook del propio
handler raw (donde ese contexto sí es válido) y sacar el resultado por un buzón
en RAM.

### Update 15d: bits de 0x4002005C inline — sin crash, pero sigue sin respuesta

Réplica inline (188 B, sin llamar a ningún helper): bit0 de `0x4002005C` a 0,
copia del frame a `0x40020100`, bit30 a 1, `0x40020008=len*8`,
descriptor `0x80005`, espera de ~24 ms y bit30 a 0. El handler responde
(17 bytes, sin crash), pero `0x40020200` sigue mostrando el bloque estático
(`08 b6 dd 65 24 …`, solo cambia el tramo central): no hay trama recibida.

Conclusión de la serie: hacen falta las llamadas de estado que sí hacen los
helpers stock (`0xB3CE` limpia bits pegajosos de `0x40020030`/`0xA4`, y
`0xB530` gestiona el evento TX-done `0x1000`), pero invocarlas desde el
contexto vendor hace fault. El camino correcto es un hook **dentro del handler
raw** (`0x1DF5A`/`0x1DFA2`), donde ese contexto sí es válido, con un buzón en
RAM para leer el resultado desde el canal vendor.

Estado: stock, MIFARE re-habilitado, Enforcing, mState=on.

## Update 16: RESUELTO — la sesión no estaba en modo reader MIFARE

Causa raíz de todos los fallos: tras el replay del RFREG la sesión **nunca
armaba un poll NFC-A pasivo**. El replay termina con `21 03 05 02 80 01 82 01`
(modos *listener* `0x80`/`0x82`), `init` activa como T2T (`61 05 | 01 01 02 00`)
y el `deact` + select `21 04 03 01 81 80` se rechaza (`41 04 01`). Los envíos
por registros se hacían en un estado RF que no era reader.

**Receta verificada (stock y nuestro handler):**
```
init
replayw /data/local/tmp/rfinit36.txt
rf 200  (x12)
deact
rf 300
w 21 03 03 01 00 01      <- poll NFC-A pasivo (0x00)
rf 600
act 4000
auth 4 [clave-privada]      -> RSP: 40 00
readblk 4                -> RSP: 10 ec 39 3a 00*12 7c 00
replayw cmd_lean4.txt    -> 2f 28 04 0c 02 30 04 (TX por registros)
replayw cmd_rx.txt       -> 2f 28 01 09 (leer 0x40020200)
```
Con el RFREG cargado, el poll clasifica la tarjeta como **MIFARE**: `61 05 |
01 80 81 00 ... eb cc 66 65 01 08`, `ACTIVATED intf=80 proto=81`.

**Prueba definitiva de nuestro TX** (mismo handler de 188 B, sin helpers):
lectura stock del bloque 5 siembra `0x40020200` con
`10 00*15 b1 00`; el `0x0C` transmite `30 04`; la lectura de `0x40020200`
devuelve `10 ec 39 3a 00*12 7c` — los datos del **bloque 4**. La tarjeta
recibió el frame y el front-end guardó su respuesta. `0x40020200` = 16 bytes
de datos; `0x20000C24` = `10 <datos>` (payload NCI crudo).

La secuencia inline actual (bit0 de `0x4002005C` a 0, copia, bit30 a 1,
`0x40020008=n*8`, `0x40020010=0x80005`, espera, bit30 a 0) **es suficiente**:
no hacen falta `0xB3CE`/`0xB3A6`/`0xB517`/`0xB530`. El "no response" de la
réplica con helpers era un cuelgue en `0xB530` esperando el evento `0x1000`
que un envío por descriptor no genera en T2T.

Artefactos: `exploit/exp-claude/` (s13, s16, s17, s18 y logs).
Nota: `2f 24 04 <addr>` NO es lectura arbitraria (devuelve bytes de config RF);
para leer memoria se usa el handler `05`. Fiabilidad: el wedge i2c post-smash
sigue siendo 1-de-4 a 1-de-2; reintentar con reescritura de stock entre medias.
Móvil restaurado: stock, MIFARE legacy (`RF register check sum 0xF37D`),
montajes fuera, Enforcing, `mState=on`.

## Update 17: darkside por el controlador interno — resultado NEGATIVO definitivo

Implementado y probado el comando de paridad explícita (`0x08 <nbits> <bits>`,
handler `exploit/exp-claude/handler_final.s`, 260 B) con todas las variantes
documentadas por el research: descriptor `0x80003`/`0x80005`, bit 14 de
`0x40020004`, buffer empaquetado a 9 bits/byte, `0x4002000C = 0x01000000`,
`0x40020030/A4 = 0xFFFFFFFF`, ventanas cortas y largas.

- El comando se ejecuta (el handler responde, sin crash) pero **la tarjeta no
  contesta**: `0x40020200` no cambia en ninguna de las configuraciones
  (matriz completa en `ds2a.log`, `s24_1.log`, `s25_1.log`, `s26_1.log`,
  `s27_1.log`).
- Control positivo en las mismas sesiones: el envío normal `0x80005` sí
  funciona (bloque 4 por registros, `readblk` stock, NAK `10 04 00` con frame
  malo). El fallo está aislado al camino de paridad explícita.
- Conclusión: el juego de registros de paridad del research es el de
  **listen/emulación de tarjeta**, no se atiende en modo reader; el oráculo de
  darkside (NACK de 4 bits) no es observable por esta vía.

Datos útiles verificados además: auth vendor + `w 00 00 03 10 60 04` devuelve
`10 <nt4> 00` (nt vivo en `0x40020200`); `challenge.c` (Crypto1 proxmark)
calcula p64/nr_enc/ar_enc/at_enc. Darkside sobre este controlador requeriría
lector externo (Proxmark3/ACR122U), y esta tarjeta además no sigue el LFSR.

Artefactos en `exploit/exp-claude/` (handlers, `ds_driver*.py`, `challenge.c`,
logs s19-s27). Móvil restaurado: stock, MIFARE (`check sum 0xF37D`), montajes
fuera, Enforcing, `mState=on`.

## Update 18: segunda tarjeta (e1 8b 9f 34) — PRNG clásico, pero sin clave conocida

Tarjeta de casa nº1: UID `e1 8b 9f 34`, MIFARE Classic 1K (SAK 08).

**Nonces (leídos del bloque RF 0x40020000 +0x64 tras cada auth vendor):**
`86d033c0`, `ed49e4f0`, `af4ea4f6`, `5f17d9b8`.
`prngscan` (escaneo completo 2^32): distancias 3882, 62038 y 141, consistentes
módulo 65535 entre pares. **La tarjeta sigue el LFSR clásico de MIFARE** — al
contrario que la `eb cc 66 65`. Por tanto `nested` aplica y `hardnested` es
viable.

**Dictionary (clave A) en esta tarjeta:** ninguna de las 101 claves abrió los
sectores 0-8 ni 13-15 (1.191 auths, todas `40 03`). Sectores 9-12 sin probar
(desincronización del canal en dos intentos). Clave B sin probar (el vendor
auth la soporta con el byte 0x90 en vez de 0x10).

**Qué falta para el nested:** una clave conocida en al menos un sector. Sin
ella no hay arranque del protocolo; el dictionary de clave A no la dio.
Siguiente pasada: clave B en todos los sectores y clave A en 9-12.

Artefactos: `exploit/exp-claude/` (s29-s37, scripts de parseo y `prngscan`).
Móvil restaurado: stock, MIFARE (`check sum 0xF37D`), montajes fuera,
Enforcing, `mState=on`.

## Update 19: nested también necesita paridad — bloqueado por el mismo límite

Codex analizó el fuente de mfoc (`mfoc-src/src/`). El nested real hace:

1. auth completa del sector con clave conocida (sesión Crypto1 abierta),
2. **comando de auth cifrado para el sector objetivo bajo esa sesión, con
   paridad arbitraria** (`nfc_initiator_transceive_bits(...,
   NP_HANDLE_PARITY = false)`),
3. captura del `NtEnc` y sus 3 primeros bits de paridad,
4. `lfsr_recovery32(Ks1 = NtEnc ^ NtProbe, ...)` para cada distancia de PRNG.

El front-end de nuestro controlador **no sirve el descriptor de 9 bits/paridad
en modo reader** (lo mismo que bloqueó darkside), así que el paso 2 no es
reproducible: las capturas con auth plana (nr_enc/ar_enc/at_enc + nt) no
contienen los bits de keystream que necesita `lfsr_recovery32`. Hardnested usa
la misma primitiva. Conclusión: **nested/hardnested/darkside requieren lector
externo; el móvil no puede hacerlos**. Los ataques que sí quedan en el móvil:
dictionary (auth plana), lectura con claves conocidas, captura + mfkey32 de
claves de lector y, a futuro, emulación.

Además, la clave aportada por el usuario (`9F AE C3 B4 F7 2D`, A del sector 1)
**no verifica** en la tarjeta `e1 8b 9f 34` ni como A ni como B (`40 03` en
ambas). Puede ser de otra tarjeta, otro sector o un typo. Las variantes
(byte-reverse, sector 0) no llegaron a probarse por wedges de sesión.

Móvil restaurado: stock, MIFARE (`check sum 0xF37D`), montajes fuera,
Enforcing, `mState=on`.

## Update 20: clave del sector 0 verificada; matriz de descriptores agotada

**Clave correcta:** `9F AE C3 B4 F7 2D` es **key A del sector 0** y verifica
(`auth 0` -> `40 00`). Bloque 0 leído: UID `e1 8b 9f 34`, BCC `c1`, SAK `08`,
ATQA `04 00`, fabricante `04 f8 b8 42 04 f9 85 98`. No se reutiliza: como A en
1-15 y como B en 0-15 todas fallan (`40 03`). Sólo el sector 0 es legible.

**Matriz de descriptores (handler `magic_sel.bin`, 10 variantes):**
`0x80F09`, `0x80F09`+bit14, `0x80F09`+bit14+9-bit, `0x10004`, `0x80021`,
`0x80041`+`buffer[0]|=2`, `0x4`, `0x80009`, `0x80F09`+`0x4002000C`, y la
combinación con 9 bits. Cada variante precedida de `deact`+`sel` y auth del
sector 0. **10/10 auth OK, 10/10 semillas OK, 20/20 lecturas de RX idénticas
al bloque 1 (`00 ... b1`): ninguna reacción de la tarjeta, ni un NAK.**

Mapa corregido de ramas de `0x9A64` (config en `0x2000031C`): bit8 ->
`0x80F09` (con bit19), `0x80001` especial (bit15), `0x80021`/`0x80040|r5`
(bit21), `0x80001|r5` (bit17); bit8 claro -> `0x10004`/`0x4` (bits 11:10, bit15,
bit0), o bits 27/28/29 de `0x40020008` vía `0xB41A/B426/B432`. **Ninguna rama
escribe `0x40020004` bit14 ni `0x4002000C`**: los descriptores son codificación
de comandos, no modos raw.

**Conclusión:** el TX con paridad del caller no existe en reader en este
front-end (sólo en listen/emulación). Nested, hardnested y darkside quedan
bloqueados por el controlador. Queda por probar (largo plazo) la ruta
NFCEE/APDU como transporte alternativo y los envíos stock desde contexto raw.

Móvil restaurado: stock, MIFARE (`check sum 0xF37D`), montajes fuera,
Enforcing, `mState=on`.

## Update 21: ROTO — el auth del vendor stock ES el primitivo del nested

Hallazgo clave (Codex, verificado en dispositivo):

1. **El motor Crypto1 del controlador sigue armado dentro de la sesión y cifra
   el TX.** No hace falta control de paridad: la calcula el hardware sobre el
   cifrado, que es lo correcto.
2. **`auth <sector> <clave>` dentro de una sesión viva se transmite cifrado
   bajo la sesión actual.** La tarjeta responde con su **nonce cifrado
   (NtEnc)**, legible en crudo en `0x40020064`. El controlador luego lo
   descifra con la clave *suministrada* (fórmula mfkey) y continúa la auth con
   Nr = 0xFFFFFFFF.
3. **Prueba completa con clave conocida:** sector 0, clave
   `9F AE C3 B4 F7 2D`. Primera auth -> nt base `0xAF73AC82`. Re-auth del
   mismo sector -> `0x64 = 0x9660ED3F`. El modelo nested
   `C = Nt2 ^ crypto1_word(crypto1_init(K), uid ^ Nt2, 0)` barrido sobre los
   sucesores del PRNG da **un único** candidato (`d=26324`,
   `Nt2=0xDD034F5B`, `ks=0x4B63A264`); `lfsr_recovery32` + rollback
   recuperaron exactamente `[clave-privada]`. La cadena entera funciona sobre el
   controlador stock.
4. **Sector desconocido:** con NtEnc de un sector objetivo, `lfsr_recovery32`
   deja ~60.000 claves candidatas (32 bits de keystream, ambigüedad de 16
   bits). mfoc las reduce con los bits de paridad de la respuesta, que **no
   hemos localizado** en el bloque RF; y el nonce de la segunda auth es
   determinista (congelado), así que no hay muestras independientes. Vía
   práctica: probar los ~60k candidatos contra la tarjeta (auth en el
   dispositivo) — factible por lotes y reanudable.

Descartado definitivamente en esta pasada: `0x9CBE` no calcula paridad ni CRC
(es envío ISO-DEP de dos segmentos), `0xA080`/`0xA16E` no son entradas de
envío, y el stock no referencia nunca `0x40020004` salvo en la máquina de
estados de activación RF. `0x9D9A` es el envío de bits para anticolisión
(7/4 bits), no empaquetado de paridad.

Artefactos: `exploit/exp-codex2/` (s1-s12, `c1.py`, `nested_scan.c`,
`knownkey_scan.c`, `nested_recover.c`). Móvil restaurado: stock, MIFARE
(`check sum 0xF37D`), montajes fuera, Enforcing, `mState=on`.
