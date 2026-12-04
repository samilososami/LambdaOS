# Auth capture and mfkey32

## What works today

- After any authentication performed by the controller, the RF register block
  at `0x40020000` exposes the whole exchange: key at `0x58`, UID at `0x60`,
  `nt` at `0x64`, `nr_enc` at `0x6C`, `ar_enc` at `0x70`, `at_enc` at `0x74`
  (words byte-swapped relative to the mfkey convention).
- The controller uses a **fixed reader nonce** `Nr = 0xFFFFFFFF`, which the
  mfkey model absorbs exactly.
- `mfkey32` (v2) recovers the reader's key from two captures, from successful
  and failed authentications alike — validated against a known key and against
  a deliberately wrong one (it recovers the key the reader used).

## What is missing for the real use case

mfkey32 needs a capture of a **real reader's** challenge. That requires the
phone to act as a card (see [emulation.md](emulation.md)); tonight the capture
side is proven and the solver is validated.

## Roadmap

- [x] Expose and decode the full auth exchange from the RF block
- [x] Validate the mfkey32 solver with known and wrong keys
- [x] Confirm the controller's fixed reader nonce
- [ ] Capture a real reader's challenge via card emulation
- [ ] Package as a one-tap Operator flow
