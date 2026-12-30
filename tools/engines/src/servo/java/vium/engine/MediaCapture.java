package vium.engine;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import java.util.function.Consumer;

@SuppressWarnings("deprecation")
final class MediaCapture {
    final int id;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("Vium camera");
    private final Handler worker;
    private final Consumer<Boolean> result;
    private Camera camera;
    private SurfaceTexture texture;
    private volatile boolean audio;
    private volatile boolean video;
    private volatile boolean closed;
    private boolean ready;
    private int waiting;

    MediaCapture(int id, boolean audio, boolean video, Consumer<Boolean> result) {
        this.id = id;
        this.audio = audio;
        this.video = video;
        this.result = result;
        waiting = (audio ? 1 : 0) + (video ? 1 : 0);
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void open() {
        ui.postDelayed(() -> { if (!ready) fail(); },10000);
        if (video) worker.post(this::startVideo);
        if (audio) new Thread(this::startAudio,"Vium microphone").start();
    }

    private void received() {
        ui.post(() -> {
            if (!closed && --waiting == 0) {
                ready = true;
                result.accept(true);
            }
        });
    }

    private void fail() {
        ui.post(() -> {
            if (closed) return;
            close();
            result.accept(false);
        });
    }

    private void startAudio() {
        AudioRecord record = null;
        try {
            int min = AudioRecord.getMinBufferSize(48000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) { fail(); return; }
            record = new AudioRecord(MediaRecorder.AudioSource.MIC,48000,
                    AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(7680,min * 2));
            if (!audio) return;
            record.startRecording();
            byte[] bytes = new byte[1920];
            boolean first = true;
            while (audio) {
                int n = record.read(bytes,0,bytes.length);
                if (n <= 0) { fail(); break; }
                if (!audio) break;
                ServoNative.sample(id,0,0,n == bytes.length ? bytes : java.util.Arrays.copyOf(bytes,n));
                if (first) {
                    first = false;
                    android.util.Log.i("ViumServo","AudioRecord received "+n+" PCM bytes");
                    received();
                }
            }
        } catch (RuntimeException unavailable) {
            fail();
        } finally {
            if (record != null) record.release();
        }
    }

    private void startVideo() {
        if (!video) return;
        try {
            camera = Camera.open(0);
            var params = camera.getParameters();
            Camera.Size best = null;
            int distance = Integer.MAX_VALUE;
            for (var size : params.getSupportedPreviewSizes()) {
                int diff = Math.abs(size.width-640)+Math.abs(size.height-480);
                if (diff < distance && size.width <= 1920 && size.height <= 1080) {
                    best = size;
                    distance = diff;
                }
            }
            if (best == null) { fail(); return; }
            int width = best.width;
            int height = best.height;
            params.setPreviewSize(width,height);
            params.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(params);
            texture = new SurfaceTexture(false);
            camera.setPreviewTexture(texture);
            camera.setErrorCallback((code,source) -> fail());
            camera.setPreviewCallbackWithBuffer(new Camera.PreviewCallback() {
                boolean first = true;
                @Override public void onPreviewFrame(byte[] bytes, Camera source) {
                    if (!video || source != camera) return;
                    if (bytes == null || bytes.length < width*height*3/2) { fail(); return; }
                    ServoNative.sample(id,width,height,bytes);
                    if (first) {
                        first = false;
                        android.util.Log.i("ViumServo","Camera received "+width+"x"+height+" NV21");
                        received();
                    }
                    if (video) source.addCallbackBuffer(bytes);
                }
            });
            for (int i=0;i<3;i++) camera.addCallbackBuffer(new byte[width*height*3/2]);
            camera.startPreview();
        } catch (Exception unavailable) {
            fail();
        }
    }

    private void stopVideo() {
        if (camera != null) {
            camera.release();
            camera = null;
        }
        if (texture != null) {
            texture.release();
            texture = null;
        }
    }

    boolean release(boolean isVideo) {
        if (isVideo) {
            video = false;
            worker.post(this::stopVideo);
        } else audio = false;
        if (audio || video) return false;
        close();
        return true;
    }

    void close() {
        if (closed) return;
        closed = true;
        audio = false;
        video = false;
        ui.removeCallbacksAndMessages(null);
        worker.post(this::stopVideo);
        thread.quitSafely();
    }
}
