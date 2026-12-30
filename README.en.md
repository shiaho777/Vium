# Vium

[简体中文](README.md) · **English**　｜　[Website](https://shiaho.sbs/en/vium/) · [User guide](docs/guide.en.md) · [Join the discussion](https://github.com/shiaho777/Vium/issues)

Vium is a highly customizable, open-source Android browser based on Chromium. **Preserving Chromium’s familiar interface, interactions and mature browser features is a long-term goal.** We’re decoupling the browser application from the rendering engine to bring that experience to Android System WebView.

You can keep Chromium’s classic layout or move frequently used buttons within reach of your thumb. You can also customize address bar gestures. For example, a swipe to the left can switch tabs or open your history.

**Vium is still an early build.** On a phone, use the bottom toolbar to switch pages. Tap **Keep** to set an article aside and return to the list, then open another one to compare. [Try one-handed browsing](docs/guide.en.md#one-handed-browsing)

## What works today

The default build uses Android System WebView to render pages. Chromium’s tabs, address bar and browser services interact with WebView through a shared page interface. When you tap Back, for example, the tab uses this interface to ask WebView to return to the previous page. The browser then updates the address bar and checks whether you can go forward.

We use Chromium’s original behavior as the reference when closing gaps in the WebView integration. Some capabilities depend on the WebView version installed on your device and the APIs it exposes.

| Task | Current capabilities | Source |
| --- | --- | --- |
| Work across tabs | Open and switch tabs, navigate back and forward, restore a browsing session | [Tab management](overlay/chrome/android/java/src/org/chromium/chrome/browser/tabmodel) · [Session storage](overlay/chrome/android/java/src/org/chromium/chrome/browser/app/tabmodel/BrowserTabSessionStorage.java) |
| Browse and read | Address bar navigation, long-press link menus, find in page and translation | [Page interface](overlay/chrome/browser/engine/android/java/src/org/chromium/chrome/browser/engine/PageSession.java) · [Translation](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) |
| Interact with sites | Site permissions, file selection, uploads and downloads | [WebView integration](overlay/chrome/browser/engine/android/webview/java/src/org/chromium/chrome/browser/engine/webview) · [Downloads](overlay/chrome/browser/download/android) |

The default build targets **ARM64 devices running Android 10 or later**. GitHub Releases currently hosts only the optional engine packages. Published plugins check Vium’s signing certificate. If you sign the browser with your own key, [build and sign matching plugins](tools/engines/README.md#构建和签名).

## Switch browser engines

The default APK uses Android System WebView. Optional renderers are separate packages. In builds with the engine store, open **Settings → Browser engine**.

1. Open **Engine store**. Search for a name or a technology such as Gecko or Blink. Tap the entry to see its download size and project links.
2. Select **Download** and confirm installation in Android. If prompted, allow Vium to install apps and return. Alternatively, choose **Import an engine** and select an intact [signed ZIP](https://github.com/shiaho777/Vium/releases/tag/engines-v1).
3. Tap the installed engine, choose **Set as default**, and open a new regular tab. Select **Android System WebView** to switch back.

**Download source** offers direct GitHub access, an accelerated mirror, and custom HTTPS directories. Automatic mode remembers a working route and retries another on failure. Partial downloads can resume on servers supporting byte ranges. The same signature checks apply to every source. The importer accepts Vium plugin archives only.

The new plugins support both 4 KB and 16 KB memory pages on ARM64. **GeckoView 162**, **Chromium 158** and experimental **Servo 0.9.0** require Android 11 or later. Experimental **WPE WebKit 2.55.2.4** requires Android 12 or later.

Existing tabs keep their engine. New and restored regular tabs follow site rules and the default engine setting. Incognito tabs and separate profiles use the system WebView when the selected plugin lacks the required isolation.

Each engine keeps its own cookies and site data. In **Settings → Browser engine**, choose **Manage site data and cache** under Android System WebView or open an installed plugin and select that option. Available actions depend on the engine version. Uninstalling a plugin removes its data.

In Servo 18, tap the cover on a [mobile Bilibili video page](https://m.bilibili.com/video/BV18h411r7Z7) to play inline when the site supplies a playable source. Desktop mode is optional. Servo supports progressive playback, byte-range seeking, HLS and MSE. Temporary ClearKey and Widevine sessions depend on the system WebView, the device and site authorization.

Update the browser APK and wait for the page to finish loading before saving. Offline copies can include content loaded after sign-in, same-origin frames and images, stylesheets and fonts that the site lets the page read. A saved page may contain private information. Check it before sharing. If the speech service stalls, Read Aloud attempts to reconnect and preserves the paragraphs already synthesized.

The updated browser can fill saved logins, addresses and payment methods in plugin tabs. When a site first requests the camera, microphone or location, grant access to the site and then to the engine plugin when Android prompts you. Complex forms, video calls and some page tools still vary by engine. See the [test results](tools/engines/VALIDATION.md) for details.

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
