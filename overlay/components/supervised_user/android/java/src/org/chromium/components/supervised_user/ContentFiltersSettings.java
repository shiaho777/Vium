package org.chromium.components.supervised_user;

import android.database.ContentObserver;
import android.os.Handler;
import android.provider.Settings;

import org.chromium.base.ApplicationState;
import org.chromium.base.ApplicationStatus;
import org.chromium.base.ContextUtils;
import org.chromium.base.ThreadUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.SequencedTaskRunner;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;

import java.util.function.Consumer;

@NullMarked
public final class ContentFiltersSettings {
    private static final String BROWSER_FILTER =
            SupervisedUserConstants.BROWSER_CONTENT_FILTERS_SETTING_NAME;
    private static final String SEARCH_FILTER =
            SupervisedUserConstants.SEARCH_CONTENT_FILTERS_SETTING_NAME;
    private static final SequencedTaskRunner sBackgroundTaskRunner =
            PostTask.createSequencedTaskRunner(TaskTraits.USER_VISIBLE_MAY_BLOCK);

    private ContentFiltersSettings() {}

    public static void warmUp() {
        sBackgroundTaskRunner.execute(
                () -> {
                    isEnabled(BROWSER_FILTER);
                    isEnabled(SEARCH_FILTER);
                });
    }

    public static boolean isDeviceSupervised() {
        return isEnabled(BROWSER_FILTER) || isEnabled(SEARCH_FILTER);
    }

    public static void observeDeviceFilters(Runnable onChange) {
        new Observer(BROWSER_FILTER, enabled -> onChange.run());
        new Observer(SEARCH_FILTER, enabled -> onChange.run());
    }

    private static boolean isEnabled(String settingName) {
        return Settings.Secure.getInt(
                        ContextUtils.getApplicationContext().getContentResolver(), settingName, 0)
                > 0;
    }

    static final class Observer {
        private final String mSettingName;
        private final Consumer<Boolean> mOnChange;
        private final ContentObserver mObserver;
        private final ApplicationStatus.ApplicationStateListener mStateListener;
        private @Nullable Boolean mEnabled;
        private boolean mDestroyed;

        Observer(String settingName, Consumer<Boolean> onChange) {
            mSettingName = settingName;
            mOnChange = onChange;
            var context = ContextUtils.getApplicationContext();
            mObserver =
                    new ContentObserver(new Handler(context.getMainLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            update();
                        }
                    };
            mStateListener =
                    newState -> {
                        if (newState == ApplicationState.HAS_RUNNING_ACTIVITIES) update();
                    };
            sBackgroundTaskRunner.execute(
                    () -> {
                        context.getContentResolver()
                                .registerContentObserver(
                                        Settings.Secure.getUriFor(settingName), false, mObserver);
                        ThreadUtils.postOnUiThread(this::update);
                    });
            ApplicationStatus.registerApplicationStateListener(mStateListener);
            update();
        }

        private void update() {
            if (mDestroyed) return;
            boolean enabled = isEnabled(mSettingName);
            if (mEnabled != null && mEnabled == enabled) return;
            mEnabled = enabled;
            mOnChange.accept(enabled);
        }

        void destroy() {
            mDestroyed = true;
            sBackgroundTaskRunner.execute(
                    () ->
                            ContextUtils.getApplicationContext()
                                    .getContentResolver()
                                    .unregisterContentObserver(mObserver));
            ApplicationStatus.unregisterApplicationStateListener(mStateListener);
        }
    }
}
