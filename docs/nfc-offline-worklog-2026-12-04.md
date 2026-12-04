# NFC offline attacks — overnight work log (2026-12-04)

Autonomous session. Goal: implement the internal offline-attack path (LambdaCoil
firmware + MIFARE darkside/nested + mfkey32). This log records what was learned
so the work can continue without re-deriving it.

## Key discovery: the session model

- A modified app image **does run after the decoy smash** (the bootloader is
  redirected and does not re-verify in that moment), but it does **not** survive
  a normal power cycle: the bootloader re-verifies the image and refuses to run
  it.
- The Android NFC HAL power-cycles the controller during `nfc_hal_open`
  (`device_set_mode 0 → 2 → 1`, wake, `2f 28 01 12`). On a modified app the chip
  stops answering after that reset and the HAL stays in `mState=turning on`;
  with the stock app it comes up normally.
- Consequence: the custom firmware cannot be made persistent (the HAL always
  re-verifies on the next boot) **unless the bootloader signature check is
  bypassed** (CVE-2021-25464 shellcode with a valid S10 LR value, not yet
  known). The decoy path (write + smash) only starts a custom image for the
  lifetime of that session.
- Therefore the attack path must be a **dedicated session**: stop the HAL and
  `com.android.nfc`, own `/dev/sec-nfc`, write the custom image, smash, talk to
  the payload, then restore stock and restart the HAL. This is the architecture
  the DeepSeek design assumed (daemon owning the node).

## What was tested tonight

| Image | Result |
|---|---|
| Stock app, decoy path | NFC boots (`mState=on`) — overflow is harmless |
| Stock + 1 byte (header `0x4=0x99`) | App answers test channel after the smash; HAL init dead |
| Stock + `cmp 0x93→0x99` (0x762C) | Same: dead after HAL reset |
| Stock + branch NOP (0x762E) | Same |
| Custom firmware rebuilt for S10 with migrated hooks (no version patch, no interrupt) | `NO RESPONSE` even to the decoy probes — one of the remaining hooks/E1 bytes breaks startup |
| `magic_image.bin` (Dec-2 stock+handler image) | Probes answered `00 12` today, not the Dec-2 `00 7e`; the Dec-2 handler behaviour was not reproduced |

## Open questions

1. Why did the Dec-2 `magic_image` report version `0x7e` and today `0x12`? The
   handler (`exploit/nfc_magic_handler.bin`, 164 B) overrides the version; check
   whether the write actually took effect or the smash redirected elsewhere.
2. Which of the custom-firmware patches produces `NO RESPONSE` (startup hook at
   0x20d0, potentialMemorySetup 0x5e64, E1 bytes at 0x17d98/0x1b072)? Bisect in
   a dedicated session, not via the HAL.
3. Does the S3NRN82 deliver **received parity bits** to the host, or only a
   parity-error flag? This gates hardnested and the nested `valid_nonce` filter
   (see the offline-attacks design).

## Next steps (ordered)

1. Build a dedicated-session harness (stop HAL/NfcService, own `/dev/sec-nfc`,
   write image, smash, probe) and reproduce the Dec-2 `0x7e` handler response.
2. With a working payload session, expose the mailbox and the vendor memory
   read/write (`2f 28 06 05` / `2f 28 06 06`) and validate ring-buffer
   round-trips.
3. Probe the RF front-end: can it transmit raw reader frames and return RX
   bytes + parity? Record in this log.
4. Only then implement darkside/nested acquisition and the on-device solvers
   (mfkey32 first: the payload already emulates a tag).

## Safety rules used

- Never write below flash 0x2000 (bootloader untouched).
- Stock app + signature (`recovery/nfc_write_fw_s10` + `s10_app.bin`) kept on
  the device and used as the recovery path; `cmd5 len=0` confirms it.
- The chip's MIFARE mode is cleared by every firmware rewrite; re-enable it by
  running the stock HAL once (permissive + bind-mounted `nfc_nci_sec.so`,
  rfreg and vendor conf), then revert to Enforcing.

## Phase 1a result (night): the gate is in the bootloader, not the app

Image `v4_neutral.bin` = stock app with **one neutral byte** in the 0xFF padding
(file 0x23068: 0xFF -> 0x00). Written via the decoy, the app answers the vendor
probe (`4f 28 00 12`), but after the HAL power-cycles the controller the app
never answers again (`nfc_initialized=true` but `mState=turning on`, HAL's
`2f 28 01 12` gets no response).

Conclusion: the HAL reset makes the bootloader re-verdict the image and it does
**not** jump to a modified app at all (not even one with a padding byte changed).
So there is no app-internal integrity gate to patch (the Codex Phase 1b patch at
0x15C7E cannot help): the launch decision is in the bootloader and needs either
a valid signature or the real SVE-2019-16169 bypass with an S10-valid LR.

Consequence for the attacks: everything must happen inside the post-smash
**session** (write custom image -> smash -> the app runs -> dedicated host tool
owns /dev/sec-nfc). The HAL must stay stopped, and stock must be restored at the
end of the session.

## Morning session: the dedicated harness works end to end

`exploit/nfc_session.c` merges the firmware write, the smash and an NCI command
REPL in a single process. Closing `/dev/sec-nfc` powers the chip down and the
bootloader then refuses the modified image, so every experiment must stay in
one process. Findings that made it work:

- After the smash, standard NCI commands are only accepted after
  `2f 28 03 01 ff ff` (three times). Every vendor command ends that state again:
  re-send the enable before the next command. Interleaving the enable before
  every command (`replayw`) is the reliable form.
- Do not issue extra `read()` calls on an empty fd between commands; one frame
  read per command. A trailing empty read leaves the chip refusing the next
  I2C write (`ERESTART`, i.e. NACK).
- The stock HAL's vendor init was replayed from `/data/vendor/nfc/nci_log1`
  (Dec 3 trace): the 13 x 256-byte `2f 22 fd` RFREG packets plus `2f 25` and
  `2f 27`. That is what enables the MIFARE RF configuration; without it the
  card activates as T2T (proto 02) instead of MIFARE (intf 80 / proto 81).
- MIFARE activation is lazy: arming discovery does not by itself produce
  `61 05`. The first data frame triggers the activation NTF; read it, then send
  the real frame.
- Verified in-session with the card: vendor auth `40 01 10 <key>` -> `40 00`,
  raw read `10 30 04` -> `10 <16 bytes> 00` (block 4 matches the known dump).

### Firmware auth state (RAM, S10)

Located by diffing pre/post-auth and success/failure dumps:

| Address (RAM) | Content |
|---|---|
| 0x20001651 | key A used for the last auth (6 bytes) |
| 0x20001657 | card UID (4 bytes) |
| 0x2000165B | 0xFFFFFFFF |
| 0x2000165F | **card nonce nt** (4 bytes, random per attempt) |
| 0x20000C24 | last RF RX frame: nt on a failed auth (card aborts after the challenge), the encrypted card response on success |

So the card nonce is recoverable from stock firmware RAM after any auth
attempt. The **reader challenge** `nr_enc || ar_enc` is not retained once the
vendor command returns; it lives only in the transient stack/peripheral path
and is overwritten. Raw AUTH injection is not available either: `10 60 04` ->
`10 24 fd 00`, `10 60 04 d1 3d` (CRC_A) -> `10 04 00` (card NAK), and
`10 61 04 09 24` -> `10 b2` (rejected by the firmware's raw whitelist).

Peripheral notes: `0x40020000` reads as RF config registers; `0x40020100`
returns a 128-byte state block (stable across repeated reads, not a FIFO);
reading `0x40021000` wedges the chip until the next firmware write.

### Next step

Capture `nr_enc || ar_enc` at TX time with a small app-padding hook (same
technique as the 0xfbe0 handler): hook the reader-side frame transmit path and
copy the 8-byte challenge to a mailbox readable with `2f 28 06 05`. With nt
(0x165F) and the challenge, mfkey32 works entirely on-device. Stock firmware
and the HAL were restored afterwards and `mState=on` verified.

## Breakthrough: the RF register block exposes the whole auth exchange

The RSA/software Crypto1 search was a dead end because the stock app contains
no Crypto1 at all (none of the filter/parity constants 0xf22c0/0x6c9c0/
0x3c8b0/0x1e458/0xec57e80a/0x29ce5c/0x870804 appear in the image): the S3NRN82
RF front-end runs Crypto1 in hardware.

After any auth attempt the block at 0x40020000 holds:

| Register | Content |
|---|---|
| 0x40020058 | auth key bytes (e.g. `a0 10 00 00 00 00`) |
| 0x4002005C | key tail + flags (`80 00`) |
| 0x40020060 | card UID |
| 0x40020064 | **nt** (card nonce) |
| 0x40020068 | 0xFFFFFFFF |
| 0x4002006C | **nr_enc** |
| 0x40020070 | **ar_enc** |
| 0x40020074 | **at_enc** (card's encrypted answer; equals the RAM word at 0xC24) |

The block stays all-zero when no auth has run. The words are stored
byte-swapped relative to the mfkey convention.

Proof: with the known key `[clave-privada]` on sector 1, two successful auths
feed `mfkey32v2 ebcc6665 bs(0x64) bs(0x6c) bs(0x70)` for both sessions and it
recovers exactly `[clave-privada]`. The same with two *failed* auths (wrong key
`ffffffffffff`) recovers `ffffffffffff` — the key the reader used. mfkey32
recovers the reader's key (as expected: it recovers the key behind the
challenge), which confirms the register capture is cryptographically correct.

This gives full visibility of every MIFARE exchange the firmware performs,
successful or not, with no firmware hook. The card-side attacks (nested /
hardnested) need the card's nonces, which are now readable after each auth;
darkside needs control of the challenge, which the stock raw path does not
allow (the vendor auth always builds the challenge from the supplied key).
Stock firmware and the HAL were restored afterwards and `mState=on` verified.

## Nonce collection and the card's PRNG

A failed auth can be repeated in one session: `21 06 01 01` (deactivate
sleep), `21 04 03 01 81 80` (select the MIFARE interface), then the vendor auth
again. Each cycle produces a fresh `61 05` activation and a new `40 03`.

Important: read the RF block from `0x40020000` (128 bytes) every time. Reads
issued at an offset (e.g. `0x40020060` or `0x40020064`) return a different
view/stream — a direct UID-register read shows `eb 00 66 65` instead of
`eb cc 66 65`, and a 4-byte read at `0x64` returns small status-like values,
not the auth word.

Five consecutive nonces captured in one session (all failed auths, sector 1,
same card): `2f0cee69 b1de46cd 3c9d4eaf e6766e38 9adf6086`. None is a
`prng_successor` of the previous one within 2^24 steps, so this card does not
present the standard MIFARE LFSR nonce sequence at these sampling intervals
(either a clone with its own RNG, or the PRNG free-runs across the
deactivate/select cycles and I2C reads between attempts). The classic nested
attack is therefore not directly applicable; hardnested and darkside remain.

On-device plan from here: either port the hardnested/nonce attack (which does
not need challenge control) or add an arbitrary-write command to the payload
(`2f 28 06 06 <addr32> <bytes>`) to inject the challenge words at
`0x4002006C/70` before an auth, which is what darkside requires.

## Arbitrary write, RF register writability and the PRNG verdict

The payload now also implements an arbitrary-write command: payload
`06 <addr32> <bytes...>` over the vendor channel (`2f 28 <5+n> 06 ...`),
answered with a 1-byte status. Verified by writing `de ad be ef` to RAM
`0x20002A00` and reading it back. The handler lives in
`exploit/nfc_rw_handler.s` / `magic_rw_image.bin`.

Writes to the RF block do **not** persist: values written to
`0x40020000`, `0x4002006C/70` and `0x40020200` are not visible on the next
read (the auth context and config regions behave as a read-only status window
to the CPU). Challenge injection through the registers is therefore not
possible; the front-end state machine owns them.

PRNG verdict: five consecutive nonces from the same card were checked against
the MIFARE LFSR with a C scanner. There is no step count < 2^32 that maps one
nonce to the next. At the carrier rate that would be minutes of free-running
LFSR between two auths — impossible — so this card does not use the MIFARE
LFSR nonce generator. Consequences:

- `nested` and `hardnested` (both assume LFSR nonces) do not apply to this
  card.
- `darkside` does not need the PRNG but needs control of the challenge and
  its parity bits, which the stock front-end does not expose.

For this card, offline key recovery is therefore not reachable with the stock
firmware. The validated capability is the exchange capture plus mfkey32
(recovering the key of a reader whose challenge was captured, e.g. emulating
a card against a real reader). Card-side attacks need the raw-RF firmware
project (LambdaCoil): drive the front-end to send crafted frames with chosen
data and parity. Stock firmware and the HAL were restored afterwards and
`mState=on` verified.

## Raw-firmware project started (see the plan document)

Static RE of the stock image located the MIFARE data path:

- data-packet dispatcher **0x1DEB4**: `payload[0] == 0x40` builds the AUTH
  frame (`0x60/0x61`, sector/block mapping, inline or preloaded key) and
  calls the RF layer; `0x10` jumps to the raw handler.
- raw handler **0x1DF5A**: whitelists MIFARE opcodes `0x30` (read), `0xA0`
  (write), `0xB0`, `0xC0/0xC1/0xC2`; AUTH (`0x60/0x61`) is not whitelisted
  and falls into a generic path that only transmits when a mode byte is 2.
- send wrappers: **0x1E48C -> 0xA3AA** for MIFARE frames, **0x431A** for the
  generic 4-argument RF send (buffer, length, flags). The front-end computes
  CRC and parity.

This is the patch point for a raw AUTH frame. The open question is parity
control (darkside needs invalid-parity challenges); the front-end may expose
it at bit level, as the card-emulation research payload did. The staged plan
is in `nfc-raw-firmware-plan-2026-12-04.md`.

## MIFARE mode recovery and dictionary verification (end of the firmware sessions)

After the raw-firmware experiments the in-app dictionary failed with "this ROM
cannot activate the MIFARE interface". Cause: every firmware rewrite leaves the
chip in T2T and the ROM HAL (`nfc_nci_samsung.so`, 72 KB) does not perform the
vendor RF init — `/vendor/etc/nfc/sec_s3nrn82_rfreg.bin` is absent and its
`FW_UPDATE_MODE=0` skips the download.

Recovery, verified end to end:

1. Reconstructed the 3056-byte `sec_s3nrn82_rfreg.bin` from the Dec-3 NCI trace
   (12 x 252-byte `2f 22 fd` chunks + one 32-byte `2f 22 21` chunk). It is
   byte-identical (same SHA-256) to the stock file kept in
   `alpha/private/nfc/stock-2026-12-02/`.
2. Hot-swapped the stock Samsung HAL (`nfc_nci_sec.so`, 176 KB) over
   `/vendor/lib64/nfc_nci_samsung.so` and the stock vendor conf (with
   `RF_DIR_PATH="/data/local/tmp/nfc/"` and `NFA_PROPRIETARY_CFG` with the
   MIFARE byte 0x81) over `/vendor/etc/libnfc-sec-vendor.conf`, with SELinux
   permissive.
3. The stock HAL uploaded the RFREG
   (`hal_vs_rfreg_update: Sent RF register #id: 0x08..0x0C`) and enabled
   legacy MIFARE (`nfc_check_vs_feature_setting: Current Mifare Legacy
   mode(1-legacy, 0-generic) : 1`).
4. Reverted the mounts, restored the ROM HAL, SELinux Enforcing; the chip keeps
   the MIFARE configuration.
5. In-app verification: Dictionary Check completes with **Sector 01 A ✓** and
   every other sector/type ✗ — the correct result for this card (the private
   key is valid only in sector 1 key A).

The complete procedure is in `CLAUDE.local.md` §4b. Unlock automation with PIN
[redactado] also verified: `wm dismiss-keyguard`, slow swipe up (1500 ms) to reveal
the UID keypad, then tap 1-4-9-6 and Enter.
