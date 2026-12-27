package org.chromium.ui.base;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.components.input.InputFeatureMap;
import org.chromium.components.input.InputUtils;

@NullMarked
@ServiceImpl(InputNativeBindings.class)
public final class ChromiumInputNativeBindings implements InputNativeBindings {
    @Override
    public EventForwarder.Natives getEventForwarder() {
        return EventForwarderJni.get();
    }

    @Override
    public SelectFileDialog.Natives getSelectFileDialog() {
        return SelectFileDialogJni.get();
    }

    @Override
    public boolean isBufferedInputDispatchEnabled() {
        return InputFeatureMap.isEnabled(InputFeatureMap.USE_ANDROID_BUFFERED_INPUT_DISPATCH);
    }

    @Override
    public boolean isTransferInputToVizSupported() {
        return InputUtils.isTransferInputToVizSupported();
    }
}
