package ca.orford.dashboard;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

// Only the system can bind this service. No accessibility events are requested.
public final class Standby extends AccessibilityService {
    private static Standby connected;

    @Override protected void onServiceConnected() {
        connected = this;
    }

    @Override public void onDestroy() {
        if (connected == this) connected = null;
        super.onDestroy();
    }

    static boolean sleep() {
        return connected != null && connected.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
