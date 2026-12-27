package org.chromium.components.content_settings;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;

@NullMarked
@ServiceImpl(ContentSettingsObserver.NativeBindings.class)
public final class ChromiumContentSettingsObserver implements ContentSettingsObserver.NativeBindings {
    @Override
    public ContentSettingsObserver.Natives get() {
        return ContentSettingsObserverJni.get();
    }
}
