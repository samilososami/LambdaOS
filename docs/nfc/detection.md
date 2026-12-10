# Card detection and identification — sub-roadmap

Capability 1 of the [NFC roadmap](README.md): the phone identifies any tag it
sees, the way a dedicated NFC tool app does — technology, UID, ATQA/SAK, type —
and reads what the standards allow.

## Status: essentially complete

What is implemented and verified on the reference device:

- **Tag discovery and identification.** The stock NFC stack discovers NFC-A/B/F
  and ISO-DEP tags and exposes UID, ATQA, SAK and the technology list to the
  app layer. MIFARE Classic cards surface as `NfcA + MifareClassic`, which is
  the entry point for the dictionary and dump workflows.
- **MIFARE Classic sector reads with known keys.** After the JNI
  vendor-command translation layer (see [dictionary.md](dictionary.md)),
  authenticating with a known key and reading real sector data works through
  the standard `MifareClassic` API with genuine failure detection: a wrong key
  fails cleanly instead of silently "succeeding".
- **Dump-side reading in the app.** The Lambda NFC code (published in
  `alpha/apps/Lambda`) carries the dictionary and dump activities used for the
  verification flows.
- **Standard NTAG/NDEF basics.** Reading and writing NTAG-family tags through
  the platform's standard tag/NDEF APIs is an Android platform capability the
  ROM inherits; the project relies on it but has not separately re-verified it,
  so it is not claimed as a project result.

## What is deliberately not claimed

- Writing MIFARE sectors from a dump (roadmap row 6, planned; the
  read/verify half exists today).
- Anything beyond the standard-tag APIs for payment/EMV media (roadmap row 7).

## Remaining polish (not research)

- Surface the full identification detail (all technologies, historical bytes,
  ATS where present) in the app UI instead of logcat-level evidence.
- Dump export/import UX in the app, which also becomes the input for the
  planned write flow.

## Verification record

- The end-to-end dictionary verification doubles as the detection
  verification: a real MIFARE Classic 1K card is discovered, exposed as
  MifareClassic, authenticated with a known key, and its sector data read on
  the phone. See
  [../nfc-mifare-dictionary-2026-12-03.md](../nfc-mifare-dictionary-2026-12-03.md).
- The dedicated-session reader recipe (discover + activate as MIFARE, not T2T)
  is documented in [firmware-session.md](firmware-session.md).
