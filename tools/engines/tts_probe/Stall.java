package org.vium.stalltts;

import android.os.SystemClock;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.util.Log;

public final class Stall extends TextToSpeechService {
    private synchronized int next(String name) {
        var state = getSharedPreferences("attempts", MODE_PRIVATE);
        int number = state.getInt(name, 0) + 1;
        state.edit().putInt(name, number).commit();
        Log.i("SpeechProbe", name + " " + number);
        return number;
    }

    @Override public String onGetDefaultVoiceNameFor(String language, String country, String variant) {
        if (next("initialize") == 1) SystemClock.sleep(11000);
        return "en-US";
    }

    @Override protected String[] onGetLanguage() {
        return new String[]{"eng", "USA", ""};
    }

    @Override protected int onIsLanguageAvailable(String language, String country, String variant) {
        return language.equals("eng") && country.equals("USA")
                ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
    }

    @Override protected int onLoadLanguage(String language, String country, String variant) {
        return onIsLanguageAvailable(language, country, variant);
    }

    @Override protected void onStop() {
        Log.i("SpeechProbe", "stop");
    }

    @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        int number = next("synthesis");
        if (number == 1) SystemClock.sleep(13200);
        callback.start(16000, android.media.AudioFormat.ENCODING_PCM_16BIT, 1);
        byte[] data = new byte[Math.min(1600, callback.getMaxBufferSize())];
        for (int i = 0; i < 600; i++) {
            if (callback.audioAvailable(data, 0, data.length) != 0) break;
        }
        callback.done();
        Log.i("SpeechProbe", "completed " + number);
    }
}
