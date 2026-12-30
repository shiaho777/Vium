# Servo

Vium builds an Android embedding of [Servo 0.9.0](https://github.com/servo/servo/tree/v0.9.0) with Rust and the Android NDK. Servo is available under the Mozilla Public License 2.0. Its dependencies retain their respective licenses.

The ZIP contains the embedding and the changes to the upstream networking, DOM, WebIDL and media code in source/src/servo/rust/. Cargo.lock identifies the upstream crate releases and checksums. Run android.py with an output directory to apply the changes to private copies of those crates and build the shared libraries. The script uses the Android archive from [SpiderMonkey for Servo](https://github.com/servo/mozjs/releases/tag/mozjs-sys-v153.8.0-0). The checksums are pinned in android.py.

* [Servo source with vendored dependencies](https://github.com/servo/servo/releases/download/v0.9.0/servo-v0.9.0-src-vendored.tar.gz)
* [Servo media sources](https://github.com/servo/servo/tree/v0.9.0/components/media)

The Android playback adapter uses [AndroidX Media3 1.7.1](https://github.com/androidx/media/tree/1.7.1), including the ExoPlayer, DASH and HLS modules. Media3 is distributed under the Apache License 2.0. The license text is included in LICENSE-APACHE.
