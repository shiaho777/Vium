package org.chromium.chrome.browser.policy;

import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.ResettersForTesting;
import org.chromium.base.ThreadUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.components.policy.PolicyService;

@JNINamespace("vium")
@NullMarked
public final class PolicyServiceFactory {
    public record IncognitoRestrictions(
            boolean disabled, boolean forced, boolean managed, boolean hasUrlRules) {}

    private static @Nullable PolicyService sPolicyServiceForTest;

    private PolicyServiceFactory() {}

    public static PolicyService getGlobalPolicyService() {
        if (sPolicyServiceForTest != null) return sPolicyServiceForTest;
        ThreadUtils.checkUiThread();
        return PolicyServiceFactoryJni.get().getApplicationPolicyService();
    }

    public static PolicyService getProfilePolicyService(Profile profile) {
        return getGlobalPolicyService();
    }

    public static boolean isBrowserManaged() {
        ThreadUtils.checkUiThread();
        return PolicyServiceFactoryJni.get().isBrowserManaged();
    }

    public static String getBrowserManagementTitle() {
        ThreadUtils.checkUiThread();
        return PolicyServiceFactoryJni.get().getBrowserManagementTitle();
    }

    public static IncognitoRestrictions getIncognitoRestrictions() {
        ThreadUtils.checkUiThread();
        int restrictions = PolicyServiceFactoryJni.get().getIncognitoRestrictions();
        return new IncognitoRestrictions(
                (restrictions & (1 << 0)) != 0,
                (restrictions & (1 << 1)) != 0,
                (restrictions & (1 << 2)) != 0,
                (restrictions & (1 << 3)) != 0);
    }

    public static int getNetworkPredictionPolicy(boolean recommended) {
        ThreadUtils.checkUiThread();
        return PolicyServiceFactoryJni.get().getNetworkPredictionPolicy(recommended);
    }

    public static void setPolicyServiceForTest(PolicyService policyService) {
        sPolicyServiceForTest = policyService;
        ResettersForTesting.register(() -> sPolicyServiceForTest = null);
    }

    @NativeMethods
    interface Natives {
        PolicyService getApplicationPolicyService();

        boolean isBrowserManaged();

        @JniType("std::u16string")
        String getBrowserManagementTitle();

        int getIncognitoRestrictions();

        int getNetworkPredictionPolicy(boolean recommended);
    }
}
