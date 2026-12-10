# Dictionary check — sub-roadmap

Capability 4 of the [NFC roadmap](README.md): try the standard published
MIFARE Classic key lists against every sector of a real card, entirely
on-device, and know which keys actually work.

## Status: done and verified end to end

The Lambda NFC screen authenticates and reads MIFARE Classic sectors through
the standard `android.nfc.tech.MifareClassic` API with real failure detection,
on the reference device, against a real MIFARE Classic 1K card.

## Why it needed firmware-adjacent work at all

Android's `MifareClassic.authenticate()` sends a pseudo-command
(`60/61 <block> <uid> <key>`) that only works if the platform's JNI layer
translates it into the vendor MFC exchange the controller actually runs. NXP
and Samsung stock frameworks ship that translation; AOSP/LineageOS does not.
Without it the pseudo-command goes to the card verbatim and is ignored — and
worse, `authenticate()` returns true for any non-null response, so a naive
dictionary happily reports every key as valid.

## The fix (in the ROM source, not the app)

- `packages/apps/Nfc/nci/jni/NativeNfcTag.cpp` — the transceive path for
  MIFARE Classic now translates the outbound pseudo-commands into the vendor
  request form (`40 <sector> <flags> <key>` for auth, `10 <frame>` for
  data), and maps the vendor replies back, including the failed-auth
  reconnection the card requires.
- `nci/jni/NfcTag.cpp` — MIFARE Classic is exposed from the native MIFARE
  activation (protocol 0x81), with the T5T/MIFARE branches guarded by the RF
  technology mode.
- `system/nfc` — vendor interface constant and MIFARE presence handling.

The key lists are the standard published MIFARE dictionaries. Card-specific
keys recovered in the lab stay private and are not published.

## Roadmap

- [x] Diagnose why every key "succeeded" (the API's non-null lie)
- [x] Reverse the vendor MFC exchange from the controller's responses
- [x] Build the JNI translation layer in the ROM source
- [x] Verify on device against a real MIFARE Classic 1K card
- [x] Expose known-key sectors cleanly (wrong key = clean failure)
- [ ] Fold recovered keys into a private, device-local dictionary
      (deliberately not published)

## Verification record

The full symptom-to-fix engineering record is
[../nfc-mifare-dictionary-2026-12-03.md](../nfc-mifare-dictionary-2026-12-03.md).
The same JNI layer is what the detection workflow
([detection.md](detection.md)) uses for its known-key sector reads.
