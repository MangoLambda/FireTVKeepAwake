package ca.awake.display;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class Boot extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                && DisplayService.prefs(context).getBoolean("enabled", false)) {
            try {
                context.startForegroundService(new Intent(context, DisplayService.class));
            } catch (IllegalStateException | SecurityException e) {
                DisplayService.failed(context);
            }
        }
    }
}
