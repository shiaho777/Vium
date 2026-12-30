# Chromium via Cefrium

This independent Vium plugin includes the unmodified Cefrium Android 0.24.0 SDK core and standard arm64 runtime, distributed under the GNU LGPL version 3 or later. See COPYING and COPYING.LESSER.

Cefrium (https://cefrium.com) is provided under LGPL-3.0-or-later. CEF and Chromium are provided under BSD-3-Clause. See NOTICE.txt for the third-party notices distributed with this SDK.

* [Cefrium source and build scripts](https://codeberg.org/cefrium/cef-android/src/tag/v0.24.0)
* [SDK core](https://maven.cefrium.com/com/cefrium/cefrium-sdk-core/0.24.0/)
* [Standard runtime](https://maven.cefrium.com/com/cefrium/cefrium-native-codecs-arm64-v8a/0.24.0/)
* [Chromium](https://chromium.googlesource.com/chromium/src/)

The plugin source is included under source/. To relink against a modified SDK, publish it locally and use the local dependency in build.gradle when assembling the chromium variant. Rebuild the browser and plugin with matching certificate pins for your own signing keys.
