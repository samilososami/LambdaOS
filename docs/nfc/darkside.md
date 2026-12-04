# Darkside — status and why the controller blocks it

## What it needs

Darkside sends a MIFARE authentication challenge with **deliberately wrong
parity bits**. The card answers with a short NACK that leaks four keystream
bits per attempt, and repeating that recovers the key without any known key.

## What was tried

- The research firmware's parity register set: `0x40020004` bit 14 (parity
  controller), `0x4002000C = 0x01000000`, `0x40020030`/`0xA4` status clears,
  a 9-bit-per-byte packed buffer at `0x40020100`, descriptor `0x80003`.
- Descriptor matrix: `0x80F09`, `0x80041` (+ first-byte OR 2), `0x80021`,
  `0x10004`, `0x4`, `0x80009`, with and without the parity bit and with
  9-bit packing — 10 variants, each preceded by deactivate + select and a
  valid auth. Result: **10/10 auths fine, 20/20 RX reads identical, no card
  reaction at all, not even a NAK.**
- Static analysis: the stock firmware never references `0x40020004` or
  `0x4002000C` outside the RF activation state machine; `0x9CBE` is an
  ISO-DEP two-segment send with no parity computation; `0x9D9A` is the
  anticollision bit-level send (7/4-bit frames), not parity packing.

## Conclusion

Caller-parity TX exists only in the listen / card-emulation configuration of
the front-end. In reader mode the controller generates parity itself and
ignores the parity descriptor. Darkside therefore needs either an external
reader (Proxmark3, ACR122U) or a still-unknown front-end state.

## Roadmap

- [x] Exhaustively test the descriptor space with a valid MIFARE session
- [x] Rule out software parity in every stock send entry
- [x] Confirm the parity register is never configured by the reader path
- [ ] (Open research) search for a vendor/test mode that enables raw parity TX
- [ ] (External) run darkside with a Proxmark3 and compare with this document
