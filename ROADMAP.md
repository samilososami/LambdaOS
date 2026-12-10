# LambdaOS roadmap

Updated 10 December 2026. Status labels distinguish published source,
development deployment and physically verified behavior. Where a capability is
still moving, this page records the last reviewed milestone; the detailed
engineering record of active research lines lives in the private tree and is
published only when each line reaches its completion gate.

## Current checkpoint

- LambdaOS `0.1.0-alpha.2` boots on the reference SM-G973F without GApps.
  The current full ROM image is retained locally with its signing identity,
  SHA-256 and packaging verification; no public flashable release is claimed.
- The custom setup, boot experience, wallpapers, lock screen and monochrome
  platform styling are implemented in the development line.
- Kernel `4.14.356-lambdaos+` has booted with the FCM-v4 95-module package;
  selected internal and external 2.4 GHz monitor-receive paths are physically
  verified. Injection, 5 GHz and sustained capture remain separate gates.
- Operator `0.2.0-operator.4` includes bounded Wi-Fi capture, WPS and offline
  verification workflows with persistent receipts and thermal limits.
- Lamb model work is preserved and paused; no fine-tuning has started.
- NFC research has progressed the furthest of any line, in stages, each one
  physically verified on the reference phone before the next was attempted:
  - the S3NRN82 controller runs firmware we build: the bootloader chain
    (stock `cmd2` → custom `cmd4` → `cmd5` status 6), the decoy boot path, a
    memory-read primitive that dumped the S10 bootloader (byte-identical to
    the public S9 dump) and persistence across resets are all verified;
  - MIFARE Classic dictionary checking works end to end on the stock stack
    with a patched JNI layer (verified against the reference card);
  - raw reader-mode frames transmit from a research session, and the full
    auth register map (key / UID / nt / nr_enc / ar_enc / at_enc) is
    captured from the RF block after every authentication;
  - the nested primitive is proven on the stock controller; the per-card
    sector nonce model is root-caused and the attack chain is validated end
    to end on the reference cards (the generalization to unknown sectors is
    characterized as blocked for these clone cards and routed around);
  - the research card-emulation payload was ported to this controller's
    Cortex-M0 and boots: the phone presents identity over the air (UID,
    ATQA, SAK answered correctly to a Flipper Zero) and is listed by real
    readers at the ISO 14443-3A level.
- The MIFARE Classic emulation and reader-attack line continues in the
  private research tree. Its complete engineering record — firmware
  reverse-engineering, register maps, session procedures and attack
  workflows — will be published as a dedicated LambdaProject repository once
  the capability line is finished, so it can be ported by others as a whole
  rather than as partial snapshots.

## 1. Reproducible system foundation

- Pin the Android/device source revisions and proprietary extraction inputs.
- Turn the private build pipeline into a portable, reviewed public recipe.
- Finish release signing, update behavior, checksums and recovery instructions.
- Publish the first flashable build only after clean-install and upgrade testing.

## 2. Kernel and hardware validation

- Rebuild and physically retest the prepared USB callback guard before enabling
  USB/IP VHCI.
- Complete firmware packaging and fix the read-only vendor module helper in a
  new ROM build.
- Validate supported adapter families by exact USB ID and workflow; keep build
  support separate from monitor/injection/sustained-capture claims.
- Measure stability, power and thermal behavior under longer workloads.

## 3. Lambda Core integration

- Move the restricted development worker into reviewed ROM services and SELinux
  domains.
- Version the typed operation catalogue, errors, job state and receipts.
- Make cancellation and restoration robust across process and system restarts.
- Keep active actions explicitly authorized and target-bound.

## 4. Lambda Operator

- Package runtime dependencies and notices reproducibly.
- Finish accessibility, error recovery and hardware-unavailable states.
- Validate Bluetooth and USB workflows against the same typed Core boundary.
- Keep synthetic tests separate from physical radio validation.

## 5. NFC research completion and publication

- Finish the card-emulation line to full MIFARE Classic authentication
  against real readers, and the reader-side recovery workflows it unlocks.
- Keep every session ending with the stock firmware restored, MIFARE legacy
  mode re-enabled, SELinux Enforcing and `mState=on`.
- Publish the completed NFC line as its own LambdaProject repository with
  porting documentation, separate from the OS snapshot.

## 6. Recovery and public releases

- Define the Lambda recovery, installation validation, snapshot and rollback
  strategy.
- Publish ROM artifacts through GitHub Releases with device target, SHA-256,
  signing identity, installation notes, upgrade behavior and known issues.

## 7. Resume Lamb

Resume only after Core contracts represent the final operating environment.
First validate the training/export/deployment round trip, then specialize the
model against real typed operations and evaluate it on the S10. Distillation is
conditional on measured memory, latency and energy requirements.

## Later exploration

Wireless ADB in recovery, screen sharing, desktop modes, voice activation,
snapshot workflows and a modular USB-C hardware accessory remain exploratory.
They are not implementation claims or release commitments.
