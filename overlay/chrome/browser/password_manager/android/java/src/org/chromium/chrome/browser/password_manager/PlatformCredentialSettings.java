package org.chromium.chrome.browser.password_manager;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.autofill.AutofillService;
import android.view.autofill.AutofillManager;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import org.chromium.base.ContextUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@NullMarked
public final class PlatformCredentialSettings {
    private static final String CREDENTIAL_PROVIDER_SETTINGS =
            "android.settings.CREDENTIAL_PROVIDER";
    private static final String ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android";

    private PlatformCredentialSettings() {}

    public static boolean canOpen(Context context) {
        return !getIntents(context).isEmpty();
    }

    public static boolean open(Context context) {
        for (Intent intent : getIntents(context)) {
            if (ContextUtils.activityFromContext(context) == null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            try {
                context.startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        return false;
    }

    private static List<Intent> getIntents(Context context) {
        var intents = new ArrayList<Intent>();
        var manager = context.getSystemService(AutofillManager.class);
        boolean canEnableAutofill = false;
        if (manager != null) {
            try {
                if (manager.isAutofillSupported()) {
                    if (manager.hasEnabledAutofillServices()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            Intent settings = getAutofillProviderSettings(
                                    context, manager.getAutofillServiceComponentName());
                            if (settings != null) intents.add(settings);
                        }
                    } else {
                        canEnableAutofill = true;
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        addSystemSettings(context, intents, new Intent(CREDENTIAL_PROVIDER_SETTINGS));
        if (canEnableAutofill) {
            var intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
            intent.setData(Uri.fromParts("package", context.getPackageName(), null));
            addSystemSettings(context, intents, intent);
        }
        return intents;
    }

    private static void addSystemSettings(Context context, List<Intent> intents, Intent intent) {
        var handler = context.getPackageManager().resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
        if (handler == null || !handler.activityInfo.exported || !handler.activityInfo.enabled) {
            return;
        }
        intent.setClassName(handler.activityInfo.packageName, handler.activityInfo.name);
        intents.add(intent);
    }

    private static @Nullable Intent getAutofillProviderSettings(
            Context context, @Nullable ComponentName component) {
        if (component == null) return null;
        var packages = context.getPackageManager();
        try {
            ServiceInfo service = packages.getServiceInfo(component, PackageManager.GET_META_DATA);
            try (var metadata = service.loadXmlMetaData(packages, AutofillService.SERVICE_META_DATA)) {
                if (metadata == null) return null;
                int event;
                do {
                    event = metadata.next();
                } while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT);
                if (event != XmlPullParser.START_TAG || !"autofill-service".equals(metadata.getName())) {
                    return null;
                }
                String name = metadata.getAttributeValue(ANDROID_NAMESPACE, "settingsActivity");
                int resource = metadata.getAttributeResourceValue(
                        ANDROID_NAMESPACE, "settingsActivity", 0);
                if (resource != 0) {
                    name = packages.getResourcesForApplication(service.applicationInfo)
                            .getString(resource);
                }
                if (name == null || name.isEmpty()) return null;
                String packageName = component.getPackageName();
                if (name.startsWith(".")) name = packageName + name;
                if (!name.contains(".")) name = packageName + "." + name;
                var intent = new Intent().setClassName(packageName, name);
                var handler = packages.resolveActivity(intent, 0);
                if (handler == null || !handler.activityInfo.exported || !handler.activityInfo.enabled
                        || !packageName.equals(handler.activityInfo.packageName)) {
                    return null;
                }
                return intent;
            }
        } catch (PackageManager.NameNotFoundException | IOException | XmlPullParserException
                | RuntimeException ignored) {
            return null;
        }
    }
}
