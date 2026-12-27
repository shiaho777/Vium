# Vium

[简体中文](README.md) · **English**　｜　[Website](https://shiaho.sbs/en/vium/) · [User guide](docs/guide.en.md) · [Join the discussion](https://github.com/shiaho777/Vium/issues)

Vium is an open-source Android browser in early development. Our goal is a powerful, modern browser **you can shape around the way you browse**.

When you’re using one hand, you might want the controls you use most within reach of your thumb. When you’re researching a topic, you might want a dozen tabs arranged by task so you can pick up where you left off. We want you to decide how the interface, controls and tabs work together.

**Vium is still an early build.** On a phone, use the bottom toolbar to switch pages. Tap **Keep** to set an article aside and return to the list, then open another one to compare. You can switch back to the classic layout in Settings. [Try one-handed browsing](docs/guide.en.md#one-handed-browsing)

## What works today

Vium reuses Chromium’s Android interface, tab management and browser services. Android System WebView renders pages. A shared interface handles navigation, page state and website requests, so developers can change how tabs and toolbars behave independently of the rendering engine.

| Task | Current capabilities | Source |
| --- | --- | --- |
| Work across tabs | Open and switch tabs, navigate back and forward, restore a browsing session | [Tab management](overlay/chrome/android/java/src/org/chromium/chrome/browser/tabmodel) · [Session storage](overlay/chrome/android/java/src/org/chromium/chrome/browser/app/tabmodel/BrowserTabSessionStorage.java) |
| Browse and read | Address bar navigation, long-press link menus, find in page and translation | [Page interface](overlay/chrome/browser/engine/android/java/src/org/chromium/chrome/browser/engine/PageSession.java) · [Translation](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) |
| Interact with sites | Site permissions, file selection, uploads and downloads | [WebView integration](overlay/chrome/browser/engine/android/webview/java/src/org/chromium/chrome/browser/engine/webview) · [Downloads](overlay/chrome/browser/download/android) |

Vium is available as source code. There is no APK on GitHub Releases yet. The default build targets **ARM64 devices running Android 10 or later**. Site compatibility can vary with the WebView version installed on your device.

## Help shape Vium

Which part of browsing on your phone would you change first? [Open an issue](https://github.com/shiaho777/Vium/issues) and describe what you were trying to do, the steps you take today and how you’d like it to work. A concrete example helps us decide where more control would make a difference.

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

The APK is written to `out/vium/apks/Vium.apk` with the application ID `vium.browser`. See the [build and migration notes](overlay/vium/README.md) for implementation details.

<details>
<summary>Test commands for developers</summary>

From the patched Chromium source root, use JDK 17 or later to check reading positions, compatibility with older sessions and handling of damaged snapshots. This test uses an in-memory map in place of Android's Bundle.

```sh
python3 vium/tools/test_browsing.py
```

Use a JDK compatible with the Chromium build and set `JSON_JAR` to a local `org.json` JAR. The offline tests run two independent profiles against an in-memory Drive endpoint. They cover encrypted archives, two-way sync, deletions and conflicts without an account or emulator.

```sh
cd "$SRC"
python3 vium/tools/test_sync.py out/vium --json-jar "$JSON_JAR"
```

Only the Gradle HTTPS instrumentation tests need a loopback certificate. Generate it locally with `python3 "$VIUM/tools/test_tls.py" "$SRC"` and keep the generated keys out of Git.

</details>

## Contributing code

- Put **new files** in [overlay](overlay) using Chromium’s directory structure. Keep changes to existing upstream files in [patches](patches), grouped by module.
- In a **pull request**, describe the change in behavior, your test environment and how you verified it. See the [page session tests](overlay/vium/android/src/androidTest/java/org/chromium/chrome/browser/engine/testing/WebViewPageSessionCheck.java) and [host tests](overlay/vium/tests) for examples.
- For **compatibility reports**, include your Android and WebView versions, reproduction steps and expected behavior. Remove personal information from screenshots and logs.

## License

Original Vium code and documentation are licensed under the [Apache License 2.0](LICENSE). Chromium code retains its [upstream BSD license](LICENSE.chromium). Other third-party components retain their respective licenses. See [NOTICE](NOTICE).
