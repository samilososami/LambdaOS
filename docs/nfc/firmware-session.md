# Firmware sessions and the MIFARE reader recipe

## Two firmwares, one controller

- **Stock** (`s10_app.bin`, Samsung): what the Android HAL runs. Used for the
  dictionary check, normal NFC, and — discovered later — for the attacks
  themselves through a custom NCI driver.
- **LambdaCoil**: a stock image plus our own payload in the app padding
  (handler at `0x23068`, entered through a patched BL at `0xfbe0`). It only
  runs inside a post-smash session: the bootloader re-verifies the image on
  every power cycle, so a modified image never survives one. The payload
  provides arbitrary memory read/write over the vendor test channel.

## The dedicated session (when custom firmware is needed)

1. Stop the HAL and the NFC app, ensure nobody holds `/dev/sec-nfc`.
2. `nfc_session <image> <script>` writes the image, triggers the CVE-2021-25464
   signature-overflow redirect (decoy + smash) and serves a command REPL while
   holding the device node open (closing it powers the chip down and the
   bootloader refuses the modified image again).
3. Every session ends with the stock image rewritten
   (`nfc_write_fw_s10 s10_app.bin`, expects `cmd5 len=0`).

Transport quirks learned the hard way:

- After the smash, NCI commands need the vendor enable `2f 28 03 01 ff ff`
  before each command; `replayw` interleaves it.
- One frame read per command; empty extra reads leave the chip deaf
  (errno 85 = the driver's ERESTART, really a chip NAK).
- Roughly one in four sessions wedges in i2c (process in D state); kill it,
  rewrite stock and retry.
- Read the RF block from `0x40020000` (128 bytes); offset reads return a
  different view.

## The MIFARE reader-mode recipe (key breakthrough)

Uploading the RF register blob is not enough: the stock discovery maps listener
modes (`0x80`/`0x82`), so the card activates as T2T and every reader frame is
ignored. After the RFREG replay, deactivate and arm a **passive NFC-A poll**
(`21 03 03 01 00 01`); the card then activates as MIFARE (`intf 0x80 /
proto 0x81`) and both stock and register-level frames work.

```
init
replayw /data/local/tmp/rfinit36.txt
rf 200 (x12)                    # drain the replay's response queue
deact
rf 300
w 21 03 03 01 00 01             # passive NFC-A poll
rf 600
act 4000                        # 61 05 | intf 80 proto 81
auth 0 <known key>              # RSP: 40 00
readblk 0                       # RSP: 10 <16 bytes> 00
```

## Stock-only driver (no firmware write)

The same NCI sequence can be driven by a small static aarch64 program that
opens `/dev/sec-nfc`, sets `SEC_NFC_MODE_FIRMWARE` and replays init + RFREG.
This removes the firmware-write risk from attack runs and is what the nested
candidate tester uses.

## Restoring MIFARE legacy mode

Every firmware rewrite leaves the chip in T2T. The ROM HAL does not perform
the vendor RF init, so the stock Samsung HAL must run once with the right
`sec_s3nrn82_rfreg.bin` and vendor conf (bind mounts, SELinux permissive
during the swap), then the mounts are reverted and SELinux restored. Verified
by `Sent RF register #id: 0x0C` and `Current Mifare Legacy mode : 1`, then
`mState=on`.
