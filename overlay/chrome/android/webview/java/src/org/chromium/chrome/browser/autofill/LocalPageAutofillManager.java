package org.chromium.chrome.browser.autofill;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.autofill.editors.address.AddressEditorCoordinator;
import org.chromium.chrome.browser.device_reauth.BiometricStatus;
import org.chromium.chrome.browser.device_reauth.DeviceAuthSource;
import org.chromium.chrome.browser.device_reauth.ReauthenticatorBridge;
import org.chromium.chrome.browser.engine.PageAutofillDelegate;
import org.chromium.chrome.browser.keyboard_accessory.ManualFillingComponent;
import org.chromium.chrome.browser.keyboard_accessory.ManualFillingComponentSupplier;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.components.autofill.Acceptability;
import org.chromium.components.autofill.AutofillDelegate;
import org.chromium.components.autofill.AutofillPopup;
import org.chromium.components.autofill.AutofillProfile;
import org.chromium.components.autofill.AutofillSuggestion;
import org.chromium.components.autofill.FieldType;
import org.chromium.components.autofill.SuggestionType;
import org.chromium.ui.DropdownItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NullMarked
public final class LocalPageAutofillManager implements PageAutofillDelegate, AutofillDelegate, TabObserver {
    @ServiceImpl(LocalPageAutofillManagerFactory.class)
    public static final class Factory implements LocalPageAutofillManagerFactory {
        @Override
        public PageAutofillDelegate create(Tab tab) {
            return new LocalPageAutofillManager(tab);
        }
    }

    private record Choice(String guid, boolean payment) {}

    private static final Map<String, Integer> ADDRESS_FIELDS = Map.ofEntries(
            Map.entry("name", FieldType.NAME_FULL), Map.entry("given-name", FieldType.NAME_FIRST),
            Map.entry("additional-name", FieldType.NAME_MIDDLE), Map.entry("family-name", FieldType.NAME_LAST),
            Map.entry("organization", FieldType.COMPANY_NAME), Map.entry("street-address", FieldType.ADDRESS_HOME_STREET_ADDRESS),
            Map.entry("address-line1", FieldType.ADDRESS_HOME_LINE1), Map.entry("address-line2", FieldType.ADDRESS_HOME_LINE2),
            Map.entry("address-line3", FieldType.ADDRESS_HOME_LINE3), Map.entry("address-level1", FieldType.ADDRESS_HOME_STATE),
            Map.entry("address-level2", FieldType.ADDRESS_HOME_CITY), Map.entry("address-level3", FieldType.ADDRESS_HOME_DEPENDENT_LOCALITY),
            Map.entry("postal-code", FieldType.ADDRESS_HOME_ZIP), Map.entry("country", FieldType.ADDRESS_HOME_COUNTRY),
            Map.entry("country-name", FieldType.ADDRESS_HOME_COUNTRY), Map.entry("tel", FieldType.PHONE_HOME_WHOLE_NUMBER),
            Map.entry("honorific-prefix", FieldType.NAME_HONORIFIC_PREFIX),
            Map.entry("tel-national", FieldType.PHONE_HOME_CITY_AND_NUMBER),
            Map.entry("tel-country-code", FieldType.PHONE_HOME_COUNTRY_CODE),
            Map.entry("tel-area-code", FieldType.PHONE_HOME_CITY_CODE),
            Map.entry("tel-local", FieldType.PHONE_HOME_NUMBER),
            Map.entry("tel-local-prefix", FieldType.PHONE_HOME_NUMBER_PREFIX),
            Map.entry("tel-local-suffix", FieldType.PHONE_HOME_NUMBER_SUFFIX),
            Map.entry("email", FieldType.EMAIL_ADDRESS));

    private final Tab mTab;
    private @Nullable AddressEditorCoordinator mAddressEditor;
    private @Nullable ManualFillingComponent mComponent;
    private @Nullable View mAnchor;
    private @Nullable AutofillPopup mPopup;
    private @Nullable FillRequest mRequest;
    private @Nullable ReauthenticatorBridge mAuthenticator;
    private @Nullable PersonalDataManager mPendingDataManager;
    private PersonalDataManager.@Nullable PersonalDataManagerObserver mDataObserver;
    private List<Choice> mChoices = List.of();
    private int mGeneration;

    private LocalPageAutofillManager(Tab tab) {
        mTab = tab;
        tab.addObserver(this);
    }

    private boolean isCurrent(FillRequest request) {
        return !mTab.isDestroyed() && !mTab.isClosing() && mTab.isUserInteractable()
                && !mTab.isOffTheRecord() && mTab.getProfile().isLocalProfile()
                && request.isCurrent().getAsBoolean();
    }

    private PersonalDataManager data() {
        return PersonalDataManagerFactory.getForProfile(mTab.getProfile());
    }

    @Override
    public void onFillRequested(FillRequest request) {
        onFillDismissed();
        if (!isCurrent(request)) return;
        var manager = data();
        boolean payment = request.field().startsWith("cc-");
        if (!(payment ? manager.isAutofillPaymentMethodsEnabled() : manager.isAutofillProfileEnabled())) return;
        if (!manager.isDataLoaded()) {
            mPendingDataManager = manager;
            PersonalDataManager.PersonalDataManagerObserver observer =
                    () -> PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                        if (mPendingDataManager == manager && manager.isDataLoaded()) {
                            removeDataObserver();
                            if (isCurrent(request)) showSuggestions(request, manager, payment);
                        }
                    });
            mDataObserver = observer;
            if (!manager.registerDataObserver(observer)) return;
            removeDataObserver();
        }
        showSuggestions(request, manager, payment);
    }

    private void showSuggestions(FillRequest request, PersonalDataManager manager, boolean payment) {
        if (!isCurrent(request)) return;
        var window = mTab.getWindowAndroid();
        var supplier = window == null ? null : ManualFillingComponentSupplier.from(window);
        var component = supplier == null ? null : supplier.get();
        var surface = mTab.getPageSession().getSurface();
        boolean embedded = surface instanceof android.view.SurfaceView;
        if (!embedded && component == null) return;
        var choices = new ArrayList<Choice>();
        var suggestions = new ArrayList<AutofillSuggestion>();
        if (payment) {
            for (var card : manager.getCreditCardsToSuggest()) {
                if (!card.getIsLocal() || !card.hasValidCreditCardExpirationDate()) continue;
                String label = card.getNetworkAndLastFourDigits();
                if (label.isEmpty()) continue;
                choices.add(new Choice(card.getGUID(), true));
                suggestions.add(suggestion(label, card.getName(), card.getIssuerIconDrawableId(),
                        SuggestionType.CREDIT_CARD_ENTRY, suggestions.size()));
            }
        } else {
            Integer fieldType = ADDRESS_FIELDS.get(request.field());
            if (fieldType == null) return;
            for (var profile : manager.getProfilesToSuggest()) {
                String label = manager.getProfileValueForAutofill(profile.getGUID(), fieldType,
                        "country".equals(request.field()));
                if (label.isEmpty()) continue;
                String details = profile.getInfo(FieldType.NAME_FULL);
                if (label.equals(details)) details = profile.getInfo(FieldType.ADDRESS_HOME_STREET_ADDRESS);
                choices.add(new Choice(profile.getGUID(), false));
                suggestions.add(suggestion(label, details, DropdownItem.NO_ICON,
                        SuggestionType.ADDRESS_ENTRY, suggestions.size()));
            }
        }
        if (choices.isEmpty()) return;
        mRequest = request;
        mChoices = List.copyOf(choices);
        if (embedded && surface != null) {
            showEmbeddedSuggestions(request, surface, suggestions);
            return;
        }
        if (component == null) return;
        mComponent = component;
        component.setFieldBounds(request.bounds());
        component.setSuggestions(suggestions, this);
        component.show(true, true);
    }

    private void showEmbeddedSuggestions(
            FillRequest request, View surface, List<AutofillSuggestion> suggestions) {
        var window = mTab.getWindowAndroid();
        var activity = window == null ? null : window.getActivity().get();
        if (activity == null || !surface.isShown() || activity.isFinishing() || activity.isDestroyed()) return;
        FrameLayout content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        int[] offset = new int[2];
        int[] origin = new int[2];
        surface.getLocationInWindow(offset);
        content.getLocationInWindow(origin);
        var bounds = new android.graphics.RectF(request.bounds());
        float density = surface.getResources().getDisplayMetrics().density;
        bounds.set(bounds.left * density, bounds.top * density,
                bounds.right * density, bounds.bottom * density);
        if (!bounds.intersect(0, 0, surface.getWidth(), surface.getHeight())) return;
        var layout = new FrameLayout.LayoutParams(
                Math.max(1, Math.round(bounds.width())), Math.max(1, Math.round(bounds.height())));
        layout.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        layout.leftMargin = offset[0] - origin[0] + Math.round(bounds.left);
        layout.topMargin = offset[1] - origin[1] + Math.round(bounds.top);
        var anchor = new View(activity);
        mAnchor = anchor;
        anchor.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        anchor.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                    int oldL, int oldT, int oldR, int oldB) {
                v.removeOnLayoutChangeListener(this);
                if (mAnchor != v || mRequest != request || !isCurrent(request)) return;
                var popup = new AutofillPopup(activity, v, LocalPageAutofillManager.this);
                mPopup = popup;
                popup.setFocusable(false);
                var items = new AutofillPopup.AutofillDropdownItem[suggestions.size()];
                for (int i = 0; i < items.length; ++i) {
                    var item = suggestions.get(i);
                    items[i] = new AutofillPopup.AutofillDropdownItem(
                            org.chromium.build.NullUtil.assumeNonNull(item.getLabel()), item.getSublabel());
                }
                popup.filterAndShow(items, surface.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            }
        });
        content.addView(anchor, layout);
    }

    private static AutofillSuggestion suggestion(String label, String details, int icon,
            @SuggestionType int type, int index) {
        return new AutofillSuggestion.Builder().setLabel(label).setSubLabel(details)
                .setIconId(icon == 0 ? DropdownItem.NO_ICON : icon)
                .setSuggestionType(type).setOriginalIndex(index)
                .setAcceptability(Acceptability.SELECTABLE_AND_ACCEPTABLE).build();
    }

    @Override
    public void suggestionAccepted(int index) {
        var request = mRequest;
        if (request == null || index < 0 || index >= mChoices.size() || !isCurrent(request)) {
            onFillDismissed();
            return;
        }
        Choice choice = mChoices.get(index);
        clearSuggestions();
        if (!choice.payment()) {
            fillAddress(request, choice.guid());
            return;
        }
        if (!data().isPaymentMethodsMandatoryReauthEnabled()) {
            fillCard(request, choice.guid());
            return;
        }
        var window = mTab.getWindowAndroid();
        var activity = window == null ? null : window.getActivity().get();
        if (activity == null) return;
        var authenticator = ReauthenticatorBridge.create(activity, mTab.getProfile(), DeviceAuthSource.AUTOFILL);
        if (authenticator.getBiometricAvailabilityStatus() == BiometricStatus.UNAVAILABLE) {
            authenticator.destroy();
            return;
        }
        int generation = mGeneration;
        mAuthenticator = authenticator;
        authenticator.reauthenticate(success -> {
            if (mAuthenticator != authenticator) return;
            mAuthenticator = null;
            authenticator.destroy();
            if (success) {
                fillAuthenticatedCard(request, choice.guid(), generation,
                        SystemClock.elapsedRealtime() + 2000);
            }
        });
    }

    private void fillAuthenticatedCard(FillRequest request, String guid, int generation,
            long deadline) {
        if (generation != mGeneration || mTab.isDestroyed() || mTab.isClosing()) return;
        if (isCurrent(request)) {
            fillCard(request, guid);
            return;
        }
        if (SystemClock.elapsedRealtime() < deadline) {
            PostTask.postDelayedTask(TaskTraits.UI_DEFAULT,
                    () -> fillAuthenticatedCard(request, guid, generation, deadline), 100);
        }
    }

    @Override
    public void onAddressSubmitted(Map<String, String> fields) {
        if (mTab.isDestroyed() || mTab.isClosing() || !mTab.isUserInteractable()
                || mTab.isOffTheRecord() || !mTab.getProfile().isLocalProfile()
                || (mAddressEditor != null && mAddressEditor.isShowing())) return;
        var manager = data();
        if (!manager.isDataLoaded() || !manager.isAutofillProfileEnabled()) return;
        var window = mTab.getWindowAndroid();
        var activity = window == null ? null : window.getActivity().get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        String name = fields.getOrDefault("name", "");
        if (name.isEmpty()) {
            name = (fields.getOrDefault("given-name", "") + " "
                    + fields.getOrDefault("family-name", "")).trim();
        }
        String street = fields.getOrDefault("street-address", "");
        if (street.isEmpty()) {
            street = String.join("\n", fields.getOrDefault("address-line1", ""),
                    fields.getOrDefault("address-line2", ""), fields.getOrDefault("address-line3", "")).trim();
        }
        if (name.isEmpty() || street.isEmpty() || !fields.containsKey("address-level2")
                || !fields.containsKey("postal-code")) return;
        String country = fields.getOrDefault("country", manager.getDefaultCountryCodeForNewAddress())
                .toUpperCase(java.util.Locale.ROOT);
        if (!country.matches("[A-Z]{2}")) return;
        AutofillProfile existing = null;
        for (var candidate : manager.getProfilesForSettings()) {
            if (!candidate.getInfo(FieldType.NAME_FULL).equalsIgnoreCase(name)
                    || !candidate.getInfo(FieldType.ADDRESS_HOME_STREET_ADDRESS).equalsIgnoreCase(street)
                    || !candidate.getInfo(FieldType.ADDRESS_HOME_COUNTRY).equalsIgnoreCase(country)
                    || !candidate.getInfo(FieldType.ADDRESS_HOME_ZIP).equalsIgnoreCase(fields.get("postal-code"))) {
                continue;
            }
            if (existing != null) return;
            existing = candidate;
        }
        var address = existing == null ? AutofillProfile.builder().build() : new AutofillProfile(existing);
        address.setFullName(name);
        address.setStreetAddress(street);
        address.setInfo(FieldType.ADDRESS_HOME_COUNTRY, country);
        boolean changed = existing == null;
        for (String key : List.of("address-level1", "address-level2", "address-level3",
                "postal-code", "organization", "email", "tel")) {
            String value = fields.get(key);
            Integer type = ADDRESS_FIELDS.get(key);
            if (value == null || type == null || value.equals(address.getInfo(type))) continue;
            address.setInfo(type, value);
            changed = true;
        }
        if (!changed) return;
        mAddressEditor = new AddressEditorCoordinator(
                activity, new AddressEditorCoordinator.Delegate() {
                    @Override
                    public void onCancel() {
                        mAddressEditor = null;
                    }

                    @Override
                    public void onDone(AutofillAddress result) {
                        mAddressEditor = null;
                    }
                }, mTab.getProfile(),
                new AutofillAddress(activity, address, manager),
                existing == null ? SaveUpdateAddressProfilePromptMode.SAVE_NEW_PROFILE
                                 : SaveUpdateAddressProfilePromptMode.UPDATE_PROFILE,
                true);
        mAddressEditor.showEditorDialog();
    }

    private void fillAddress(FillRequest request, String guid) {
        if (!isCurrent(request) || !data().isAutofillProfileEnabled()) return;
        var manager = data();
        var values = new HashMap<String, String>();
        for (String field : request.fields()) {
            Integer type = ADDRESS_FIELDS.get(field);
            if (type == null) continue;
            String value = manager.getProfileValueForAutofill(guid, type, field.equals("country"));
            if (!value.isEmpty()) values.put(field, value);
        }
        if (!values.isEmpty()) {
            request.fill().accept(values);
            manager.recordAndLogProfileUse(guid);
        }
    }

    private void fillCard(FillRequest request, String guid) {
        if (!isCurrent(request) || !data().isAutofillPaymentMethodsEnabled()) return;
        var manager = data();
        var card = manager.getCreditCard(guid);
        if (card == null || !card.getIsLocal() || !card.hasValidCreditCardExpirationDate()) return;
        var values = new HashMap<String, String>();
        String month = card.getMonth();
        if (month.length() == 1) month = "0" + month;
        for (String field : request.fields()) {
            String value = switch (field) {
                case "cc-name" -> card.getName();
                case "cc-number" -> card.getNumber();
                case "cc-exp-month" -> month;
                case "cc-exp-year" -> card.getYear();
                case "cc-exp" -> month + "/" + card.getYear();
                case "cc-csc" -> manager.isPaymentCvcStorageEnabled() ? card.getCvc() : "";
                default -> "";
            };
            if (!value.isEmpty()) values.put(field, value);
        }
        if (!values.isEmpty()) {
            request.fill().accept(values);
            manager.recordAndLogCreditCardUse(guid);
        }
    }

    private void clearSuggestions() {
        var component = mComponent;
        mComponent = null;
        mRequest = null;
        mChoices = List.of();
        var popup = mPopup;
        mPopup = null;
        if (popup != null) popup.dismiss();
        var anchor = mAnchor;
        mAnchor = null;
        if (anchor != null && anchor.getParent() instanceof ViewGroup parent) parent.removeView(anchor);
        if (component != null) {
            component.setSuggestions(List.of(), this);
            component.hide();
        }
    }

    private void removeDataObserver() {
        var manager = mPendingDataManager;
        var observer = mDataObserver;
        mPendingDataManager = null;
        mDataObserver = null;
        if (manager != null && observer != null) manager.unregisterDataObserver(observer);
    }

    @Override
    public void onFillDismissed() {
        mGeneration++;
        removeDataObserver();
        clearSuggestions();
        var authenticator = mAuthenticator;
        mAuthenticator = null;
        if (authenticator != null) authenticator.destroy();
    }

    @Override
    public void dismissed() {
        if (mRequest != null) onFillDismissed();
    }

    @Override
    public void deleteSuggestion(int index) {}

    @Override
    public void accessibilityFocusCleared() {}

    @Override
    public void onHidden(Tab tab, int type) {
        onFillDismissed();
    }

    @Override
    public void onDestroyed(Tab tab) {
        if (mAddressEditor != null && mAddressEditor.isShowing()) mAddressEditor.dismiss();
        mAddressEditor = null;
        onFillDismissed();
        tab.removeObserver(this);
    }
}
