package org.chromium.ui.base;

import org.chromium.base.ServiceLoaderUtil;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
public interface InputNativeBindings {
    @Nullable InputNativeBindings INSTANCE =
            ServiceLoaderUtil.maybeCreate(InputNativeBindings.class);

    EventForwarder.Natives getEventForwarder();

    SelectFileDialog.Natives getSelectFileDialog();

    boolean isBufferedInputDispatchEnabled();

    boolean isTransferInputToVizSupported();

    static boolean supportsInputTransferToViz() {
        var bindings = INSTANCE;
        return bindings != null && bindings.isTransferInputToVizSupported();
    }

    static InputNativeBindings require() {
        var bindings = INSTANCE;
        if (bindings == null) throw new IllegalStateException("Missing Chromium input bindings");
        return bindings;
    }
}
