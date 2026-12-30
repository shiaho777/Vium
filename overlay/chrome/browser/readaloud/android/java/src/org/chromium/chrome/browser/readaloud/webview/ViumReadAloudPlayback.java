package org.chromium.chrome.browser.readaloud.webview;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import org.chromium.base.FileUtils;
import org.chromium.base.ObserverList;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.modules.readaloud.Playback;
import org.chromium.chrome.modules.readaloud.PlaybackArgs;
import org.chromium.chrome.modules.readaloud.PlaybackListener;
import org.chromium.chrome.modules.readaloud.ReadAloudPlaybackHooks;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

@NullMarked
final class ViumReadAloudPlayback implements Playback {
    private static final long NANOS_PER_MILLI = 1_000_000;
    private static final AudioAttributes AUDIO_ATTRIBUTES = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();

    private record Part(int getParagraphIndex, int getOffset, int getLength)
            implements PlaybackTextPart {
        @Override public @PlaybackTextType int getType() { return PlaybackTextType.TEXT_TYPE_NORMAL; }
    }

    private record Range(int start, int end, long timeMs) {}
    private record RawRange(int first, int second, int third) {}
    private record Clip(File file, Part part, long durationMs, List<Range> ranges) {}

    private static List<Range> normalizeRanges(
            List<RawRange> events, int length, int sampleRate, long durationMs) {
        if (sampleRate <= 0) return List.of();
        var standard = interpretRanges(events, length, sampleRate, durationMs, false);
        var rotated = interpretRanges(events, length, sampleRate, durationMs, true);
        return rotated.size() > standard.size() ? rotated : standard;
    }

    private static List<Range> interpretRanges(
            List<RawRange> events, int length, int sampleRate, long durationMs, boolean rotated) {
        List<Range> ranges = new ArrayList<>();
        for (var event : events) {
            int start = rotated ? event.second() : event.first();
            int end = rotated ? event.third() : event.second();
            int frame = rotated ? event.first() : event.third();
            if (frame < 0 || start < 0 || end <= start || end > length) continue;
            long timeMs = 1000L * frame / sampleRate;
            if (timeMs <= durationMs) ranges.add(new Range(start, end, timeMs));
        }
        ranges.sort(Comparator.comparingLong(Range::timeMs));
        int previous = -1;
        for (var range : ranges) {
            if (range.start() < previous) return List.of();
            previous = range.start();
        }
        return List.copyOf(ranges);
    }


    private record ArticleMetadata(String languageCode, String title, String publisher, String author,
            String fullText, List<PlaybackTextPart> parts, long estimatedDurationSeconds,
            String canonicalUrl, PlaybackArgs.PlaybackMode playbackMode, boolean hasTimepoints) implements Metadata {
        @Override
        public PlaybackTextPart[] paragraphs() {
            return parts.toArray(new PlaybackTextPart[0]);
        }
    }

    private record Data(@PlaybackListener.State int state, int paragraphIndex,
            long positionInParagraphNanos, long paragraphDurationNanos,
            long absolutePositionNanos, long totalDurationNanos) implements PlaybackListener.PlaybackData {}

    private record Timing(int absoluteStartIndex, int absoluteEndIndex, long startTimeMillis,
            long endTimeMillis, int relativeStartIndex, int relativeEndIndex)
            implements PlaybackListener.PhraseTiming {}

    static void create(Context context, ViumReadAloudDocument document,
            List<PlaybackArgs.PlaybackVoice> voices, BooleanSupplier current,
            ReadAloudPlaybackHooks.CreatePlaybackCallback callback) {
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            try {
                File directory = Files.createTempDirectory(context.getCacheDir().toPath(), "vium-readaloud-").toFile();
                PostTask.postTask(TaskTraits.UI_DEFAULT, () ->
                        new Synthesis(context, document, voices, directory, current, callback).start());
            } catch (IOException e) {
                PostTask.postTask(TaskTraits.UI_DEFAULT, () -> callback.onFailure(e));
            }
        });
    }

    private static final class Synthesis extends UtteranceProgressListener {
        private final Context mContext;
        private final ViumReadAloudDocument mDocument;
        private final List<PlaybackArgs.PlaybackVoice> mVoices;
        private final File mDirectory;
        private final ReadAloudPlaybackHooks.CreatePlaybackCallback mCallback;
        private final BooleanSupplier mCurrent;
        private final List<Part> mParts = new ArrayList<>();
        private final List<Clip> mClips = new ArrayList<>();
        private final List<RawRange> mRanges = new ArrayList<>();
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private @Nullable TextToSpeech mEngine;
        private @Nullable File mCurrentFile;
        private boolean mDone;
        private int mSampleRate;
        private int mPartIndex;
        private int mAttempt;
        private boolean mRetried;
        private final Runnable mTimeout = () -> retry(new IOException("Speech service timed out"));

        Synthesis(Context context, ViumReadAloudDocument document, List<PlaybackArgs.PlaybackVoice> voices,
                File directory, BooleanSupplier current, ReadAloudPlaybackHooks.CreatePlaybackCallback callback) {
            mContext = context.getApplicationContext();
            mDocument = document;
            mVoices = voices;
            mDirectory = directory;
            mCallback = callback;
            mCurrent = current;
        }

        void start() {
            if (!mCurrent.getAsBoolean()) {
                fail(new CancellationException("Article playback canceled"));
                return;
            }
            int attempt = ++mAttempt;
            try {
                mEngine = new TextToSpeech(mContext,
                        status -> mHandler.post(() -> initialized(attempt, status)));
                mHandler.postDelayed(mTimeout, 8000);
            } catch (RuntimeException e) {
                retry(e);
            }
        }

        private void retry(Exception error) {
            if (mDone) return;
            if (mRetried || !mCurrent.getAsBoolean()) {
                fail(error);
                return;
            }
            mRetried = true;
            shutdown();
            start();
        }

        private void initialized(int attempt, int status) {
            if (mDone || mAttempt != attempt) return;
            mHandler.removeCallbacks(mTimeout);
            TextToSpeech engine = mEngine;
            if (engine == null || status != TextToSpeech.SUCCESS) {
                retry(new IOException("Android speech service is unavailable"));
                return;
            }
            try {
                String language = ViumReadAloudDocument.baseLanguage(mDocument.language());
                String requested = "";
                for (var voice : mVoices) {
                    if (language.equals(voice.getLanguage())) { requested = voice.getVoiceId(); break; }
                }
                Voice selected = null;
                for (Voice voice : engine.getVoices()) {
                    if (!ViumReadAloudVoices.isOfflineVoice(voice)
                            || !language.equals(ViumReadAloudDocument.baseLanguage(voice.getLocale().toLanguageTag()))) continue;
                    if (selected == null) selected = voice;
                    if (voice.getName().equals(requested)) { selected = voice; break; }
                }
                if (selected == null || engine.setVoice(selected) != TextToSpeech.SUCCESS) {
                    fail(new IOException("No installed offline voice for this language"));
                    return;
                }
                engine.setSpeechRate(1f);
                engine.setOnUtteranceProgressListener(this);
                if (mParts.isEmpty()) splitText(Math.min(2500, TextToSpeech.getMaxSpeechInputLength()));
                if (mParts.isEmpty()) { fail(new IOException("No readable text")); return; }
                synthesizeNext();
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        private void splitText(int maximum) {
            String text = mDocument.text();
            int cursor = 0;
            while (cursor < text.length()) {
                while (cursor < text.length() && Character.isWhitespace(text.charAt(cursor))) cursor++;
                if (cursor == text.length()) break;
                int newline = text.indexOf('\n', cursor);
                int end = Math.min(text.length(), cursor + maximum);
                if (newline > cursor && newline < end) end = newline;
                else if (end < text.length()) {
                    int space = text.lastIndexOf(' ', end);
                    if (space > cursor + maximum / 2) end = space;
                    if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
                }
                mParts.add(new Part(mParts.size(), cursor, end - cursor));
                cursor = end;
            }
        }

        private void synthesizeNext() {
            if (mDone) return;
            if (!mCurrent.getAsBoolean()) {
                fail(new CancellationException("Article playback canceled"));
                return;
            }
            if (mPartIndex == mParts.size()) {
                mDone = true;
                shutdown();
                mCallback.onSuccess(new ViumReadAloudPlayback(mContext, mDocument, mDirectory, mClips));
                return;
            }
            TextToSpeech engine = mEngine;
            if (engine == null) { fail(new IOException("Speech service disconnected")); return; }
            Part part = mParts.get(mPartIndex);
            File currentFile = new File(mDirectory, "paragraph-" + utteranceId() + ".wav");
            mCurrentFile = currentFile;
            mRanges.clear();
            mSampleRate = 0;
            String text = mDocument.text().substring(part.getOffset(), part.getOffset() + part.getLength());
            String id = utteranceId();
            armTimeout(id, 10000);
            PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
                try {
                    int result = engine.synthesizeToFile(text, new Bundle(), currentFile, id);
                    if (result != TextToSpeech.SUCCESS) onError(id, result);
                } catch (RuntimeException e) {
                    mHandler.post(() -> { if (current(id)) retry(e); });
                }
            });
        }

        private String utteranceId() { return mAttempt + "-" + mPartIndex; }

        private void armTimeout(String id, long millis) {
            if (!current(id)) return;
            mHandler.removeCallbacks(mTimeout);
            mHandler.postDelayed(mTimeout, millis);
        }

        @Override public void onStart(String id) { mHandler.post(() -> armTimeout(id, 30000)); }
        @Override public void onBeginSynthesis(String id, int sampleRate, int format, int channels) {
            mHandler.post(() -> { if (current(id)) mSampleRate = sampleRate; });
        }
        @Override public void onRangeStart(String id, int start, int end, int frame) {
            mHandler.post(() -> {
                if (current(id)) {
                    armTimeout(id, 30000);
                    mRanges.add(new RawRange(start, end, frame));
                }
            });
        }
        @Override public void onDone(String id) {
            mHandler.post(() -> {
                if (!current(id)) return;
                mHandler.removeCallbacks(mTimeout);
                File file = mCurrentFile;
                if (file == null) { fail(new IOException("Speech audio file is missing")); return; }
                Part part = mParts.get(mPartIndex);
                var rawRanges = new ArrayList<>(mRanges);
                int sampleRate = mSampleRate;
                PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
                    try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
                        retriever.setDataSource(file.getAbsolutePath());
                        String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                        long durationMs = duration == null ? 0 : Long.parseLong(duration);
                        if (durationMs <= 0) throw new IOException("Speech audio has no duration");
                        var ranges = normalizeRanges(rawRanges, part.getLength(), sampleRate, durationMs);
                        mHandler.post(() -> {
                            if (!current(id)) return;
                            mClips.add(new Clip(file, part, durationMs, List.copyOf(ranges)));
                            mPartIndex++;
                            synthesizeNext();
                        });
                    } catch (IOException | RuntimeException e) {
                        mHandler.post(() -> { if (current(id)) fail(e); });
                    }
                });
            });
        }
        @Override public void onError(String id) { onError(id, TextToSpeech.ERROR); }
        @Override public void onError(String id, int error) {
            mHandler.post(() -> { if (current(id)) retry(new IOException("Speech synthesis error " + error)); });
        }
        private boolean current(String id) { return !mDone && id.equals(utteranceId()); }
        private void shutdown() {
            mHandler.removeCallbacks(mTimeout);
            TextToSpeech engine = mEngine;
            mEngine = null;
            if (engine != null) ViumReadAloudVoices.release(engine);
        }
        private void fail(Exception error) {
            if (mDone) return;
            mDone = true;
            shutdown();
            deleteDirectory(mDirectory);
            mCallback.onFailure(error);
        }
    }

    private final @Nullable AudioManager mAudioManager;
    private final AudioFocusRequest mAudioFocus;
    private final File mDirectory;
    private final List<Clip> mClips;
    private final List<Long> mStarts = new ArrayList<>();
    private final ArticleMetadata mMetadata;
    private final long mTotalMs;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ObserverList<PlaybackListener> mListeners = new ObserverList<>();
    private @Nullable MediaPlayer mPlayer;
    private boolean mReleased;
    private boolean mPrepared;
    private boolean mWantPlaying;
    private boolean mFocusHeld;
    private boolean mResumeOnGain;
    private int mIndex;
    private long mPositionMs;
    private float mRate = 1f;
    private @PlaybackListener.State int mState = PlaybackListener.State.PAUSED;
    private int mLastRange = -1;
    private final Runnable mTick = this::tick;

    private ViumReadAloudPlayback(Context context, ViumReadAloudDocument document, File directory, List<Clip> clips) {
        mDirectory = directory;
        mClips = List.copyOf(clips);
        long duration = 0;
        boolean timepoints = true;
        var parts = new PlaybackTextPart[clips.size()];
        for (int i = 0; i < clips.size(); i++) {
            Clip clip = clips.get(i);
            mStarts.add(duration);
            parts[i] = clip.part();
            duration += clip.durationMs();
            timepoints &= !clip.ranges().isEmpty();
        }
        mTotalMs = duration;
        mMetadata = new ArticleMetadata(ViumReadAloudDocument.baseLanguage(document.language()), document.title(), document.publisher(),
                "", document.text(), List.of(parts), duration / 1000, document.url(), PlaybackArgs.PlaybackMode.CLASSIC, timepoints);
        mAudioManager = context.getSystemService(AudioManager.class);
        mAudioFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AUDIO_ATTRIBUTES).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this::onAudioFocusChanged, mHandler).build();
    }

    @Override public Metadata getMetadata() { return mMetadata; }
    @Override public void addListener(PlaybackListener listener) { mListeners.addObserver(listener); notifyData(); }
    @Override public void removeListener(PlaybackListener listener) { mListeners.removeObserver(listener); }

    @Override public void play() {
        if (mReleased || mWantPlaying) return;
        if (!mFocusHeld && (mAudioManager == null || mAudioManager.requestAudioFocus(mAudioFocus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)) return;
        mFocusHeld = true;
        mWantPlaying = true;
        if (mState == PlaybackListener.State.STOPPED) { mIndex = 0; mPositionMs = 0; }
        if (mPlayer == null) openClip(mIndex, mPositionMs);
        else if (mPrepared) startPlayer();
    }

    @Override public void pause() {
        mResumeOnGain = false;
        pausePlayer();
        abandonFocus();
    }

    private void pausePlayer() {
        mWantPlaying = false;
        MediaPlayer player = mPlayer;
        if (player != null && mPrepared) {
            mPositionMs = player.getCurrentPosition();
            if (player.isPlaying()) player.pause();
        }
        mHandler.removeCallbacks(mTick);
        setState(PlaybackListener.State.PAUSED);
    }

    private void onAudioFocusChanged(int change) {
        if (mReleased) return;
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (mResumeOnGain) { mResumeOnGain = false; play(); }
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            mResumeOnGain = mWantPlaying;
            pausePlayer();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
            mResumeOnGain = false;
            pausePlayer();
            abandonFocus();
        }
    }

    private void abandonFocus() {
        if (mFocusHeld && mAudioManager != null) mAudioManager.abandonAudioFocusRequest(mAudioFocus);
        mFocusHeld = false;
    }

    private void openClip(int index, long positionMs) {
        releasePlayer();
        mIndex = index;
        mPositionMs = Math.max(0, Math.min(positionMs, mClips.get(index).durationMs()));
        mLastRange = -1;
        MediaPlayer player = new MediaPlayer();
        mPlayer = player;
        player.setAudioAttributes(AUDIO_ATTRIBUTES);
        player.setOnCompletionListener(ignored -> onCompletion(player));
        player.setOnErrorListener((ignored, what, extra) -> {
            if (mPlayer == player) fail(new IOException("Read Aloud audio error " + what));
            return true;
        });
        player.setOnPreparedListener(ignored -> {
            if (mPlayer != player || mReleased) return;
            mPrepared = true;
            if (mPositionMs > 0) {
                player.setOnSeekCompleteListener(p -> {
                    if (mPlayer == p && mWantPlaying) startPlayer();
                    else notifyData();
                });
                player.seekTo(mPositionMs, MediaPlayer.SEEK_CLOSEST);
            } else if (mWantPlaying) startPlayer();
            else setState(PlaybackListener.State.PAUSED);
        });
        try {
            player.setDataSource(mClips.get(index).file().getAbsolutePath());
            player.prepareAsync();
            setState(mWantPlaying ? PlaybackListener.State.BUFFERING : PlaybackListener.State.PAUSED);
            for (var listener : mListeners) listener.onParagraphChanged(index);
        } catch (IOException | RuntimeException e) { fail(e); }
    }

    private void startPlayer() {
        MediaPlayer player = mPlayer;
        if (player == null || !mPrepared) return;
        try {
            player.setPlaybackParams(new PlaybackParams().setSpeed(mRate).setPitch(1f));
            player.start();
            setState(PlaybackListener.State.PLAYING);
            tick();
        } catch (RuntimeException e) { fail(e); }
    }

    private void onCompletion(MediaPlayer player) {
        if (player != mPlayer || mReleased) return;
        if (mIndex + 1 < mClips.size()) openClip(mIndex + 1, 0);
        else {
            mPositionMs = mClips.get(mIndex).durationMs();
            mWantPlaying = false;
            releasePlayer();
            abandonFocus();
            setState(PlaybackListener.State.STOPPED);
        }
    }

    private void tick() {
        if (!mPrepared || mReleased || mState != PlaybackListener.State.PLAYING) return;
        MediaPlayer player = mPlayer;
        if (player == null) return;
        mPositionMs = player.getCurrentPosition();
        Clip clip = mClips.get(mIndex);
        int current = -1;
        for (int i = 0; i < clip.ranges().size(); i++) {
            if (clip.ranges().get(i).timeMs() > mPositionMs) break;
            current = i;
        }
        if (current != mLastRange && current >= 0) {
            mLastRange = current;
            Range range = clip.ranges().get(current);
            long endTime = current + 1 < clip.ranges().size() ? clip.ranges().get(current + 1).timeMs() : clip.durationMs();
            int offset = clip.part().getOffset();
            var timing = new Timing(offset + range.start(), offset + range.end(), range.timeMs(), endTime, range.start(), range.end());
            for (var listener : mListeners) listener.onPhraseChanged(timing);
        }
        notifyData();
        mHandler.removeCallbacks(mTick);
        mHandler.postDelayed(mTick, 200);
    }

    @Override public void seekRelative(long nanos) { seek((mStarts.get(mIndex) + mPositionMs) * NANOS_PER_MILLI + nanos); }
    @Override public void seek(long nanos) {
        if (mReleased) return;
        long target = Math.max(0, Math.min(mTotalMs, nanos / NANOS_PER_MILLI));
        int index = mClips.size() - 1;
        for (int i = 0; i + 1 < mStarts.size(); i++) {
            if (target < mStarts.get(i + 1)) { index = i; break; }
        }
        openClip(index, target - mStarts.get(index));
    }
    @Override public void seekToParagraph(int index, long nanos) {
        if (!mReleased && index >= 0 && index < mClips.size()) openClip(index, nanos / NANOS_PER_MILLI);
    }
    @Override public void seekToWord(int index, int wordIndex) {
        if (mReleased || index < 0 || index >= mClips.size() || wordIndex < 0) return;
        Clip clip = mClips.get(index);
        String text = mMetadata.fullText().substring(clip.part().getOffset(), clip.part().getOffset() + clip.part().getLength());
        BreakIterator words = BreakIterator.getWordInstance(Locale.forLanguageTag(mMetadata.languageCode()));
        words.setText(text);
        int start = words.first();
        for (int end = words.next(); end != BreakIterator.DONE; start = end, end = words.next()) {
            if (!Character.isLetterOrDigit(text.codePointAt(start))) continue;
            if (wordIndex-- != 0) continue;
            for (Range range : clip.ranges()) {
                if (range.start() <= start && range.end() > start) { openClip(index, range.timeMs()); return; }
            }
            openClip(index, (long) start * clip.durationMs() / text.length());
            return;
        }
    }
    @Override public void setRate(float rate) {
        if (!Float.isFinite(rate) || rate <= 0f || mReleased) return;
        mRate = rate;
        if (mPrepared && mWantPlaying) startPlayer();
    }
    @Override public void release() {
        if (mReleased) return;
        mReleased = true;
        mWantPlaying = false;
        releasePlayer();
        abandonFocus();
        mListeners.clear();
        deleteDirectory(mDirectory);
    }
    private void releasePlayer() {
        mHandler.removeCallbacks(mTick);
        MediaPlayer player = mPlayer;
        mPlayer = null;
        mPrepared = false;
        if (player != null) player.release();
    }
    private void setState(@PlaybackListener.State int state) { mState = state; notifyData(); }
    private void notifyData() {
        var data = new Data(mState, mIndex, mPositionMs * NANOS_PER_MILLI,
                mClips.get(mIndex).durationMs() * NANOS_PER_MILLI,
                (mStarts.get(mIndex) + mPositionMs) * NANOS_PER_MILLI, mTotalMs * NANOS_PER_MILLI);
        for (var listener : mListeners) listener.onPlaybackDataChanged(data);
    }
    private void fail(Exception e) {
        mWantPlaying = false;
        releasePlayer();
        abandonFocus();
        setState(PlaybackListener.State.ERROR);
        for (var listener : mListeners) listener.onError(e);
    }
    private static void deleteDirectory(File directory) {
        PostTask.postTask(TaskTraits.BEST_EFFORT_MAY_BLOCK,
                () -> FileUtils.recursivelyDeleteFile(directory, ignored -> true));
    }
}
