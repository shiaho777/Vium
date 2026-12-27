package org.chromium.chrome.browser.local;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;

import org.chromium.base.ContextUtils;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.background_task_scheduler.ChromeNativeBackgroundTaskDelegate;
import org.chromium.chrome.browser.profiles.ProfileManager;

public final class SyncService extends JobService {
    private static final int ID = 0x564955;
    private JobParameters mRunning;
    private SyncJob mJob;

    static void reconcile(SyncState state) {
        var context = ContextUtils.getApplicationContext();
        var scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        try {
            JobInfo pending = scheduler.getPendingJob(ID);
            if (!state.background()) {
                if (pending != null) scheduler.cancel(ID);
                return;
            }
            if (pending != null && (pending.getRequiredNetwork() != null) == state.drive()) return;
            JobInfo.Builder builder = new JobInfo.Builder(ID, new ComponentName(context, SyncService.class))
                    .setPersisted(true).setPeriodic(SyncJob.INTERVAL);
            if (state.drive()) builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            if (scheduler.schedule(builder.build()) != JobScheduler.RESULT_SUCCESS) {
                state.status(R.string.vium_auto_error);
            }
        } catch (RuntimeException e) {
            if (state.enabled()) state.status(R.string.vium_auto_error);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (params.getJobId() != ID) return false;
        mRunning = params;
        new ChromeNativeBackgroundTaskDelegate().initializeNativeAsync(false, () -> {
            if (mRunning != params) return;
            var profile = ProfileManager.getLastUsedRegularProfile();
            var state = new SyncState(profile);
            if (!state.background() || System.currentTimeMillis() - state.last() < 60000) {
                complete(params);
                return;
            }
            mJob = SyncJob.background(profile, () -> complete(params));
        }, () -> complete(params));
        return true;
    }

    private void complete(JobParameters params) {
        if (mRunning != params) return;
        mRunning = null;
        mJob = null;
        jobFinished(params, false);
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        mRunning = null;
        if (mJob != null) mJob.stop();
        mJob = null;
        return true;
    }
}
