# Nested attack — what was found and where it stands

## What nested needs

A known key on at least one sector (the "parity" sector). The reader
authenticates that sector, then sends an authentication command for the target
sector **inside the live session**. The card answers with its nonce encrypted
under the session keystream; the attack recovers the target key from that
sample and the card's PRNG.

## The discovery: the stock auth path is the primitive

The S3NRN82 controller's Crypto1 engine stays armed inside a session and
encrypts outgoing frames. Sending another vendor auth (`40` command) to a
target sector while the session is open transmits the auth command **encrypted
under the current session** — exactly what nested needs. The card's response
(the encrypted nonce) is readable raw at RF register `0x40020064`.

No caller-parity TX is required: the hardware computes parity over the
ciphertext, which is cryptographically correct.

## Known-key proof (end to end, on the phone)

- Authenticate sector 0 with its known key. Baseline nonce captured.
- Re-authenticate inside the session: register `0x64` shows the encrypted
  nonce `0x9660ED3F`.
- The nested model `C = Nt2 ^ crypto1_word(crypto1_init(K), uid ^ Nt2, 0)`
  scans the PRNG successors of the baseline nonce and finds exactly one
  match (`Nt2 = 0xDD034F5B`, distance 26324).
- `lfsr_recovery32` + rollback recovered the true sector-0 key.

The complete equation and recovery therefore run on hardware through stock
controller paths.

## The cost for an unknown sector

One sample yields 32 bits of keystream; the target key is 48 bits, so
`lfsr_recovery32` leaves about **2^16 candidate keys**:

| target | candidates |
|---|---|
| sector 0 (known key, control) | 52,910 |
| sector 1 | 61,627 |
| sector 2 | 62,658 (disjoint from sector 1) |

The standard attack removes this ambiguity with the **parity bits of the
card's response** (mfoc's `valid_nonce` filter, 3 bits per sample) and with
multiple samples at different nonces. On this controller:

- the response parity is not exposed in the RF block (systematic search
  pending), and
- the card's second-auth nonce is a **frozen constant** (`0xDD034F5B`):
  measured across no-restart repeats, 0/4/10 reads before the attempt,
  different sector orders and different first-auth nonces. Only the first
  target auth per session is processed at all.

So the only remaining oracle is the card itself: try each candidate key.

## Measured times

| method | throughput | notes |
|---|---|---|
| canary method (known-key auth before each candidate) | **6.0 candidates/s** | reliable: 200/200, no skips |
| plain sequential auths, no reset | invalid | after a failed auth the engine keeps the failed-session state and later auths are sent encrypted |
| reset per candidate without canary | 7.2 candidates/s | **33% timeouts**, indistinguishable from a wrong key |

At 6.0/s, 61,627 candidates are **~2 h 51 min** of pure testing, and roughly
**3–4 h** including batch restarts. That is the number we quote: deriving one
sector key from another currently costs about three hours on the phone.

## Why more known keys do not help

The target's response is `C = Nt ^ KS_load(KT, uid ^ Nt)`: it depends only on
the target key, the UID and the nonce. The known session key only appears in
the *transport* encryption of the auth command. A second known key on another
sector produces the **same equation**, not an independent one — the candidate
set does not shrink. The chain (recover sector 1, use it for sector 2) stays
equally expensive.

## Optimisation work in progress

1. **Cheap session reset.** Find a firmware/NCI call that resets the Crypto1
   session state without a full deactivate + poll + activate cycle. If it
   costs microseconds instead of ~150 ms, tens of thousands of tests drop to
   minutes.
2. **Parity hunt.** Systematic dump of `0x40020000`–`0x40020400` plus the RAM
   copy (`0x20000C24` area) against responses with known data, looking for a
   parallel parity array or a per-byte status register.
3. **Finer oracle.** Any signal better than `40 00` / `40 03` (error code,
   timing, status bit) would allow several candidates per activation.
4. **Cross-sector nonce assumption.** The frozen `0xDD034F5B` is verified for
   same-sector re-auths and for failed wrong-key auths; applying it to a
   different sector is strongly indicated but not directly verified. If the
   full run ever completes without a hit, this assumption is the first thing
   to revisit.

## Roadmap

- [x] Prove the encrypted-auth primitive on a known key
- [x] Full recovery chain (`lfsr_recovery32` + rollback) on hardware
- [x] Measure per-candidate throughput and reliability
- [x] Prove the nonce cannot be advanced
- [ ] Find a cheap session reset (or an equivalent fast re-arm)
- [ ] Locate the RX parity bits
- [x] Run the 61,627-candidate scan — completed 2026-12-05, negative (see below)
- [x] Cross-sector oracle check — the vendor re-keys; the oracle accepts a correct target key (2026-12-05)
- [x] Verify the sector-1 second-auth nonce / candidate-list membership — the nonce is sector-specific; the corrected list contains the owner's key and the on-device scan accepts it (2026-12-05)
- [ ] Wrap the attack as a Lambda Operator operation with progress/resume

## Second optimisation round (measured, all negative)

- **Reset matrix**: only `RF_DEACTIVATE type 0 + poll + completed discovery`
  resets the Crypto1 session. Every cheaper variant (select-only, deactivate
  only, type 2/3, vendor re-init, delays, frequency sweep) either fails to
  reset or times out. The select-only path is fast (73.5 auth/s) precisely
  because it does **not** reset the session — every auth, including the true
  key, returns `40 03`. Practical ceiling: ~8/s unreliable, ~6/s reliable.
- **RX parity hunt**: wide dumps of `0x40020080`, the full TX buffer, the full
  RX buffer, `0x40020300`–`0x40020500` and the NCI RAM buffers show plaintext
  data and no parity array; a search for the expected 18 parity bits at every
  bit position found zero hits. Reader-mode parity is consumed inside the
  front-end and is not memory-mapped.
- **Parity would not help anyway**: with the nonce known, all 61,627
  candidates share the same 32 keystream bits; mfoc's `valid_nonce` filter
  operates on nonce candidates, not on the states inside one keystream word.
- **Finer oracle**: none. Only `40 00` / `40 03` / no-response exist.
- **Cross-sector nonce**: strengthened — a block-3 auth under the sector-0
  session yields the same ciphertext at the same keystream offset, so the
  second-auth nonce does not depend on the block either.

**Conclusion**: the internal attack is bounded by the RF discovery cycle
(~80–120 ms). A genuinely fast on-device attack needs firmware-level control:
a LambdaCoil payload that runs the candidate loop inside the controller
(calling the internal auth and session-reset paths directly, without an NCI
round trip per candidate). That is the next project.

## Firmware-loop feasibility (LambdaCoil) — closed negative

Aim: run the candidate loop inside the controller to bypass the ~80–120 ms
discovery cycle.

- The auth is **asynchronous**: the vendor dispatcher sends and returns, and
  the `40 00`/`40 03` result arrives later from the RF task. A blocking
  "authenticate and check" loop deadlocks the task that completes the auth
  (measured: the parser task blocks, no response).
- **No crypto-engine-only reset exists** in memory-mapped state. Engine words
  `0x50021084/88/8C/90` are byte-identical before and after a failed auth; the
  only visible difference is the session context at `0x20001640`
  (key/nonce), and rewriting it does not restore authentication. The poisoned
  state is the internal Crypto1 LFSR, which is not exposed anywhere readable
  or writable.
- `0xA02E` does reset the engine, but only as part of a full RF teardown:
  its zero-writes alone leave the controller unresponsive, and it clears the
  RF enable (`0x40020040` bit 16), so the card activation is lost. The stock
  recovery remains the full deactivate + discovery.

Verdict: an in-firmware loop cannot beat the host-side ~6–8 candidates/s with
the current payload budget. Remaining theoretical paths require deeper
firmware work: calling a hardware LFSR-reset primitive that `0xA02E` triggers
as a side effect, or integrating a non-blocking candidate state machine into
the RF task (beyond the 292-byte payload; needs RAM-resident code).

## External material review (Iskuri / Pen Test Partners repo)

Reviewed the public S3NRN82 research repository and our own docs:

- **No new lever** for the session reset, the RX parity, a second sample or a
  cheaper nested formulation. Their parity work is TX-side for card
  emulation; their reader-mode validation patches are pass/fail checks, not a
  parity buffer.
- **Transferable asset**: the proven interrupt-hook architecture — two adjacent
  32-bit entries in the firmware callback table (file offsets `0x2275C` /
  `0x22760` in their build) are replaced by handlers that call the stock IRQ
  (`0x9E73`, `0x8EB1`) and then run a non-blocking state machine. This is the
  correct pattern for a LambdaCoil candidate loop, because it runs in the RF
  event context instead of deadlocking the task that services TX-done.
- It does not raise the ceiling by itself: the reset between auth attempts
  still needs the stock deactivate + discovery (~80–120 ms).
- Their firmware is a different build from ours (`sha256 fa3ba589…` vs
  `dbd046e0…`); their addresses (`0x177xx`, `0x8EB1`, `0x9E73`) do not map
  onto our app, as documented in [emulation.md](emulation.md).

**Net**: the fastest practical path for an unknown sector remains the
known-key candidate scan (~3 h unattended) or an external reader.

## Engine-reset hunt — closed negative

`0xA02E` was dissected instruction by instruction: it is the **whole RF/modem
shutdown** (NVIC IRQ14/15 disable, modem config `0x50021084/88/8C/90 = 0`,
`0x50030000` clock bits, RF register clears, event clears), not a crypto-state
reset. The `0x500210xx` words are modem configuration; zeroing them alone
wedges the controller.

On-device evidence:

- Zeroing the RAM auth-state byte, clearing status bits, and rewriting the key
  register (word writes, verified readback `9FAEC3B4F72D`) does **not** restart
  the exchange: the dispatcher runs, the send is attempted, but the
  front-end keeps the failed session and the key register stays unchanged.
- `0x40020084/88` hold hardware session state and are read-only.
- The card itself stays out of READY: a raw WUPA is answered but anticollision
  (`93 20`) is NAKed and SELECT gets no SAK — only a field drop resets it.

Conclusion: the MIFARE auth session state is coupled to the RF front-end/modem
and is cleared **only** by the RF teardown + restart (`deact + poll + act`),
which is exactly the measured 6–7.5 auth/s ceiling. No subset of CPU-visible
register writes reproduces it.

One idea remains untested: a field-only toggle (`0x40020094 = 0`) followed by
raw REQA/anticollision/SELECT and a new auth. It needs a word-write command and
a raw-TX command in the same handler, which does not fit the 240-byte
executable window; it would require a firmware build with a larger executable
window, which earlier experiments did not achieve.

**Correction (2026-12-05)**: the "240-byte executable window" note above was
an address-convention error (CPU address = file offset + 0x2000); the whole FF
gap is executable (3,992 bytes). The nested-speed conclusion is unaffected:
the reset bottleneck is in the RF modem, not in code space.

## Full candidate scan: completed, negative (2026-12-05)

The complete sector-1 scan ran overnight: 61,627 candidates in the main pass
plus 1,341 skipped candidates retested in a second pass, ~3 h wall clock,
15 batch retries after wedges, no `FOUND` record and no block read triggered.
The device was restored afterwards (stock firmware, MIFARE legacy mode,
Enforcing, NFC service up).

Post-run verification: the same binary and code path recover a known key in a
same-sector control (canary authentication with the known key, then a nested
authentication of the same sector), with the correct block read back. The
oracle and the `40 00` success criterion therefore work.

Two caveats come out of this run:

- The candidate set was generated with the second-authentication nonce assumed
  frozen at `0xDD034F5B`. That value was only validated in the same-sector
  control, where the session key and the target key are the same key.
- The equation `C = Nt2 ^ crypto1_word(crypto1_init(K), uid ^ Nt2, 0)` does
  not distinguish whether `K` is the session key or the target key, because
  the only end-to-end validation used the same key for both.

A local consistency check: the sector-0 candidate list (same-sector control)
contains the known key, while the sector-1 and sector-2 lists do not contain
the session key. Under the session-key interpretation with the frozen nonce,
they would have to. That favours the target-key interpretation but does not
prove it, because the frozen-nonce assumption itself is unverified for those
captures.

Decisive control (next): session on the known sector, then a nested
authentication to a different sector with that sector's correct key. If the
vendor reports success, the oracle works across sectors and the negative means
the candidate set did not contain the true key (wrong nonce/model for the
capture). If it reports failure, the nested path cannot act as a key oracle
across sectors as implemented.

## Vendor re-key correction (2026-12-05)

Direct measurement in a healthy session with the vendor authentication path
shows that the controller **re-keys its Crypto1 engine from the key supplied
in the second authentication**: after a successful canary authentication with
the known key, an authentication to the target sector with a different supplied
key changes the engine's key register to that supplied key and transmits the
exchange. A correct target key therefore follows the normal `40 00` success
path. The earlier "engine stays latched to the session key" reading came from a
poisoned session after a failed first authentication and does not hold for a
healthy session.

Two consequences:

- The candidate oracle used in the scan (canary authentication, then a nested
  authentication of the target sector) is sound and can accept a correct target
  key that differs from the session key.
- The encrypted nonce is a function of the **target sector's** key: the
  sector-1 capture value was reproduced exactly in a different session, with a
  different first nonce and a different supplied key. The target-key
  interpretation of the equation is therefore the correct one.

The remaining suspect for the negative scan is the assumed second-auth
nonce (`0xDD034F5B`) in the candidate generation. The nonce is a fixed value
(the same encrypted nonce appears across sessions with different first
nonces), but its value for the sector-1 capture is only verified for the
sector-0 control. With the true sector-1 key available, membership in the
candidate list can be checked directly, and a mismatch identifies the true
nonce.

## Sector-1 nonce: root cause of the negative scan (2026-12-05)

The owner supplied the sector-1 key from their own card dump (not reproduced
here). Three checks closed the investigation:

- **Membership**: the key is absent from the 61,627-candidate list, and that
  list had been generated with the second-auth nonce measured on sector 0
  (`0xDD034F5B`).
- **Nonce derivation**: scanning the PRNG cycle with the true sector-1 key
  for an `x` satisfying `x ^ crypto1_word(crypto1_init(K), uid ^ x) = C`
  returns exactly one candidate, `x = 0x33EE088F`, identical from three
  different sessions (first-auth nonces `0xE8580807`, `0x3ACF6A73` and
  `0x3A072DB0`). The same scan with the session key on the same ciphertext
  returns nothing, and the true sector-1 key returns nothing on sector 2's
  capture.
- **Validation**: regenerating the candidate list with `0x33EE088F` gives
  79,760 candidates that do contain the true key. The recovery chain landing
  exactly on a 48-bit key it was never given is an independent confirmation
  of the nonce. The on-device scan — the same binary, oracle and `40 00`
  criterion as the full run — reports `FOUND` for that key in 57 ms and reads
  the block.

Root cause: the second-auth nonce is **specific to the target sector**, not
the frozen sector-0 value the first list assumed. The oracle, the equation
and the recovery chain were correct.

## What blocks an unknown sector now

On this card the second-auth nonce is neither observable nor derivable
without the target key:

- the RX buffer (`0x40020200`) holds the 4 ciphertext bytes, not the nonce;
- the firmware's session context (`0x20001640`) stores the supplied key, the
  UID, the reader nonce and the same ciphertext — the firmware never learns
  the plaintext nonce either;
- the ciphertext depends only on the target sector's key and the nonce
  (`C = nt2 ^ crypto1_word(crypto1_init(K), uid ^ nt2)`), independent of the
  session path, the supplied key and the first-auth nonce (verified: a
  session opened on sector 1 yields the same sector-1 ciphertext).

So the internal nested pipeline is complete and validated once the target
sector's nonce is known, but the nonce requires the key and the key requires
the nonce. Two ways forward: check whether this clone's per-sector nonce is a
constant of the card model (build a sector-to-nonce table from cards whose
keys are known, then test it against a second card of the same model), or use
an external reader for blind nested.

## Model-constancy test: negative (2026-12-05)

The obvious hope was that the per-sector nonce is a constant of the clone
model, which would allow a sector-to-nonce table. Tested against a second
card of the collection (sector-1 key known): its sector-1 ciphertext is
different, does not correspond to the first card's nonce, and is not even
inside the PRNG cycle this controller scans (that card's PRNG is not the
classic LFSR). The nonce is per-card. The internal attack on an unknown
sector therefore stays blocked on these clones; an external reader (or
reverse-engineering the clone's nonce generation) is the remaining path.
