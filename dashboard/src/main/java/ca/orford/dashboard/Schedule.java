package ca.orford.dashboard;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.*;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import java.time.ZonedDateTime;

public final class Schedule extends BroadcastReceiver {
    private static final String TAG = "OrfordSchedule";
    private static final String WAKE = "ca.orford.dashboard.WAKE";
    private static final String SLEEP = "ca.orford.dashboard.SLEEP";

    static void install(Context context) {
        ZonedDateTime now = ZonedDateTime.now();
        arm(context, WAKE, next(now, 7));
        arm(context, SLEEP, next(now, 20));
    }

    // Advance by local calendar days so the hour survives daylight saving changes.
    static ZonedDateTime next(ZonedDateTime now, int hour) {
        ZonedDateTime at = now.toLocalDate().atTime(hour, 0).atZone(now.getZone());
        return at.isAfter(now) ? at : at.plusDays(1);
    }

    private static void arm(Context context, String action, ZonedDateTime at) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent event = PendingIntent.getBroadcast(context, 0,
            new Intent(context, Schedule.class).setAction(action),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        long time = at.toInstant().toEpochMilli();
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
            Log.w(TAG, "Exact alarms unavailable");
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, event);
        } else if (WAKE.equals(action)) {
            PendingIntent show = PendingIntent.getActivity(context, 0,
                new Intent(context, Dashboard.class), PendingIntent.FLAG_IMMUTABLE);
            alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(time, show), event);
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, event);
        }
        Log.i(TAG, action + " scheduled for " + at);
    }

    @Override public void onReceive(Context context, Intent intent) {
        install(context);
        PowerManager power = context.getSystemService(PowerManager.class);
        if (SLEEP.equals(intent.getAction())) {
            // Release the video decoder before Fire OS tears down the display surface.
            Dashboard.stopCameraForStandby();
            Log.i(TAG, "Standby requested: " + (power.isInteractive() && Standby.sleep()));
        } else if (WAKE.equals(intent.getAction())) {
            Log.i(TAG, "Waking dashboard");
            WakeService.enable(context, true);
            if (!power.isInteractive()) {
                // RTC_WAKEUP wakes only the CPU. Light the display until Dashboard takes over.
                power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK |
                    PowerManager.ACQUIRE_CAUSES_WAKEUP, "Orford:Morning").acquire(15000);
            }
        }
    }
}
