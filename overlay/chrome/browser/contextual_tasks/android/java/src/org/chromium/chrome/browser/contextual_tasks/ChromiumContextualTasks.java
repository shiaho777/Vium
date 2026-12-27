package org.chromium.chrome.browser.contextual_tasks;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContextualTasksUtils.NativeBindings.class)
public final class ChromiumContextualTasks implements ContextualTasksUtils.NativeBindings {
    @Override
    public ContextualTasksUtils.Natives get() {
        return ContextualTasksUtilsJni.get();
    }
}
