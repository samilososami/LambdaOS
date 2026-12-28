<p align="center">
  <img src="assets/brand/lambdaos-banner.png" alt="LambdaOS" width="100%">
</p>

<p align="center">
  <strong>A pentesting-dedicated Android operating system for the Samsung Galaxy S10.</strong>
</p>

<p align="center">
  <img alt="Stage: alpha" src="https://img.shields.io/badge/stage-alpha-333333?style=flat-square">
  <img alt="Android 15" src="https://img.shields.io/badge/Android-15-333333?style=flat-square">
  <img alt="Device: beyond1lte" src="https://img.shields.io/badge/device-beyond1lte-333333?style=flat-square">
  <img alt="Kernel 4.14.356" src="https://img.shields.io/badge/kernel-4.14.356--lambdaos-333333?style=flat-square">
  <img alt="Google apps not bundled" src="https://img.shields.io/badge/GApps-not_bundled-333333?style=flat-square">
</p>

<p align="center">
  <a href="https://lambdaos.samilososami.com/">Website</a> ·
  <a href="https://lambdaos.samilososami.com/cli">Lambda CLI</a> ·
  <a href="ROADMAP.md">Roadmap</a> ·
  <a href="docs/DEVELOPMENT.md">Development</a> ·
  <a href="docs/ARCHITECTURE.md">Architecture</a> ·
  <a href="assets/README.md">Assets</a>
</p>

LambdaOS is an Android system built around a single reference device and a
clear purpose: make security work on a phone coherent, inspectable and usable.
It combines a restrained native interface with a device-specific kernel,
structured privileged operations and workflows for supported radio hardware.

The project is in **alpha**, based on **LineageOS 22.2 / Android 15** for the
Exynos Samsung Galaxy S10. The current repository is a reviewed, project-specific
source snapshot. It does not contain the complete Android tree, proprietary
Samsung blobs, private signing material, model weights or flashable ROM images.

## On the device

<table>
  <tr>
    <td align="center" width="33%"><img src="assets/screenshots/setup-welcome.png" alt="LambdaOS first-run setup" width="260"><br><sub>First-run setup</sub></td>
    <td align="center" width="33%"><img src="assets/screenshots/lockscreen.png" alt="LambdaOS lock screen" width="260"><br><sub>Lock screen</sub></td>
    <td align="center" width="33%"><img src="assets/screenshots/quick-settings.png" alt="LambdaOS quick settings" width="260"><br><sub>Quick settings</sub></td>
  </tr>
</table>

These are captures from development builds running on the reference S10. The
larger visual archive also contains concepts and earlier iterations; those are
identified as design material rather than implemented screens.

## Current components

### Lambda Base

- Android 15 / LineageOS 22.2 product configuration for `beyond1lte`.
- Lambda first-run assistant, boot artwork, wallpapers and monochrome system
  styling.
- Platform integrations for Settings, SystemUI, Telephony and Seedvault.
- A no-GApps development line using the stable LambdaOS signing identity.

### Lambda Kernel

- Kernel line `4.14.356-lambdaos+` with a published configuration, patch set and
  reproducible helper scripts.
- External wireless-driver work for selected Realtek and MediaTek families,
  SocketCAN, USB serial/networking, USB gadget/HID and SDR-oriented options.
- Physically verified monitor reception with the internal BCM4375B1 path and an
  ALFA AWUS036ACH on 2.4 GHz. Injection, 5 GHz and sustained capture are separate
  validation gates and are not claimed here.
- USB/IP VHCI remains disabled: a runtime failure was observed and the prepared
  source guard has not yet passed a flashed-device retest.

See the [kernel source snapshot](kernel/README.md) and
[capability matrix](kernel/CAPABILITY-MATRIX.md).

### NFC: my own controller firmware

The NFC line is one of the most demanding parts of the project, and the one I am
proudest of. The S10's Samsung S3NRN82 controller normally runs a closed
firmware that only speaks standard NCI: authentication happens inside the chip
and the host never sees parity, nonces or raw frames. That makes key recovery
and full Mifare Classic emulation impossible, no matter how good the app is.

I worked through the controller: its stock application image, the NCI and
vendor command dispatcher, the bootloader and its signature check. The result is
a custom firmware built from the phone's own stock image, written to the
controller, booted through the bootloader, and — after teaching it to program the
boot magic itself — made persistent across resets. The S10 now boots firmware I
build, with a working memory-read primitive and my own handlers. The stock
recovery path remains available and has been re-verified after every experiment.

This gives me full control of the NFC emitter, and the control has been turned
into verified capabilities, one gate at a time:

- **Mifare Classic dictionary checking works end to end on the phone** — the
  stock stack with a patched JNI layer authenticates known keys against real
  cards, verified on the reference device.
- **Raw reader-mode frames transmit from a research session**, and the full
  authentication register map (key, UID, nonce, encrypted challenge and
  encrypted answer) is read out of the RF block after every authentication —
  the hardware facts the stock firmware never exposes.
- **The nested attack primitive is proven on the stock controller**, with the
  per-card nonce model root-caused and the chain validated end to end on the
  reference cards.
- **Card emulation runs on this controller**: the research emulation payload
  was ported to the S3NRN82's Cortex-M0 and boots, and the phone now answers
  the air interface — a Flipper Zero reads the emulated identity (UID, ATQA,
  SAK) over the air at the ISO 14443-3A level.

The remaining frontier is full Mifare Classic authentication of the emulated
card against real readers, which is what turns mfkey32 into a field technique.
That line is actively under research; its complete engineering record will be
published as a dedicated LambdaProject repository when the capability is
finished, so others can port it as a whole.

The firmware engineering record, the verification boundaries and the
per-capability roadmaps are documented in
[`alpha/docs/nfc-controller-2026-12-02.md`](alpha/docs/nfc-controller-2026-12-02.md)
and [`docs/nfc/`](docs/nfc/).

### Lambda Operator and Core

The native `org.lambdaproject.lambda` application is the current control centre.
The published `0.2.0-operator.4` development source includes:

- hardware-aware Wi-Fi discovery and internal/external adapter selection;
- bounded capture sessions with durable receipts and explicit target state;
- separately confirmed active assistance, never implicit in passive capture;
- WPS workflows backed by a pinned OneShot-Extended integration;
- quick and dedicated offline WPA/WPA2 candidate verification;
- ARM64 CPU and CPU + Mali hybrid PMK research paths with thermal guards;
- connect/save/autojoin only from an independently verified result;
- a persistent foreground Core process with typed Binder/provider boundaries.

These components are intended for systems and networks the operator owns or is
authorized to assess. The privileged worker is still a development deployment:
the APK alone does not make every backend ROM-persistent. See
[Operator status](docs/OPERATOR.md), [architecture](docs/ARCHITECTURE.md) and
[security model](docs/SECURITY-MODEL.md).

### Lamb

The local assistant has a preserved research checkpoint based on the Gemma 4
E2B mobile line. Fine-tuning and ROM integration are paused while Core and
Operator contracts stabilize. No model weights are stored in this repository
and the current ROM does not bundle Lamb. See [the checkpoint](docs/LAMB-CHECKPOINT.md).

## Verified development status

| Area | Current boundary |
|---|---|
| Reference device | Samsung Galaxy S10 **SM-G973F** |
| Codename / platform | `beyond1lte` / Exynos 9820 |
| Base | Android 15, LineageOS 22.2 |
| ROM line | `0.1.0-alpha.2` |
| Operator source | `0.2.0-operator.4` (`versionCode 24`) |
| Kernel line | `4.14.356-lambdaos+` |
| NFC research | Controller firmware under my control; dictionary, raw TX, nested primitive and over-the-air emulation identity verified |
| Google apps | Not bundled |
| Other device variants | Not validated |
| Public flashable release | Not yet published |

Build, package, installation and physical verification are tracked separately.
A passing host build is not presented as proof of a radio or device capability.

## Repository map

| Path | Contents |
|---|---|
| [`alpha/apps/Lambda`](alpha/apps/Lambda) | Lambda Operator and Core source |
| [`alpha/apps/SetupWizard`](alpha/apps/SetupWizard) | Lambda-modified setup assistant |
| [`alpha/platform`](alpha/platform) | Selected platform integration source |
| [`alpha/patches`](alpha/patches) | Android build and platform patches |
| [`alpha/vendor`](alpha/vendor) | Product configuration and overlays |
| [`alpha/tests`](alpha/tests) | Reviewed synthetic contract tests |
| [`kernel`](kernel) | Kernel configs, patch, scripts and capability matrix |
| [`assets`](assets) | Branding, screenshots, wallpapers and design archive |
| [`docs`](docs) | Architecture, development and status documentation |
| [`site`](site) | Source of the official website, <https://lambdaos.samilososami.com> |
| [`releases`](releases) | Release policy and packaging requirements |

The exact implementation inventory and SHA-256 hashes are recorded in
[`docs/source-inventory.json`](docs/source-inventory.json).

## Building the standalone Operator APK

Prerequisites: Python 3, JDK 21, Android SDK Platform 35 and Build Tools 35.0.0.

```sh
export LAMBDA_ANDROID_SDK=/path/to/android-sdk
export LAMBDA_JAVA_HOME=/path/to/jdk-21
python3 alpha/scripts/build_lambda.py
```

The script creates a local development key under ignored `alpha/private/` and
writes the APK to ignored `alpha/out/`. This is an APK build check, not a ROM
build or a complete privileged-runtime installation. Commands in this repository
are written to work when invoked as the normal `kali` user or through root on the
maintainer's development host; root build entry points drop privileges before
creating user-owned output.

Full ROM build requirements and publication boundaries are documented in the
[development guide](docs/DEVELOPMENT.md). There is no supported public install
procedure until a reviewed ZIP, checksum and release note are attached to a
GitHub Release.

## Responsible use

LambdaOS is developed for authorized security testing, research and defensive
validation. Radio discovery is not authorization. Active operations must be
scoped to an explicitly authorized target and should comply with applicable law.
The project does not treat a tool exit code, generated text or visible SSID as
proof of success or permission.

## License

LambdaOS is a multi-license project.

- My own original project code — including the Lambda Operator and Core app
  under [`alpha/apps/Lambda/src`](alpha/apps/Lambda/src) — is licensed under
  **GPL-3.0-or-later**; see [`LICENSE`](LICENSE).
- The Lambda kernel line and its patches follow the upstream Linux kernel
  license, **GPL-2.0**.
- Platform integration derived from AOSP and LineageOS (Settings, SystemUI,
  Telephony, Seedvault, SetupWizard) keeps its upstream **Apache-2.0** notices.
- The WPS integration adapter (OneShot-Extended / Pixiewps) is
  **GPL-2.0-or-later**.
- Fonts, icons and other third-party material keep their own licenses.

Each component's exact terms and attribution are recorded in
[NOTICE.md](NOTICE.md). Where a file carries its own SPDX or copyright header,
that header governs that file.

## Credits

Created by **Sami González Kamel** — [@samilososami](https://github.com/samilososami)
· [samilososami.com](https://samilososami.com).

Built on Android Open Source Project, LineageOS, the Samsung Exynos community
and the upstream projects named in [NOTICE.md](NOTICE.md). LambdaOS is independent
and is not affiliated with Samsung or LineageOS.

## AI assistance

A large part of the day-to-day work on LambdaOS has been assisted by Claude
(Anthropic). I use it to lighten the project and to implement more functions,
and better ones, than I could alone in the same time — from long reverse
engineering sessions to the repetitive parts of builds and verification. To be
clear about ownership: every implementation in this repository is my own idea
and design, I have personally reviewed everything published here, and getting
each capability physically verified on real hardware has been arduous work
that no assistant can do for me. The project's direction, decisions and
boundaries are entirely mine.

## Support

LambdaOS is developed just by me, alongside my studies. Supporting the
project is completely optional: nothing here is paid, and nothing changes if
you don't. Every contribution goes towards hardware, time and motivation to
keep going.

- **Bitcoin (BTC):** `bc1qa8r8ll0m0e58f3ngrauh08nnzdn0alm825nc3r`
- **Litecoin (LTC):** `ltc1qtpyddqcq6vscm0gyajkgp3y2r7msdnfythzgua`
- **PayPal:** [@samilososami](https://paypal.me/samilososami)
- **Revolut:** [@samilososami](https://revolut.me/samilososami)

Only send what you can spare. Crypto transfers are final; double-check the
address before sending.
