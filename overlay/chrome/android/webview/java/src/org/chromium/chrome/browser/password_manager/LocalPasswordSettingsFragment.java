package org.chromium.chrome.browser.password_manager;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.text.InputType;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;

import org.chromium.base.Callback;
import org.chromium.base.supplier.MonotonicObservableSupplier;
import org.chromium.base.supplier.ObservableSuppliers;
import org.chromium.base.supplier.SettableMonotonicObservableSupplier;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.device_reauth.BiometricStatus;
import org.chromium.chrome.browser.device_reauth.DeviceAuthSource;
import org.chromium.chrome.browser.device_reauth.ReauthenticatorBridge;
import org.chromium.chrome.browser.password_edit_dialog.PasswordEditDialogCoordinator;
import org.chromium.chrome.browser.password_manager.PasswordStoreBridge.LocalPasswordEntry;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.settings.ChromeBaseSettingsFragment;
import org.chromium.chrome.browser.settings.ChromeManagedPreferenceDelegate;
import org.chromium.chrome.browser.settings.SettingsNavigationFactory;
import org.chromium.components.browser_ui.settings.ChromeSwitchPreference;
import org.chromium.components.user_prefs.UserPrefs;
import org.chromium.ui.modaldialog.ModalDialogManagerHolder;
import org.chromium.url.GURL;

@NullMarked
public final class LocalPasswordSettingsFragment extends ChromeBaseSettingsFragment {
    private static final String PROFILE_OWNER = "local_password_profile_owner";
    private final SettableMonotonicObservableSupplier<String> mPageTitle =
            ObservableSuppliers.createMonotonic();
    private @Nullable PreferenceCategory mPasswords;
    private @Nullable PreferenceCategory mBlockedSites;
    private @Nullable ReauthenticatorBridge mReauthenticator;
    private @Nullable PasswordEditDialogCoordinator mEditDialog;
    private @Nullable AlertDialog mSecretDialog;
    private @Nullable Window mSecureEditWindow;
    private boolean mAddedSecureFlag;
    private int mRefreshGeneration;
    private int mAccessGeneration;

    @ServiceImpl(PasswordManagerHelper.LocalSettingsLauncher.class)
    public static final class Launcher implements PasswordManagerHelper.LocalSettingsLauncher {
        @Override
        public boolean open(Context context, Profile profile) {
            if (profile.isOffTheRecord() || profile.shutdownStarted()) return false;
            var arguments = new Bundle();
            arguments.putString(PROFILE_OWNER, profile.getBaseName());
            SettingsNavigationFactory.createSettingsNavigation(context).startSettings(
                    context, LocalPasswordSettingsFragment.class, arguments, true);
            return true;
        }
    }

    @Override
    public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
        mPageTitle.set(getString(R.string.password_manager_settings_title));
        var screen = getPreferenceManager().createPreferenceScreen(getContext());
        setPreferenceScreen(screen);
        if (!isOwner()) return;

        var prefs = UserPrefs.get(getProfile());
        var save = new ChromeSwitchPreference(getContext());
        save.setKey("offer_to_save_passwords");
        save.setTitle(R.string.local_password_manager_save_passwords);
        save.setChecked(prefs.getBoolean(Pref.CREDENTIALS_ENABLE_SERVICE));
        save.setPersistent(false);
        save.setManagedPreferenceDelegate(new ChromeManagedPreferenceDelegate(getProfile()) {
            @Override
            public boolean isPreferenceControlledByPolicy(Preference preference) {
                return prefs.isManagedPreference(Pref.CREDENTIALS_ENABLE_SERVICE);
            }
        });
        save.setOnPreferenceChangeListener((preference, value) -> {
            if (prefs.isManagedPreference(Pref.CREDENTIALS_ENABLE_SERVICE)) return false;
            prefs.setBoolean(Pref.CREDENTIALS_ENABLE_SERVICE, (Boolean) value);
            return true;
        });
        screen.addPreference(save);

        var add = new Preference(getContext());
        add.setTitle(R.string.password_manager_ui_add_password);
        add.setIcon(R.drawable.ic_password_manager_key);
        add.setOnPreferenceClickListener(preference -> {
            if (isOwner() && (!prefs.isManagedPreference(Pref.CREDENTIALS_ENABLE_SERVICE)
                    || prefs.getBoolean(Pref.CREDENTIALS_ENABLE_SERVICE))) {
                showAddWebsite();
            }
            return true;
        });
        screen.addPreference(add);

        if (PlatformCredentialSettings.canOpen(getContext())) {
            var platform = new Preference(getContext());
            platform.setTitle(R.string.local_password_manager_device_provider);
            platform.setOnPreferenceClickListener(preference -> PlatformCredentialSettings.open(getContext()));
            screen.addPreference(platform);
        }
        mPasswords = new PreferenceCategory(getContext());
        mPasswords.setTitle(R.string.password_manager_ui_passwords);
        screen.addPreference(mPasswords);
        mBlockedSites = new PreferenceCategory(getContext());
        mBlockedSites.setTitle(R.string.password_manager_ui_blocked_sites_title);
        screen.addPreference(mBlockedSites);
    }

    private boolean isOwner() {
        var profile = getProfile();
        var args = getArguments();
        return args != null && profile.isLocalProfile() && !profile.isOffTheRecord()
                && !profile.shutdownStarted() && profile.getBaseName().equals(args.getString(PROFILE_OWNER));
    }

    @Override
    public MonotonicObservableSupplier<String> getPageTitle() {
        return mPageTitle;
    }

    @Override
    public int getAnimationType() {
        return AnimationType.PROPERTY;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (!isOwner() || mPasswords == null || mBlockedSites == null) return;
        int generation = ++mRefreshGeneration;
        ViumPasswordDataProvider.listEntries(getProfile(), result -> {
            var passwords = mPasswords;
            var blocked = mBlockedSites;
            if (!isAdded() || generation != mRefreshGeneration || !isOwner()
                    || passwords == null || blocked == null) return;
            passwords.removeAll();
            blocked.removeAll();
            if (!result.success()) {
                var status = new Preference(getContext());
                status.setTitle(R.string.local_password_manager_change_failed);
                status.setSelectable(false);
                passwords.addPreference(status);
                blocked.setVisible(false);
                return;
            }
            var entries = new java.util.ArrayList<>(result.entries());
            entries.sort(java.util.Comparator.comparing(entry -> entry.url().getOrigin().getSpec()));
            for (var entry : entries) {
                var row = new Preference(getContext());
                row.setTitle(entry.url().getOrigin().getSpec());
                if (!entry.blocked()) row.setSummary(entry.username());
                row.setIcon(R.drawable.ic_password_manager_key);
                row.setOnPreferenceClickListener(preference -> {
                    if (entry.blocked()) confirmDelete(entry);
                    else showEntryActions(entry);
                    return true;
                });
                (entry.blocked() ? blocked : passwords).addPreference(row);
            }
            blocked.setVisible(blocked.getPreferenceCount() != 0);
            if (passwords.getPreferenceCount() == 0) {
                var empty = new Preference(getContext());
                empty.setTitle(R.string.safety_hub_no_local_passwords_title);
                empty.setSelectable(false);
                passwords.addPreference(empty);
            }
        });
    }

    private void showEntryActions(LocalPasswordEntry entry) {
        String[] actions = {
            getString(R.string.password_manager_ui_show_password),
            getString(R.string.password_manager_ui_copy_password),
            getString(R.string.password_manager_ui_copy_username),
            getString(R.string.password_manager_ui_edit_password),
            getString(R.string.delete)
        };
        new AlertDialog.Builder(getContext(), R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setTitle(entry.url().getOrigin().getSpec())
                .setItems(actions, (dialog, option) -> {
                    switch (option) {
                        case 0 -> readAuthenticated(entry, credential -> showPassword(credential.getPassword()));
                        case 1 -> readAuthenticated(entry, credential -> copy(credential.getPassword(), true));
                        case 2 -> copy(entry.username(), false);
                        case 3 -> readAuthenticated(entry, credential -> showEditDialog(entry.url(), entry, credential));
                        case 4 -> confirmDelete(entry);
                    }
                }).show();
    }

    private void readAuthenticated(LocalPasswordEntry entry, Callback<PasswordStoreCredential> onRead) {
        Activity activity = getActivity();
        if (activity == null || mReauthenticator != null || !isOwner()) return;
        var authenticator = ReauthenticatorBridge.create(activity, getProfile(), DeviceAuthSource.PASSWORD_MANAGER);
        if (authenticator.getBiometricAvailabilityStatus() == BiometricStatus.UNAVAILABLE) {
            authenticator.destroy();
            Toast.makeText(getContext(), R.string.local_password_manager_require_screen_lock,
                    Toast.LENGTH_LONG).show();
            return;
        }
        int generation = ++mAccessGeneration;
        mReauthenticator = authenticator;
        authenticator.reauthenticate(success -> {
            if (mReauthenticator != authenticator) return;
            mReauthenticator = null;
            authenticator.destroy();
            if (!success || !isResumed() || generation != mAccessGeneration || !isOwner()) return;
            ViumPasswordDataProvider.readEntry(getProfile(), entry, credential -> {
                if (!isResumed() || generation != mAccessGeneration || !isOwner()) return;
                if (credential == null) showFailure();
                else onRead.onResult(credential);
            });
        });
    }

    private void showPassword(String password) {
        var dialog = new AlertDialog.Builder(getContext(), R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setTitle(R.string.password_manager_password_label)
                .setMessage(password)
                .setPositiveButton(R.string.password_manager_ui_copy_password,
                        (ignored, which) -> copy(password, true))
                .setNegativeButton(R.string.close, null).create();
        dialog.setOnDismissListener(ignored -> {
            if (mSecretDialog == dialog) mSecretDialog = null;
        });
        mSecretDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void copy(String value, boolean password) {
        var clipboard = getContext().getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        var clip = ClipData.newPlainText(getString(password
                ? R.string.password_manager_password_label : R.string.password_manager_username_label), value);
        var extras = new PersistableBundle();
        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(extras);
        clipboard.setPrimaryClip(clip);
    }

    private void showAddWebsite() {
        if (!isOwner()) return;
        var input = new EditText(getContext());
        input.setHint(R.string.password_manager_ui_website_label);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        var dialog = new AlertDialog.Builder(getContext(), R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setTitle(R.string.password_manager_ui_add_password)
                .setView(input)
                .setPositiveButton(R.string.continue_button, null)
                .setNegativeButton(R.string.cancel, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(button -> {
                    String text = input.getText().toString().trim();
                    var url = new GURL(text.contains("://") ? text : "https://" + text);
                    if (!url.isValid() || !"https".equals(url.getScheme()) || !url.getUsername().isEmpty()
                            || !url.getPassword().isEmpty()) {
                        input.setError(getString(R.string.password_manager_ui_website_label));
                        return;
                    }
                    dialog.dismiss();
                    showEditDialog(url.getOrigin(), null, null);
                }));
        dialog.show();
    }

    private void showEditDialog(GURL url, @Nullable LocalPasswordEntry entry,
            @Nullable PasswordStoreCredential original) {
        Activity activity = getActivity();
        if (!(activity instanceof ModalDialogManagerHolder holder) || !isOwner()) return;
        if (mEditDialog != null) mEditDialog.dismiss();
        Window window = activity.getWindow();
        mSecureEditWindow = window;
        mAddedSecureFlag = (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) == 0;
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        var coordinator = PasswordEditDialogCoordinator.create(getContext(), holder.getModalDialogManager(),
                new PasswordEditDialogCoordinator.Delegate() {
                    @Override
                    public void onDialogAccepted(String username, String password) {
                        if (!isOwner()) return;
                        if (entry == null || original == null) {
                            ViumPasswordDataProvider.saveSiteCredential(getProfile(), url.getSpec(), url.getSpec(),
                                    username, password, false, "", LocalPasswordSettingsFragment.this::onChange);
                        } else {
                            ViumPasswordDataProvider.editEntry(getProfile(), entry, original, username,
                                    password, LocalPasswordSettingsFragment.this::onChange);
                        }
                    }

                    @Override
                    public void onDialogDismissed(boolean dialogAccepted) {
                        mEditDialog = null;
                        releaseEditSecurity();
                    }

                    @Override
                    public boolean isUsingAccountStorage(String username) {
                        return false;
                    }
                });
        mEditDialog = coordinator;
        coordinator.showPasswordEditDialog(original == null ? new String[0] : new String[]{original.getUsername()},
                original == null ? "" : original.getUsername(), original == null ? "" : original.getPassword(),
                null, false);
    }

    private void releaseEditSecurity() {
        var window = mSecureEditWindow;
        mSecureEditWindow = null;
        if (window != null && mAddedSecureFlag) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        mAddedSecureFlag = false;
    }

    private void confirmDelete(LocalPasswordEntry entry) {
        new AlertDialog.Builder(getContext(), R.style.ThemeOverlay_BrowserUI_AlertDialog)
                .setTitle(entry.blocked() ? getString(R.string.remove)
                        : getString(R.string.password_manager_ui_delete_password_confirmation_title))
                .setMessage(entry.url().getOrigin().getSpec())
                .setPositiveButton(entry.blocked() ? R.string.remove : R.string.delete, (dialog, which) -> {
                    if (isOwner()) ViumPasswordDataProvider.deleteEntry(getProfile(), entry, this::onChange);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void onChange(boolean success) {
        if (!isAdded() || !isOwner()) return;
        if (!success) showFailure();
        refresh();
    }

    private void showFailure() {
        Toast.makeText(getContext(), R.string.local_password_manager_change_failed, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onPause() {
        if (mReauthenticator == null) mAccessGeneration++;
        if (mSecretDialog != null) mSecretDialog.dismiss();
        if (mEditDialog != null) mEditDialog.dismiss();
        releaseEditSecurity();
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        mRefreshGeneration++;
        mAccessGeneration++;
        var authenticator = mReauthenticator;
        mReauthenticator = null;
        if (authenticator != null) authenticator.destroy();
        mPasswords = null;
        mBlockedSites = null;
        super.onDestroyView();
    }
}
