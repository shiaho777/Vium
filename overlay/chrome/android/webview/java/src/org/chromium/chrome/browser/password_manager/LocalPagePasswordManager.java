package org.chromium.chrome.browser.password_manager;

import android.widget.Toast;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.autofill.AutofillClientProviderUtils;
import org.chromium.chrome.browser.engine.PageCredentialDelegate;
import org.chromium.chrome.browser.preferences.Pref;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabNavigation;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.chrome.browser.touch_to_fill.TouchToFillComponent;
import org.chromium.chrome.browser.touch_to_fill.TouchToFillPasswordManagerCoordinator;
import org.chromium.chrome.browser.touch_to_fill.common.BottomSheetFocusHelper;
import org.chromium.chrome.browser.touch_to_fill.data.Credential;
import org.chromium.chrome.browser.touch_to_fill.data.CredentialBase;
import org.chromium.chrome.browser.touch_to_fill.data.WebauthnCredential;
import org.chromium.components.browser_ui.bottomsheet.BottomSheetControllerProvider;
import org.chromium.components.messages.DismissReason;
import org.chromium.components.messages.MessageBannerProperties;
import org.chromium.components.messages.MessageDispatcher;
import org.chromium.components.messages.MessageDispatcherProvider;
import org.chromium.components.messages.MessageIdentifier;
import org.chromium.components.messages.PrimaryActionClickBehavior;
import org.chromium.components.user_prefs.UserPrefs;
import org.chromium.ui.modelutil.PropertyModel;
import org.chromium.url.GURL;

import java.util.ArrayList;

@NullMarked
public final class LocalPagePasswordManager implements PageCredentialDelegate, TabObserver,
        TouchToFillComponent.Delegate {
    @ServiceImpl(LocalPagePasswordManagerFactory.class)
    public static final class Factory implements LocalPagePasswordManagerFactory {
        @Override
        public PageCredentialDelegate create(Tab tab) {
            return new LocalPagePasswordManager(tab);
        }
    }

    private final Tab mTab;
    private @Nullable PropertyModel mMessage;
    private @Nullable MessageDispatcher mDispatcher;
    private @Nullable TouchToFillComponent mSheet;
    private @Nullable FillRequest mFillRequest;
    private int mGeneration;
    private int mMessageSequence;

    private LocalPagePasswordManager(Tab tab) {
        mTab = tab;
        tab.addObserver(this);
    }

    @Override
    public boolean isEnabled() {
        var profile = mTab.getProfile();
        return !mTab.isOffTheRecord() && !mTab.isDestroyed() && !profile.shutdownStarted()
                && UserPrefs.get(profile).getBoolean(Pref.CREDENTIALS_ENABLE_SERVICE)
                && !AutofillClientProviderUtils.isPlatformAutofillEnabledForProfile(profile);
    }

    @Override
    public void onSubmission(Submission submission) {
        if (!isEnabled() || !submission.isCurrent().getAsBoolean()) return;
        int generation = mGeneration;
        ViumPasswordDataProvider.querySite(mTab.getProfile(), submission.sourceUrl(), result -> {
            if (!result.success() || result.blocked() || generation != mGeneration
                    || !isEnabled() || !submission.isCurrent().getAsBoolean()) return;
            var entered = submission.credential();
            PasswordStoreCredential existing = null;
            for (var credential : result.credentials()) {
                if (!credential.getUsername().equals(entered.username())) continue;
                if (credential.getPassword().equals(entered.password())) {
                    ViumPasswordDataProvider.saveSiteCredential(mTab.getProfile(), submission.sourceUrl(),
                            submission.actionUrl(), entered.username(), entered.password(), true,
                            credential.getPassword(), success -> {});
                    return;
                }
                if (existing == null) existing = credential;
            }
            showSavePrompt(submission, existing);
        });
    }

    private void showSavePrompt(Submission submission, @Nullable PasswordStoreCredential existing) {
        var window = mTab.getWindowAndroid();
        if (window == null || mTab.isHidden()) return;
        MessageDispatcher dispatcher = MessageDispatcherProvider.from(window);
        if (dispatcher == null) return;
        dismissMessage();
        mDispatcher = dispatcher;
        int generation = mGeneration;
        int messageSequence = ++mMessageSequence;
        boolean update = existing != null;
        String expectedPassword = existing == null ? "" : existing.getPassword();
        var context = mTab.getContext();
        var credential = submission.credential();
        var model = new PropertyModel.Builder(MessageBannerProperties.ALL_KEYS)
                .with(MessageBannerProperties.MESSAGE_IDENTIFIER,
                        update ? MessageIdentifier.UPDATE_PASSWORD : MessageIdentifier.SAVE_PASSWORD)
                .with(MessageBannerProperties.TITLE, ViumPasswordDataProvider.getSavePromptTitle(update))
                .with(MessageBannerProperties.DESCRIPTION, new GURL(submission.sourceUrl()).getOrigin().getSpec())
                .with(MessageBannerProperties.ICON_RESOURCE_ID, R.drawable.ic_password_manager_key)
                .with(MessageBannerProperties.PRIMARY_BUTTON_TEXT, context.getString(update
                        ? R.string.password_manager_update_button : R.string.password_manager_save_button))
                .with(MessageBannerProperties.ON_PRIMARY_ACTION, () -> {
                    if (generation == mGeneration && isEnabled() && submission.isCurrent().getAsBoolean()) {
                        ViumPasswordDataProvider.saveSiteCredential(mTab.getProfile(), submission.sourceUrl(),
                                submission.actionUrl(), credential.username(), credential.password(),
                                update, expectedPassword, success -> {
                                    if (!success) Toast.makeText(context, R.string.try_again, Toast.LENGTH_LONG).show();
                                });
                    }
                    return PrimaryActionClickBehavior.DISMISS_IMMEDIATELY;
                })
                .with(MessageBannerProperties.ON_DISMISSED, reason -> {
                    if (generation == mGeneration && messageSequence == mMessageSequence) {
                        mMessage = null;
                        mDispatcher = null;
                        updateCredentialUi();
                    }
                });
        if (!update) {
            String neverSave = ViumPasswordDataProvider.getNeverSaveLabel();
            model.with(MessageBannerProperties.SECONDARY_ICON_RESOURCE_ID, R.drawable.ic_settings_24dp)
                    .with(MessageBannerProperties.SECONDARY_ICON_CONTENT_DESCRIPTION, neverSave)
                    .with(MessageBannerProperties.SECONDARY_BUTTON_MENU_TEXT, neverSave)
                    .with(MessageBannerProperties.ON_SECONDARY_ACTION, () -> {
                        if (generation == mGeneration && isEnabled()
                                && submission.isCurrent().getAsBoolean()) {
                            ViumPasswordDataProvider.blockSite(mTab.getProfile(), submission.sourceUrl(),
                                    success -> {
                                        if (!success) Toast.makeText(context, R.string.try_again, Toast.LENGTH_LONG).show();
                                    });
                        }
                        dismissMessage();
                    });
        }
        mMessage = model.build();
        updateCredentialUi();
        dispatcher.enqueueWindowScopedMessage(mMessage, false);
    }

    @Override
    public void onFillRequested(FillRequest request) {
        if (mSheet != null || !isEnabled() || !request.isCurrent().getAsBoolean()) return;
        int generation = mGeneration;
        ViumPasswordDataProvider.querySite(mTab.getProfile(), request.pageUrl(), result -> {
            if (generation != mGeneration || !result.success() || result.credentials().isEmpty()
                    || !isEnabled() || !request.isCurrent().getAsBoolean() || mSheet != null) return;
            var window = mTab.getWindowAndroid();
            if (window == null || mTab.isHidden()) return;
            var controller = BottomSheetControllerProvider.from(window);
            var context = window.getContext().get();
            if (controller == null || context == null) return;
            var credentials = new ArrayList<CredentialBase>();
            String origin = new GURL(request.pageUrl()).getOrigin().getSpec();
            for (var stored : result.credentials()) {
                credentials.add(new Credential.Builder().setUsername(stored.getUsername())
                        .setFormattedUsername(stored.getUsername()).setPassword(stored.getPassword())
                        .setOriginUrl(origin).setDisplayName(origin).setMatchType(GetLoginMatchType.EXACT)
                        .build());
            }
            var sheet = new TouchToFillPasswordManagerCoordinator();
            mFillRequest = request;
            mSheet = sheet;
            updateCredentialUi();
            sheet.initialize(context, mTab.getProfile(), controller, this,
                    new BottomSheetFocusHelper(controller, window));
            sheet.showCredentials(new GURL(request.pageUrl()), origin, true, credentials,
                    false, false, false);
        });
    }

    @Override
    public void onCredentialSelected(Credential credential) {
        var request = mFillRequest;
        if (request != null && isEnabled() && request.isCurrent().getAsBoolean()) {
            request.fill().accept(new PageCredentialDelegate.Login(credential.getUsername(),
                    credential.getPassword()));
        }
        dismissSheet();
    }

    @Override
    public void onWebAuthnCredentialSelected(WebauthnCredential credential) {
        dismissSheet();
    }

    @Override
    public void onDismissed() {
        dismissSheet();
    }

    @Override
    public void onManagePasswordsSelected(boolean passkeysShown) {
        var window = mTab.getWindowAndroid();
        dismissSheet();
        if (window == null) return;
        var dialogs = window.getModalDialogManager();
        if (dialogs == null) return;
        PasswordManagerLauncher.showPasswordSettings(mTab.getContext(), mTab.getProfile(),
                ManagePasswordsReferrer.TOUCH_TO_FILL, dialogs, false);
    }

    @Override
    public void onHybridSignInSelected() {
        dismissSheet();
    }

    @Override
    public void onShowMorePasskeysSelected() {
        dismissSheet();
    }

    private void updateCredentialUi() {
        if (!mTab.isDestroyed()) {
            mTab.getPageSession().setCredentialUiVisible(mMessage != null || mSheet != null);
        }
    }

    private void dismissSheet() {
        var sheet = mSheet;
        mSheet = null;
        mFillRequest = null;
        if (sheet != null) {
            sheet.cleanUp();
            updateCredentialUi();
        }
    }

    private void dismissMessage() {
        mMessageSequence++;
        var message = mMessage;
        var dispatcher = mDispatcher;
        mMessage = null;
        mDispatcher = null;
        if (message != null && dispatcher != null) {
            dispatcher.dismissMessage(message, DismissReason.DISMISSED_BY_FEATURE);
            updateCredentialUi();
        }
    }

    private void invalidate() {
        mGeneration++;
        dismissSheet();
        dismissMessage();
    }

    @Override
    public void onPrimaryNavigationStarted(Tab tab, TabNavigation navigation) {
        if (!navigation.sameDocument()) invalidate();
    }

    @Override
    public void onHidden(Tab tab, int type) {
        invalidate();
    }

    @Override
    public void onDestroyed(Tab tab) {
        invalidate();
        tab.removeObserver(this);
    }
}
