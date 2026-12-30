package org.chromium.chrome.browser.engine;

import org.chromium.build.annotations.NullMarked;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Consumer;

@NullMarked
public final class PagePermissionRequest {
    public enum Kind {
        LOCATION,
        CAMERA,
        MICROPHONE,
        MIDI_SYSEX,
        PROTECTED_MEDIA_IDENTIFIER,
        SOUND
    }

    public enum Decision {
        ALLOW,
        ALLOW_ONCE,
        BLOCK,
        DISMISS
    }

    private final String mOrigin;
    private final String mTopLevelOrigin;
    private final Set<Kind> mKinds;
    private final boolean mSystemPermissionUpdate;
    private final boolean mEngineRequestsAndroidPermissions;
    private final Consumer<Decision> mRespond;

    public PagePermissionRequest(
            String origin,
            String topLevelOrigin,
            Set<Kind> kinds,
            boolean systemPermissionUpdate,
            boolean engineRequestsAndroidPermissions,
            Consumer<Decision> respond) {
        mOrigin = origin;
        mTopLevelOrigin = topLevelOrigin;
        mKinds = Collections.unmodifiableSet(EnumSet.copyOf(kinds));
        mSystemPermissionUpdate = systemPermissionUpdate;
        mEngineRequestsAndroidPermissions = engineRequestsAndroidPermissions;
        mRespond = respond;
    }

    public String getOrigin() {
        return mOrigin;
    }

    public String getTopLevelOrigin() {
        return mTopLevelOrigin;
    }

    public Set<Kind> getKinds() {
        return mKinds;
    }

    public boolean isSystemPermissionUpdate() {
        return mSystemPermissionUpdate;
    }

    public boolean engineRequestsAndroidPermissions() {
        return mEngineRequestsAndroidPermissions;
    }

    public void respond(Decision decision) {
        mRespond.accept(decision);
    }
}
