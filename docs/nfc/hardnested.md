# Hardnested — status

## What it is

Hardnested recovers a key when the classic nested attack cannot run, typically
because the card's nonce generator is broken or unpredictable. It uses the
same in-session encrypted-auth exchange plus a meet-in-the-middle over the key
space, and it consumes the **parity bits of the card's response** to filter
candidates.

## Why it is not the tool for our cards

- The test cards follow the **classic MIFARE LFSR** (nonce distances measured
  over the full 2^32 space are consistent modulo 65535), so nested applies and
  is faster.
- The one card tested that does *not* follow the LFSR (an older test card) has
  the opposite problem: without predictable nonces hardnested is exactly the
  intended tool, but it still needs the response parity.

## Blocker

Same as nested: the controller does not expose the response parity bits in
reader mode. Without them, hardnested degenerates into a much larger
candidate search than nested with one sample.

## Roadmap

- [x] Confirm the classic-LFSR behaviour of the current cards
- [x] Understand the parity requirement of hardnested
- [ ] Locate the RX parity storage on the controller (shared with nested)
- [ ] If found, implement the hardnested solver offline and validate it with
      the known-key control
- [ ] Otherwise, keep it as an external-reader-only path
