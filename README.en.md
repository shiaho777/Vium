# Vium

[简体中文](README.md) · **English**　｜　[Website](https://shiaho.sbs/en/vium/) · [Privacy policy](https://shiaho.sbs/en/vium/privacy/) · [Report an issue](https://github.com/shiaho777/Vium/issues)

Vium is an open-source Android browser that works without an account. Bookmarks and history stay on your device by default. When you switch phones, you can take an encrypted backup with you or sync two devices through Google Drive.

Vium uses Chromium’s browser interface, tab management, bookmarks and history services. **Android System WebView** renders pages, so site compatibility can vary with the WebView version installed on your device.

| Local recommendations | Offline translation | Sync and backup |
| :---: | :---: | :---: |
| <img src="docs/screenshots/local-recommendations.png" width="220" alt="A new tab suggesting bookmarks and recently visited pages from this device"> | <img src="docs/screenshots/translation.png" width="220" alt="A French test page translated into Chinese offline, with one paragraph left in French"> | <img src="docs/screenshots/sync-and-backup.png" width="220" alt="Settings for file backups, restore and optional Google Drive sync"> |

## Getting started

Vium is available as source code. There is no APK on GitHub Releases yet. The default build targets **ARM64 devices running Android 10 or later** and uses the application ID `vium.browser`.

- To **revisit a page**, turn on **Settings → Local recommendations**. New tabs suggest pages from your bookmarks and history on this device. You can hide individual suggestions. Recommendations are off by default.
- To **translate a page**, open the menu in a regular tab and select **Translate**. Vium tries the system translation service first. On Android 11 and later, you can also download ML Kit models for supported languages and translate offline.
- To **keep your profile local**, leave sync off. Searches, website visits and model downloads still connect to their respective services.

## Backups and sync

Open **Settings → Sync and backup**. Bookmarks and folders are selected by default. You can include browsing history separately. Archives exclude passwords, cookies, autofill data, open tabs and private sessions.

| Goal | Steps |
| --- | --- |
| Back up offline or switch phones | Choose **Back up to file** and set a password of at least eight characters. Transfer the file to the other device, choose **Restore from file**, enter the password and review the merge. |
| Keep a shared file up to date | Choose **Sync with an existing file** and select a writable Vium archive in the Android file picker. A merge updates the file, so keep a separate backup. |
| Sync through Google Drive | Choose **Sync with Google Drive**, grant access and review the changes. On the other device, select the same Google account and enter the same backup password. |

**Keep the password separate from your backup.** Vium cannot recover a lost password. Drive sync uses Google Play services, requests only `drive.appdata` and stores the encrypted archive in Vium’s private app data folder. It operates independently of Chrome Sync and requires no Vium server.

**Sync automatically** and **Sync deletions both ways** are off by default. Android schedules background work. Only previously synced items are eligible for deletion. If you rename the same bookmark differently on two devices, automatic sync pauses. Select the same sync target again, review the changes and approve the merge to keep both versions.

## Build from source

Vium is based on Chromium **160.0.8193.0**. [CHROMIUM_REVISION](CHROMIUM_REVISION) pins the upstream commit. This repository contains Vium’s new files and patches grouped by module. Building the full browser also requires a Chromium Android checkout.

### 1. Prepare the checkout

Use x86-64 Linux, Git and Python 3.9 or later. Follow the [Chromium Android build guide](https://github.com/chromium/chromium/blob/48e0e9abd1d9d5168d4f8d7fe1cf8efde008a0b5/docs/android_build_instructions.md) to install `depot_tools`, fetch the Android sources and install build dependencies. Use a separate, clean checkout for Vium.

The commands below clone Vium using the GitHub CLI. Set `SRC` to Chromium’s `src` directory. `gclient sync` updates the checkout and its dependencies to the pinned revision.

```sh
gh repo clone shiaho777/Vium
cd Vium
VIUM="$PWD"
SRC="$HOME/chromium/src"
REV="$(cat CHROMIUM_REVISION)"
(cd "$SRC/.." && gclient sync --revision "src@$REV")
```

### 2. Apply and verify the changes

```sh
python3 tools/apply.py "$SRC" --check
python3 tools/apply.py "$SRC"
python3 tools/apply.py "$SRC" --verify
```

`--check` inspects the revision, files and patches without changing them. The second command writes to the Chromium checkout without creating a commit. If Vium is already applied, run only `--verify` to check the files.

### 3. Build the ARM64 APK

These commands assume a fresh `out/vium` directory. Back up any custom `args.gn` in that directory before continuing.

```sh
cd "$SRC"
python3 vium/translation/fetch.py
mkdir -p out/vium
cp vium/release.gn out/vium/args.gn
gn gen out/vium --root-target=//chrome/android:chrome_public_apk --root-pattern=//chrome/android:chrome_public_apk
ninja -C out/vium chrome_public_apk
```

The APK is written to `out/vium/apks/Vium.apk`. To enable Drive in a build you sign yourself, register an Android OAuth client matching the package name and signing certificate. See [Signing and OAuth setup](overlay/vium/DRIVE.md) (Chinese). End users do not need a Google Cloud project.

## Tests and contributions

Use a JDK compatible with the Chromium build and set `JSON_JAR` to a local `org.json` JAR. The offline tests run two independent profiles against an in-memory Drive endpoint. They cover encrypted archives, two-way sync, deletions and conflicts without an account or emulator.

```sh
cd "$SRC"
python3 vium/tools/test_sync.py out/vium --json-jar "$JSON_JAR"
```

Only the Gradle HTTPS instrumentation tests need a loopback certificate. Generate it locally with `python3 "$VIUM/tools/test_tls.py" "$SRC"` and keep the generated keys out of Git.

| Area | Start here |
| --- | --- |
| Page sessions and WebView integration | [Browser engine interfaces](overlay/chrome/browser/engine/android) |
| Bookmarks, history, recommendations and sync | [Local services](overlay/chrome/android/webview/java/src/org/chromium/chrome/browser/local) |
| Translation, build and testing | [Page translation](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) · [Tools](overlay/vium/tools) · [Tests](overlay/vium/tests) |
| Changes to existing Chromium files | [Module patches](patches) · [Source assembly](tools/apply.py) · [Migration notes](overlay/vium/README.md) |

[Issues](https://github.com/shiaho777/Vium/issues) and pull requests are welcome. For site compatibility bugs, include the Android and WebView versions, reproduction steps and expected behavior. Remove personal information from screenshots and logs. For code changes, put new files under `overlay/` using Chromium’s directory structure, update `patches/` for existing files and describe how you tested the change.

## License

Original Vium code and documentation are licensed under the [Apache License 2.0](LICENSE). Chromium code retains its [upstream BSD license](LICENSE.chromium). Other third-party components retain their respective licenses. See [NOTICE](NOTICE).
