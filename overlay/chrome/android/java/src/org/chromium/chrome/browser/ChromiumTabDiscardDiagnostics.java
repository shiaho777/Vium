package org.chromium.chrome.browser;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(TabDiscardState.NativeDiagnostics.class)
public final class ChromiumTabDiscardDiagnostics implements TabDiscardState.NativeDiagnostics {
    @Override
    public String dump() {
        return TabDiscardStateJni.get().getTabDiscardsDump();
    }
}
