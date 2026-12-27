package org.chromium.chrome.browser.translate;

import org.jni_zero.JniType;
import org.jni_zero.NativeMethods;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.content_public.browser.WebContents;

@NullMarked
@ServiceImpl(TranslateBridge.ChromiumPageBindings.class)
public final class ChromiumTranslatePageBindings implements TranslateBridge.ChromiumPageBindings {
    @Override
    public long addTranslationObserver(WebContents contents, TranslationObserver observer) {
        return ChromiumTranslatePageBindingsJni.get().addTranslationObserver(contents, observer);
    }

    @Override
    public void removeTranslationObserver(WebContents contents, long observer) {
        ChromiumTranslatePageBindingsJni.get().removeTranslationObserver(contents, observer);
    }

    @Override
    public void manualTranslateWhenReady(WebContents contents) {
        ChromiumTranslatePageBindingsJni.get().manualTranslateWhenReady(contents);
    }

    @Override
    public boolean canManuallyTranslate(WebContents contents, boolean menuLogging) {
        return ChromiumTranslatePageBindingsJni.get().canManuallyTranslate(contents, menuLogging);
    }

    @Override
    public boolean shouldShowManualTranslateIph(WebContents contents) {
        return ChromiumTranslatePageBindingsJni.get().shouldShowManualTranslateIph(contents);
    }

    @Override
    public boolean isPageTranslated(WebContents contents) {
        return ChromiumTranslatePageBindingsJni.get().isPageTranslated(contents);
    }

    @Override
    public void setPredefinedTargetLanguage(WebContents contents, String language, boolean autoTranslate) {
        ChromiumTranslatePageBindingsJni.get().setPredefinedTargetLanguage(contents, language, autoTranslate);
    }

    @Override
    public void setIgnoreMissingKeyForTesting(boolean ignore) {
        ChromiumTranslatePageBindingsJni.get().setIgnoreMissingKeyForTesting(ignore); // IN-TEST
    }

    @Override
    public String getCurrentLanguage(WebContents contents) {
        return ChromiumTranslatePageBindingsJni.get().getCurrentLanguage(contents);
    }

    @Override
    public String getHtmlLanguage(WebContents contents) {
        return ChromiumTranslatePageBindingsJni.get().getHtmlLanguage(contents);
    }

    @NativeMethods
    public interface Natives {
        long addTranslationObserver(
                @JniType("content::WebContents*") WebContents webContents,
                TranslationObserver observer);

        void removeTranslationObserver(
                @JniType("content::WebContents*") WebContents webContents, long observerNativePtr);

        void manualTranslateWhenReady(@JniType("content::WebContents*") WebContents webContents);

        boolean canManuallyTranslate(
                @JniType("content::WebContents*") WebContents webContents, boolean menuLogging);

        boolean shouldShowManualTranslateIph(
                @JniType("content::WebContents*") WebContents webContents);

        boolean isPageTranslated(@JniType("content::WebContents*") WebContents webContents);

        void setPredefinedTargetLanguage(
                @JniType("content::WebContents*") WebContents webContents,
                @JniType("std::string") String targetLanguage,
                boolean shouldAutoTranslate);

        void setIgnoreMissingKeyForTesting(boolean ignore);

        @JniType("std::string")
        String getCurrentLanguage(@JniType("content::WebContents*") WebContents webContents);

        @JniType("std::string")
        String getHtmlLanguage(@JniType("content::WebContents*") WebContents webContents);
    }
}
