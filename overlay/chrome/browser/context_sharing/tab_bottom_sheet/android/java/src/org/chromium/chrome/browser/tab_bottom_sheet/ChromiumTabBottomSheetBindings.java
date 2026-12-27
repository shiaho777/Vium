package org.chromium.chrome.browser.tab_bottom_sheet;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(TabBottomSheetNativeInterface.NativeBindings.class)
public final class ChromiumTabBottomSheetBindings
        implements TabBottomSheetNativeInterface.NativeBindings {
    @Override
    public TabBottomSheetNativeInterface.Natives get() {
        return TabBottomSheetNativeInterfaceJni.get();
    }
}
