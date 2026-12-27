package org.chromium.chrome.browser.readaloud.webview;

import android.content.Context;

import org.chromium.base.ContextUtils;
import org.chromium.base.Promise;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.build.annotations.ServiceImpl;
import org.chromium.chrome.browser.profiles.Profile;
import org.chromium.chrome.browser.readaloud.player.PlayerCoordinator;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.modules.readaloud.PlaybackArgs;
import org.chromium.chrome.modules.readaloud.PlaybackArgs.PlaybackVoice;
import org.chromium.chrome.modules.readaloud.Player;
import org.chromium.chrome.modules.readaloud.ReadAloudPlaybackHooks;
import org.chromium.chrome.modules.readaloud.ReadAloudPlaybackHooksFactory;
import org.chromium.chrome.modules.readaloud.contentjs.Extractor;
import org.chromium.chrome.modules.readaloud.contentjs.Highlighter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

@NullMarked
public final class ViumReadAloudPlaybackHooks implements ReadAloudPlaybackHooks {
    @ServiceImpl(ReadAloudPlaybackHooksFactory.class)
    public static final class Factory implements ReadAloudPlaybackHooksFactory {
        @Override
        public ReadAloudPlaybackHooks getForProfile(Profile profile) {
            return new ViumReadAloudPlaybackHooks(ContextUtils.getApplicationContext());
        }
    }

    private final Context mContext;
    private final ViumReadAloudVoices mVoices;
    private int mCreation;

    private ViumReadAloudPlaybackHooks(Context context) {
        mContext = context;
        mVoices = ViumReadAloudVoices.get(context);
    }

    @Override
    public Player createPlayer(Player.Delegate delegate) { return new PlayerCoordinator(delegate); }

    @Override
    public Highlighter createHighlighter() { return new ViumReadAloudHighlighter(); }

    @Override
    public boolean voicesInitialized() { return mVoices.isInitialized(); }

    @Override
    public void initVoices() { mVoices.initialize(() -> {}); }

    @Override
    public List<PlaybackVoice> getVoicesFor(@Nullable String language) { return mVoices.voicesFor(language); }

    @Override
    public List<PlaybackVoice> getPlaybackVoiceList(Map<String, String> overrides) {
        return mVoices.preferredVoices(overrides);
    }

    @Override
    public void cancelPendingPlayback() {
        mCreation++;
    }

    @Override
    public void createPlaybackForTab(Tab tab, PlaybackArgs args, CreatePlaybackCallback callback) {
        int creation = ++mCreation;
        ViumReadAloudDocument.extract(tab, document -> {
            if (document == null) {
                callback.onFailure(new IOException("Unable to extract the current article"));
                return;
            }
            String language = args.getLanguage() == null ? document.language() : args.getLanguage();
            var article = new ViumReadAloudDocument(document.url(), document.title(), document.publisher(), language, document.text());
            BooleanSupplier current = () -> creation == mCreation && !tab.isDestroyed()
                    && document.url().equals(tab.getPageSession().getLastCommittedPageUrl());
            mVoices.initialize(() -> ViumReadAloudPlayback.create(mContext, article, args.getVoices(), current,
                    new CreatePlaybackCallback() {
                        @Override public void onSuccess(org.chromium.chrome.modules.readaloud.Playback playback) {
                            if (!current.getAsBoolean()) {
                                playback.release();
                                callback.onFailure(new CancellationException("Article playback canceled"));
                                return;
                            }
                            callback.onSuccess(playback);
                        }
                        @Override public void onFailure(Throwable error) { callback.onFailure(error); }
                    }));
        });
    }

    @Override
    public void createPlayback(PlaybackArgs args, CreatePlaybackCallback callback) {
        if (args.isSourceUrl() || args.getLanguage() == null) {
            callback.onFailure(new IOException("The page must be open to create local playback"));
            return;
        }
        var document = new ViumReadAloudDocument("", "", "", args.getLanguage(), args.getSource());
        mVoices.initialize(() -> ViumReadAloudPlayback.create(mContext, document, args.getVoices(), () -> true, callback));
    }

    @Override
    public Extractor createExtractor() {
        return new Extractor() {
            @Override public Promise<Long> getDateModified(Tab tab) {
                var promise = new Promise<Long>();
                String url = tab.getPageSession().getLastCommittedPageUrl();
                if (url == null) { promise.fulfill(0L); return promise; }
                tab.getPageSession().evaluatePageScript(url,
                        "(()=>{const date=Date.parse(document.lastModified);return Number.isFinite(date)?date:0;})()",
                        response -> {
                            try { promise.fulfill(response == null ? 0L : Long.parseLong(response)); }
                            catch (NumberFormatException e) { promise.fulfill(0L); }
                        });
                return promise;
            }
        };
    }
}
