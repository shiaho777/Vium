package org.chromium.chrome.browser.tab;

import android.Manifest;
import android.content.Context;

import org.chromium.build.annotations.NullMarked;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.engine.PagePermissionRequest;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Decision;
import org.chromium.chrome.browser.engine.PagePermissionRequest.Kind;
import org.chromium.components.content_settings.ContentSetting;
import org.chromium.components.content_settings.ContentSettingsType;
import org.chromium.components.permissions.AndroidPermissionRequester;
import org.chromium.components.permissions.PermissionDialogController;
import org.chromium.components.permissions.PermissionDialogDelegate;
import org.chromium.ui.base.WindowAndroid;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BooleanSupplier;

@NullMarked
final class TabPermissionPrompt {
    private final IdentityHashMap<PagePermissionRequest, PermissionDialogDelegate> mDialogs =
            new IdentityHashMap<>();
    private final IdentityHashMap<PagePermissionRequest, TabSystemPermissionUpdate> mUpdates =
            new IdentityHashMap<>();

    void show(WindowAndroid window, Context context, PagePermissionRequest request) {
        if (request.isSystemPermissionUpdate()) {
            var update =
                    new TabSystemPermissionUpdate(
                            window,
                            context,
                            request.getKinds(),
                            restored -> {
                                if (mUpdates.remove(request) == null) return;
                                request.respond(restored ? Decision.ALLOW : Decision.DISMISS);
                            });
            mUpdates.put(request, update);
            update.show();
            return;
        }
        Set<Kind> kinds = request.getKinds();
        boolean location = kinds.contains(Kind.LOCATION);
        boolean camera = kinds.contains(Kind.CAMERA);
        boolean microphone = kinds.contains(Kind.MICROPHONE);
        boolean midi = kinds.contains(Kind.MIDI_SYSEX);
        boolean protectedMedia = kinds.contains(Kind.PROTECTED_MEDIA_IDENTIFIER);
        int messageId;
        int icon;
        int[] types;
        if (midi) {
            messageId = R.string.midi_sysex_infobar_text;
            icon = R.drawable.gm_filled_piano_24;
            types = new int[] {ContentSettingsType.MIDI_SYSEX};
        } else if (protectedMedia) {
            messageId = R.string.protected_media_identifier_per_origin_provisioning_infobar_text;
            icon = R.drawable.permission_protected_media;
            types = new int[] {ContentSettingsType.PROTECTED_MEDIA_IDENTIFIER};
        } else if (location) {
            messageId = R.string.geolocation_infobar_text;
            icon = R.drawable.ic_location_on_fill_24dp;
            types = new int[] {ContentSettingsType.GEOLOCATION};
        } else if (camera && microphone) {
            messageId = R.string.media_capture_audio_and_video_infobar_text;
            icon = R.drawable.ic_videocam_fill_24dp;
            types =
                    new int[] {
                        ContentSettingsType.MEDIASTREAM_CAMERA, ContentSettingsType.MEDIASTREAM_MIC
                    };
        } else if (camera) {
            messageId = R.string.media_capture_video_only_infobar_text;
            icon = R.drawable.ic_videocam_fill_24dp;
            types = new int[] {ContentSettingsType.MEDIASTREAM_CAMERA};
        } else {
            messageId = R.string.media_capture_audio_only_infobar_text;
            icon = R.drawable.ic_mic_white_24dp;
            types = new int[] {ContentSettingsType.MEDIASTREAM_MIC};
        }

        String origin = request.getOrigin();
        String message = context.getString(messageId, origin).replace("$1", origin);
        int start = message.indexOf(origin);
        int[] bold = start < 0 ? new int[0] : new int[] {start, start + origin.length()};
        boolean supportsOneTime = !midi && !protectedMedia;
        var dialog =
                PermissionDialogDelegate.createForJava(
                        window,
                        types,
                        icon,
                        message,
                        bold,
                        context.getString(supportsOneTime
                                ? R.string.permission_allow_every_visit : R.string.permission_allow),
                        context.getString(supportsOneTime
                                ? R.string.permission_dont_allow : R.string.permission_deny),
                        supportsOneTime ? context.getString(R.string.permission_allow_this_time) : "",
                        new PermissionDialogDelegate.JavaRequestHandler() {
                            @Override
                            public void onResult(int setting, boolean oneTime) {
                                if (mDialogs.remove(request) == null) return;
                                Decision decision =
                                        switch (setting) {
                                            case ContentSetting.ALLOW ->
                                                    oneTime ? Decision.ALLOW_ONCE : Decision.ALLOW;
                                            case ContentSetting.BLOCK -> Decision.BLOCK;
                                            default -> Decision.DISMISS;
                                        };
                                request.respond(decision);
                            }

                            @Override
                            public boolean requestAndroidPermissions(
                                    AndroidPermissionRequester.RequestDelegate delegate) {
                                if (request.engineRequestsAndroidPermissions()) return false;
                                return requestSystemPermissions(
                                        window,
                                        kinds,
                                        () -> mDialogs.containsKey(request),
                                        delegate);
                            }
                        });
        mDialogs.put(request, dialog);
        PermissionDialogController.getInstance().showJavaDialog(dialog);
    }

    void cancel(PagePermissionRequest request) {
        TabSystemPermissionUpdate update = mUpdates.remove(request);
        if (update != null) update.cancel();
        PermissionDialogDelegate dialog = mDialogs.remove(request);
        if (dialog != null) PermissionDialogController.getInstance().dismissJavaDialog(dialog);
    }

    static ArrayList<String> missingAndroidPermissions(WindowAndroid window, Set<Kind> kinds) {
        var needed = new ArrayList<String>();
        if (kinds.contains(Kind.CAMERA) && !window.hasPermission(Manifest.permission.CAMERA)) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (kinds.contains(Kind.MICROPHONE)
                && !window.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (kinds.contains(Kind.LOCATION)
                && !window.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                && !window.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        return needed;
    }

    private static boolean requestSystemPermissions(
            WindowAndroid window,
            Set<Kind> kinds,
            BooleanSupplier isActive,
            AndroidPermissionRequester.RequestDelegate delegate) {
        var needed = missingAndroidPermissions(window, kinds);
        if (needed.isEmpty()) return false;
        boolean canRequest = false;
        for (String permission : needed) {
            if (window.canRequestPermission(permission)) {
                canRequest = true;
                break;
            }
        }
        if (!canRequest) {
            delegate.onAndroidPermissionCanceled();
            return true;
        }
        window.requestPermissions(
                needed.toArray(new String[0]),
                (permissions, results) -> {
                    if (!isActive.getAsBoolean()) return;
                    boolean granted = missingAndroidPermissions(window, kinds).isEmpty();
                    if (granted) delegate.onAndroidPermissionAccepted();
                    else delegate.onAndroidPermissionCanceled();
                });
        return true;
    }
}
