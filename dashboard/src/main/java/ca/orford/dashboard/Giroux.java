package ca.orford.dashboard;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.TextureView;
import androidx.media3.common.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** The camera directory changes whenever IPCamLive restarts the feed. */
final class Giroux {
    private static final String TAG = "OrfordCamera";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService resolver = Executors.newSingleThreadExecutor();
    private final TextureView video;
    private final Consumer<String> status;
    private ExoPlayer player;
    private int generation;
    private boolean active;
    private long previousPosition;

    Giroux(TextureView video, Consumer<String> status) {
        this.video = video;
        this.status = status;
    }

    private static Uri resolve() throws Exception {
        HttpURLConnection request = (HttpURLConnection) new URL(
            "https://g1.ipcamlive.com/player/snapshot.php?alias=69247706b6ce0").openConnection();
        try {
            request.setRequestMethod("HEAD");
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(6000);
            request.setReadTimeout(6000);
            request.setUseCaches(false);
            int code = request.getResponseCode();
            String location = request.getHeaderField("Location");
            if (code < 300 || code >= 400 || location == null ||
                !location.matches("https://s[0-9]+\\.ipcamlive\\.com/streams/[a-zA-Z0-9_-]+/snapshot\\.jpg"))
                throw new java.io.IOException("Camera unavailable (" + code + ")");
            return Uri.parse(location.replace("snapshot.jpg", "stream.m3u8"));
        } finally {
            request.disconnect();
        }
    }

    void start() {
        if (active) return;
        active = true;
        connect();
    }

    private void connect() {
        int attempt = ++generation;
        status.accept("Connexion au mont Giroux…");
        resolver.execute(() -> {
            try {
                Uri stream = resolve();
                main.post(() -> {
                    if (attempt == generation) play(stream, attempt);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (attempt == generation) retry();
                });
            }
        });
    }

    private void play(Uri stream, int attempt) {
        // Never let a decoder error fall back to the MediaTek hardware decoder.
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(video.getContext())
            .setMediaCodecSelector((mime, secure, tunneled) -> {
                var decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneled);
                if (!MimeTypes.isVideo(mime)) return decoders;
                var allowed = new ArrayList<androidx.media3.exoplayer.mediacodec.MediaCodecInfo>();
                for (var codec : decoders) {
                    if (codec.softwareOnly && (codec.name.equals("c2.android.avc.decoder") ||
                        codec.name.equals("OMX.google.h264.decoder"))) allowed.add(codec);
                }
                return allowed;
            });
        player = new ExoPlayer.Builder(video.getContext(), renderers)
            .setLoadControl(new DefaultLoadControl.Builder()
                .setBufferDurationsMs(3000, 9000, 1000, 2000).build()).build();
        player.setVideoTextureView(video);
        player.setVolume(0);
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onVideoDecoderInitialized(EventTime time, String name, long init, long duration) {
                Log.i(TAG, "Decoder " + name);
            }
            @Override public void onDroppedVideoFrames(EventTime time, int count, long elapsed) {
                Log.i(TAG, "Dropped " + count + " frames in " + elapsed + " ms");
            }
        });
        player.addListener(new Player.Listener() {
            @Override public void onRenderedFirstFrame() {
                if (generation != attempt) return;
                Log.i(TAG, "First frame");
                status.accept("");
            }
            @Override public void onPlayerError(PlaybackException error) {
                if (generation != attempt) return;
                Log.w(TAG, error.getErrorCodeName());
                main.post(() -> { if (generation == attempt) retry(); });
            }
        });
        player.setMediaItem(MediaItem.fromUri(stream));
        player.prepare();
        player.play();
        previousPosition = -1;
        main.postDelayed(this::checkPlayback, 15000);
    }

    private void checkPlayback() {
        if (player == null) return;
        long position = player.getCurrentPosition();
        if (position == previousPosition || !player.isPlaying()) {
            retry();
            return;
        }
        previousPosition = position;
        main.postDelayed(this::checkPlayback, 15000);
    }

    private void release() {
        generation++;
        main.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        player = null;
    }

    private void retry() {
        release();
        status.accept("Caméra indisponible · Nouvel essai dans 30 s");
        main.postDelayed(this::connect, 30000);
    }

    void stop() {
        active = false;
        release();
    }

    void destroy() {
        stop();
        resolver.shutdownNow();
    }
}
