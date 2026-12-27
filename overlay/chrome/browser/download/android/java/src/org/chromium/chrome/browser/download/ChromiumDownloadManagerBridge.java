package org.chromium.chrome.browser.download;

import org.jni_zero.CalledByNative;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.Log;
import org.chromium.base.task.AsyncTask;
import org.chromium.build.annotations.NullMarked;

import java.util.concurrent.RejectedExecutionException;

@NullMarked
final class ChromiumDownloadManagerBridge {
    private static final String TAG = "DownloadDelegate";

    @CalledByNative
    private static void removeCompletedDownload(
            @JniType("std::string") String downloadGuid, boolean externallyRemoved) {
        DownloadManagerBridge.removeCompletedDownload(downloadGuid, externallyRemoved);
    }

    @CalledByNative
    private static void addCompletedDownload(long callbackId) {
        AsyncTask<Long> task =
                new AsyncTask<>() {
                    @Override
                    protected Long doInBackground() {
                        return DownloadConstants.INVALID_DOWNLOAD_ID;
                    }

                    @Override
                    protected void onPostExecute(Long downloadId) {
                        ChromiumDownloadManagerBridgeJni.get()
                                .onAddCompletedDownloadDone(callbackId, downloadId);
                    }
                };
        try {
            task.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
        } catch (RejectedExecutionException e) {
            Log.e(TAG, "Thread limit reached, reschedule notification update later.");
            ChromiumDownloadManagerBridgeJni.get()
                    .onAddCompletedDownloadDone(callbackId, DownloadConstants.INVALID_DOWNLOAD_ID);
        }
    }

    @NativeMethods
    interface Natives {
        void onAddCompletedDownloadDone(long callbackId, long downloadId);
    }
}
