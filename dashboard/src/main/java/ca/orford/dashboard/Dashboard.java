package ca.orford.dashboard;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.JSONArray;
import java.io.ByteArrayInputStream;

public final class Dashboard extends Activity {
    private static final String PAGE = "https://patrouilleorford.ca/tv";
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private FrameLayout panel;
    private TextureView video;
    private TextView message, offline;
    private Giroux camera;
    private static Dashboard foreground;
    private long suspendCameraUntil;

    static void stopCameraForStandby() {
        if (foreground != null) {
            // The web layout poll can run again while Fire OS is still going to sleep.
            foreground.suspendCameraUntil = SystemClock.elapsedRealtime() + 5000;
            foreground.hideCamera();
        }
    }
    private boolean preview, resumed, ready, sos;
    private int revision;
    private final Runnable reload = () -> web.loadUrl(PAGE);

    private TextView label(String value) {
        TextView text = new TextView(this);
        text.setGravity(Gravity.CENTER);
        text.setTextColor(Color.WHITE);
        text.setBackgroundColor(0xff10243a);
        text.setTextSize(16);
        text.setText(value);
        return text;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Schedule.install(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(0xff061321);
        root.addView(web);
        offline = label("Connexion à Patrouille Orford…");
        root.addView(offline);
        panel = new FrameLayout(this);
        panel.setVisibility(View.GONE);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff10243a);
        background.setCornerRadius(16);
        panel.setBackground(background);
        panel.setClipToOutline(true);
        video = new TextureView(this);
        panel.addView(video);
        TextView caption = label("  Mont Giroux  ");
        caption.setTextSize(13);
        caption.setBackgroundColor(0xaa061321);
        panel.addView(caption, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        message = label("");
        panel.addView(message);
        root.addView(panel);
        setContentView(root);
        camera = new Giroux(video, status -> {
            message.setText(status);
            message.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
        });
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Paired dashboards must sound SOS alerts after unattended startup.
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return req.isForMainFrame() && !PAGE.equals(req.getUrl().toString());
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String host = req.getUrl().getHost();
                // Prevent both the embedded player and its iframe fallback from decoding the feed.
                if (host != null && (host.equals("ipcamlive.com") || host.endsWith(".ipcamlive.com")))
                    return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                return null;
            }

            @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
                ready = false;
                revision++;
                if (!preview) hideCamera();
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (!PAGE.equals(url)) return;
                CookieManager.getInstance().flush();
                ready = true;
                if (resumed) inspect();
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) unavailable();
            }
        });
        web.loadUrl(PAGE);
    }

    private void unavailable() {
        offline.setText("Connexion interrompue · Nouvel essai dans 15 s");
        offline.setVisibility(View.VISIBLE);
        main.removeCallbacks(reload);
        main.postDelayed(reload, 15000);
    }

    // Follow the camera panel when the dashboard changes layout or scale.
    private void inspect() {
        if (!ready || !resumed) return;
        int expected = ++revision;
        web.evaluateJavascript("""
            (() => {
              if (document.querySelector('form[action="/tv"] input[name=code]')) return ["pair"];
              if (document.querySelector('#tv-sos:not([hidden])')) return ["sos"];
              const c = document.querySelector('#tv .camera');
              if (!c) return [];
              const b = document.querySelector('#retry-camera');
              if (b && !b.dataset.native) {
                b.dataset.native = "1";
                b.addEventListener("click", () => c.dataset.refresh = "1");
              }
              const refresh = !!c.dataset.refresh;
              delete c.dataset.refresh;
              const r = c.getBoundingClientRect();
              return [r.left/innerWidth,r.top/innerHeight,r.width/innerWidth,r.height/innerHeight,
                      !!document.querySelector('header details[open]'),refresh];
            })()
            """, raw -> {
                if (expected != revision || !resumed) return;
                try {
                    JSONArray rect = new JSONArray(raw);
                    if (rect.length() == 0) throw new IllegalStateException();
                    offline.setVisibility(View.GONE);
                    main.removeCallbacks(reload);
                    sos = "sos".equals(rect.optString(0));
                    if (rect.length() == 1) preview = false;
                    if (!preview) {
                        if (rect.length() == 1 || rect.getBoolean(4)) hideCamera();
                        else {
                            if (rect.getBoolean(5)) camera.stop();
                            showCamera((float) rect.getDouble(0), (float) rect.getDouble(1),
                                (float) rect.getDouble(2), (float) rect.getDouble(3));
                        }
                    }
                    main.postDelayed(this::inspect, 500);
                } catch (Exception e) {
                    if (!preview) hideCamera();
                    unavailable();
                }
            });
    }

    private void showCamera(float x, float y, float width, float height) {
        if (SystemClock.elapsedRealtime() < suspendCameraUntil) return;
        int w = Math.round(width * web.getWidth()), h = Math.round(height * web.getHeight());
        if (w <= 0 || h <= 0) return;
        int left = Math.round(x * web.getWidth()), top = Math.round(y * web.getHeight());
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (params.width != w || params.height != h || params.leftMargin != left || params.topMargin != top) {
            params.width = w;
            params.height = h;
            params.leftMargin = left;
            params.topMargin = top;
            panel.setLayoutParams(params);
            float ratio = 16f * h / (9f * w);
            video.setScaleX(Math.max(1, ratio));
            video.setScaleY(Math.max(1, 1 / ratio));
        }
        panel.setVisibility(View.VISIBLE);
        camera.start();
    }

    private void hideCamera() {
        if (panel.getVisibility() == View.VISIBLE) {
            camera.stop();
            panel.setVisibility(View.GONE);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_BACK && (sos || preview)) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                preview = false;
                hideCamera();
                web.evaluateJavascript("document.querySelector('#tv-sos:not([hidden]) #sos-back')?.click()", null);
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (sos) return true;
            if (event.getAction() == KeyEvent.ACTION_UP) {
                preview = !preview;
                if (preview) showCamera(0, 0, 1, 1);
                else hideCamera();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // Cover Back pressed between the DOM takeover and the next native camera poll.
    @Override public void onBackPressed() {
        web.evaluateJavascript("""
            (() => {
              const button = document.querySelector('#tv-sos:not([hidden]) #sos-back');
              if (!button) return false;
              button.click();
              return true;
            })()
            """, handled -> {
                if (!"true".equals(handled) && resumed) super.onBackPressed();
            });
    }

    @Override protected void onResume() {
        super.onResume();
        WakeService.enable(this, false);
        suspendCameraUntil = 0;
        foreground = this;
        resumed = true;
        web.onResume();
        if (preview) web.post(() -> { if (resumed) showCamera(0, 0, 1, 1); });
        if (ready) inspect();
    }

    @Override protected void onPause() {
        if (foreground == this) foreground = null;
        resumed = false;
        revision++;
        main.removeCallbacksAndMessages(null);
        hideCamera();
        web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        camera.destroy();
        web.destroy();
        super.onDestroy();
    }
}
