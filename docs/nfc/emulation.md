# Card emulation — status and plan

## Goal

Make the phone present itself as a MIFARE Classic card so a real reader
authenticates against it. That is what turns mfkey32 into a field technique:
capture the reader's challenge, recover the reader's key offline.

## What exists

A third-party research payload (kept in the private research tree, not redistributed here) implements:

- full MIFARE Classic 1K card emulation (ATQA/SAK, anticollision, READ,
  WRITE, HALT) driven by a `TagState` structure in RAM
  (`0x20002000`: card image, crypto state, response buffers),
- Crypto1 in C (`cryptoInit`, `cryptoGetBit/Byte/Word`, filter `0xEC57E80A`,
  polynomials `0x29CE5C`/`0x870804`),
- explicit parity generation for every transmitted byte, using the
  controller's parity controller (`0x40020004` bit 14) and 9-bit packing,
- a sniffer buffer and a `0x2f 24` vendor command family to read it.

The research image is built on **the same stock app** as this phone
(`sec_s3nrn82_firmware.bin[300:]` is byte-identical to `s10_app.bin`), so the
code targets this exact controller.

## Why it does not boot yet

The payload is injected at `0x229B4`, which overlaps 1,716 bytes of live app
data; with every research hook reverted, the image still does not answer NCI
after the smash. The researcher's build also encodes its hooks for an address
space where the app runs at `0xFFC00000` (its `bl` targets are 0xFFC0xxxx and
one is an illegal `BLX` on Cortex-M0), and several firmware calls it makes
(`0x2225`, `0x8EB1`) are not function entries in this app.

## Plan

1. Recompile `functions.c` for Cortex-M0 and link it into the real free gap
   `0x23068`–`0x23FFF` (3,988 bytes fit in 3,992).
2. Re-point the six hooks with correct BLs
   (`overrideStartup`, `potentialMemorySetup`, `overrideVersionNumber`,
   `getArbitraryMemory`, `handleNfcRequest`, `overrideMainNfcInterrupt`).
3. Remap the firmware calls the payload makes to this app's real functions.
4. Validate emulation with a reader (or a second phone acting as reader) and
   then connect it to mfkey32.

## Roadmap

- [x] Identify the research payload and its structure
- [x] Map every hook site to its payload function
- [x] Prove the payload placement at `0x229B4` breaks boot
- [ ] Port to Cortex-M0 at `0x23068` and boot it
- [ ] Validate card emulation against a reader
- [ ] Integrate mfkey32 end to end

## Breakthrough: the address convention and the real code space

**CPU/linked address = file offset + 0x2000.** The app image is written at
flash `0x2000 + offset` and executes there; relative branches are invariant,
which is why the BL patch at file `0xfbe0` lands on the handler at file
`0x23068` = CPU `0x25068`. Every earlier "executable window ends at 0x23158"
result was a BLX to a **file** address — landing in unrelated flash and
HardFaulting the chip.

Verified on device:

- Stubs at CPU `0x25158`, `0x25180`, `0x251c0`, `0x25200`, `0x25400`,
  `0x25800`, `0x25c00`, `0x25ff0` (the whole FF gap, `0x25068`–`0x25fff`,
  3,992 bytes) all executed and returned.
- RAM execution works: a 12-byte stub at `0x20002800` ran and returned. The
  earlier RAM crashes were stack corruption — the app's initial SP is
  `0x20003000`, so code must stay below it; the app's RAM literals stop at
  `0x20001e40`.
- The RF interrupt dispatch uses a **RAM table** at `0x20000000`: IRQ14 slot
  `0x20000038 = 0x9ae5`, IRQ15 slot `0x2000003c = 0x90f7` (both RF-code
  pointers). Patching these two words at session start hooks the RF
  interrupts without touching flash.

Port plan: link the emulation at CPU `0x25068` (3,788-byte payload fits the
3,992-byte gap), TagState at `0x20002000` (1,160 bytes; 2,936 bytes of stack
margin), card image written into `tagHeader` by the host, IRQ14/15 hooked via
the two RAM words chaining the stock handlers, and the UID fields fixed to the
standard block-0 layout ([0..3] UID, [4] BCC, [5] SAK, [6..7] ATQA) instead of
the research 3-byte-prefix assumption.

## Port milestone (2026-12-05): the emulation boots and the card protocol runs

The research emulation was ported to Cortex-M0 and linked at CPU `0x25068`
(1,992 bytes, inside the 3,992-byte gap). Handler commands: `05` read RAM,
`06` write RAM, `0B` feed a frame to `handleNfcRequest`, `0C` arm the
emulation (zero `TagState`, load UID/ATQA/SAK into the RF registers).

Boot test: the session comes up, the card image is written into
`tagHeader` (`0x20002070` reads `DE AD BE EF 22 08 04 00 4C 41 4D 42 44 41 4F 53`,
i.e. UID + "LAMBDAOS"), and every NCI command is answered.

State machine, driven from the host one frame at a time:

| frame | response | state |
|---|---|---|
| WUPA `52` / REQA `26` | `04 00` (ATQA) | — |
| anticollision `93 20` | `DE AD BE EF 22` (UID + BCC) | — |
| SELECT `93 70 …` | `08 B6 DD` (SAK + CRC) | — |
| AUTH `60 00` + key | `01 02 03 04` (nonce) | `AwaitingAuth` |
| auth continuation | encrypted reply | `Selected`, KeyA |

**IRQ hooks**: the subroutine-style hook crashes (the stock handler runs with
a shifted exception frame). The working design is a **tail-call**: run the
state machine first, then `bx` the stock handler with the pristine stack.
Verified surviving real RF interrupts.

**What is missing for over-the-air emulation**: the RF front-end must be in
**listen mode** with the stock reader stopped; the stock firmware is in reader
mode and shares the front-end. An NCI `RF_DEACTIVATE` wedges the transport,
so the listen-mode setup path is the next problem. Also pending: a real
nonce PRNG instead of the research fixed `01 02 03 04`, and calibration of
the SAK RF register.

## Over-the-air milestone (2026-12-05): visible and dumpable

The listen-mode path now works end to end on the device: the emulated target
answers the air interface and a Flipper Zero reads it through its NFC CLI
(`scanner`, `dump`). Identity presented: UID `DE AD BE EF`, ATQA `00 04`,
SAK `09` (ISO 14443-3A level; the CLI dump does not perform MIFARE sector
reads).

Three implementation bugs were found and fixed getting there:

- the arm command and the memory-setup hook hardcoded the stock research
  values `0x44000000` / `0x00040988` (an Ultralight ATQA `00 44`); the
  research firmware actually computes `0x04000000` (ATQA `00 04`) and
  `0x00040900 | SAK`;
- the 8-byte copy of the standard block-0 tag header wrote BCC/SAK/ATQA into
  `0x38`; for a 4-byte UID the stock setup leaves `0x38 = 0` (the front-end
  computes the BCC);
- byte-wise writes to the UID register `0x34` did not latch: the stock setup
  stores a 32-bit word. With word stores the register reads back, and
  transmits, `DE AD BE EF`.

Remaining: the Flipper app read (MIFARE authentication and sector dump with
the emulated default key) and a final check of repeated activations.
