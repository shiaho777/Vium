package org.chromium.chrome.browser.ui.browser_window;

import org.jni_zero.JniPtr;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.browser.tabmodel.TabModelWindow;

@NullMarked
public interface ChromiumTabModelWindow extends TabModelWindow {
    JniPtr<NativeBrowserWindowInterface> getOrCreateNativePtr();

    long getOrCreateLegacyNativePtr();

    long getLegacyNativePtr();
}
