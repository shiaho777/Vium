# WPE WebKit

This plugin builds a modified [WPE Android](https://github.com/Igalia/wpe-android/tree/42de8086c8535c89711dd0b8fd8dab725ffc03f5) with [WPE WebKit Android 2.55.2.4](https://wpewebkit.org/android/bootstrap/2.55.2.4/). The LGPL 2.1 text is in COPYING.LESSER. The individual components retain their respective licenses.

The ZIP includes the adapter, native camera provider, Android trust integration and form changes in source/src/webkit/. Run bootstrap.py to obtain the pinned WPE Android sources and runtime, verify the runtime archives and apply the changes. The build uses the wpeview/src/main tree from that checkout. To relink, set VIUM_WPE_SRC to your modified WPE Android checkout with rebuilt libraries, then run Gradle with -Pengine=webkit assembleRelease. Personal builds require signing the browser and plugin with matching certificate pins.
