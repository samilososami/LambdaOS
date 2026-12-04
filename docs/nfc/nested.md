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
- [ ] Run the 61,627-candidate scan (3–4 h) when unattended time is available
- [ ] Wrap the attack as a Lambda Operator operation with progress/resume
