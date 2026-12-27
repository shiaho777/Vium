package org.chromium.chrome.browser.feedback;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;

import org.chromium.base.LocaleUtils;
import org.chromium.build.annotations.NullMarked;
import org.chromium.components.browser_ui.util.ConversionUtils;

import java.util.HashMap;
import java.util.Map;

@NullMarked
final class AndroidSystemFeedbackSource extends AsyncFeedbackSourceAdapter<Map<String, String>> {
    @Override
    protected Map<String, String> doInBackground(Context context) {
        Map<String, String> feedback = new HashMap<>();
        String architecture = System.getProperty("os.arch");
        if (architecture != null && !architecture.isEmpty()) {
            feedback.put("CPU Architecture", architecture);
        }
        feedback.put("UI Locale", LocaleUtils.getDefaultLocaleString());
        feedback.put("Process IDs (browser)", Integer.toString(Process.myPid()));

        ActivityManager activityManager = context.getSystemService(ActivityManager.class);
        if (activityManager != null) {
            var memory = new ActivityManager.MemoryInfo();
            activityManager.getMemoryInfo(memory);
            putMegabytes(feedback, "Available Memory (MB)", memory.availMem);
            putMegabytes(feedback, "Total Memory (MB)", memory.totalMem);
        }
        var directory = Environment.getDataDirectory();
        if (directory.exists()) {
            var storage = new StatFs(directory.getPath());
            putMegabytes(feedback, "Available Storage (MB)", storage.getAvailableBytes());
            putMegabytes(feedback, "Total Storage (MB)", storage.getTotalBytes());
        }
        return feedback;
    }

    @Override
    public Map<String, String> getFeedback() {
        Map<String, String> result = getResult();
        return result == null ? Map.of() : result;
    }

    private static void putMegabytes(Map<String, String> feedback, String key, long bytes) {
        feedback.put(key, Long.toString(ConversionUtils.bytesToMegabytes(bytes)));
    }
}
