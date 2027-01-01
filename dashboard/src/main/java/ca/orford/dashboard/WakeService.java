package ca.orford.dashboard;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.util.Log;

/** SCREEN_ON must be registered at runtime, including while Home is visible. */
public final class WakeService extends Service {
    private static final String TAG = "OrfordWake";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable open = () -> {
        if (!getSystemService(PowerManager.class).isInteractive()) return;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        try {
            Log.i(TAG, "Opening dashboard");
            startActivity(new Intent(this, Dashboard.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (SecurityException e) {
            Log.w(TAG, "Launch blocked", e);
        }
    };

    private final BroadcastReceiver display = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            handler.removeCallbacks(open);
            Log.i(TAG, intent.getAction());
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                // Give the launcher time to restore its own task before switching.
                handler.postDelayed(open, 2500);
            }
        }
    };

    static void enable(Context context, boolean boot) {
        if (!Settings.canDrawOverlays(context)) return;
        try {
            Intent start = new Intent(context, WakeService.class);
            if (boot) start.setAction(Intent.ACTION_BOOT_COMPLETED);
            context.startForegroundService(start);
        } catch (IllegalStateException | SecurityException e) {
            Log.w(TAG, "Cannot start wake monitoring", e);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("wake", "Réveil du téléviseur",
            NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "wake")
            .setSmallIcon(R.drawable.crest)
            .setContentTitle("Patrouille Orford")
            .setContentText("Ouverture automatique à la sortie de veille")
            .setOngoing(true).build());
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(display, filter);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            handler.removeCallbacks(open);
            handler.postDelayed(open, 5000);
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        handler.removeCallbacks(open);
        unregisterReceiver(display);
        super.onDestroy();
    }
}
