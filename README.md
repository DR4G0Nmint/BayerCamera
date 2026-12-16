# BayerLab

BayerLab is a One UI style camera app for Galaxy A26 5G. It captures normal
photos and raw Bayer frames. Raw capture uses a root-only HAL hook and restores
the stock camera provider after each capture.

## Features

- Camera preview for all available cameras.
- Top-row capture format selector: RAW, BAYER, DNG, PNG, JPG, HEIC.
- Volume keys and camera key act as the shutter.
- Gallery thumbnail opens the last photo.
- Root-only Bayer hook capture saves DNG, RAW, or PGM output.
- Advanced diagnostics for raw files and Camera2 RAW.

## Build

1. Open `BayerLab` in Android Studio, or run Gradle:

```sh
./gradlew assembleDebug
```

If the wrapper is missing, use your installed Gradle:

```sh
gradle :app:assembleDebug
```

2. Install the APK:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Release signing

Release signing reads these environment variables. When they are unset the
release APK is unsigned.

- `BAYERLAB_KEYSTORE`: path to the keystore file.
- `BAYERLAB_STORE_PASSWORD`: keystore password.
- `BAYERLAB_KEY_ALIAS`: key alias.
- `BAYERLAB_KEY_PASSWORD`: key password.

For GitHub Actions, store the keystore as a base64 secret named
`BAYERLAB_KEYSTORE_BASE64`, plus `BAYERLAB_STORE_PASSWORD`,
`BAYERLAB_KEY_ALIAS`, and `BAYERLAB_KEY_PASSWORD`. The workflow decodes the
keystore into the runner temp directory and exports the path.

Example:

```sh
BAYERLAB_KEYSTORE=/path/to/release.keystore \
BAYERLAB_STORE_PASSWORD=... \
BAYERLAB_KEY_ALIAS=... \
BAYERLAB_KEY_PASSWORD=... \
./gradlew :app:assembleRelease
```

## Raw capture safety

Raw capture stops `sec-camera-provider`, bind-mounts the hook, captures one
frame, then removes the mount and starts the stock provider again. Do not leave
the phone in the hooked state. The app restores the provider in a `finally`
block.

## Tools

- `tools/hook/build.sh` builds `bayer_hook.so`.
- `tools/build.sh` builds `bayer_cap`.
- `tools/decode_bayer.py` decodes saved raw frames. It can read width,
  height, and fourcc from a hook frame file name, for example:
  `python3 tools/decode_bayer.py frame_0_4080x3060_c0_41414270.raw`.
- `captures/run.py` decodes the sample raw frame.

## Continuous integration

GitHub Actions builds the debug and release APKs on every push and pull
request. See `.github/workflows/build.yml`.