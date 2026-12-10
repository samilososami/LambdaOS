# NFC research on LambdaOS

This folder is the home of the NFC research line: turning the Samsung Galaxy
S10 itself into a complete MIFARE research tool — reader, dictionary checker,
key-recovery platform and card emulator — with no external hardware beyond a
Flipper Zero used as the reference reader.

Everything here is authorized lab work on the authors' own phone, cards and
readers. No card keys, device credentials or vendor firmware images are
published. The reference cards' identifiers appear below as demo facts; their
keys do not.

## Why this line exists

This is the project line I was most looking forward to, and also the one that
has cost the most — because essentially all of it had to be built from scratch.

The S10's NFC controller (Samsung S3NRN82, a Cortex-M0) runs a closed firmware
that only speaks standard NCI. Authentication happens inside the chip: the host
never sees nonces, parity or raw frames, so key recovery and true card
emulation are impossible no matter how good the app layer is. There is no
public documentation for this controller, no datasheet for its RF register
block, and no SDK. The public head start that exists is the S3NRN82 bootloader
research (`pr0misc/Samsung_S3NRN82_Research`, plus the public S9 firmware dump
it works from): it gave us the bootloader's framing and the signature-overflow
behavior. Everything above the bootloader — the app image, the NCI and vendor
command dispatchers, the RF register map, the listen-mode machinery, the attack
paths — we mapped ourselves, byte by byte, on our own hardware.

The work is long for a simple reason: every capability gate is a physical
experiment. A disassembly hypothesis is only worth something after the phone
answers over the air.

## Main roadmap

| # | Capability | Status | Sub-roadmap |
|---|---|---|---|
| 1 | Card detection and identification (NFC-Tools-style scan: UID, ATQA, SAK, tech list; standard NTAG/NDEF basics) | **essentially complete** — stock stack plus our JNI MIFARE patches; scan and known-key sector reads verified on device | [detection.md](detection.md) |
| 2 | Card emulation (the phone presents itself as a MIFARE Classic card) | identity layer **done and verified over the air**; the authenticated-session leg is the active frontier | [emulation.md](emulation.md) |
| 3 | Nonce recovery (emulation + mfkey32 against real readers) | capture and solver **done and validated** (recovers the reader's key from captured exchanges, proven with known and deliberately wrong keys); capturing an arbitrary real reader's challenge awaits emulation completion | [reader-capture-mfkey32.md](reader-capture-mfkey32.md) |
| 4 | Dictionary check | **done and verified end to end** on device | [dictionary.md](dictionary.md) |
| 5 | Offline key-recovery attacks | nested: **primitive proven on device**, chain validated end to end, per-card nonce model root-caused; hardnested: blocked by the controller's parity limit; darkside: blocked in reader mode (needs caller-parity TX) | [nested.md](nested.md), [hardnested.md](hardnested.md), [darkside.md](darkside.md) |
| 6 | Card writing from a selected dump | planned (the read/verify half exists in the app today) | — |
| 7 | EMV reading (card type, AID/expiry display — Flipper-style, read-only; cloning is out of scope and not possible) | planned | — |

The dated engineering records behind these rows are kept as-is, in order, in
this folder and in [`../nfc-mifare-dictionary-2026-12-03.md`](../nfc-mifare-dictionary-2026-12-03.md),
[`../nfc-offline-worklog-2026-12-04.md`](../nfc-offline-worklog-2026-12-04.md),
[`../nfc-raw-firmware-plan-2026-12-04.md`](../nfc-raw-firmware-plan-2026-12-04.md)
and [`../../alpha/docs/nfc-controller-2026-12-02.md`](../../alpha/docs/nfc-controller-2026-12-02.md).
When the emulation line is finished, the complete NFC work — firmware
reverse-engineering, register maps, session procedures and attack workflows —
will be published as its own LambdaProject repository so it can be ported as a
whole.

## How we actually work (the procedures)

- **Stock firmware acquisition and reverse engineering.** The controller's
  application image comes from Samsung's own firmware package for the device.
  It is disassembled statically (Cortex-M0 Thumb), and every function we rely on
  — the NCI core, the vendor command dispatcher, the listen-mode setup, the RF
  driver block, the interrupt vectors — is identified by reading the code and
  then confirmed on the chip. The address convention that unlocked real code
  execution (CPU address = file offset + 0x2000) was one of these readings.
- **A measured trial-and-error loop against the chip.** Hypotheses from the
  disassembly are tested through a dedicated firmware session: the custom image
  is written, booted through the signature-overflow path, and driven from a
  command REPL that reads and writes controller memory over the vendor channel.
  One experiment per hypothesis, one stock restore after every session.
- **The Flipper Zero as the air-side instrument.** The Flipper is the reference
  reader for the whole line: its `scanner`/`detect` flows tell us what a real
  reader sees, its MIFARE dump drives the auth experiments, and its raw
  frame console lets us send exact bytes to the phone and watch exact bytes
  come back.
- **Dictionary verification against a real MIFARE Classic 1K card.** The
  end-to-end dictionary fix (a JNI vendor-command translation layer missing
  from AOSP) was developed and verified by authenticating and reading real
  sectors of the reference card on the phone itself.
- **Automated emulation testing.** The emulation runs on the S10 with the
  Flipper placed on top of it; a scripted loop runs reader-side scans and dumps
  against the phone while our instrumentation counts every protocol step
  inside the controller. Failures are read as instrument data, not guessed.
- **Learning the real flow by comparison.** Before emulating, we scanned real
  cards with the Flipper to know exactly what a healthy MIFARE exchange looks
  like at each layer — timing, framing, parity — and then compared, step by
  step, what the Flipper sees when it scans the S10 instead of a card. Several
  of the hardest bugs (an inverted ATQA on air, a UID register that only
  latches on word writes) fell to exactly this comparison.
- **Session discipline.** Every session ends with the stock firmware
  restored, MIFARE legacy mode re-enabled, SELinux Enforcing and the Android
  stack back to `mState=on` — verified, not assumed. The transport quirks of
  the dedicated sessions are documented in [firmware-session.md](firmware-session.md).

## The difficulties

Solved, and worth remembering:

- **No documentation.** The controller's RF register block, its listen-mode
  state machine and its vendor command set were mapped entirely by disassembly
  and experiment.
- **The bootloader signature chain.** The controller verifies the firmware
  hash on every boot; running our own code required finding the overflow path,
  proving the decoy boot, and building a session procedure around the one
  window where a modified image executes.
- **The address space.** The CPU executes the app image at file offset +
  0x2000; a whole line of dead experiments existed because early tests
  branched to file addresses. Discovering the convention turned an unusable
  1.7 KB payload window into a 3,992-byte executable gap plus verified RAM
  execution below the app stack.
- **Interrupt fragility.** The RF interrupts run on the app's live stack;
  hooking them naively crashes the chip. The working pattern is a tail-call
  that runs our state machine and then jumps to the stock handler with a
  pristine exception frame.
- **AOSP's missing MIFARE layer.** Android's `MifareClassic` API only works
  with NXP/Samsung JNI extensions; LineageOS has none, so the pseudo-commands
  went to the card verbatim and every key "succeeded". Building the JNI
  translation layer is what made the dictionary real.
- **Session wedges.** Under heavy trial loops the chip's I2C transport
  occasionally hangs mid-session; the cure is a clean restart of the session
  plus the controller's full stock bring-up, and it is now part of the
  standard procedure.

Current, and hard (this is the real cost of the last mile):

- **The authenticated-session leg of the emulation.** The identity layer
  answers the air interface perfectly; completing a full MIFARE authentication
  against a real reader requires the card-side cryptography to ride the
  controller's own listen machinery — the part of the closed firmware we
  understand least, and the part no public research covers. This is the active
  research frontier, measured experiment by experiment.
- **Everything must be re-verified physically.** A host-side pass is never a
  device result; the project rule is that a capability is only claimed after
  the reference readers confirm it over the air.

## Reference hardware and demo facts

- Reference phone: Samsung Galaxy S10 **SM-G973F** (`beyond1lte`, Exynos 9820),
  NFC controller Samsung **S3NRN82** (Cortex-M0).
- Reader-side instrument: **Flipper Zero** (Momentum firmware), using its NFC
  scanner, MIFARE dump and raw frame console.
- Reference cards: MIFARE Classic 1K cards, including a clone with UID
  `EB CC 66 65` and a classic-PRNG card with UID `E1 8B 9F 34`. Their sector
  keys are not published.
- Emulated identity presented by the phone today: UID `DE AD BE EF`, ATQA
  `00 04`, SAK `08` — read over the air by the Flipper at the ISO 14443-3A
  level.
- The on-device dictionary uses the standard published MIFARE key lists; any
  card-specific keys stay private.

## Safety and scope

All experiments run on the authors' own phone, cards and readers. Radio
discovery is not authorization. Sessions always end with the stock firmware
restored, MIFARE legacy mode re-enabled, SELinux Enforcing and the Android NFC
stack back to `mState=on`. No card keys, device credentials, raw captures or
vendor firmware images are published in this repository.
