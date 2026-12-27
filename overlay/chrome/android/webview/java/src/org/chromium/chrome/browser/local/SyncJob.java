package org.chromium.chrome.browser.local;

import android.accounts.Account;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.widget.CheckBox;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;

import org.chromium.base.ActivityState;
import org.chromium.base.ApplicationStatus;
import org.chromium.base.ContextUtils;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.profiles.Profile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class SyncJob {
    private static SyncJob sActive;
    private static int sSchedule;
    static final int INTERVAL = 15 * 60 * 1000;

    private final Activity mActivity;
    private final Profile mProfile;
    private final SyncState mState;
    private final boolean mManual;
    private final Runnable mRefresh;
    private final ContentResolver mResolver = ContextUtils.getApplicationContext().getContentResolver();
    private SyncEngine.Options mOptions;
    private Uri mUri;
    private DriveStore mDrive;
    private String mAccount = "";
    private String mExpected = "";
    private char[] mSecret;
    private byte[] mOriginal;
    private Vault mRemote;
    private BrowserData mData;
    private SyncEngine.Baseline mBase;
    private SyncEngine mPlan;
    private AlertDialog mProgress;
    private boolean mWaiting;
    private Runnable mComplete;
    private volatile boolean mStopped;
    private int mError = R.string.vium_auto_error;

    private SyncJob(Activity activity, Profile profile, boolean manual, Runnable refresh) {
        mActivity = activity;
        mProfile = profile;
        mManual = manual;
        mState = new SyncState(profile);
        mRefresh = refresh;
    }

    static void resume(Activity activity, Profile profile) {
        int schedule = ++sSchedule;
        SyncState state = new SyncState(profile);
        if (!state.enabled()) return;
        SyncService.reconcile(state);
        var window = activity.getWindow().getDecorView();
        Runnable cycle = new Runnable() {
            @Override
            public void run() {
                if (sSchedule != schedule || activity.isDestroyed() || activity.isFinishing()
                        || !state.enabled() || state.status() == R.string.vium_sync_review
                        || ApplicationStatus.getStateForActivity(activity) != ActivityState.RESUMED) return;
                if (!activity.hasWindowFocus() || sActive != null) {
                    window.postDelayed(this, 2500);
                    return;
                }
                long elapsed = System.currentTimeMillis() - state.last();
                if (elapsed >= 0 && elapsed < 60000) {
                    window.postDelayed(this, 60000 - elapsed);
                    return;
                }
                automatic(activity, profile, null);
                window.postDelayed(this, INTERVAL);
            }
        };
        window.postDelayed(cycle, 2500);
    }

    static void disable(Activity activity, Profile profile, Runnable refresh) {
        if (sActive != null) {
            Toast.makeText(activity, R.string.vium_auto_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        SyncJob job = new SyncJob(activity, profile, false, refresh);
        sActive = job;
        ++sSchedule;
        job.work(() -> {
            job.mState.disable();
            return true;
        }, ok -> job.finish(R.string.vium_auto_off));
    }

    static void automatic(Activity activity, Profile profile, Runnable refresh) {
        SyncJob job = new SyncJob(activity, profile, false, refresh);
        startAutomatic(job);
    }

    static SyncJob background(Profile profile, Runnable complete) {
        SyncJob job = new SyncJob(null, profile, false, null);
        job.mComplete = complete;
        startAutomatic(job);
        return job;
    }

    void stop() {
        mStopped = true;
    }

    private static void startAutomatic(SyncJob job) {
        if (!job.mState.enabled() || !job.begin()) {
            if (job.mComplete != null) job.mComplete.run();
            return;
        }
        job.work(job.mState::config, config -> {
            job.mOptions = config.options();
            job.mExpected = config.collection();
            job.mSecret = config.secret();
            if (!config.drive()) {
                job.mUri = Uri.parse(config.uri());
                job.read();
                return;
            }
            job.mAccount = config.account();
            Identity.getAuthorizationClient(ContextUtils.getApplicationContext())
                    .authorize(AuthorizationRequest.builder()
                            .setAccount(new Account(job.mAccount, "com.google"))
                            .setRequestedScopes(List.of(new Scope(DriveStore.SCOPE)))
                            .setOptOutIncludingGrantedScopes(true).build())
                    .addOnSuccessListener(result -> {
                        if (!job.proceed()) return;
                        job.mDrive = result.hasResolution() ? null
                                : DriveStore.fromGrant(result.getAccessToken(), result.getGrantedScopes());
                        if (job.mDrive == null) {
                            job.finish(R.string.vium_sync_review);
                            return;
                        }
                        job.read();
                    })
                    .addOnFailureListener(e -> job.finish(R.string.vium_auto_error));
        });
    }

    static void manual(Activity activity, Profile profile, Uri uri, DriveStore drive,
            SyncEngine.Options options, char[] secret, Runnable refresh) {
        SyncJob job = new SyncJob(activity, profile, true, refresh);
        if (!job.begin()) {
            Arrays.fill(secret, '\0');
            return;
        }
        job.mUri = uri;
        job.mDrive = drive;
        job.mOptions = options;
        job.mSecret = secret;
        job.read();
    }

    private boolean begin() {
        if (sActive != null && sActive.mWaiting && !sActive.active()) sActive.cancel();
        if (sActive != null) {
            if (mRefresh != null) Toast.makeText(mActivity, R.string.vium_auto_busy, Toast.LENGTH_SHORT).show();
            return false;
        }
        sActive = this;
        progress();
        return true;
    }

    private void progress() {
        if (mRefresh == null || !active()) return;
        mProgress = new AlertDialog.Builder(mActivity, R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setMessage(R.string.vium_busy).setCancelable(false).show();
    }

    private boolean active() {
        return mActivity == null || (!mActivity.isFinishing() && !mActivity.isDestroyed());
    }

    private boolean proceed() {
        if (sActive != this) return false;
        if (!mStopped) return true;
        finish(0);
        return false;
    }

    private void finish(int status) {
        if (sActive != this) return;
        if (mSecret != null) Arrays.fill(mSecret, '\0');
        if (mProgress != null && active()) mProgress.dismiss();
        sActive = null;
        if (mStopped) return;
        if (!mManual && mState.enabled()) {
            if (status == 0) mState.success();
            else mState.status(status == R.string.vium_stale ? R.string.vium_sync_review : status);
        }
        if (mComplete != null) mComplete.run();
        SyncService.reconcile(mState);
        if (mRefresh == null || !active()) return;
        mRefresh.run();
        if (status == 0 && mPlan != null) {
            Toast.makeText(mActivity, mActivity.getString(R.string.vium_completed,
                    mPlan.incoming.items.size(), mPlan.removeHere.items.size()), Toast.LENGTH_LONG).show();
        } else if (status != 0) {
            new AlertDialog.Builder(mActivity, R.style.ThemeOverlay_BrowserUI_AlertDialog)
                    .setMessage(status).setPositiveButton(android.R.string.ok, null).show();
        }
    }

    private <T> void work(Callable<T> worker, Consumer<T> done) {
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            try {
                T result = worker.call();
                PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                    if (!proceed()) {
                        if (result instanceof SyncState.Config config) Arrays.fill(config.secret(), '\0');
                        return;
                    }
                    try {
                        done.accept(result);
                    } catch (RuntimeException e) {
                        finish(R.string.vium_auto_error);
                    }
                });
            } catch (Exception e) {
                int error = e instanceof DriveStore.Unauthorized
                        ? (mManual ? R.string.vium_auth : R.string.vium_sync_review)
                        : e instanceof SyncEngine.Changed ? R.string.vium_stale : mError;
                PostTask.postTask(TaskTraits.UI_DEFAULT, () -> finish(error));
            }
        });
    }

    private void read() {
        new BrowserData(mProfile, false, data -> {
            if (!proceed()) return;
            if (data == null || !active()) {
                finish(R.string.vium_auto_error);
                return;
            }
            mData = data;
            work(this::prepare, plan -> {
                mPlan = plan;
                if (!active() || (!mManual && plan.needsReview())) {
                    finish(R.string.vium_sync_review);
                } else if (mManual) {
                    preview();
                } else {
                    commit(false);
                }
            });
        }).read(mOptions.bookmarks(), mOptions.history());
    }

    private byte[] download() throws Exception {
        if (mDrive != null) return mDrive.download();
        try (InputStream input = mResolver.openInputStream(mUri)) {
            return Vault.read(input);
        }
    }

    private String stateId(String collection) {
        if (collection.isEmpty()) return "";
        String destination = mDrive == null ? mUri.toString() : mAccount;
        return collection + "-" + SyncEngine.digest(destination.getBytes(
                java.nio.charset.StandardCharsets.UTF_8)).replace('/', '_');
    }

    private SyncEngine prepare() throws Exception {
        if (mDrive != null) {
            String account = mDrive.account();
            if (!mManual && !account.equals(mAccount)) throw new SyncEngine.Changed();
            mAccount = account;
        }
        mOriginal = download();
        mError = mManual ? R.string.vium_wrong : R.string.vium_sync_review;
        mRemote = mOriginal == null ? new Vault() : Vault.decode(mOriginal, mSecret);
        mError = R.string.vium_auto_error;
        if (!mManual && !mExpected.equals(mRemote.collection)) throw new SyncEngine.Changed();
        mBase = mState.load(stateId(mRemote.collection));
        SyncEngine.checkRevision(mBase, mRemote, mOriginal);
        return new SyncEngine(mData.snapshot, mRemote, mBase, mOptions, false);
    }

    private void preview() {
        mProgress.dismiss();
        mWaiting = true;
        SyncEngine plan = mPlan;
        String message = (mDrive == null ? "" : mAccount + "\n\n")
                + mActivity.getString(R.string.vium_summary_sync,
                        plan.incoming.bookmarks(), plan.incoming.visits)
                + "\n" + mActivity.getString(R.string.vium_upload,
                        plan.outgoing.bookmarks(), plan.outgoing.visits);
        if (mOptions.deletions()) {
            message += "\n\n" + mActivity.getString(R.string.vium_delete_preview,
                    plan.removeHere.bookmarks(), plan.removeHere.visits,
                    plan.removeThere.bookmarks(), plan.removeThere.visits);
        }
        if (plan.conflicts > 0) message += "\n\n" + mActivity.getString(R.string.vium_resolve, plan.conflicts);
        if (mRemote.collection.isEmpty()) message += "\n\n" + mActivity.getString(R.string.vium_sync_format);
        if (mOptions.automatic()) message += "\n\n" + mActivity.getString(R.string.vium_auto_saved);
        else if (mState.enabled()) message += "\n\n" + mActivity.getString(R.string.vium_auto_disabled);
        CheckBox restore = new CheckBox(mActivity);
        restore.setText(R.string.vium_revive);
        var builder = new AlertDialog.Builder(mActivity, R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setTitle(R.string.vium_sync_changes).setMessage(message)
                .setNegativeButton(android.R.string.cancel, (d, i) -> cancel())
                .setOnCancelListener(d -> cancel())
                .setPositiveButton(R.string.vium_merge, (d, i) -> {
                    mWaiting = false;
                    progress();
                    commit(restore.isChecked());
                });
        if (plan.untracked != 0) builder.setView(restore);
        AlertDialog dialog = builder.show();
        dialog.setOnDismissListener(d -> {
            if (mWaiting && !active()) cancel();
        });
    }

    private void cancel() {
        if (sActive != this) return;
        mPlan = null;
        finish(0);
    }

    private void write(byte[] bytes) throws Exception {
        try (OutputStream out = mResolver.openOutputStream(mUri, "wt")) {
            if (out == null) throw new IOException();
            out.write(bytes);
        }
    }

    private void commit(boolean revive) {
        if (!active()) {
            cancel();
            return;
        }
        if (revive) mPlan = new SyncEngine(mData.snapshot, mRemote, mBase, mOptions, true);
        new BrowserData(mProfile, false, fresh -> {
            if (!proceed()) return;
            if (fresh == null || !fresh.snapshot.items.equals(mData.snapshot.items)) {
                finish(R.string.vium_stale);
                return;
            }
            try {
                fresh.validateRemovals(mPlan.removeHere);
            } catch (RuntimeException e) {
                finish(R.string.vium_sync_review);
                return;
            }
            work(this::upload, ok -> apply());
        }).read(mOptions.bookmarks(), mOptions.history());
    }

    private boolean upload() throws Exception {
        byte[] updated = mPlan.changed ? mPlan.merged.encode(mSecret) : mOriginal;
        if (!Arrays.equals(mOriginal, download())) throw new SyncEngine.Changed();
        if (mStopped) return false;
        if (mPlan.changed) {
            if (mDrive != null) {
                mDrive.upload(updated);
            } else {
                try {
                    write(updated);
                } catch (IOException e) {
                    byte[] partial = download();
                    if (partial.length < updated.length
                            && Arrays.equals(partial, Arrays.copyOf(updated, partial.length))) {
                        write(mOriginal);
                    }
                    throw e;
                }
            }
            if (!Arrays.equals(updated, download())) throw new SyncEngine.Changed();
        }
        mPlan.next.digest = SyncEngine.digest(updated);
        return true;
    }

    private void apply() {
        new BrowserData(mProfile, false, fresh -> {
            if (!proceed()) return;
            if (fresh == null || !fresh.snapshot.items.equals(mData.snapshot.items)) {
                finish(R.string.vium_stale);
                return;
            }
            try {
                fresh.apply(mPlan, succeeded -> {
                    if (!proceed()) return;
                    if (!succeeded) {
                        finish(R.string.vium_auto_error);
                        return;
                    }
                    work(() -> {
                        mState.remember(stateId(mPlan.merged.collection), mPlan.next);
                        if (mManual) {
                            mState.configure(new SyncState.Config(mPlan.merged.collection,
                                    mUri == null ? "" : mUri.toString(), mAccount, mOptions,
                                    CharBuffer.wrap(mSecret)));
                        }
                        return true;
                    }, ok -> finish(0));
                });
            } catch (RuntimeException e) {
                finish(R.string.vium_auto_error);
            }
        }).read(mOptions.bookmarks(), mOptions.history());
    }
}
