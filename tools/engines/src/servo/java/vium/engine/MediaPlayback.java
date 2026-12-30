package vium.engine;

import android.graphics.ImageFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.drm.DefaultDrmSessionManagerProvider;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.HashMap;
import java.util.function.BiConsumer;

final class MediaPlayback {
    private final HashMap<Integer,Clip> clips = new HashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread frames = new HandlerThread("ViumVideo");
    private final BiConsumer<Integer,String> send;
    private final Engine host;
    private boolean active = true;
    private boolean muted;

    MediaPlayback(Engine host, BiConsumer<Integer,String> send) {
        this.host = host;
        this.send = send;
    }

    void command(int id,String action,String value) {
        if (id <= 0) return;
        if ("open".equals(action)) {
            if (clips.containsKey(id)) return;
            if (clips.size() >= 4) {
                send.accept(id,"[\"error\"]");
                return;
            }
            Clip clip = new Clip(id);
            clips.put(id,clip);
            try {
                JSONObject options = new JSONObject(value);
                if ("com.widevine.alpha".equals(options.optString("system"))) {
                    host.protectedMedia(options.optString("page"),granted -> {
                        if (clip.closed) return;
                        if (!granted) {clip.fail();return;}
                        try { clip.open(options); } catch (RuntimeException e) { clip.fail(); }
                    });
                } else clip.open(options);
            } catch (RuntimeException | org.json.JSONException error) {
                clip.fail();
            }
            return;
        }
        Clip clip = clips.get(id);
        if (clip == null) return;
        try {
            switch (action) {
                case "play": clip.wanted = true; break;
                case "pause": clip.wanted = false; break;
                case "stop": clip.wanted = false; clip.seek = 0; break;
                case "volume": clip.level = Math.max(0,Math.min(1,Float.parseFloat(value))); break;
                case "rate": clip.rate = Math.max(.25f,Math.min(4,Float.parseFloat(value))); break;
                case "seek": clip.seek = Math.max(0,Math.round(1000 * Double.parseDouble(value))); break;
                case "close": clip.close(); return;
                default: return;
            }
            clip.apply();
        } catch (RuntimeException error) {
            clip.fail();
        }
    }

    void status(boolean visible,boolean silent) {
        active = visible;
        muted = silent;
        for (var clip : new java.util.ArrayList<>(clips.values())) clip.apply();
    }

    void reset() {
        for (var clip : new java.util.ArrayList<>(clips.values())) clip.close();
    }

    void close() {
        reset();
        if (frames.isAlive()) frames.quitSafely();
    }

    private final class Clip implements Player.Listener {
        final int id;
        ExoPlayer player;
        ImageReader reader;
        SurfaceView protectedVideo;
        boolean ready;
        boolean wanted;
        boolean playing;
        boolean audio;
        boolean encrypted;
        boolean licensed;
        boolean seeking;
        boolean video;
        boolean locating;
        boolean selecting = true;
        boolean recovered;
        long liveStart = C.TIME_UNSET;
        final androidx.media3.common.Timeline.Window window = new androidx.media3.common.Timeline.Window();
        String resource;
        volatile boolean closed;
        float level = 1;
        float rate = 1;
        long seek = -1;
        int width, height;

        Clip(int id) { this.id = id; }

        void open(JSONObject options) {
            boolean adaptive = options.optBoolean("adaptive");
            long length = options.optLong("size",C.LENGTH_UNSET);
            resource = options.optString("url");
            String type = options.optString("type");
            boolean widevine = "com.widevine.alpha".equals(options.optString("system"));
            if (widevine && (!adaptive || !android.media.MediaDrm.isCryptoSchemeSupported(C.WIDEVINE_UUID)))
                throw new IllegalArgumentException();
            MediaItem.Builder item = new MediaItem.Builder();
            DataSource.Factory data;
            DefaultDrmSessionManagerProvider drm = new DefaultDrmSessionManagerProvider();
            if (adaptive) {
                URI media = URI.create(resource);
                URI page = URI.create(options.optString("page"));
                if (media.getHost() == null || media.getRawUserInfo() != null
                        || !("https".equals(media.getScheme()) || ("http".equals(media.getScheme()) && "http".equals(page.getScheme()))))
                    throw new IllegalArgumentException();
                boolean dash = type.equals(MimeTypes.APPLICATION_MPD) || media.getPath().toLowerCase(java.util.Locale.ROOT).endsWith(".mpd");
                item.setUri(resource).setMimeType(dash ? MimeTypes.APPLICATION_MPD : MimeTypes.APPLICATION_M3U8);
                data = () -> new StreamSource(media,false);
                boolean secure = "https".equals(page.getScheme()) && StreamSource.same(page,media);
                if (widevine && (!secure || options.optString("license").isEmpty())) throw new IllegalArgumentException();
                if (secure && (dash || widevine)) {
                    String system = options.optString("system");
                    if (!widevine && !system.isEmpty() && !system.equals("org.w3.clearkey")) throw new IllegalArgumentException();
                    var config = new MediaItem.DrmConfiguration.Builder(widevine ? C.WIDEVINE_UUID : C.CLEARKEY_UUID)
                            .setMultiSession(widevine)
                            .setPlayClearContentWithoutKey(false);
                    String license = options.optString("license");
                    if (!license.isEmpty()) {
                        URI target = page.resolve(license);
                        if (!StreamSource.same(page,target)) throw new IllegalArgumentException();
                        config.setLicenseUri(target.toString()).setForceDefaultLicenseUri(true);
                    }
                    drm.setDrmHttpDataSourceFactory(() -> new StreamSource(page,true));
                    item.setDrmConfiguration(config.build());
                }
            } else {
                data = () -> new StreamSource(id,length);
                item.setUri("vium-media://stream/"+id);
                if (type.startsWith("video/") || type.startsWith("audio/")) item.setMimeType(type);
            }
            var load = new DefaultLoadControl.Builder().setBufferDurationsMs(3000,15000,450,1000)
                    .setTargetBufferBytes(12*1024*1024).setPrioritizeTimeOverSizeThresholds(false).build();
            player = new ExoPlayer.Builder(host.getContext())
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(data).setDrmSessionManagerProvider(drm))
                    .setLoadControl(load).build();
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,true).build());
            player.addListener(this);
            player.addAnalyticsListener(new AnalyticsListener() {
                @Override public void onDrmKeysLoaded(EventTime time) {
                    if (closed) return;
                    licensed = true;
                    if (!ready && player.getPlaybackState() == Player.STATE_READY)
                        Clip.this.onPlaybackStateChanged(Player.STATE_READY);
                }

                @Override public void onDrmSessionManagerError(EventTime time, Exception error) {
                    if (!licensed) ui.post(Clip.this::fail);
                }
            });
            player.setVolume(0);
            player.setMediaItem(item.build());
            player.prepare();
        }

        @Override public void onTracksChanged(Tracks tracks) {
            if (closed) return;
            if (tracks.isEmpty()) return;
            audio = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO);
            video = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO);
            for (var group: tracks.getGroups()) {
                for (int i=0;i<group.length;i++) {
                    boolean candidate = selecting && group.getType() == C.TRACK_TYPE_VIDEO && group.isTrackSupported(i);
                    if (!candidate && !group.isTrackSelected(i)) continue;
                    if (candidate) video = true;
                    var format = group.getTrackFormat(i);
                    if (format.drmInitData != null) encrypted = true;
                    if (format.width > 0 && format.height > 0) {
                        width = format.width;
                        height = format.height;
                    }
                }
            }
            if (video) surface();
            if (selecting) {
                selecting = false;
                if (video) player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,false).build());
            }
        }

        @Override public void onEvents(Player source, Player.Events events) {
            if (!closed && !ready && !selecting && source.getPlaybackState() == Player.STATE_READY)
                onPlaybackStateChanged(Player.STATE_READY);
        }

        @Override public void onRenderedFirstFrame() {
            if (encrypted) android.util.Log.i("ViumMedia","Protected video started");
        }

        @Override public void onVideoSizeChanged(VideoSize size) {
            if (closed || size.width <= 0 || size.height <= 0) return;
            width = size.width;
            height = size.height;
            surface();
        }

        private void surface() {
            try {
                if (encrypted) {
                    if (protectedVideo == null) {
                        if (reader != null) {
                            player.clearVideoSurface();
                            reader.close();
                            reader = null;
                        }
                        protectedVideo = new SurfaceView(host.getContext());
                        protectedVideo.setSecure(true);
                        protectedVideo.setZOrderMediaOverlay(true);
                        if (!(host.getParent() instanceof FrameLayout group)) throw new IllegalStateException();
                        group.addView(protectedVideo,new FrameLayout.LayoutParams(1,1));
                        player.setVideoSurfaceView(protectedVideo);
                        locate();
                    }
                    return;
                }
                if (width < 1 || height < 1 || (reader != null && width == reader.getWidth() && height == reader.getHeight())) return;
                if (width > 4096 || height > 4096 || (long)width*height > 8294400) throw new IllegalArgumentException();
                if (!frames.isAlive()) frames.start();
                var previous = reader;
                reader = ImageReader.newInstance(width,height,ImageFormat.YUV_420_888,3);
                reader.setOnImageAvailableListener(this::render,new Handler(frames.getLooper()));
                player.setVideoSurface(reader.getSurface());
                if (previous != null) previous.close();
            } catch (RuntimeException error) {
                ui.post(this::fail);
            }
        }

        void locate() {
            if (closed || protectedVideo == null || locating || !active) return;
            locating = true;
            host.evaluate("(()=>{const v=Array.from(document.querySelectorAll('video')).find(e=>e.currentSrc==="
                +JSONObject.quote(resource)+"||e.src==="+JSONObject.quote(resource)+");if(!v||!innerWidth)return null;"
                +"const r=v.getBoundingClientRect();return [r.x,r.y,r.width,r.height,innerWidth]})()",value -> {
                locating = false;
                if (closed || !active || protectedVideo == null) return;
                var params = new FrameLayout.LayoutParams(1,1);
                try {
                    JSONArray a = new JSONArray(value);
                    double scale = host.getWidth()/a.getDouble(4);
                    params.leftMargin = (int)Math.round(a.getDouble(0)*scale);
                    params.topMargin = (int)Math.round(a.getDouble(1)*scale);
                    params.width = Math.min(host.getWidth(),Math.max(1,(int)Math.round(a.getDouble(2)*scale)));
                    params.height = Math.min(host.getHeight(),Math.max(1,(int)Math.round(a.getDouble(3)*scale)));
                } catch (org.json.JSONException ignored) {}
                var old = (FrameLayout.LayoutParams)protectedVideo.getLayoutParams();
                if (params.leftMargin != old.leftMargin || params.topMargin != old.topMargin
                        || params.width != old.width || params.height != old.height) protectedVideo.setLayoutParams(params);
            });
        }

        @Override public void onPlaybackStateChanged(int state) {
            if (closed) return;
            if (state == Player.STATE_READY) {
                if (selecting || (encrypted && !licensed)) return;
                if (!ready) {
                    ready = true;
                    update("ready",player.isCurrentMediaItemLive() ? -1 : player.getDuration());
                    apply();
                }
                if (seeking) {
                    seeking = false;
                    update("seek",player.getCurrentPosition());
                }
            } else if (state == Player.STATE_ENDED) {
                wanted = playing = false;
                player.pause();
                ui.removeCallbacks(tick);
                long end = Math.max(player.getCurrentPosition(),player.getDuration());
                update("time",end);
                update("end",end);
            }
        }

        @Override public void onPlayerError(PlaybackException error) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && !recovered) {
                recovered = true;
                player.seekToDefaultPosition();
                player.prepare();
                return;
            }
            android.util.Log.w("ViumMedia",error.getErrorCodeName());
            fail();
        }

        void render(ImageReader source) {
            try (Image image = source.acquireLatestImage()) {
                if (image == null || closed) return;
                var crop = image.getCropRect();
                int step = Math.max(1,(Math.max(crop.width(),crop.height())+1279)/1280);
                int w = (crop.width()/step)&~1, h = (crop.height()/step)&~1;
                byte[] pixels = new byte[w*h*3/2];
                var planes = image.getPlanes();
                for (int i=0; i<3; i++) {
                    int sub = i == 0 ? 1 : 2;
                    int dst = i == 0 ? 0 : w*h + 2-i;
                    var plane = planes[i];
                    var buffer = plane.getBuffer();
                    int stride = plane.getRowStride(), pixel = plane.getPixelStride();
                    int offset = buffer.position()+(crop.top/sub)*stride+(crop.left/sub)*pixel;
                    for (int y=0; y<h/sub; y++) {
                        int row = offset + y*stride*step;
                        for (int x=0; x<w/sub; x++) {
                            pixels[dst] = buffer.get(row + x*pixel*step);
                            dst += sub;
                        }
                    }
                }
                if (!closed) ServoNative.sample(-id,w,h,pixels);
            } catch (RuntimeException error) {
                if (!closed && reader == source) ui.post(this::fail);
            }
        }

        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!playing || closed) return;
                locate();
                if (player.isPlaying()) update("time",player.getCurrentPosition());
                ui.postDelayed(this,200);
            }
        };

        void apply() {
            if (closed || player == null) return;
            player.setVolume(muted ? 0 : level);
            if (!ready) return;
            if (seek >= 0) {
                long target = seek;
                seek = -1;
                seeking = true;
                if (player.isCurrentMediaItemSeekable()) player.seekTo(target);
                if (seeking && player.getPlaybackState() == Player.STATE_READY) {
                    seeking = false;
                    update("seek",player.getCurrentPosition());
                }
            }
            if (player.getPlaybackParameters().speed != rate) player.setPlaybackSpeed(rate);
            if ((active && wanted) != playing) {
                playing = active && wanted;
                if (playing) {
                    if (player.isCurrentMediaItemLive() || player.getPlaybackState() == Player.STATE_ENDED)
                        player.seekToDefaultPosition();
                    player.play();
                    ui.post(tick);
                } else {
                    ui.removeCallbacks(tick);
                    player.pause();
                }
                update(playing ? "play" : "pause",player.getCurrentPosition());
            }
        }

        void update(String event,long position) {
            if (closed) return;
            boolean live = ready && player.isCurrentMediaItemLive();
            long buffered = ready ? player.getBufferedPosition() : 0;
            if (live && !event.equals("ready") && !player.getCurrentTimeline().isEmpty()) {
                long offset = player.getCurrentTimeline().getWindow(player.getCurrentMediaItemIndex(),window)
                        .getPositionInFirstPeriodMs();
                if (liveStart == C.TIME_UNSET) liveStart = offset + position;
                position = Math.max(0,position + offset - liveStart);
                buffered = Math.max(position,buffered + offset - liveStart);
            }
            send.accept(id,new JSONArray().put(event).put(position).put(width).put(height)
                    .put(audio).put(buffered).put(live).toString());
        }

        void fail() {
            if (closed) return;
            ready = false;
            update("error",0);
            close();
        }

        void close() {
            if (closed) return;
            closed = true;
            clips.remove(id);
            ui.removeCallbacks(tick);
            if (player != null) {
                player.removeListener(this);
                player.release();
            }
            if (reader != null) reader.close();
            if (protectedVideo != null && protectedVideo.getParent() instanceof ViewGroup parent)
                parent.removeView(protectedVideo);
        }
    }
}
