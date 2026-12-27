package org.chromium.chrome.browser.translate;

import android.content.Context;
import android.os.Build;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextLanguage;
import android.view.translation.TranslationCapability;

import androidx.annotation.RequiresApi;

import org.json.JSONException;
import org.json.JSONObject;

import org.jni_zero.CalledByNative;
import org.jni_zero.JNINamespace;
import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.base.ObserverList;
import org.chromium.base.UserData;
import org.chromium.base.library_loader.LibraryLoader;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.ProfileManager;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabNavigation;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.components.user_prefs.UserPrefs;
import org.chromium.ui.base.WindowAndroid;
import org.chromium.url.GURL;

import java.util.List;
import java.util.Locale;

@JNINamespace("vium")
@NullMarked
public final class ViumPageTranslation
        implements UserData, TabObserver, TranslateBridge.LocalPageBindings {
    @ServiceImpl(TranslateBridge.LocalPageProvider.class)
    public static final class Provider implements TranslateBridge.LocalPageProvider {
        @Override
        public TranslateBridge.LocalPageBindings getForTab(Tab tab) {
            return attachToTab(tab);
        }
    }
    private static final String EXCLUDED =
            "script,style,noscript,template,input,textarea,select,button," +
            "[contenteditable]:not([contenteditable=false]),[translate=no],.notranslate," +
            "[hidden],[aria-hidden=true]";
    static final String ELIGIBLE =
            "node=>node.parentElement && node.data.trim() && " +
            "!node.parentElement.closest(" + JSONObject.quote(EXCLUDED) + ")";
    static final String DETECT_SCRIPT = """
            (() => {
              const root=document.documentElement;
              if (!root || !document.body) return null;
              const collect=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
              const eligible=%s;
              let sample='', node;
              while (sample.length<8192 && (node=collect.nextNode())) {
                if (eligible(node)) sample+=' '+node.data.slice(0,8192-sample.length);
              }
              return {lang:root.lang||'',sample:sample.slice(0,8192),
                noTranslate:root.translate===false || Array.from(document.querySelectorAll('meta')).some(
                   m=>m.name.toLowerCase()==='google' && m.content.toLowerCase()==='notranslate')};
            })()
            """.formatted(ELIGIBLE);

    private final Tab mTab;
    private final ObserverList<TranslationObserver> mObservers = new ObserverList<>();
    private @Nullable PlatformDocumentTranslator mDocument;
    private List<TranslationCapability> mCapabilities = List.of();
    private boolean mCapabilitiesKnown;
    private long mNativeHandle;
    private int mSequence;
    private String mUrl = "";
    private String mSourceLanguage = "";
    private boolean mDocumentReady;
    private boolean mManualRequest;
    private boolean mDetecting;
    private boolean mDestroyed;
    private boolean mNavigationPending;
    private @Nullable String mInitialTarget;
    private boolean mInitialAutoTranslate;

    private ViumPageTranslation(Tab tab) {
        mTab = tab;
        tab.addObserver(this);
    }

    public static ViumPageTranslation attachToTab(Tab tab) {
        var host = tab.getUserDataHost();
        ViumPageTranslation helper = host.getUserData(ViumPageTranslation.class);
        if (helper != null) return helper;
        return host.setUserData(ViumPageTranslation.class, new ViumPageTranslation(tab));
    }

    private boolean ensureNative() {
        if (mDestroyed || !LibraryLoader.getInstance().isInitialized()) return false;
        if (mNativeHandle != 0) return true;
        if (!UserPrefs.areNativePrefsLoaded(mTab.getProfile())) return false;
        String directory = ProfileManager.requireLocalOriginalProfileDirectory(
                mTab.getProfile()).getAbsolutePath();
        mNativeHandle = ViumPageTranslationJni.get().create(this, directory, mTab.isOffTheRecord());
        mDocument = new PlatformDocumentTranslator(mTab.getContext(), mTab.getPageSession(), () -> mUrl);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PlatformDocumentTranslator.loadCapabilities(mTab.getContext(), capabilities -> {
                if (!mDestroyed) {
                    mCapabilities = capabilities;
                    mCapabilitiesKnown = true;
                }
            });
        }
        ViumPageTranslationJni.get().navigate(mNativeHandle, mSequence, mUrl, false);
        if (mInitialTarget != null) {
            ViumPageTranslationJni.get().setPredefinedTarget(mNativeHandle, mInitialTarget, mInitialAutoTranslate);
        }
        ViumPageTranslationJni.get().setVisible(mNativeHandle, !mTab.isHidden());
        return true;
    }

    @Override
    public void onPrimaryNavigationStarted(Tab tab, TabNavigation navigation) {
        if (navigation.sameDocument()) return;
        mNavigationPending = true;
        resetDocument("");
    }

    @Override
    public void onPrimaryNavigationFinished(Tab tab, TabNavigation navigation) {
        if (!navigation.committed()) return;
        if (navigation.sameDocument()) {
            mUrl = navigation.url().getSpec();
            return;
        }
        mNavigationPending = false;
        resetDocument(navigation.errorPage() || navigation.failed() ? "" : navigation.url().getSpec());
        int sequence = mSequence;
        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
            if (!mDestroyed && sequence == mSequence && !mTab.isLoading()) detectLanguage();
        });
    }

    private void resetDocument(String url) {
        mSequence++;
        mUrl = url;
        mSourceLanguage = "";
        mDocumentReady = false;
        mManualRequest = false;
        mDetecting = false;
        if (mDocument != null) mDocument.abandon();
        if (mNativeHandle != 0) {
            ViumPageTranslationJni.get().navigate(mNativeHandle, mSequence, mUrl, false);
        }
    }

    @Override
    public void onPageLoadFinished(Tab tab, GURL url) {
        if (mDestroyed || tab.isNativePage() || !url.getSpec().equals(tab.getPageSession().getLastCommittedPageUrl())) return;
        if (!url.getSpec().equals(mUrl)) resetDocument(url.getSpec());
        detectLanguage();
    }

    @Override
    public void onPageLoadFailed(Tab tab, int errorCode) {
        mNavigationPending = false;
        resetDocument("");
    }

    @Override
    public void onShown(Tab tab, int type) {
        if (!ensureNative()) return;
        ViumPageTranslationJni.get().setVisible(mNativeHandle, true);
        if (!tab.isLoading() && !tab.isNativePage()) {
            String url = tab.getPageSession().getLastCommittedPageUrl();
            if (url != null && !url.equals(mUrl)) resetDocument(url);
            detectLanguage();
            if (mDocumentReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                refreshCapabilities();
            }
        }
    }

    @Override
    public void onHidden(Tab tab, int type) {
        if (mNativeHandle != 0) ViumPageTranslationJni.get().setVisible(mNativeHandle, false);
    }

    private void detectLanguage() {
        if (mDocumentReady || mDetecting || mUrl.isEmpty() || !ensureNative() || mNavigationPending) return;
        GURL url = new GURL(mUrl);
        if (!"http".equals(url.getScheme()) && !"https".equals(url.getScheme())) return;
        int sequence = mSequence;
        mDetecting = true;
        mTab.getPageSession().evaluatePageScript(mUrl, DETECT_SCRIPT, value -> {
            if (!isCurrent(sequence)) return;
            if (value == null || "null".equals(value)) {
                mDetecting = false;
                return;
            }
            try {
                JSONObject document = new JSONObject(value);
                String html = languageTag(document.optString("lang"));
                String sample = document.optString("sample");
                boolean canOffer = !sample.isBlank() && !document.optBoolean("noTranslate");
                if (mTab.isOffTheRecord() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    finishDetection(sequence, html, html, canOffer);
                } else {
                    Context context = mTab.getContext().getApplicationContext();
                    PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
                        String source = detectTextLanguage(context, sample, html);
                        PostTask.postTask(TaskTraits.UI_DEFAULT, () -> finishDetection(sequence, source, html, canOffer));
                    });
                }
            } catch (JSONException e) {
                mDetecting = false;
            }
        });
    }

    private static String languageTag(String code) {
        Locale locale = Locale.forLanguageTag(code);
        String language = locale.getLanguage();
        if (language.length() < 2 || language.length() > 3) return "";
        if ("zh".equals(language)) {
            if ("Hant".equals(locale.getScript()) || "TW".equals(locale.getCountry())
                    || "HK".equals(locale.getCountry())) return "zh-TW";
            return "zh-CN";
        }
        return language;
    }

    static String detectTextLanguage(Context context, String text, String fallback) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !text.isBlank()) {
            var manager = context.getSystemService(TextClassificationManager.class);
            if (manager != null) {
                try {
                    TextLanguage result = manager.getTextClassifier().detectLanguage(
                            new TextLanguage.Request.Builder(text).build());
                    if (result.getLocaleHypothesisCount() > 0 && result.getConfidenceScore(result.getLocale(0)) >= 0.6f) {
                        String language = languageTag(result.getLocale(0).toLanguageTag());
                        if (!language.isEmpty() && !"und".equals(language)) return language;
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        return fallback;
    }

    private boolean isCurrent(int sequence) {
        return !mDestroyed && mNativeHandle != 0 && sequence == mSequence;
    }

    private void finishDetection(int sequence, String source, String html, boolean canOffer) {
        if (!isCurrent(sequence)) return;
        mSourceLanguage = source;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PlatformDocumentTranslator.loadCapabilities(mTab.getContext(), capabilities -> {
                if (!isCurrent(sequence)) return;
                mCapabilities = capabilities;
                mCapabilitiesKnown = true;
                boolean supportsTarget = !source.isEmpty()
                        && PlatformDocumentTranslator.supportsPair(capabilities, source,
                                TranslateBridge.getTargetLanguage(mTab.getProfile()));
                deliverLanguage(sequence, source, html, canOffer && supportsTarget);
            });
        } else {
            deliverLanguage(sequence, source, html, false);
        }
    }

    private void deliverLanguage(int sequence, String source, String html, boolean canOffer) {
        mDetecting = false;
        mDocumentReady = true;
        ViumPageTranslationJni.get().determineLanguage(mNativeHandle, sequence, source, html, canOffer);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private void refreshCapabilities() {
        int sequence = mSequence;
        PlatformDocumentTranslator.loadCapabilities(mTab.getContext(), capabilities -> {
            if (isCurrent(sequence)) {
                mCapabilities = capabilities;
                mCapabilitiesKnown = true;
            }
        });
    }

    @Override
    public boolean canManuallyTranslate(boolean menuLogging) {
        if (mTab.isNativePage() || !ensureNative()) return false;
        if (!mDocumentReady && !mTab.isLoading() && !mNavigationPending) {
            String url = mTab.getPageSession().getLastCommittedPageUrl();
            if (url != null && !url.equals(mUrl)) resetDocument(url);
            detectLanguage();
        }
        if (mDocumentReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) refreshCapabilities();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && !mTab.isOffTheRecord() && (mSourceLanguage.isEmpty()
                || PlatformDocumentTranslator.modelLanguage(mSourceLanguage) != null)) {
            return ViumPageTranslationJni.get().canManuallyTranslate(mNativeHandle, menuLogging);
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (mCapabilitiesKnown && !PlatformDocumentTranslator.supportsSource(mCapabilities, mSourceLanguage)) return false;
        if (!mCapabilitiesKnown && mTab.getContext().getSystemService(android.view.translation.TranslationManager.class) == null) return false;
        return ViumPageTranslationJni.get().canManuallyTranslate(mNativeHandle, menuLogging);
    }

    @Override
    public void manualTranslate() {
        if (canManuallyTranslate(false)) {
            mManualRequest = true;
            ViumPageTranslationJni.get().manualTranslate(mNativeHandle);
        }
    }

    @Override
    public boolean shouldShowManualTranslateIph() {
        return canManuallyTranslate(false)
                && ViumPageTranslationJni.get().shouldShowManualTranslateIph(mNativeHandle);
    }

    @Override
    public void setPredefinedTarget(String target, boolean autoTranslate) {
        mInitialTarget = target;
        mInitialAutoTranslate = autoTranslate;
        if (ensureNative()) ViumPageTranslationJni.get().setPredefinedTarget(mNativeHandle, target, autoTranslate);
    }

    @Override
    public String getCurrentLanguage() {
        return mNativeHandle == 0 ? mSourceLanguage : ViumPageTranslationJni.get().getCurrentLanguage(mNativeHandle);
    }

    @Override
    public String getHtmlLanguage() {
        return mNativeHandle == 0 ? "" : ViumPageTranslationJni.get().getHtmlLanguage(mNativeHandle);
    }

    @Override
    public boolean isPageTranslated() {
        return mNativeHandle != 0 && ViumPageTranslationJni.get().isPageTranslated(mNativeHandle);
    }

    @Override
    public void addObserver(TranslationObserver observer) { mObservers.addObserver(observer); }
    @Override
    public void removeObserver(TranslationObserver observer) { mObservers.removeObserver(observer); }

    @CalledByNative
    private @Nullable WindowAndroid getWindow() {
        return mTab.isHidden() ? null : mTab.getWindowAndroid();
    }

    @CalledByNative
    private void translateDocument(int sequence, @JniType("std::string") String source,
            @JniType("std::string") String target) {
        if (!isCurrent(sequence)) return;
        String actualSource = "und".equals(source) || source.isEmpty() ? mSourceLanguage : source;
        if (mDocument == null) {
            finishTranslation(sequence, actualSource, target, PlatformDocumentTranslator.INITIALIZATION_ERROR);
            return;
        }
        PlatformDocumentTranslator.loadCapabilities(mTab.getContext(), capabilities -> {
            var document = mDocument;
            if (!isCurrent(sequence) || document == null) return;
            mCapabilities = capabilities;
            boolean manual = mManualRequest;
            mManualRequest = false;
            boolean local = !mTab.isOffTheRecord()
                    && PlatformDocumentTranslator.modelLanguage(actualSource) != null
                    && PlatformDocumentTranslator.modelLanguage(target) != null;
            if (manual && !local && !mTab.isHidden() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && !PlatformDocumentTranslator.supportsPair(capabilities, actualSource, target)
                    && PlatformDocumentTranslator.openSettingsForPair(mTab.getContext(), capabilities, actualSource, target)) {
                finishTranslation(sequence, actualSource, target, PlatformDocumentTranslator.UNSUPPORTED_LANGUAGE);
                return;
            }
            document.translate(actualSource, target, capabilities, () -> {
                var window = getWindow();
                return manual && window != null && isCurrent(sequence)
                        ? window.getActivity().get() : null;
            }, local,
                    error -> finishTranslation(sequence, actualSource, target, error));
        });
    }

    private void finishTranslation(int sequence, String source, String target, int error) {
        if (isCurrent(sequence)) ViumPageTranslationJni.get().finishTranslation(mNativeHandle, sequence, source, target, error);
    }

    @CalledByNative
    private void revertDocument(int sequence) {
        if (isCurrent(sequence) && mDocument != null) {
            mDocument.revert(() -> {});
        }
    }

    @CalledByNative
    private void onTranslatedStateChanged() {
        for (var observer : mObservers) observer.onIsPageTranslatedChanged(mTab);
    }

    @CalledByNative
    private void onTranslationFinished(@JniType("std::string") String source,
            @JniType("std::string") String target, int error) {
        for (var observer : mObservers) observer.onPageTranslated(source, target, error);
    }

    @Override
    public void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        mTab.removeObserver(this);
        if (mDocument != null) mDocument.abandon();
        mDocument = null;
        mObservers.clear();
        if (mNativeHandle != 0) {
            long handle = mNativeHandle;
            mNativeHandle = 0;
            ViumPageTranslationJni.get().destroy(handle);
        }
    }

    @NativeMethods
    interface Natives {
        void runModelTask(Runnable task);
        long create(ViumPageTranslation peer, @JniType("std::string") String directory, boolean incognito);
        void destroy(long handle);
        void navigate(long handle, int sequence, @JniType("std::string") String url, boolean link);
        void setVisible(long handle, boolean visible);
        void determineLanguage(long handle, int sequence, @JniType("std::string") String source,
                @JniType("std::string") String html, boolean canOffer);
        boolean canManuallyTranslate(long handle, boolean menuLogging);
        boolean shouldShowManualTranslateIph(long handle);
        void manualTranslate(long handle);
        void setPredefinedTarget(long handle, @JniType("std::string") String target, boolean autoTranslate);
        void finishTranslation(long handle, int sequence, @JniType("std::string") String source,
                @JniType("std::string") String target, int error);
        @JniType("std::string") String getCurrentLanguage(long handle);
        @JniType("std::string") String getHtmlLanguage(long handle);
        boolean isPageTranslated(long handle);
    }
}
