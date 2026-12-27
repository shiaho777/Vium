package org.chromium.chrome.browser.readaloud.webview;

import android.content.Context;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.readaloud.ReadAloudReadabilityHooks;
import org.chromium.chrome.browser.readaloud.ReadAloudReadabilityHooksFactory;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.modules.readaloud.PlaybackArgs.PlaybackMode;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;

@NullMarked
public final class ViumReadAloudReadabilityHooks implements ReadAloudReadabilityHooks {
    @ServiceImpl(ReadAloudReadabilityHooksFactory.class)
    public static final class Factory implements ReadAloudReadabilityHooksFactory {
        @Override
        public ReadAloudReadabilityHooks create(Context context, Profile profile) {
            return new ViumReadAloudReadabilityHooks(context);
        }
    }

    private final ViumReadAloudVoices mVoices;

    private ViumReadAloudReadabilityHooks(Context context) {
        mVoices = ViumReadAloudVoices.get(context);
        mVoices.initialize(() -> {});
    }

    @Override public boolean isEnabled() { return true; }

    @Override public HashSet<String> getCompatibleLanguages() { return mVoices.languages(); }

    @Override public void isPageReadable(String url, ReadabilityCallback callback) {
        callback.onFailure(url, new IOException("Readability requires an open page"));
    }

    @Override
    public void isPageReadable(Tab tab, String url, ReadabilityPerModeCallback callback) {
        ViumReadAloudDocument.extract(tab, document -> {
            if (document == null) {
                callback.onFailure(url, new IOException("Unable to extract page"));
                return;
            }
            mVoices.initialize(() -> {
                if (!mVoices.languages().contains(ViumReadAloudDocument.baseLanguage(document.language()))) {
                    callback.onFailure(url, new IOException("No installed speech voice for this page"));
                    return;
                }
                boolean readable = document.text().length() >= 100;
                callback.onSuccess(url, Map.of(PlaybackMode.CLASSIC, new ReadabilityResult(readable, false),
                        PlaybackMode.OVERVIEW, new ReadabilityResult(false, false)));
            });
        });
    }
}
