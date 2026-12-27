package org.chromium.chrome.browser.about_settings;

import android.os.Build;

import org.chromium.base.ApkInfo;
import org.chromium.base.DeviceInfo;
import org.chromium.base.version_info.VersionInfo;
import org.chromium.build.annotations.NullMarked;

import java.util.regex.Pattern;

@NullMarked
public class AboutSettingsBridge {
    private static final Pattern VERSION_PREFIX = Pattern.compile("^\\s*[+-]?[0-9]");

    public static String getApplicationVersion() {
        return ApkInfo.getHostPackageLabel() + " " + VersionInfo.getProductVersion();
    }

    public static String getOSVersion() {
        String release = Build.VERSION.RELEASE;
        if (!VERSION_PREFIX.matcher(release).find()) release = "9999.0.0";
        StringBuilder description = new StringBuilder("Android ").append(release);
        boolean includesModel =
                "REL".equals(Build.VERSION.CODENAME)
                        && !DeviceInfo.isDesktop()
                        && !Build.MODEL.isEmpty()
                        && !"unknown".equals(Build.MODEL);
        if (includesModel) description.append("; ").append(Build.MODEL);
        if (!Build.ID.isEmpty() && !"unknown".equals(Build.ID)) {
            if (!includesModel) description.append(';');
            description.append(" Build/").append(Build.ID);
        }
        return description.toString();
    }
}
