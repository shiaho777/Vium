package org.chromium.chrome.browser.device_reauth;

import android.app.Activity;

import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import org.chromium.base.Callback;
import org.chromium.base.ResettersForTesting;
import org.chromium.base.metrics.RecordHistogram;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.ui.modaldialog.ModalDialogManager;

import java.util.IdentityHashMap;

@NullMarked
public class ReauthenticatorBridge {
    private static final int AUTH_RESULT_CANCELED_BY_BROWSER = 8;
    private static final int AUTH_RESULT_FAILED_NO_ACTIVITY = 9;
    private static final int AUTH_RESULT_COUNT = 10;
    private static final IdentityHashMap<FragmentActivity, ReauthenticatorBridge> sActivePrompts =
            new IdentityHashMap<>();

    private static @Nullable ReauthenticatorBridge sReauthenticatorBridgeForTesting;

    private final @Nullable FragmentActivity mActivity;
    private final @Nullable String mResultHistogram;
    private final DeviceAuthenticatorController mController;
    private final DefaultLifecycleObserver mActivityObserver =
            new DefaultLifecycleObserver() {
                @Override
                public void onDestroy(LifecycleOwner owner) {
                    releasePrompt();
                    destroy();
                }
            };

    private @Nullable Callback<Boolean> mCallback;
    private boolean mDestroyed;

    private ReauthenticatorBridge(Activity activity, @DeviceAuthSource int source) {
        mActivity = activity instanceof FragmentActivity fragmentActivity ? fragmentActivity : null;
        mController = new DeviceAuthenticatorController(mActivity, this::complete);
        mResultHistogram =
                switch (source) {
                    case DeviceAuthSource.PASSWORD_MANAGER ->
                            "PasswordManager.BiometricAuthPwdFill.AuthResult";
                    case DeviceAuthSource.INCOGNITO -> "Android.IncognitoReauth.AuthResult";
                    default -> null;
                };
    }

    public @BiometricStatus int getBiometricAvailabilityStatus() {
        return mDestroyed
                ? BiometricStatus.UNAVAILABLE
                : DeviceAuthAvailabilityCheckerBridge.getBiometricAvailabilityStatus();
    }

    public void reauthenticate(Callback<Boolean> callback) {
        if (mDestroyed) {
            PostTask.postTask(TaskTraits.UI_DEFAULT, callback.bind(false));
            return;
        }
        if (mCallback != null) return;
        mCallback = callback;

        if (mActivity == null
                || mActivity.isFinishing()
                || mActivity.isDestroyed()
                || mActivity.getSupportFragmentManager().isStateSaved()) {
            postResult(DeviceAuthUIResult.FAILED_NO_ACTIVITY);
            return;
        }
        if (sActivePrompts.containsKey(mActivity)) {
            postResult(DeviceAuthUIResult.FAILED);
            return;
        }
        sActivePrompts.put(mActivity, this);
        mActivity.getLifecycle().addObserver(mActivityObserver);
        mController.authenticate();
    }

    public void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        var callback = mCallback;
        mCallback = null;
        if (mActivity != null && sActivePrompts.get(mActivity) == this) {
            mController.cancel();
        }
        if (callback != null) {
            recordResult(AUTH_RESULT_CANCELED_BY_BROWSER);
            callback.onResult(false);
        }
    }

    public static ReauthenticatorBridge create(
            Activity activity,
            Profile profile,
            @Nullable ModalDialogManager modalDialogManager,
            @DeviceAuthSource int source) {
        return create(activity, profile, source);
    }

    public static ReauthenticatorBridge create(
            Activity activity, Profile profile, @DeviceAuthSource int source) {
        var testBridge = sReauthenticatorBridgeForTesting;
        return testBridge != null ? testBridge : new ReauthenticatorBridge(activity, source);
    }

    public static void setInstanceForTesting(ReauthenticatorBridge instance) {
        var previous = sReauthenticatorBridgeForTesting;
        sReauthenticatorBridgeForTesting = instance;
        ResettersForTesting.register(() -> sReauthenticatorBridgeForTesting = previous);
    }

    private void postResult(@DeviceAuthUIResult int result) {
        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> complete(result));
    }

    private void complete(@DeviceAuthUIResult int result) {
        releasePrompt();
        var callback = mCallback;
        mCallback = null;
        if (callback == null) return;

        int sample =
                switch (result) {
                    case DeviceAuthUIResult.LOCKOUT -> DeviceAuthUIResult.FAILED;
                    case DeviceAuthUIResult.FAILED_NO_ACTIVITY -> AUTH_RESULT_FAILED_NO_ACTIVITY;
                    default -> result;
                };
        recordResult(sample);
        callback.onResult(
                result == DeviceAuthUIResult.SUCCESS_WITH_UNKNOWN_METHOD
                        || result == DeviceAuthUIResult.SUCCESS_WITH_BIOMETRICS
                        || result == DeviceAuthUIResult.SUCCESS_WITH_DEVICE_LOCK);
    }

    private void releasePrompt() {
        if (mActivity != null && sActivePrompts.get(mActivity) == this) {
            sActivePrompts.remove(mActivity);
            mActivity.getLifecycle().removeObserver(mActivityObserver);
        }
    }

    private void recordResult(int sample) {
        if (mResultHistogram != null) {
            RecordHistogram.recordEnumeratedHistogram(mResultHistogram, sample, AUTH_RESULT_COUNT);
        }
    }
}
