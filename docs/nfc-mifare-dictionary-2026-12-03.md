# Mifare Classic dictionary on the S10 — end-to-end fix (2026-12-03)

Status: **verified on the device** (SM-G973F, LineageOS 22.2 / Android 15,
Samsung S3NRN82 controller). The Lambda NFC screen now authenticates and reads
Mifare Classic sectors through the standard `android.nfc.tech.MifareClassic`
API with real failure detection.

## Symptom

The card was discovered (NFC-A, SAK 0x08) and exposed as NfcA + MifareClassic,
but every authentication timed out (618 ms) and the controller sometimes emitted
`60 07 01 a1` (CORE_GENERIC_ERROR, status 0xA1 = activation failed).
A dictionary that trusts `MifareClassic.authenticate()` reported every key as
valid, because that API returns true for **any** non-null response.

## Root cause

Android's `MifareClassic.authenticate()` sends a pseudo-command
`60/61 <block> <uid4> <key6>`. NXP/Samsung stacks translate it in a JNI
extension layer (`EXTNS_MfcTransceive`) into the vendor MFC request the
controller firmware executes:

- auth: `40 <sector> <flags> [key6]` — flags `0x10` = KeyA with the key inline,
  `0x90` = KeyB; low bits select the preloaded key when no key is attached.
- raw exchange: `10 <mifare frame>` (e.g. `10 30 <block>` for a read).
- responses: `40 <status>` (0 = ok), `10 <16 data bytes> <status>`.

The AOSP/LineageOS JNI has no such layer, so the pseudo-command went to the
card verbatim and was ignored.

## Fix (in the ROM source, not the app)

`packages/apps/Nfc/nci/jni/NativeNfcTag.cpp`
(`nativeNfcTag_doTransceive`, for `TARGET_TYPE_MIFARE_CLASSIC`):

- outbound `60/61 <block> <uid4> <key6>` → `40 <sector> 0x10|0x90 <key6>`
  (sector = block / 4, 1K cards).
- outbound `30/0xA0/0xC0/0xC1 ...` → `10 <frame>`.
- inbound `40 00` → non-null empty array (authenticate true);
  `40 xx` → `nativeNfcTag_doReconnect()` + NULL (authenticate false — a failed
  Mifare auth leaves the card needing a new activation);
  `10 <data>` → the 16 data bytes.

`nci/jni/NfcTag.cpp`: Mifare Classic is exposed from the native MIFARE
activation (protocol 0x81) and the T5T/MIFARE branches are guarded by the RF
technology mode (NCI 2.0 reuses 0x80).

`system/nfc`: vendor interface constant 0x80, MIFARE presence check handled in
the data path, and the activation debug hooks used during bring-up.

The controller activates Mifare Classic as **protocol 0x81 on the vendor MIFARE
interface (0x80)** on its own; no vendor discover-map entry is accepted by this
NFCC, and a rejected map breaks the routing tables, so the mapping is left
untouched.

## Validation

- Dictionary with a 101-key list: the added key is found **only** in its own
  sector/type; every other slot is reported as not found (no false positives).
- "Read and dump" reads the authenticated sector with real data, byte for byte
  identical to a raw NCI probe run outside Android.
- A second card, whose sectors carry different keys, is reported correctly
  (all-ones keys everywhere except the one sector that uses them).

## Applying the patches

Both are plain `git diff` output:

```sh
cd packages/apps/Nfc && patch -p1 < .../nfc-mifare-jni.patch
cd system/nfc        && patch -p1 < .../nfc-mifare-stack.patch
```

## Speed study

Measured on the device (logcat timestamps between translated auth requests,
three runs): **median 31 ms per key** (p90 33, max 39), i.e. ~32 keys/s.
A 101-key × 16 sectors × A/B scan (3 232 attempts) takes ~100 s; a
2 500-key dictionary would take ~41 min in the worst case (no key valid).

Attempts and outcomes:

1. Hand-rolled JNI re-arm (`NFA_Deactivate` + `NFA_Select` outside the
   framework bookkeeping): works for a few keys but desynchronises the RF
   state — the controller stops detecting tags until the NFC HAL restarts.
   Unsafe, discarded.
2. `reSelect(NFA_INTERFACE_MIFARE)` directly instead of the generic
   reconnect: same behaviour, same 31 ms.
3. Raw WUPA frame as a cheap re-arm: rejected by the controller (status
   0xB2).
4. Removing the extra FRAME reselect that `doConnect` performs for the NfcA
   entry of a MIFARE tag (stock Samsung skips it): the reselect disappears
   from the logs, but the per-key time does not change — it was not on the
   critical path.
5. Raw NCI re-arm experiments (bare `RF_DISCOVER_SELECT`; deactivate + select
   with the activation notification): the card does not re-arm and the next
   auth fails.

Why the floor is ~31 ms: after a failed 3-pass authentication the card
returns to IDLE (ISO 14443-3), so a full re-activation (~13 ms) is mandatory;
the remaining ~18 ms is the auth exchange, NCI round trips, event waits and
the binder. Batching the scan behind a new NFC-process API would only remove
the small binder/JNI share, so it was not pursued. For reference, Momentum
firmware's ~3500 keys/s "accelerated dictionary" relies on the static-nonce /
backdoor path, not on a faster normal authentication loop.

## Known limits

- Each failed authentication needs a re-activation, so a full 101-key scan
  across 16 sectors takes ~100 s and a 2 500-key scan can take ~41 min.
- The card keys themselves are not published here.
- The controller's MIFARE mode is established by the vendor HAL at runtime; a
  clean installation after a controller firmware change may need that enable
  step again.
