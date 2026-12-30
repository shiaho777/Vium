package org.chromium.chrome.browser.translate;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.view.translation.TranslationCapability;
import android.view.translation.TranslationContext;
import android.view.translation.TranslationManager;
import android.view.translation.TranslationRequest;
import android.view.translation.TranslationRequestValue;
import android.view.translation.TranslationResponse;
import android.view.translation.TranslationResponseValue;
import android.view.translation.TranslationSpec;
import android.view.translation.Translator;
import android.widget.Toast;

import com.google.mlkit.common.MlKit;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.engine.PageSession;
import org.chromium.chrome.browser.language.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

@NullMarked
final class PlatformDocumentTranslator {
    static final int SUCCESS = 0;
    static final int INITIALIZATION_ERROR = 2;
    static final int UNKNOWN_LANGUAGE = 3;
    static final int UNSUPPORTED_LANGUAGE = 4;
    static final int IDENTICAL_LANGUAGES = 5;
    static final int TRANSLATION_ERROR = 6;
    static final int TRANSLATION_TIMEOUT = 7;

    private static @Nullable List<TranslationCapability> sCapabilities;
    private static @Nullable PendingIntent sSettingsIntent;
    private static long sCapabilityReadTimeMs;
    private static boolean sCapabilityListenerRegistered;
    private static final List<Consumer<List<TranslationCapability>>> sWaiting = new ArrayList<>();

    static void loadCapabilities(Context context, Consumer<List<TranslationCapability>> callback) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            callback.accept(List.of());
            return;
        }
        if (sCapabilities != null && SystemClock.elapsedRealtime() - sCapabilityReadTimeMs < 60_000) {
            callback.accept(sCapabilities);
            return;
        }
        sWaiting.add(callback);
        if (sWaiting.size() > 1) return;
        Context application = context.getApplicationContext();
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            List<TranslationCapability> supported = new ArrayList<>();
            TranslationManager manager = application.getSystemService(TranslationManager.class);
            PendingIntent settings = null;
            if (manager != null) {
                try {
                    for (TranslationCapability capability : manager.getOnDeviceTranslationCapabilities(
                            TranslationSpec.DATA_FORMAT_TEXT, TranslationSpec.DATA_FORMAT_TEXT)) {
                        if (capability.getState() != TranslationCapability.STATE_NOT_AVAILABLE) {
                            supported.add(capability);
                        }
                    }
                    settings = manager.getOnDeviceTranslationSettingsActivityIntent();
                } catch (RuntimeException ignored) {
                }
            }
            PendingIntent settingsIntent = settings;
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                if (manager != null && !sCapabilityListenerRegistered) {
                    try {
                        manager.addOnDeviceTranslationCapabilityUpdateListener(application.getMainExecutor(),
                                capability -> sCapabilities = null);
                        sCapabilityListenerRegistered = true;
                    } catch (RuntimeException ignored) {
                    }
                }
                List<TranslationCapability> result = List.copyOf(supported);
                sCapabilities = result;
                sSettingsIntent = settingsIntent;
                sCapabilityReadTimeMs = SystemClock.elapsedRealtime();
                var callbacks = new ArrayList<>(sWaiting);
                sWaiting.clear();
                for (var item : callbacks) item.accept(result);
            });
        });
    }

    static boolean supportsSource(List<TranslationCapability> capabilities, String source) {
        for (var capability : capabilities) {
            if (source.isEmpty() || "und".equals(source) || matches(capability.getSourceSpec(), source)) {
                return true;
            }
        }
        return false;
    }

    static boolean supportsPair(
            List<TranslationCapability> capabilities, String source, String target) {
        return !translationPath(capabilities, source, target).isEmpty();
    }

    private static List<TranslationCapability> translationPath(
            List<TranslationCapability> capabilities, String source, String target) {
        TranslationCapability first = null;
        TranslationCapability second = null;
        for (var capability : capabilities) {
            if (capability.getState() != TranslationCapability.STATE_ON_DEVICE) continue;
            boolean fromSource = matches(capability.getSourceSpec(), source);
            boolean toTarget = matches(capability.getTargetSpec(), target);
            if (fromSource && toTarget) return List.of(capability);
            if (fromSource && matches(capability.getTargetSpec(), "en")) first = capability;
            if (toTarget && matches(capability.getSourceSpec(), "en")) second = capability;
        }
        if (first == null || second == null || source.equals(target)) return List.of();
        return List.of(first, second);
    }

    static boolean openSettingsForPair(Context context, List<TranslationCapability> capabilities, String source, String target) {
        PendingIntent settings = sSettingsIntent;
        if (settings == null) return false;
        for (var capability : capabilities) {
            if (matches(capability.getSourceSpec(), source) && matches(capability.getTargetSpec(), target)
                    && capability.getState() != TranslationCapability.STATE_ON_DEVICE) {
                try {
                    if (Build.VERSION.SDK_INT >= 34) {
                        var options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                                Build.VERSION.SDK_INT >= 36
                                        ? ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                                        : ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                        settings.send(context, 0, null, null, null, null, options.toBundle());
                    } else {
                        settings.send();
                    }
                    sCapabilities = null;
                    return true;
                } catch (PendingIntent.CanceledException | SecurityException unavailable) {
                    sSettingsIntent = null;
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean matches(TranslationSpec spec, String code) {
        Locale requested = Locale.forLanguageTag(code);
        Locale available = spec.getLocale().toLocale();
        if (!translationLanguage(available).equals(translationLanguage(requested))) return false;
        String availableScript = translationScript(available);
        String requestedScript = translationScript(requested);
        if (!availableScript.isEmpty() && !requestedScript.isEmpty()) {
            return availableScript.equals(requestedScript);
        }
        return available.getCountry().isEmpty() || requested.getCountry().isEmpty()
                || available.getCountry().equals(requested.getCountry());
    }

    private static String translationLanguage(Locale locale) {
        return "tl".equals(locale.getLanguage()) ? "fil" : locale.getLanguage();
    }

    private static String translationScript(Locale locale) {
        if (!locale.getScript().isEmpty() || !"zh".equals(locale.getLanguage())) {
            return locale.getScript();
        }
        return switch (locale.getCountry()) {
            case "CN", "SG" -> "Hans";
            case "TW", "HK", "MO" -> "Hant";
            default -> "";
        };
    }

    private final Context mContext;
    private final PageSession mPage;
    private final Supplier<String> mUrl;
    private @Nullable String mStateKey;
    private @Nullable Job mJob;
    private int mOperationId;

    PlatformDocumentTranslator(Context context, PageSession page, Supplier<String> url) {
        mContext = context.getApplicationContext();
        mPage = page;
        mUrl = url;
    }

    private RemoteModelManager getModelManager() {
        try {
            return RemoteModelManager.getInstance();
        } catch (IllegalStateException uninitialized) {
            MlKit.initialize(mContext);
            return RemoteModelManager.getInstance();
        }
    }

    static @Nullable String modelLanguage(String code) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        String language = Locale.forLanguageTag(code).getLanguage();
        if ("fil".equals(language)) language = "tl";
        if ("zh".equals(language) && "Hant".equals(translationScript(Locale.forLanguageTag(code)))) {
            return null;
        }
        return TranslateLanguage.fromLanguageTag(language);
    }

    void translate(String source, String target, List<TranslationCapability> capabilities,
            Supplier<@Nullable Activity> downloadActivity, boolean allowLocalModel,
            Consumer<Integer> result) {
        if ("und".equals(source) || source.isEmpty()) {
            result.accept(UNKNOWN_LANGUAGE);
            return;
        }
        if (source.equals(target)) {
            result.accept(IDENTICAL_LANGUAGES);
            return;
        }
        var path = translationPath(capabilities, source, target);
        String from = modelLanguage(source);
        String to = modelLanguage(target);
        boolean supported = allowLocalModel && from != null && to != null && !from.equals(to);
        if (path.isEmpty() && !supported) {
            result.accept(UNSUPPORTED_LANGUAGE);
            return;
        }
        revert(() -> {
            String key = "viumTranslate_" + UUID.randomUUID();
            mStateKey = key;
            Job job = new Job(key, path, result);
            mJob = job;
            if (supported && from != null && to != null) {
                job.prepareModel(from, to, downloadActivity, !path.isEmpty());
            } else {
                job.start();
            }
        });
    }

    void abandon() {
        mOperationId++;
        if (mJob != null) mJob.close();
        mJob = null;
        mStateKey = null;
    }

    void revert(Runnable done) {
        int operation = ++mOperationId;
        if (mJob != null) mJob.close();
        mJob = null;
        String key = mStateKey;
        mStateKey = null;
        if (key == null) {
            done.run();
            return;
        }
        evaluate("""
                (()=>{
                  const key=%s, state=globalThis[key];
                  if(state) {
                    for(const item of state.records) {
                      if(item.applied!==null && item.node.isConnected && item.node.data===item.applied)
                        item.node.data=item.original;
                    }
                    delete globalThis[key];
                  }
                  return true;
                })()
                """.formatted(JSONObject.quote(key)), ignored -> {
                    if (operation == mOperationId) done.run();
                });
    }

    private void evaluate(String script, Consumer<@Nullable String> callback) {
        mPage.evaluatePageScript(mUrl.get(), script, callback);
    }

    private final class Job {
        private final String mKey;
        private final List<TranslationCapability> mPath;
        private final List<Translator> mTranslators = new ArrayList<>();
        private final Consumer<Integer> mResult;
        private final CancellationSignal mCancellation = new CancellationSignal();
        private @Nullable Runnable mFallback;
        private com.google.mlkit.nl.translate.@Nullable Translator mLocal;
        private String mLocalSource = "";
        private @Nullable AlertDialog mPrompt;
        private boolean mClosed;
        private int mRequestId;
        private int mApplied;

        Job(String key, List<TranslationCapability> path, Consumer<Integer> result) {
            mKey = JSONObject.quote(key);
            mPath = path;
            mResult = result;
        }

        private void prepareModel(String from, String to, Supplier<@Nullable Activity> activity,
                boolean trySystem) {
            if (mClosed) return;
            int request = ++mRequestId;
            timeout(request);
            try {
                getModelManager().getDownloadedModels(TranslateRemoteModel.class)
                        .addOnCompleteListener(task -> {
                            if (mClosed || request != mRequestId) return;
                            mRequestId++;
                            if (!task.isSuccessful()) {
                                if (trySystem) start();
                                else fail(INITIALIZATION_ERROR);
                                return;
                            }
                            var missing = new ArrayList<String>();
                            for (String language : List.of(from, to)) {
                                if (TranslateLanguage.ENGLISH.equals(language)) continue;
                                var model = new TranslateRemoteModel.Builder(language).build();
                                if (!task.getResult().contains(model)) missing.add(language);
                            }
                            if (missing.isEmpty()) {
                                startModel(from, to, false);
                                return;
                            }
                            if (trySystem) {
                                mFallback = () -> prepareModel(from, to, activity, false);
                                start();
                                return;
                            }
                            Activity host = activity.get();
                            if (host == null || host.isDestroyed() || host.isFinishing()) {
                                fail(UNSUPPORTED_LANGUAGE);
                                return;
                            }
                            var names = new ArrayList<String>();
                            for (String language : missing) {
                                names.add(Locale.forLanguageTag(language).getDisplayLanguage());
                            }
                            mPrompt = new AlertDialog.Builder(host)
                                    .setTitle(R.string.vium_download_translation)
                                    .setMessage(host.getString(R.string.vium_translation_details,
                                            String.join(", ", names)))
                                    .setPositiveButton(R.string.vium_download_model, (dialog, which) -> {
                                        if (!mClosed && activity.get() == host) startModel(from, to, true);
                                        else fail(UNSUPPORTED_LANGUAGE);
                                    })
                                    .setNegativeButton(android.R.string.cancel, (dialog, which) ->
                                            fail(UNSUPPORTED_LANGUAGE))
                                    .setOnCancelListener(dialog -> fail(UNSUPPORTED_LANGUAGE))
                                    .show();
                        });
            } catch (RuntimeException | LinkageError e) {
                if (trySystem) start();
                else fail(INITIALIZATION_ERROR);
            }
        }

        private void startModel(String from, String to, boolean download) {
            int request = ++mRequestId;
            try {
                var translator = Translation.getClient(new TranslatorOptions.Builder()
                        .setSourceLanguage(from)
                        .setTargetLanguage(to)
                        .setExecutor(task -> PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK,
                                () -> ViumPageTranslationJni.get().runModelTask(task)))
                        .build());
                mLocalSource = from;
                mLocal = translator;
                if (!download) {
                    initializeDocument();
                    return;
                }
                Toast.makeText(mContext, R.string.vium_translation_progress, Toast.LENGTH_LONG).show();
                PostTask.postDelayedTask(TaskTraits.UI_DEFAULT, () -> {
                    if (!mClosed && request == mRequestId) fail(TRANSLATION_TIMEOUT);
                }, 180000);
                translator.downloadModelIfNeeded().addOnCompleteListener(task -> {
                    if (mClosed || request != mRequestId) return;
                    mRequestId++;
                    if (task.isSuccessful()) initializeDocument();
                    else fail(INITIALIZATION_ERROR);
                });
            } catch (RuntimeException | LinkageError e) {
                fail(INITIALIZATION_ERROR);
            }
        }

        private void translateLocalBatch(List<String> texts, boolean last) {
            int request = ++mRequestId;
            timeout(request);
            String source = mLocalSource;
            PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
                boolean[] preserve = new boolean[texts.size()];
                for (int i = 0; i < texts.size(); i++) {
                    String text = texts.get(i);
                    if (text.length() < 64) continue;
                    String detected = ViumPageTranslation.detectTextLanguage(mContext, text, source);
                    preserve[i] = !source.equals(modelLanguage(detected));
                }
                PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                    if (mClosed || request != mRequestId) return;
                    mRequestId++;
                    translateLocally(texts, preserve, new JSONArray(), last);
                });
            });
        }

        private void translateLocally(
                List<String> texts, boolean[] preserve, JSONArray translated, boolean last) {
            var translator = mLocal;
            if (mClosed || translator == null) return;
            while (translated.length() < texts.size() && preserve[translated.length()]) {
                translated.put(texts.get(translated.length()));
            }
            if (texts.size() == translated.length()) {
                applyBatch(translated, last);
                return;
            }
            int request = ++mRequestId;
            timeout(request);
            try {
                translator.translate(texts.get(translated.length())).addOnCompleteListener(task -> {
                    if (mClosed || request != mRequestId) return;
                    mRequestId++;
                    if (!task.isSuccessful() || task.getResult().isEmpty()) {
                        fail(TRANSLATION_ERROR);
                        return;
                    }
                    translated.put(task.getResult());
                    translateLocally(texts, preserve, translated, last);
                });
            } catch (RuntimeException | LinkageError e) {
                fail(TRANSLATION_ERROR);
            }
        }

        void start() {
            TranslationManager manager = mContext.getSystemService(TranslationManager.class);
            if (manager == null) {
                fail(INITIALIZATION_ERROR);
                return;
            }
            int request = ++mRequestId;
            timeout(request);
            try {
                var pair = mPath.get(mTranslators.size());
                var context = new TranslationContext.Builder(pair.getSourceSpec(), pair.getTargetSpec()).build();
                manager.createOnDeviceTranslator(context, mContext.getMainExecutor(),
                        translator -> {
                            if (mClosed || request != mRequestId) {
                                if (translator != null && !translator.isDestroyed()) translator.destroy();
                                return;
                            }
                            if (translator == null) {
                                fail(INITIALIZATION_ERROR);
                                return;
                            }
                            mRequestId++;
                            mTranslators.add(translator);
                            if (mTranslators.size() < mPath.size()) start();
                            else initializeDocument();
                        });
            } catch (RuntimeException e) {
                fail(INITIALIZATION_ERROR);
            }
        }

        private void initializeDocument() {
            evaluate("""
                    (()=>{
                      if(!document.body) return false;
                      globalThis[%s]={walker:document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),
                         pending:null,offset:0,records:[],batch:[],done:false};
                      return true;
                    })()
                    """.formatted(mKey), status -> {
                if (mClosed) return;
                if (!"true".equals(status)) fail(INITIALIZATION_ERROR);
                else readBatch();
            });
        }

        private void readBatch() {
            evaluate("""
                    (()=>{
                      const s=globalThis[%s], eligible=%s;
                      if(!s) return null;
                      const texts=[];
                      let chars=0;
                      s.batch=[];
                      while(texts.length<48 && chars<16000) {
                        if(!s.pending) {
                          let node;
                          do { node=s.walker.nextNode(); } while(node && !eligible(node));
                          if(!node){s.done=true;break;}
                          s.pending={node,original:node.data,parts:[],consumed:0,applied:null};
                          s.records.push(s.pending);
                          s.offset=0;
                        }
                        const current=s.pending, value=current.original;
                        let end=Math.min(value.length,s.offset+2000);
                        if(end<value.length) {
                          const space=value.lastIndexOf(' ',end);
                          if(space>s.offset+1000) end=space+1;
                          if(end>0 && value.charCodeAt(end-1)>=0xd800 && value.charCodeAt(end-1)<=0xdbff) end++;
                        }
                        const text=value.slice(s.offset,end), last=end===value.length;
                        texts.push(text); chars+=text.length;
                        s.batch.push({current,last,length:text.length});
                        s.offset=end;
                        if(last) s.pending=null;
                      }
                      return {texts,done:s.done};
                    })()
                    """.formatted(mKey, ViumPageTranslation.ELIGIBLE), response -> {
                if (mClosed) return;
                if (response == null) {
                    fail(TRANSLATION_ERROR);
                    return;
                }
                try {
                    JSONObject batch = new JSONObject(response);
                    JSONArray texts = batch.getJSONArray("texts");
                    if (texts.length() == 0) {
                        if (batch.getBoolean("done") && mApplied > 0) finish();
                        else fail(TRANSLATION_ERROR);
                        return;
                    }
                    if (texts.length() > 48) {
                        fail(TRANSLATION_ERROR);
                        return;
                    }
                    translateBatch(texts, batch.getBoolean("done"));
                } catch (JSONException e) {
                    fail(TRANSLATION_ERROR);
                }
            });
        }

        private void translateBatch(JSONArray texts, boolean last) throws JSONException {
            var source = new ArrayList<String>();
            for (int i = 0; i < texts.length(); i++) {
                String text = texts.getString(i);
                if (text.length() > 2001) {
                    fail(TRANSLATION_ERROR);
                    return;
                }
                source.add(text);
            }
            if (mLocal != null) {
                translateLocalBatch(source, last);
                return;
            }
            translatePart(0, source, output -> applyBatch(new JSONArray(output), last));
        }

        private void translatePart(int stage, List<String> input, Consumer<List<String>> done) {
            if (mClosed) return;
            if (stage == mTranslators.size()) {
                done.accept(input);
                return;
            }
            Translator translator = mTranslators.get(stage);
            if (translator.isDestroyed()) {
                fail(INITIALIZATION_ERROR);
                return;
            }
            var values = new ArrayList<TranslationRequestValue>();
            for (String text : input) values.add(TranslationRequestValue.forText(text));
            int requestId = ++mRequestId;
            timeout(requestId);
            try {
                TranslationRequest request = new TranslationRequest.Builder()
                        .setFlags(TranslationRequest.FLAG_TRANSLATION_RESULT)
                        .setTranslationRequestValues(values).build();
                translator.translate(request, mCancellation, mContext.getMainExecutor(), response -> {
                    if (mClosed || mRequestId != requestId) return;
                    mRequestId++;
                    var output = new ArrayList<String>();
                    if (response.getTranslationStatus() == TranslationResponse.TRANSLATION_STATUS_SUCCESS) {
                        var responses = response.getTranslationResponseValues();
                        for (int i = 0; i < input.size(); i++) {
                            TranslationResponseValue value = responses.get(i);
                            if (value == null || value.getStatusCode() != TranslationResponseValue.STATUS_SUCCESS
                                    || value.getText() == null || value.getText().length() == 0) break;
                            output.add(value.getText().toString());
                        }
                    }
                    if (output.size() == input.size()) translatePart(stage + 1, output, done);
                    else splitPart(stage, input, done);
                });
            } catch (RuntimeException e) {
                if (!mClosed && mRequestId == requestId) {
                    mRequestId++;
                    splitPart(stage, input, done);
                }
            }
        }

        private void splitPart(int stage, List<String> input, Consumer<List<String>> done) {
            if (input.size() == 1) {
                fail(TRANSLATION_ERROR);
                return;
            }
            int mid = input.size() / 2;
            translatePart(stage, input.subList(0, mid), left ->
                    translatePart(stage, input.subList(mid, input.size()), right -> {
                        var combined = new ArrayList<>(left);
                        combined.addAll(right);
                        done.accept(combined);
                    }));
        }

        private void applyBatch(JSONArray values, boolean last) {
            evaluate("""
                    (()=>{
                      const s=globalThis[%s], values=%s;
                      if(!s||s.batch.length!==values.length) return -1;
                      let applied=0;
                      for(let i=0;i<values.length;i++) {
                        const entry=s.batch[i], item=entry.current;
                        const text=item.original.slice(item.consumed, item.consumed+entry.length);
                        item.consumed+=entry.length;
                        item.parts.push(text.trim() ? text.match(/^\\s*/)[0]+values[i].trim()+text.match(/\\s*$/)[0] : text);
                        if(entry.last && item.node.isConnected && item.node.data===item.original) {
                          item.applied=item.parts.join('');
                          item.node.data=item.applied;
                          applied++;
                        }
                      }
                      s.batch=[];
                      return applied;
                    })()
                    """.formatted(mKey, values.toString()), response -> {
                if (mClosed) return;
                try {
                    double count = response == null ? -1 : Double.parseDouble(response);
                    int applied = (int) count;
                    if (applied != count || applied < 0 || applied > values.length()) {
                        fail(TRANSLATION_ERROR);
                        return;
                    }
                    mApplied += applied;
                    if (!last) readBatch();
                    else if (mApplied > 0) finish();
                    else fail(TRANSLATION_ERROR);
                } catch (NumberFormatException e) {
                    fail(TRANSLATION_ERROR);
                }
            });
        }

        private void timeout(int request) {
            PostTask.postDelayedTask(TaskTraits.UI_DEFAULT, () -> {
                if (!mClosed && mRequestId == request) fail(TRANSLATION_TIMEOUT);
            }, mFallback == null ? 30000 : 8000);
        }

        private void finish() {
            close();
            mJob = null;
            mResult.accept(SUCCESS);
        }

        private void fail(int error) {
            if (mClosed) return;
            Runnable fallback = mFallback;
            mFallback = null;
            if (fallback != null && mApplied == 0 && (error == INITIALIZATION_ERROR
                    || error == UNSUPPORTED_LANGUAGE || error == TRANSLATION_ERROR
                    || error == TRANSLATION_TIMEOUT)) {
                mRequestId++;
                mCancellation.cancel();
                fallback.run();
                return;
            }
            sCapabilities = null;
            close();
            mJob = null;
            revert(() -> mResult.accept(error));
        }

        void close() {
            if (mClosed) return;
            mClosed = true;
            mFallback = null;
            if (mPrompt != null) mPrompt.dismiss();
            if (mLocal != null) mLocal.close();
            mCancellation.cancel();
            for (var translator : mTranslators) {
                if (!translator.isDestroyed()) translator.destroy();
            }
            mTranslators.clear();
        }
    }
}
