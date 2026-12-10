# NFC on LambdaOS — internal MIFARE research

This folder documents the internal NFC work done on the Samsung Galaxy S10
(SM-G973F, Exynos 9820, Samsung S3NRN82 NFC controller, Cortex-M0) to turn the
phone itself into a MIFARE Classic research tool — no external reader.

Everything here is authorised lab work on the authors' own cards and phone.
No card keys, device credentials or vendor firmware images are published.

## General roadmap of integrations

| # | Capability | Status | Document |
|---|---|---|---|
| 1 | Card scan and identification (UID / ATQA / SAK / MIFARE activation) | **done** | [firmware-session.md](firmware-session.md) |
| 2 | Dictionary check (101 keys, stock stack + patched JNI) | **done** | [../nfc-mifare-dictionary-2026-12-03.md](../nfc-mifare-dictionary-2026-12-03.md) |
| 3 | Full auth capture and mfkey32 (recover a reader's key) | **done** (capture + solver), needs card emulation for a real reader | [reader-capture-mfkey32.md](reader-capture-mfkey32.md) |
| 4 | Nested attack | **primitive proven on device**; candidate disambiguation is the remaining cost | [nested.md](nested.md) |
| 5 | Hardnested | blocked by the same parity limit; low priority for classic-PRNG cards | [hardnested.md](hardnested.md) |
| 6 | Darkside | **blocked by the controller** (needs caller-parity TX in reader mode) | [darkside.md](darkside.md) |
| 7 | Card emulation (phone acts as a MIFARE card) | **ported and booting**: identity answered over the air (Flipper reads UID/ATQA/SAK); MIFARE-auth integration is the active frontier | [emulation.md](emulation.md) |

## What the integration gives

- Scan + dictionary: identify a card and try known keys entirely on-device.
- Capture + mfkey32: recover the key a *reader* uses, from the exchanges the
  phone performs or observes.
- Nested: recover a card sector key from a single known key on another sector.
- Emulation: present a card to a real reader, which is what unlocks
  mfkey32 against real installations. The identity layer already answers the
  air interface; the authenticated-session layer is the active research line,
  and its full record will be published as a dedicated LambdaProject
  repository once the capability is complete.

## Hardware facts worth remembering

- The controller computes MIFARE CRC and parity in hardware; the stock
  firmware never touches the parity-control register `0x40020004` (it appears
  only in the listen-mode path of third-party research code).
- Inside an authenticated session the controller's Crypto1 engine encrypts
  outgoing frames and decrypts incoming ones. This is what makes the nested
  primitive work without caller parity.
- The RF register block at `0x40020000` exposes key / UID / nt / nr_enc /
  ar_enc / at_enc after every auth (read 128 bytes from the base, never at an
  offset).

## Safety and scope

All experiments run on the authors' own phone and cards. Sessions always end
with the stock firmware restored, MIFARE legacy mode re-enabled, SELinux
Enforcing and the Android NFC stack back to `mState=on`.
