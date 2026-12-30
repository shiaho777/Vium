package org.chromium.chrome.browser.local;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceFragmentCompat;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.ChromeTabbedActivity;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.settings.LocalBrowserFeatures;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.components.browser_ui.settings.ChromeBasePreference;
import org.chromium.components.browser_ui.settings.ChromeSwitchPreference;
import org.chromium.ui.modelutil.MVCListAdapter.ModelList;
import org.chromium.url.GURL;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@ServiceImpl(LocalBrowserFeatures.class)
public final class LocalFeatures implements LocalBrowserFeatures {
    @Override
    public void onBrowserResume(Activity activity, Profile profile) {
        if (activity instanceof ChromeTabbedActivity browser) {
            PhoneBrowsing.attach(browser);
            if (browser.getTabModelSelector().isIncognitoSelected()) return;
        }
        SyncJob.resume(activity, profile);
    }

    @Override
    public void addSettings(PreferenceFragmentCompat fragment, Profile profile) {
        Context context = fragment.requireContext();
        PhoneBrowsing.addSetting(fragment);
        EngineSettings.addSetting(fragment);
        Controller controller = new Controller(fragment, profile);
        ChromeBasePreference backup = new ChromeBasePreference(context);
        backup.setKey("vium_backup");
        backup.setOrder(3);
        backup.setTitle(R.string.vium_backup);
        controller.mPreference = backup;
        controller.refresh();
        backup.setOnPreferenceClickListener(pref -> {
            controller.choose();
            return true;
        });
        fragment.getPreferenceScreen().addPreference(backup);
        String key = LocalFeed.key(profile);
        ChromeSwitchPreference feed = new ChromeSwitchPreference(context);
        feed.setPersistent(false);
        feed.setKey("vium_feed");
        feed.setOrder(6);
        feed.setTitle(R.string.vium_feed);
        feed.setSummary(R.string.vium_feed_info);
        feed.setChecked(LocalFeed.prefs().getBoolean(key, false));
        feed.setOnPreferenceChangeListener((pref, enabled) -> {
            LocalFeed.prefs().edit().putBoolean(key, (boolean) enabled).apply();
            return true;
        });
        fragment.getPreferenceScreen().addPreference(feed);
    }

    @Override
    public Dialog createLinkMenu(Activity activity, Tab tab, GURL target,
            List<ModelList> items, IntConsumer select) {
        if (!(activity instanceof ChromeTabbedActivity browser) || !PhoneBrowsing.enabled(activity)
                || tab.isOffTheRecord() || browser.getActivityTab() != tab) return null;
        return QuickActions.linkMenu(browser, tab, target, items, select);
    }

    @Override
    public void attachFeed(LinearLayout parent, Profile profile, Consumer<String> open) {
        QuickActions.attachHome(parent);
        new LocalFeed(parent, profile, open);
    }

    private record Target(int action, Uri uri, DriveStore drive) {
        boolean sync() {
            return action == R.string.vium_sync || action == R.string.vium_file_sync;
        }
    }

    private static final class Controller {
        private final PreferenceFragmentCompat mFragment;
        private final Profile mProfile;
        private final Context mContext;
        private final ContentResolver mResolver;
        private final SyncState mState;
        private ChromeBasePreference mPreference;
        private final ActivityResultLauncher<String> mCreate;
        private final ActivityResultLauncher<String[]> mOpen;
        private final ActivityResultLauncher<String[]> mFileSync;
        private final ActivityResultLauncher<IntentSenderRequest> mAuthorize;

        Controller(PreferenceFragmentCompat fragment, Profile profile) {
            mFragment = fragment;
            mProfile = profile;
            mState = new SyncState(profile);
            mContext = fragment.requireContext();
            mResolver = mContext.getContentResolver();
            mCreate = fragment.registerForActivityResult(
                    new ActivityResultContracts.CreateDocument("application/octet-stream"),
                    uri -> selected(R.string.vium_export, uri));
            mOpen = fragment.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                    uri -> selected(R.string.vium_restore, uri));
            mFileSync = fragment.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                    uri -> selected(R.string.vium_file_sync, uri));
            mAuthorize = fragment.registerForActivityResult(
                    new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                        if (result.getResultCode() != Activity.RESULT_OK) return;
                        try {
                            authorized(Identity.getAuthorizationClient(fragment.requireActivity())
                                    .getAuthorizationResultFromIntent(result.getData()));
                        } catch (Exception e) {
                            error(R.string.vium_auth);
                        }
                    });
        }

        private boolean active() {
            return mFragment.isAdded() && !mFragment.requireActivity().isFinishing()
                    && !mFragment.requireActivity().isDestroyed();
        }

        private AlertDialog.Builder dialog(int title) {
            return new AlertDialog.Builder(mContext, R.style.ThemeOverlay_BrowserUI_AlertDialog)
                    .setTitle(title).setNegativeButton(android.R.string.cancel, null);
        }

        private void error(int text) {
            if (active()) {
                dialog(R.string.vium_backup).setMessage(text)
                        .setNegativeButton(android.R.string.ok, null).show();
            }
        }

        private void refresh() {
            if (!mState.enabled()) {
                mPreference.setSummary(R.string.vium_summary);
                return;
            }
            int status = mState.status();
            String detail = status == 0
                    ? mContext.getString(R.string.vium_auto_last,
                            java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(mState.last())))
                    : mContext.getString(status == R.string.vium_sync_review
                            ? R.string.vium_sync_review : R.string.vium_auto_error);
            mPreference.setSummary(mContext.getString(mState.drive()
                    ? R.string.vium_auto_drive : R.string.vium_auto_file) + "\n" + detail);
        }

        void choose() {
            refresh();
            String[] actions = {mContext.getString(R.string.vium_export),
                    mContext.getString(R.string.vium_restore),
                    mContext.getString(R.string.vium_file_sync),
                    mContext.getString(R.string.vium_sync)};
            if (mState.enabled()) {
                actions = Arrays.copyOf(actions, 6);
                actions[4] = mContext.getString(R.string.vium_sync_now);
                actions[5] = mContext.getString(R.string.vium_stop_auto);
            }
            dialog(R.string.vium_backup).setItems(actions, (d, index) -> {
                try {
                    switch (index) {
                        case 0 -> mCreate.launch("Vium-" + java.time.LocalDate.now(java.time.ZoneId.systemDefault()) + ".vium");
                        case 1 -> mOpen.launch(new String[] {"*/*"});
                        case 2 -> mFileSync.launch(new String[] {"*/*"});
                        case 4 -> SyncJob.automatic(mFragment.requireActivity(), mProfile, this::refresh);
                        case 5 -> SyncJob.disable(mFragment.requireActivity(), mProfile, this::refresh);
                        case 3 -> dialog(R.string.vium_sync).setMessage(R.string.vium_drive)
                                .setPositiveButton(android.R.string.ok, (v, i) -> authorize()).show();
                    }
                } catch (RuntimeException e) {
                    error(R.string.vium_error);
                }
            }).show();
        }

        private void authorize() {
            try {
                Identity.getAuthorizationClient(mFragment.requireActivity())
                        .authorize(AuthorizationRequest.builder()
                                .setRequestedScopes(List.of(new Scope(DriveStore.SCOPE)))
                                .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
                                .setOptOutIncludingGrantedScopes(true).build())
                        .addOnSuccessListener(this::authorized)
                        .addOnFailureListener(e -> error(R.string.vium_auth));
            } catch (RuntimeException e) {
                error(R.string.vium_auth);
            }
        }

        private void authorized(AuthorizationResult result) {
            if (!active()) return;
            try {
                if (result.hasResolution()) {
                    mAuthorize.launch(new IntentSenderRequest.Builder(result.getPendingIntent()).build());
                    return;
                }
                DriveStore drive = DriveStore.fromGrant(result.getAccessToken(), result.getGrantedScopes());
                if (drive == null) {
                    error(R.string.vium_auth);
                    return;
                }
                prompt(new Target(R.string.vium_sync, null, drive));
            } catch (RuntimeException e) {
                error(R.string.vium_auth);
            }
        }

        private void selected(int action, Uri uri) {
            if (uri != null && active()) prompt(new Target(action, uri, null));
        }

        private EditText password(LinearLayout form, int hint) {
            EditText field = new EditText(mContext);
            field.setHint(hint);
            field.setSingleLine();
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            field.setTransformationMethod(PasswordTransformationMethod.getInstance());
            field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setSaveEnabled(false);
            form.addView(field);
            return field;
        }

        private void prompt(Target target) {
            ScrollView scroll = new ScrollView(mContext);
            LinearLayout form = new LinearLayout(mContext);
            form.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(20 * mContext.getResources().getDisplayMetrics().density);
            form.setPadding(pad, pad / 2, pad, 0);
            scroll.addView(form);
            TextView details = new TextView(mContext);
            details.setText(target.action == R.string.vium_file_sync ? R.string.vium_file_details
                    : target.action == R.string.vium_restore ? R.string.vium_enter : R.string.vium_details);
            form.addView(details);
            CheckBox bookmarks = new CheckBox(mContext);
            bookmarks.setText(R.string.vium_bookmarks);
            bookmarks.setChecked(true);
            form.addView(bookmarks);
            CheckBox history = new CheckBox(mContext);
            history.setText(R.string.vium_history);
            form.addView(history);
            EditText password = password(form, R.string.vium_password);
            EditText again = password(form, R.string.vium_again);
            boolean confirm = target.action == R.string.vium_export || target.drive != null;
            if (!confirm) again.setVisibility(View.GONE);
            CheckBox deletions = new CheckBox(mContext);
            CheckBox automatic = new CheckBox(mContext);
            if (target.sync()) {
                deletions.setText(R.string.vium_deletions);
                form.addView(deletions);
                TextView deleteInfo = new TextView(mContext);
                deleteInfo.setText(R.string.vium_deletion_info);
                form.addView(deleteInfo);
                automatic.setText(R.string.vium_auto);
                form.addView(automatic);
                TextView autoInfo = new TextView(mContext);
                autoInfo.setText(R.string.vium_auto_info);
                form.addView(autoInfo);
            }
            AlertDialog prompt = dialog(target.action).setView(scroll)
                    .setPositiveButton(android.R.string.ok, null).create();
            prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            prompt.show();
            prompt.setOnDismissListener(d -> {
                password.getText().clear();
                again.getText().clear();
            });
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if ((!bookmarks.isChecked() && !history.isChecked()) || password.length() < 8
                        || (confirm && !android.text.TextUtils.equals(password.getText(), again.getText()))) {
                    password.setError(mContext.getString(R.string.vium_invalid));
                    return;
                }
                char[] secret = new char[password.length()];
                password.getText().getChars(0, secret.length, secret, 0);
                prompt.dismiss();
                if (target.sync()) {
                    SyncJob.manual(mFragment.requireActivity(), mProfile, target.uri, target.drive,
                            new SyncEngine.Options(bookmarks.isChecked(), history.isChecked(),
                                    deletions.isChecked(), automatic.isChecked()), secret, this::refresh);
                } else {
                    start(target, bookmarks.isChecked(), history.isChecked(), secret);
                }
            });
        }

        private void start(Target target, boolean bookmarks, boolean history, char[] secret) {
            AlertDialog busy = dialog(target.action).setNegativeButton(null, null)
                    .setMessage(R.string.vium_busy).setCancelable(false).show();
            new BrowserData(mProfile, false, data -> {
                if (data == null || !active()) {
                    Arrays.fill(secret, '\0');
                    busy.dismiss();
                    error(R.string.vium_error);
                    return;
                }
                run(busy, () -> {
                    try {
                        if (target.action == R.string.vium_export) {
                            write(target.uri, data.snapshot.encode(secret));
                            return null;
                        }
                        byte[] original = read(target.uri);
                        Vault remote;
                        try {
                            remote = Vault.decode(original, secret);
                        } catch (Exception e) {
                            throw new InvalidBackup();
                        }
                        return remote.missingFrom(data.snapshot, bookmarks, history);
                    } finally {
                        Arrays.fill(secret, '\0');
                    }
                }, incoming -> {
                    if (incoming == null) {
                        Toast.makeText(mContext, R.string.vium_saved, Toast.LENGTH_LONG).show();
                    } else {
                        preview(target, data, incoming);
                    }
                });
            }).read(bookmarks, history);
        }

        private static final class InvalidBackup extends IOException {}

        private byte[] read(Uri uri) throws IOException {
            try (InputStream in = mResolver.openInputStream(uri)) {
                return Vault.read(in);
            }
        }

        private void write(Uri uri, byte[] bytes) throws IOException {
            try (OutputStream out = mResolver.openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException();
                out.write(bytes);
            }
            if (!Arrays.equals(bytes, read(uri))) throw new IOException();
        }

        private void preview(Target target, BrowserData data, Vault incoming) {
            dialog(target.action).setMessage(mContext.getString(R.string.vium_preview,
                            incoming.bookmarks(), incoming.visits))
                    .setPositiveButton(R.string.vium_merge, (d, i) -> {
                        try {
                            data.merge(incoming);
                            Toast.makeText(mContext, mContext.getString(R.string.vium_done,
                                    incoming.bookmarks(), incoming.visits), Toast.LENGTH_LONG).show();
                        } catch (RuntimeException e) {
                            error(R.string.vium_error);
                        }
                    }).show();
        }

        private <T> void run(AlertDialog busy, Callable<T> work, Consumer<T> done) {
            PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
                try {
                    T result = work.call();
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                        busy.dismiss();
                        if (!active()) return;
                        try {
                            done.accept(result);
                        } catch (RuntimeException e) {
                            error(R.string.vium_error);
                        }
                    });
                } catch (Exception e) {
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                        busy.dismiss();
                        error(e instanceof InvalidBackup ? R.string.vium_wrong
                                : R.string.vium_error);
                    });
                }
            });
        }
    }
}
