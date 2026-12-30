package org.chromium.chrome.browser.readaloud.webview;

import android.content.Context;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.modules.readaloud.PlaybackArgs.PlaybackVoice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@NullMarked
final class ViumReadAloudVoices {
    private static @Nullable ViumReadAloudVoices sInstance;
    private final Context mContext;
    private final List<Runnable> mCallbacks = new ArrayList<>();
    private List<PlaybackVoice> mVoices = List.of();
    private @Nullable TextToSpeech mCatalog;
    private boolean mInitialized;
    private boolean mInitializing;
    private long mLastRefreshMs;
    private int mAttempt;
    private boolean mRetried;
    private final android.os.Handler mHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mTimeout = () -> onReady(mAttempt, TextToSpeech.ERROR);

    private ViumReadAloudVoices(Context context) {
        mContext = context.getApplicationContext();
    }

    static ViumReadAloudVoices get(Context context) {
        if (sInstance == null) sInstance = new ViumReadAloudVoices(context);
        return sInstance;
    }

    boolean isInitialized() { return mInitialized; }

    void initialize(Runnable callback) {
        if (mInitialized && SystemClock.elapsedRealtime() - mLastRefreshMs < 60_000) {
            callback.run();
            return;
        }
        mCallbacks.add(callback);
        if (mInitializing) return;
        mInitializing = true;
        mRetried = false;
        connect();
    }

    static void release(TextToSpeech engine) {
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            try {
                engine.shutdown();
            } catch (RuntimeException ignored) {}
        });
    }

    private void connect() {
        int attempt = ++mAttempt;
        mHandler.postDelayed(mTimeout, 8000);
        try {
            mCatalog = new TextToSpeech(mContext, status ->
                    PostTask.postTask(TaskTraits.UI_DEFAULT, () -> onReady(attempt, status)));
        } catch (RuntimeException e) {
            onReady(attempt, TextToSpeech.ERROR);
        }
    }

    private void onReady(int attempt, int status) {
        if (!mInitializing || mAttempt != attempt) return;
        mHandler.removeCallbacks(mTimeout);
        List<PlaybackVoice> voices = new ArrayList<>();
        TextToSpeech catalog = mCatalog;
        mCatalog = null;
        if (catalog != null) {
            try {
                if (status == TextToSpeech.SUCCESS) {
                    for (Voice voice : catalog.getVoices()) {
                        if (!isOfflineVoice(voice)) continue;
                        String language = ViumReadAloudDocument.baseLanguage(voice.getLocale().toLanguageTag());
                        String region = voice.getLocale().getCountry();
                        String display = voice.getLocale().getDisplayName(Locale.getDefault()) + " · " + voice.getName();
                        voices.add(new PlaybackVoice(language, region.isEmpty() ? null : region,
                                voice.getName(), display, PlaybackVoice.Pitch.NONE, PlaybackVoice.Tone.NONE));
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                release(catalog);
            }
        }
        if (status != TextToSpeech.SUCCESS && !mRetried) {
            mRetried = true;
            connect();
            return;
        }
        voices.sort(Comparator.comparing(PlaybackVoice::getLanguage).thenComparing(PlaybackVoice::getVoiceId));
        mVoices = List.copyOf(voices);
        mInitialized = true;
        mLastRefreshMs = voices.isEmpty() ? -60_000 : SystemClock.elapsedRealtime();
        mInitializing = false;
        var callbacks = new ArrayList<>(mCallbacks);
        mCallbacks.clear();
        for (Runnable callback : callbacks) callback.run();
    }

    static boolean isOfflineVoice(Voice voice) {
        return !voice.isNetworkConnectionRequired()
                && !voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    HashSet<String> languages() {
        HashSet<String> result = new HashSet<>();
        for (var voice : mVoices) result.add(voice.getLanguage());
        return result;
    }

    List<PlaybackVoice> voicesFor(@Nullable String language) {
        if (language == null) return List.of();
        String baseLanguage = ViumReadAloudDocument.baseLanguage(language);
        List<PlaybackVoice> result = new ArrayList<>();
        for (var voice : mVoices) {
            if (voice.getLanguage().equals(baseLanguage)) result.add(voice);
        }
        return result;
    }

    List<PlaybackVoice> preferredVoices(Map<String, String> overrides) {
        List<PlaybackVoice> result = new ArrayList<>();
        for (String language : languages()) {
            List<PlaybackVoice> choices = voicesFor(language);
            if (choices.isEmpty()) continue;
            PlaybackVoice selected = choices.get(0);
            String override = overrides.get(language);
            for (var choice : choices) {
                if (choice.getVoiceId().equals(override)) { selected = choice; break; }
            }
            result.add(selected);
        }
        return result;
    }
}
