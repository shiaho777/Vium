package org.chromium.components.payments;

import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.VisibleForTesting;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NullMarked
public final class AndroidPaymentApps {
    public static final String ACTION_PAY = "org.chromium.intent.action.PAY";

    private static @Nullable PackageManagerDelegate sPackageManagerDelegateForTest;

    private AndroidPaymentApps() {}

    public static boolean hasAndroidPaymentApps() {
        PackageManagerDelegate packageManagerDelegate =
                sPackageManagerDelegateForTest == null
                        ? new PackageManagerDelegate()
                        : sPackageManagerDelegateForTest;
        Intent payIntent = new Intent(ACTION_PAY);
        return !packageManagerDelegate.getActivitiesThatCanRespondToIntent(payIntent).isEmpty();
    }

    public static Map<String, Pair<String, Drawable>> getAndroidPaymentAppsInfo() {
        Map<String, Pair<String, Drawable>> paymentAppsInfo = new HashMap<>();

        PackageManagerDelegate packageManagerDelegate = new PackageManagerDelegate();
        Intent payIntent = new Intent(ACTION_PAY);
        List<ResolveInfo> matches =
                packageManagerDelegate.getActivitiesThatCanRespondToIntent(payIntent);
        if (matches.isEmpty()) return paymentAppsInfo;

        for (ResolveInfo match : matches) {
            CharSequence label = packageManagerDelegate.getAppLabel(match);
            if (TextUtils.isEmpty(label)) continue;
            Pair<String, Drawable> appInfo =
                    new Pair<>(label.toString(), packageManagerDelegate.getAppIcon(match));
            paymentAppsInfo.put(match.activityInfo.packageName, appInfo);
        }

        return paymentAppsInfo;
    }

    @VisibleForTesting
    public static void setPackageManagerDelegateForTest(PackageManagerDelegate delegate) {
        sPackageManagerDelegateForTest = delegate;
    }
}
