# S3NRN82 NFC controller research — 2026-12-02

Status labels in this document:

- **Verified on the reference device** — observed on the SM-G973F over ADB.
- **Statically validated** — checked offline against the exact stock image.
- **Not tested** — planned or inferred, not a product claim.

The NFC firmware has been written in a stock recovery test on the reference
device. The stock app, its SHA-256 and its stock signature restored the
controller; no ROM or Android partition has been flashed. The custom firmware
remains the next gate.

## Device and stack

- Reference device: Samsung Galaxy S10 SM-G973F (`beyond1lte`, Exynos 9820).
- NFC controller: Samsung S3NRN82 (Cortex-M0 class), I2C at `0x27`, exposed as
  `/dev/sec-nfc`; kernel driver `drivers/nfc/sec_nfc.c`.
- Android stack: LineageOS 22.2, Samsung `nfc_nci_samsung` HAL (HIDL 1.2),
  proprietary NCI GID `0x0F` (`FW_CFG`, `clearLMRT`, `fw_force_update`).
- Stock firmware: `sec_s3nrn82_firmware.bin`, 151,852 bytes, SHA-256
  `d315cd8bf47d90b7537aa978cb52299b7f2a56e8748588fb980b83ee823c0bfb`.
  The app payload is 151,552 bytes at flash `0x2000`; the 300-byte header is
  stored in front of it.
- The HAL binary is a byte transport. Strings and on-device checks found no
  MIFARE, parity or raw-mode interface.

## Why the stock stack cannot run Crypto1 reader attacks

NCI 1.0 §8.2.1: NFC-A Data Messages do not carry the Crypto1 parity bits; the
NFCC inserts, checks and removes them. Samsung's MIFARE interface and
`MifareClassic.authenticateSectorWithKeyA()` are black-box oracles: the key and
UID go in, success or failure comes out, and the host never sees nonces,
keystream or parity.

Consequences with the stock firmware and NCI stack:

- `mfoc` (nested), `mfoc-hardnested` and `mfcuk` (darkside) cannot work.
- Full Mifare Classic emulation is impossible; Android HCE only covers
  ISO-DEP/APDU.
- Gen1a `0x40/0x43` and Gen3 APDU commands are not reachable through the
  Android API.
- A fixed NFCBinder bridge would at most provide known-key reads/writes,
  dictionary checks and EMV, not key recovery.

## Bootloader vulnerability and no-flash probe

The S3NRN82 bootloader does not validate the signature length before copying
it to a stack buffer. The publicly documented research is SVE-2019-16169
(Samsung, March 2020 SMR; the pr0misc research labels it CVE-2021-25464).
Samsung shipped a fix for chips manufactured from April 2020; an older chip
can still be vulnerable.

A controlled no-flash probe was run on the reference device:

- Control: `ENTER_UPDATEMODE` with a 32-byte hash and a 128-byte signature —
  the bootloader acknowledges the frames and keeps responding to
  `GET_BOOTINFO`.
- Probe: the same command with an oversized hash (0x2A0 bytes) — the
  bootloader acknowledges the frames and then stops responding for at least
  5 seconds.
- The probe was reproduced twice. Closing the device and restarting the
  Samsung HAL recovered the controller. No flash write, no reboot.

**Verified on the reference device:** this unit is vulnerable to the
bootloader overflow.

The probe deliberately did not send the update-sector or complete commands.
Writing the bootloader region itself is out of scope: a corrupt bootloader has
no software recovery, while the app region can be restored with the stock
firmware.

## Custom firmware image

The public research project `pr0misc/Samsung_S3NRN82_Research` was used as the
starting point. The image is built on the exact stock S10 file above:

- `custom_firmware.bin`, 151,552 bytes, SHA-256
  `71aff06cc2d27134a30058ec219911bfd983c2da32428adf1aee91edacfdd7b5`.
- 3,904 changed bytes in 155 ranges relative to the stock 151,552-byte image.
- One header byte changes the build-date string; the two 128-byte header
  blocks (signature/certificate material) are unchanged.
- The payload is at file offset `0x22AE0`, 3,988 bytes. It matches the
  compiled `functions.bin` except for 51 relocation bytes; all **28/28** BL
  targets resolve to the expected payload functions.
- Verified hooks:
  - `0x21FC` → `overrideStartup`
  - `0x5F90` → `potentialMemorySetup`
  - `0x11158` → `overrideVersionNumber`
  - `0x1120C` → `getArbitraryMemory`
  - `0x1B1D0` → `handleNfcRequest`
- Additional patches disable version/check branches and adjust two startup
  paths.

The payload contains parity helpers (`cryptoParity`, `checkParity`,
`sendNfcParityResponse`, `sendNfcBitResponse`), block/select handlers and the
sniffer log. These are the building blocks for raw mode and card emulation;
they are **not** a working nested/hardnested/darkside/emulation product yet.
The private image and build inputs are retained locally and are not part of
this repository.

## Write-only loader

A separate write-only loader was built to validate the flash path without the
signature-bypass exploit:

- Normal update path only: `ENTER_UPDATEMODE` with the public stock S9 hash
  and signature, 37 sectors of 4 KiB from `0x2000` to `0x26FFF`, then
  `COMPLETE`.
- Total write: exactly 151,552 bytes. The loader never sends an address below
  `0x2000`, never touches the bootloader, and does not run the exploit or the
  test-tool commands.
- The first test writes the stock app image back (same behavior as the current
  firmware), then the custom image, then the runtime checks.

Open risks in the loader path:

- The loader uses the public S9 stock hash/signature. The S10 bootloader may
  accept or reject it; this is the main unknown.
- The S9 bootloader dump shows that `COMPLETE` re-hashes the written data and
  compares it with the hash from `ENTER_UPDATEMODE`. With the S9 hash and S10
  data the check will fail; the loader ignores the response and the write has
  already happened. The S9 boot path does not re-verify the data hash. The S10
  may differ.
- The S9 exploit's `LR=0x0165` shellcode is not verified on the S10. The
  write-only loader avoids it; the exploit is a separate gate.

## Read-only bootloader dump attempt

The public research uses a `2F 24 04` read command to dump the bootloader.
On the reference S10 this command is not exposed without the exploit's
test-tool setup: the first read returned no response, the I2C transaction
timed out and the controller stopped answering. Restarting the Samsung HAL
recovered it; `nfc_test` reports `BL ver: 81.00.0E.00, INT: OK`, the HAL is
running and `mState=on`. No flash was written and no reboot was needed.

This is why the bootloader evidence in this document is the public S9 dump,
not an S10 dump; the S10 bootloader is a different build (`82 00 01 00`
versus `82 00 00 00`).

## Backup and recovery

Before any write, a private backup was taken of:

- the stock NFC firmware (the 151,852-byte image above, hash verified);
- device metadata (`getprop`, `dumpsys nfc`, `nfc_test`, storage/partition
  layout);
- the user-visible files needed for a recovery scenario (photos, documents,
  downloads, pictures);
- the local ROM artifact hashes and paths.

The backup is retained privately; it is not part of this repository and
contains no keys or credentials in the published tree. The stock firmware is
the recovery image. A corrupt app region is recoverable with the stock
firmware through the HAL/Odin path; the bootloader is never written by the
custom image.

## Next steps

1. Write the stock app image with the write-only loader; verify that the NFC
   stack still initializes and the controller reports `INT: OK`.
2. If that passes, write the custom image and repeat the checks.
3. Only then validate the payload runtime (raw mode, parity hooks, emulation)
   and decide how to expose typed `nfc.*` operations through Operator/Core.
4. Keep every write explicit, target-bound and covered by a receipt; never
   expose an arbitrary root shell.

## Limits

- This is static validation plus a recovered no-flash probe. It is not a
  claim that nested, hardnested, darkside or full Mifare Classic emulation
  works on the S10.
- The S10 bootloader's signature acceptance, `COMPLETE` behavior and boot-time
  verification are not measured; they are inferred from the public S9 dump.
- The custom payload's runtime, RF timing and reader compatibility are not
  tested.
- Only the owner's device and lab cards are in scope. No third-party
  credentials, payment data or captures are part of this work.

## References

- Pentest Partners, *Breaking Samsung firmware or turning your S8/S9/S10 into
  a DIY Proxmark*: <https://www.pentestpartners.com/security-blog/breaking-samsung-firmware-or-turning-your-s8-s9-s10-into-a-diy-proxmark/>
- Christopher Wade, Black Hat USA 2020 / DEF CON 28:
  <https://i.blackhat.com/USA-20/Thursday/us-20-Wade-Beyond-Root-Custom-Firmware-For-Embedded-Mobile-Chipsets.pdf>
- Iskuri, S3NRN82 reverse engineering:
  <https://github.com/Iskuri/Samsung-NFC-Controller-Reverse-Engineering>
- pr0misc, S3NRN82 research:
  <https://github.com/pr0misc/Samsung_S3NRN82_Research>
- NFC Forum, NCI 1.0 §8.2:
  <https://github.com/ElectronicCats/ElectronicCats-PN7150/blob/master/datasheets/NFC%20Forum/NFC%20Controller%20Interface%20Specification%20V1.0.pdf>
- mfoc-hardnested: <https://github.com/nfc-tools/mfoc-hardnested>

## Update — 2026-12-02: stock recovery and custom path

The first write-only test used the first 151,552 bytes of the stock file and the
public S9 hash/signature. The controller accepted the write but did not boot the
app. The correct stock app is the **last** 151,552 bytes of the stock container
(SHA-256 `dbd046e0…`); the stock signature block at container offset `0xAC` and
the app hash reflashed it. After the write the HAL initialized and the NFC state
reached `mState=on`; the controller answered NCI traffic again. The stock
recovery is verified on the reference device.

The public custom image is built on the wrong first slice. Rebased on the real
app, the custom image has SHA-256 `ea4a1a6d…`, 3,903 patched bytes, the payload
at app offset `0x229B4` and the hooks at `0x20D0`, `0x5E64`, `0x1102C`,
`0x110E0` and `0x1B0A4`. Its hash is not covered by the stock signature. The
persistent custom path therefore needs the public SVE-2019-16169 overflow to
bypass the signature check, with the custom app hash supplied in `cmd2` so the
`COMPLETE` hash check matches the written image. The S10 shellcode (`LR=0x0165`)
and the test tool are not yet validated on the reference device; a read-only
full-exploit/dump test is the next gate. The RAM-resident payload path
(`run_advanced`) remains an alternative for non-persistent emulation and
sniffer work. The stock recovery artifacts and the signature block are retained
privately and are not published.

### Read-only S10 exploit probe

The public `performNewExploit` + `dumpBootloader` sequence was run read-only on
the reference S10. It did not hang, but `2F 24 04` returned `FF` for the whole
`0x0000–0x1FFF` range: the S10 bootloader is not readable like the S9 dump, and
the `cmd2` responses differ (`01…` instead of `81…`). No S10 bootloader dump was
obtained; the S9 `LR=0x0165`/test-tool path is unproven on the S10. The stock
recovery loader restored the NFC afterwards (`mState=on`). The next persistent
custom attempt is the combined update: S10 overflow + the custom app hash in
`cmd2` + the custom app in `cmd4` + `cmd5`, without relying on the test-tool
read. The stock recovery remains the fallback.

### Combined custom update test

The combined loader (S9 overflow + custom hash in `cmd2` + custom app in `cmd4`
+ `cmd5`) was run on the reference device. It wrote about three sectors and
then the controller stopped acknowledging (`RETURN FAIL`); the loader reached
its timeout and no `cmd5` was sent. The stock recovery loader restored the NFC
(`37/37`, `mState=on`). The S9 exploit/test-tool path does not maintain the
update write on the S10; the S10 bootloader is a different build and its
`2F 24 04` read returns `FF`. The next options are a write-mode/toggle retry,
the RAM-resident payload (`run_advanced`), an S10-specific exploit, or an
external reader. The stock recovery is verified and remains the fallback.

### RAM/test-tool test

A RAM-only advanced runner (exploit + test tool + `writeTag`/`startTag`, no
flash write) was run. The test tool responded: `2f 28 01 12` → `4f 28 02 00 12`,
the `20…` commands and `2f 26 00`, and every `2f 22 fd 00…0b` tag-emulation
chunk returned `4f 22 01 00`. The chip accepted the tag data without a flash
write. The runner then stayed in its receive loop and the HAL was stopped; the
stock recovery loader restored the NFC (`37/37`, `mState=on`). The RAM/test-tool
path is viable for non-persistent emulation/sniffer work; the persistent custom
flash remains blocked by the S10 bootloader. A reader/tag test is the next
emulation gate; the nested reader-side is separate R&D.

### Clone, nested and bootloader research (2026-12-02)

- The RAM/test tool accepts tag-emulation data (`2f 22` → `4f 22`). A soft
  clone from a known dump is plausible if a real reader accepts the emulated
  tag; the normal phone already does dictionary/known-key dumps and Gen2 block-0
  writes. A reader test is pending.
- Nested/hardnested/darkside remain **not** available: the test tool is
  card-side and does not expose reader-side raw parity. Card-side mfkey32
  ("detect reader") may be possible through the emulation/sniffer, but it is
  unverified.
- The S10 bootloader is a different build: the S9 boot magic `0x5AF00FA5` at
  `0x3000` is absent from the S10 app (`51484038` at `0x1000`), `2F 24 04`
  returns `FF`, and the S9 hidden read/test path does not expose the S10
  bootloader. The pr0misc project claims S10 support and the RAM/test tool
  works, but the persistent `cmd4`/`cmd5` write stops after about three sectors.
  An S10-specific bootloader exploit or dump is required. CVE-2023-36482
  (S3NRN82 buffer copy, NFC service restart) is a separate app-side lead.

### S10 bootloader research (2026-12-02)

- The pr0misc project describes its custom firmware as **RAM-resident**: the
  loader triggers the SVE-2019-16169 overflow and uploads the RAM payload. This
  matches the observed split: the RAM/test tool works, the persistent flash
  write does not.
- The S10 remains a different bootloader build: the S9 magic `0x5AF00FA5` is
  absent from the S10 app, `2F 24 04` returns `FF`, and the S9 hidden read/test
  path does not expose the S10 bootloader. No public S10 bootloader dump was
  found; the S9 dump does not apply to the S10 flash.
- CVE-2023-36482 is a low-severity DoS (NFC service restart), not code
  execution, and does not unlock the persistent path.
- The persistent S10 path needs an S10-specific exploit/dump (or a sacrificial
  S10); the RAM/test tool is the working path for non-persistent
  emulation/sniffer/soft clone. Reader-side nested remains out of reach.

### CVE-2023-36482 research (2026-12-02)

- Samsung/NVD classify CVE-2023-36482 as a low-severity (CVSS 4.3, vendor
  severity 2.0) buffer copy in the S3NRN82 family that causes an NFC service
  restart. No public exploit or technical details are available; VulDB lists it
  as a denial of service with no exploit.
- The S10 app image is dated 2018-12-27, older than the 2023 report, so the
  app-side buffer is plausibly present. Turning the DoS into code execution
  would be original app-firmware R&D, not a ready exploit.
- The S10 bootloader remains the blocker for the persistent custom flash: the
  S9 hidden read path returns `FF`, no S10 dump is public, and the S9 exploit
  does not carry over. The S10-specific bootloader exploit or a sacrificial S10
  dump is required.

### Toggle retry

The combined update was retried with the normal stock write toggle
(`onOffModeOn=1`). It failed identically: about three sectors, then
`RETURN FAIL`, timeout and no `cmd5`. The stock recovery restored the NFC again
(`37/37`, `mState=on`). The S10 bootloader does not accept the `cmd4`/`cmd5`
write after the S9 exploit/test-tool sequence, independent of the toggle. The
persistent custom flash needs an S10-specific exploit; the RAM payload or an
external reader are the alternatives.

### Ten-agent consolidation (2026-12-02)

Ten read-only agents covered the app-side CVE and the S10 bootloader. The
results correct two earlier readings:

- **The S10 bootloader behaves like the S9 dump.** Replaying the public frames
  in a Unicorn emulation of the S9 dump reproduces the S10 response stream
  exactly; `01 00 00 00` is a normal ACK and `81 05 00 00` is verify status 5.
  The oversized-hash overflow almost certainly fired on the S10; the framing is
  unchanged. The reset path checks the `0x5AF00FA5` magic at `[0x2000]` plus a
  strap bit, and the `0x164`/`0x172` redirect boots the app entry from
  `[0x200C]` while skipping the magic check.
- **`2F 24 04` is not a memory read.** It is NCI `GET_RFREG_VER` (OID `0x24`;
  `0x04` is the payload length). The hidden command 6 belonged to S3FWRN5 and
  is absent on S3NRN82; the S9 bootloader dump was made with the private
  patched app, not with a bootloader command. There is no stock read path to
  the S10 bootloader.
- **The combined update failed by ordering.** A custom hash in `cmd2` fails
  verification, so update mode is never entered and `cmd4` is rejected. The
  working chain is: `cmd2` with the stock hash and signature block → `cmd4`
  custom data → `cmd5` mismatch (status 6, **no rollback**) → overflow with
  `LR=0x165` boots the app from flash. The stock recovery already proves the
  `cmd2`/`cmd4` path with the S10 hash and signature.
- **The pr0misc "RAM payload" is a flash image**, not code executed from RAM
  (the SC000 does not execute from RAM per PTP/DEF CON); `2F 22` is RF
  configuration. The path to a patched app is the decoy flash, not a RAM
  upload.
- **CVE-2023-36482 is DoS-only in practice.** Reachable unchecked copies land
  in global RAM (CORE_SET_CONFIG stack array at `0x1216A` is a proven crash;
  the RF/NDEF handler at `0x1FC58` and the NCI reassembly at `0x13A1E` are
  candidates), faults hang in the bootloader HardFault loop, and persistence
  would need the bootloader bypass anyway.

Next gate: the decoy test (stock `cmd2` → custom `cmd4` → `cmd5` status 6 →
overflow boots the custom app), with the proven stock recovery as the
fallback. Reader-side nested/hardnested/darkside still requires a raw
reader-mode primitive that would be original R&D on top of the patched app.

### Decoy test authorized (2026-12-02)

The owner authorized the decoy flash test on the reference device. The chain
is: stop the Samsung NFC HAL; `cmd2` with the S10 stock hash `dbd046e0…` and
the stock signature block → `cmd4` writes the rebased custom app
(`ea4a1a6d…`, flash `0x2000–0x26FFF`) → `cmd5` is expected to report status 6
with no rollback → reset → overflow with `LR=0x165` boots the custom app.
Verification canaries: `2f 28 03 01 ff ff` (the stock app rejects with status
1; the patched app should accept) and the `2f 24`/`2f 26` test-tool responses
against the stock baseline. After the test the stock image is restored with
the proven recovery loader. No reboot, no bootloader-region write. The result
is recorded below.

### Decoy test result (2026-12-02)

- The decoy write worked at the bootloader level: `cmd2` with the S10 stock
  hash and signature passed, `cmd4` wrote 37/37 sectors with ACKs, and `cmd5`
  answered status 6 (hash mismatch, **no rollback**).
- After the overflow, the custom app did **not** respond to the test tool; the
  chip returned to the bootloader on the next power-up.
- Planting the `0x5AF00FA5` magic in the image does not work: the `0x2000`
  page write is refused/lost and the bootloader runs. Preserving the magic of a
  previous stock recovery and writing the custom data only from `0x3000` also
  fails: the update session invalidates the magic.
- **Decisive control:** the stock app with one flipped padding byte (so `cmd5`
  fails and no magic is programmed) was written and booted through the
  overflow. The test tool answered `4f 28 01 00` (update unlock rejected),
  `4f 28 00 12`, `4f 24 09 00 FF×8` and `4f 26 01 00`. **The overflow boots the
  app without the boot magic.**
- Conclusion: the decoy boot path is valid; the pr0misc custom image itself
  does not boot on this unit. The next step is offline: validate and fix the
  custom app (hook/startup targets against the S10 app) or build a minimal
  patched app first, then repeat the decoy + overflow. The stock recovery
  restored the NFC after every test (`37/37`, `mState=on`).

### Minimal patched image boots (2026-12-02)

The first image built from the stock app by us (not pr0misc) was tested: a
2-byte patch at `0xfbe6` (`ldrb r2,[r1]` → `movs r2,#0x7E`) in the OID `0x28`
handler, which answers the HAL version ping (`2f 28 01 12`). It was written
with the decoy chain (stock `cmd2`, `cmd4`, `cmd5` status 6) and booted through
the overflow. The test tool returned `4f 28 02 00 7E` (stock: `00 12`),
proving the patched image runs. The image hash is `1a05e800…`; the stock
recovery restored the NFC afterwards (`37/37`, `mState=on`). This validates the
write → overflow → boot pipeline with our own image; the pr0misc image failure
was its payload, not the method. Next: an own read primitive (a handler that
returns memory) to dump the bootloader, then raw RF mode.

### Read primitive and S10 bootloader dump (2026-12-02)

- The custom image now carries a read handler (Thumb, ARMv6-M) at app offset
  `0x23068`, called from the OID `0x28` handler (`bl` patched at `0xfbe0`).
  Request `2f 28 06 05 <addr32> <n>` → `4f 28 <n+1> 00 <bytes>`.
- Verified on device: `0x2000` returns `FF FF FF FF`, the handler address
  returns its own bytes, and `0x0` returns `00 30 00 20` (initial SP) — the
  bootloader flash is readable from the app.
- The full `0x0–0x1FFF` dump completed (128 blocks, no failures): 8,192 bytes,
  SHA-256 `e562cb3d…`, **byte-identical to the public S9 bootloader dump**
  (0 differences). The S10 bootloader is the same build.
- Boot gate (confirmed from the dump): `[0x2000] == 0x5AF00FA5` **and** bit 0
  of `[0x40022C00] == 0` → jump to `[0x200C]` (app entry); otherwise the
  bootloader at `0x331` runs.
- The magic is programmed only by a verified `cmd5` (`0x1818` literal → flash
  write `0x1008`). `cmd4` refuses the `0x2000` page unless the data's first
  word is `0xFFFFFFFF`. This explains every decoy result: an update session
  invalidates the magic, and a failed `cmd5` leaves the chip booting the
  bootloader; the overflow boot works without the magic.
- Persistence path (next experiment, recoverable): the app-side payload can
  call the bootloader's flash routine `0x1008` to program the magic word
  itself, making the custom app boot normally across resets. The stock
  recovery remains the fallback.

### Persistence achieved (2026-12-02)

- The handler now includes OID `0x28` sub-command `0x07`: it calls the
  bootloader's flash routine `0x1008` to program `0x5AF00FA5` at `0x2000` from
  app context.
- Verified on device: read before the write `FF FF FF FF`; write status `00`;
  read after `A5 0F F0 5A`.
- After an HAL restart (chip power cycle, normal boot path, **no exploit**),
  the chip boots the custom app: the test tool answers the read command
  (`0x2000` returns the magic and `0x25068` returns the handler bytes) and
  `00 01 00 00` (bootinfo) gets no response — the bootloader is not running.
  The HAL initializes and NFC works (`mState=on`).
- The S10 now runs custom firmware **persistently across resets**. Updating it
  uses the same loop: decoy write (invalidates the magic) → overflow boot → the
  new image writes the magic again → persistent. The stock recovery remains the
  fallback.
- Next: the feature payload — raw RF mode with parity, then emulation, sniffer
  and the reader-side attacks.

### Raw RF foundation (2026-12-02)

- Register map: `0x40020004` bit `0x4000` enables parity; `0x40020008` length;
  `0x4002000C` configuration; `0x40020010` send command (`0x80003` =
  transmit with parity); `0x40020100` response data; `0x40020200` command data;
  `0x40020048` bit length.
- The bootloader's interrupt vectors dispatch through a RAM table at
  `0x20000000` (IRQ n → `[0x20000000 + 4n]`), so any interrupt can be hooked by
  writing a pointer in RAM from our firmware, without touching the bootloader.
- RAM is 12 KB (`0x20000000–0x20002FFF`); reads above it fault (recovered by the
  HAL power cycle).
- IRQ12's handler (`0x9F56`, entry at `0x20000030`) touches the RF SAK register
  `0x40020040`; it is the candidate hook for an RF-frame sniffer: on each
  event, copy the command/response buffers and the length to a RAM ring, then
  tail-jump to the original handler.
- The sniffer is the base for capturing authentication exchanges (nonces and
  parity) and then integrating mfkey32, nested, hardnested and darkside.

### RF hook test (2026-12-02)

- The app's interrupt-vector source array lives at `0x24B80–0x24BB8`; the IRQ12
  entry is the literal `0x9F57` at `0x24BAC`. Patching that literal to our
  trampoline address makes the app install the hook at every boot — verified on
  device: `[0x20000030] == 0x25069` after the decoy boot.
- IRQ12 did not fire during HAL-driven NFC without a card (the capture counter
  stayed unchanged), and the assumed ring area at `0x20002000` is in use by the
  app (it holds data, not captures). Writing there on a real RF exchange could
  corrupt application state.
- Next: map the app's RAM usage through the read primitive (12 KB, 64-byte
  chunks), choose a genuinely free buffer, and retest the hook with a card.
  The stock image was restored after the test (`mState=on`).

### RAM map and capture-readback constraint (2026-12-02)

- The full 12 KB RAM was dumped through the read primitive (192 chunks, no
  failures). Layout: `0x20000000` vector table; `0x20000100–0x20001600` app
  globals and buffers; `0x20001636–0x20001E3D` a ~2 KB zero region;
  `0x20001E3E–0x20002EFF` dense scratch/crypto data; the active stack sits near
  `0x20002F00–0x20002FFF`.
- The pr0misc `TagState` at `0x20002000` falls inside the dense region — a
  likely reason their payload destabilised the stock app.
- The capture ring moved to `0x20001680` (inside the zero region): the hook
  installs (`[0x20000030] == 0x25069`), the ring stays untouched by the app, and
  IRQ12 fires only on real RF events (one event during the exploit boot; none
  during normal HAL cycles).
- RAM does **not** survive the HAL power cycle (the counter resets after
  start/stop cycles). Reading a card-session capture therefore requires either
  flushing it to flash during the session (with flash-program stall risks) or a
  session in which the host itself drives the RF exchange.
- Both options are open; the card-side emulation path (where our firmware
  generates the nonces) is the more direct route to mfkey32, while the
  reader-side capture needs the flush design. The stock image was restored
  after the experiments (`mState=on`).

### NCI host notes (2026-12-02)

Reference sequences for a host-side NCI implementation (extracted from the
LineageOS `system/nfc` sources and the HAL traces):

- Framing: standard NCI frames; the transport toggles bit 7 of the first byte
  on each fragment.
- Initialisation observed from the HAL: `CORE_RESET` (`20 00 01 00`),
  `CORE_INIT` (`20 01 00`), `CORE_SET_CONFIG` frames (duration, proprietary
  configuration), then `RF_DISCOVER_MAP` (`21 00`), `RF_DISCOVER` (`21 03`),
  `RF_DISCOVER_SELECT` (`21 04`) and `RF_DEACTIVATE` (`21 06`).
- The stock map contains only ISO-DEP `{0x04, 0x03, 0x02}` and NFC-DEP
  `{0x05, 0x03, 0x03}`. The missing entry is
  `{MIFARE protocol 0x80, poll mode, MIFARE interface 0x80}`; the ROM patch
  adds exactly that.
- Discover uses the vendor technology byte `0x80` (Mifare) with frequency
  `0x01`.
- Mifare Classic authentication is sent as an NCI data packet (3-byte data
  header) whose payload is `[0x60 KeyA | 0x61 KeyB][block][UID 4][key 6]`.
  The controller performs Crypto1 internally and returns the ACK/NACK; the
  host never sees parity or nonces.
- Block read uses the same data path with `[0x30][block]`.

This is the reference for the typed `nfc.*` host work and for the firmware
hooks; it is not yet an implementation.

### Mifare Classic on the S3NRN82: stack breakthroughs (2026-12-02)

The device now detects a real Mifare Classic 1K card as **Mifare Classic**
through the AOSP stack, and the dictionary check reaches the key-testing
stage. Three stack-level findings made this possible:

1. **`NFC_PROTOCOL_T5T` is 0x80 on NCI 2.0**, the same value as
   `NCI_PROTOCOL_MIFARE`. `RW_SetActivatedTagType` evaluated the T5T branch
   first, so a Mifare card in POLL_A was routed to `rw_i93_select` and
   rejected before the Mifare branch. The ROM now intercepts
   `protocol == NFC_PROTOCOL_MIFARE` at the top of the function and calls
   `rw_mfc_select`, which succeeds
   (`E LambdaOS: rwsat proto=128 mode=0 sel=8 len=4`, `rwsat mfc select=0`).
2. **The same collision in the JNI tech list** classified the tag as
   `TARGET_TYPE_V` (ISO 15693) instead of `TARGET_TYPE_MIFARE_CLASSIC`.
   The T5T branch now requires `NFC_DISCOVERY_TYPE_POLL_V` and the Mifare
   branch `NFC_DISCOVERY_TYPE_POLL_A`; the native tech list is
   `[MifareClassic (0x8), NfcA (0x1)]` and the system reports a
   **Mifare Classic 1K** with 16 sectors.
3. **The tag connect asked for the vendor interface 0x80** and then
   required the activated interface to match; the S3NRN82 activates Mifare
   over the standard frame interface, so the check failed
   (`Connect Failed - status = 255`). The pending ROM uses the frame
   interface for `TARGET_TYPE_MIFARE_CLASSIC`; the next milestone is the
   first successful authenticated sector read over the NCI data path.
