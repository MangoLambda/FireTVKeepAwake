package ca.awake.display;

import android.app.*;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;

public final class DisplayService extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DisplayState state = new DisplayState();
    private View dot;
    private String foreground = "";
    private long since;
    private String homePackage;
    private Intent silk;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("display", MODE_PRIVATE);
    }

    static void failed(Context c) {
        prefs(c).edit().putBoolean("enabled", false).putBoolean("failed", true).apply();
    }

    static boolean usageAllowed(Context c) {
        return c.getSystemService(AppOpsManager.class).checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    static Intent browser(Context c, String url) {
        PackageManager pm = c.getPackageManager();
        for (String pkg : new String[]{"com.amazon.cloud9", "com.amazon.silk"}) {
            Intent intent;
            if (url.isEmpty()) {
                intent = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (intent == null) intent = pm.getLaunchIntentForPackage(pkg);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg);
            }
            if (intent != null && intent.resolveActivity(pm) != null)
                return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        return null;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                "display", getString(R.string.name), NotificationManager.IMPORTANCE_LOW));
        PendingIntent setup = PendingIntent.getActivity(this, 0, new Intent(this, Setup.class),
                PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "display")
                .setSmallIcon(R.drawable.sun).setContentTitle(getString(R.string.name))
                .setContentText(getString(R.string.running)).setOngoing(true)
                .setContentIntent(setup).build());
        ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        if (home != null && !"android".equals(home.activityInfo.packageName))
            homePackage = home.activityInfo.packageName;
        // Never carry a foreground app from the previous boot into this session.
        since = System.currentTimeMillis() - Math.min(120_000L, SystemClock.elapsedRealtime());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!prefs(this).getBoolean("enabled", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        silk = browser(this, prefs(this).getString("url", ""));
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    private void updateForeground() {
        long now = System.currentTimeMillis();
        if (now < since) {
            since = now;
            foreground = "";
        }
        UsageEvents events = getSystemService(UsageStatsManager.class).queryEvents(since, now);
        if (events == null) {
            foreground = "";
            return;
        }
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.getNextEvent(event)) {
            String pkg = event.getPackageName();
            if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) foreground = pkg;
            else if (event.getEventType() == UsageEvents.Event.MOVE_TO_BACKGROUND
                    && foreground.equals(pkg)) foreground = "";
        }
        since = now;
    }

    private void keepAwake(boolean show) {
        if (show == (dot != null)) return;
        WindowManager wm = getSystemService(WindowManager.class);
        if (!show) {
            wm.removeView(dot);
            dot = null;
            return;
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(4, 4,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.END;
        View indicator = new View(this);
        indicator.setBackgroundColor(0xff90e9d6);
        wm.addView(indicator, params);
        dot = indicator;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                if (silk == null || !usageAllowed(DisplayService.this)
                        || !Settings.canDrawOverlays(DisplayService.this)) {
                    fail();
                    return;
                }
                updateForeground();
                boolean awake = getSystemService(PowerManager.class).isInteractive()
                        && !getSystemService(KeyguardManager.class).isKeyguardLocked();
                boolean inSilk = "com.amazon.cloud9".equals(foreground)
                        || "com.amazon.silk".equals(foreground);
                boolean home = "com.amazon.tv.launcher".equals(foreground)
                        || foreground.equals(homePackage);
                DisplayState.Action action = state.check(awake, inSilk, home, SystemClock.elapsedRealtime());
                keepAwake(action == DisplayState.Action.KEEP_AWAKE);
                if (action == DisplayState.Action.REOPEN) startActivity(silk);
                if (action == DisplayState.Action.FAILED) {
                    fail();
                    return;
                }
                handler.postDelayed(this, 2000);
            } catch (SecurityException | ActivityNotFoundException | WindowManager.BadTokenException e) {
                fail();
            }
        }
    };

    private void fail() {
        failed(this);
        stopSelf();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        keepAwake(false);
        super.onDestroy();
    }
}
