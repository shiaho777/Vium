package org.chromium.chrome.browser.background_task_scheduler;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.background_sync.BackgroundSyncBackgroundTask;
import org.chromium.chrome.browser.background_sync.PeriodicBackgroundSyncChromeWakeUpTask;
import org.chromium.chrome.browser.background_task_scheduler.ChromeBackgroundTaskFactory.NativeBrowserTasks;
import org.chromium.components.background_task_scheduler.BackgroundTask;
import org.chromium.components.background_task_scheduler.TaskIds;

@NullMarked
@ServiceImpl(NativeBrowserTasks.class)
public final class ChromiumNativeBrowserTasks implements NativeBrowserTasks {
    @Override
    public BackgroundTask create(int taskId) {
        return switch (taskId) {
            case TaskIds.BACKGROUND_SYNC_ONE_SHOT_JOB_ID -> new BackgroundSyncBackgroundTask();
            case TaskIds.PERIODIC_BACKGROUND_SYNC_CHROME_WAKEUP_TASK_JOB_ID ->
                    new PeriodicBackgroundSyncChromeWakeUpTask();
            default -> new ProxyNativeTask();
        };
    }
}
