package org.chromium.chrome.browser.profiles;

import org.jni_zero.CalledByNative;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

@NullMarked
final class NativeProfile extends Profile {
    @CalledByNative
    NativeProfile(
            long nativeProfile,
            @Nullable OtrProfileId otrProfileId,
            boolean isIncognitoBranded,
            @JniType("std::string") String baseName) {
        super(nativeProfile, otrProfileId, isIncognitoBranded, baseName);
    }

    @Override
    public Profile getOriginalProfile() {
        return NativeProfileJni.get().getOriginalProfile(getNativeBrowserContextPointer());
    }

    @Override
    public long getCreationTime() {
        return NativeProfileJni.get().getCreationTime(getNativeBrowserContextPointer());
    }

    @Override
    public boolean isInitialProfile() {
        return NativeProfileJni.get().isInitialProfile(getNativeBrowserContextPointer());
    }

    @Override
    public @Nullable Profile getOffTheRecordProfile(
            OtrProfileId profileId, boolean createIfNeeded) {
        assert profileId != null;
        return NativeProfileJni.get()
                .getOffTheRecordProfile(
                        getNativeBrowserContextPointer(), profileId, createIfNeeded);
    }

    @Override
    public @Nullable Profile getPrimaryOtrProfile(boolean createIfNeeded) {
        return NativeProfileJni.get()
                .getPrimaryOtrProfile(getNativeBrowserContextPointer(), createIfNeeded);
    }

    @Override
    public boolean hasOffTheRecordProfile(OtrProfileId profileId) {
        assert profileId != null;
        return NativeProfileJni.get()
                .hasOffTheRecordProfile(getNativeBrowserContextPointer(), profileId);
    }

    @Override
    public boolean hasPrimaryOtrProfile() {
        return NativeProfileJni.get().hasPrimaryOtrProfile(getNativeBrowserContextPointer());
    }

    @Override
    public ProfileKey getProfileKey() {
        return NativeProfileJni.get().getProfileKey(getNativeBrowserContextPointer());
    }

    @Deprecated
    @Override
    public boolean isChild() {
        return NativeProfileJni.get().isChild(getNativeBrowserContextPointer());
    }

    @Override
    public void wipe() {
        NativeProfileJni.get().wipe(getNativeBrowserContextPointer());
    }

    @NativeMethods
    interface Natives {
        Profile getOriginalProfile(long ptr);

        long getCreationTime(long ptr);

        boolean isInitialProfile(long ptr);

        @Nullable
        Profile getOffTheRecordProfile(long ptr, OtrProfileId otrProfileId, boolean createIfNeeded);

        @Nullable
        Profile getPrimaryOtrProfile(long ptr, boolean createIfNeeded);

        boolean hasOffTheRecordProfile(long ptr, OtrProfileId otrProfileId);

        boolean hasPrimaryOtrProfile(long ptr);

        boolean isChild(long ptr);

        void wipe(long ptr);

        ProfileKey getProfileKey(long ptr);
    }
}
