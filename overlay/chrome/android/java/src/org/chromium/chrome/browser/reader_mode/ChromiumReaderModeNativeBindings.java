package org.chromium.chrome.browser.reader_mode;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ReaderModeTabUtils.NativeBindings.class)
public final class ChromiumReaderModeNativeBindings implements ReaderModeTabUtils.NativeBindings {
    @Override
    public ReaderModeTabUtils.Natives get() {
        return ReaderModeTabUtilsJni.get();
    }
}
