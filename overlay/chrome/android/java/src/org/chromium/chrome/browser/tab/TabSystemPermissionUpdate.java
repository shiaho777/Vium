package org.chromium.chrome.browser.tab;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import org.chromium.base.Callback;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;
import org.chromium.components.messages.DismissReason;
import org.chromium.components.messages.MessageBannerProperties;
import org.chromium.components.messages.MessageDispatcher;
import org.chromium.components.messages.MessageDispatcherProvider;
import org.chromium.components.messages.MessageIdentifier;
import org.chromium.components.messages.PrimaryActionClickBehavior;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.ui.modelutil.PropertyModel;

import java.util.List;
import java.util.Set;

@NullMarked
final class TabSystemPermissionUpdate {
    private record Banner(int title, int description, int icon) {}

    private final WindowAndroid mWindow;
    private final Context mContext;
    private final Set<Kind> mKinds;
    private final @Nullable MessageDispatcher mDispatcher;
    private @Nullable Callback<Boolean> mResult;
    private @Nullable PropertyModel mBanner;
    private WindowAndroid.@Nullable IntentCallback mIntentCallback;

    TabSystemPermissionUpdate(
            WindowAndroid window, Context context, Set<Kind> kinds, Callback<Boolean> result) {
        mWindow = window;
        mContext = context;
        mKinds = kinds;
        mDispatcher = MessageDispatcherProvider.from(window);
        mResult = result;
    }

    void show() {
        var needed = TabPermissionPrompt.missingAndroidPermissions(mWindow, mKinds);
        if (needed.isEmpty()) {
            finish(true);
            return;
        }
        if (mDispatcher == null) {
            requestPermissions();
            return;
        }
        var resources = bannerFor(needed);
        var message =
                new PropertyModel.Builder(MessageBannerProperties.ALL_KEYS)
                        .with(
                                MessageBannerProperties.MESSAGE_IDENTIFIER,
                                MessageIdentifier.PERMISSION_UPDATE)
                        .with(MessageBannerProperties.TITLE, mContext.getString(resources.title()))
                        .with(
                                MessageBannerProperties.DESCRIPTION,
                                mContext.getString(
                                        resources.description(),
                                        mContext.getString(R.string.app_name)))
                        .with(MessageBannerProperties.ICON_RESOURCE_ID, resources.icon())
                        .with(
                                MessageBannerProperties.PRIMARY_BUTTON_TEXT,
                                mContext.getString(R.string.message_update_permissions_button_text))
                        .with(
                                MessageBannerProperties.ON_PRIMARY_ACTION,
                                () -> {
                                    mBanner = null;
                                    requestPermissions();
                                    return PrimaryActionClickBehavior.DISMISS_IMMEDIATELY;
                                })
                        .with(
                                MessageBannerProperties.ON_DISMISSED,
                                reason -> {
                                    mBanner = null;
                                    if (reason != DismissReason.PRIMARY_ACTION) finish(false);
                                })
                        .build();
        mBanner = message;
        mDispatcher.enqueueWindowScopedMessage(message, false);
    }

    void cancel() {
        mResult = null;
        var callback = mIntentCallback;
        mIntentCallback = null;
        if (callback != null) mWindow.removeIntentCallback(callback);
        var banner = mBanner;
        mBanner = null;
        if (banner != null && mDispatcher != null) {
            mDispatcher.dismissMessage(banner, DismissReason.DISMISSED_BY_FEATURE);
        }
    }

    private void requestPermissions() {
        if (mResult == null) return;
        var needed = TabPermissionPrompt.missingAndroidPermissions(mWindow, mKinds);
        if (needed.isEmpty()) {
            finish(true);
            return;
        }
        boolean canRequest = true;
        for (String permission : needed) {
            canRequest &= mWindow.canRequestPermission(permission);
        }
        if (canRequest) {
            mWindow.requestPermissions(
                    needed.toArray(new String[0]), (permissions, results) -> checkPermissions());
            return;
        }
        var intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", mContext.getPackageName(), null));
        mIntentCallback = (resultCode, data) -> checkPermissions();
        if (!mWindow.showIntent(intent, mIntentCallback, null)) finish(false);
    }

    private void checkPermissions() {
        finish(TabPermissionPrompt.missingAndroidPermissions(mWindow, mKinds).isEmpty());
    }

    private void finish(boolean restored) {
        var result = mResult;
        if (result == null) return;
        cancel();
        result.onResult(restored);
    }

    private static Banner bannerFor(List<String> needed) {
        if (needed.contains(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return new Banner(
                    R.string.message_missing_location_permission_title,
                    R.string.message_missing_location_permission_text,
                    R.drawable.ic_location_on_fill_24dp);
        }
        if (needed.contains(Manifest.permission.CAMERA)) {
            if (needed.contains(Manifest.permission.RECORD_AUDIO)) {
                return new Banner(
                        R.string.message_missing_microphone_camera_permission_title,
                        R.string.message_missing_microphone_camera_permissions_text,
                        R.drawable.ic_videocam_fill_24dp);
            }
            return new Banner(
                    R.string.message_missing_camera_permission_title,
                    R.string.message_missing_camera_permission_text,
                    R.drawable.ic_photo_camera_black);
        }
        return new Banner(
                R.string.message_missing_microphone_permission_title,
                R.string.message_missing_microphone_permission_text,
                R.drawable.gm_filled_mic_24);
    }
}
