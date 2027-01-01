package ca.awake.display;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.*;

public final class Setup extends Activity {
    private SharedPreferences prefs;
    private LinearLayout panel;
    private TextView status;
    private EditText page;
    private Button usage, overlay, start, stop;

    private TextView label(int id, int size) {
        TextView text = new TextView(this);
        text.setText(id);
        text.setTextSize(size);
        text.setPadding(0, 6, 0, 6);
        panel.addView(text);
        return text;
    }

    private Button button(int id, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(id);
        button.setOnClickListener(click);
        panel.addView(button);
        return button;
    }

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        prefs = DisplayService.prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xff102641);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int margin = (int)(getResources().getDisplayMetrics().density * 36);
        panel.setPadding(margin, margin, margin, margin);
        scroll.addView(panel);
        setContentView(scroll);
        label(R.string.name, 26).setTextColor(Color.WHITE);
        status = label(R.string.stopped, 18);
        status.setTextColor(0xff90e9d6);
        stop = button(R.string.stop, v -> {
            prefs.edit().putBoolean("enabled", false).putBoolean("failed", false).apply();
            stopService(new Intent(this, DisplayService.class));
            refresh();
        });
        label(R.string.intro, 16);
        label(R.string.permissions, 14);
        usage = button(R.string.usage, v -> settings(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        overlay = button(R.string.overlay, v -> settings(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        page = new EditText(this);
        page.setHint(R.string.page);
        page.setSingleLine();
        page.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        page.setText(prefs.getString("url", ""));
        panel.addView(page);
        start = button(R.string.start, v -> enable());
    }

    private void settings(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            status.setText(R.string.manual);
        }
    }

    @Override public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean enabled = prefs.getBoolean("enabled", false);
        boolean access = DisplayService.usageAllowed(this);
        boolean draw = Settings.canDrawOverlays(this);
        status.setText(enabled ? R.string.running :
                prefs.getBoolean("failed", false) ? R.string.failed : R.string.stopped);
        stop.setVisibility(enabled ? View.VISIBLE : View.GONE);
        usage.setVisibility(access ? View.GONE : View.VISIBLE);
        overlay.setVisibility(draw ? View.GONE : View.VISIBLE);
        page.setEnabled(!enabled);
        start.setEnabled(!enabled && access && draw);
        (enabled ? stop : !access ? usage : !draw ? overlay : start).requestFocus();
    }

    private void enable() {
        String url = page.getText().toString().trim();
        if (!url.isEmpty() && !DisplayState.validUrl(url)) {
            page.setError(getString(R.string.invalid));
            page.requestFocus();
            return;
        }
        Intent browser = DisplayService.browser(this, url);
        if (browser == null) {
            status.setText(R.string.missing);
            return;
        }
        prefs.edit().putString("url", url).putBoolean("enabled", true)
                .putBoolean("failed", false).apply();
        try {
            startForegroundService(new Intent(this, DisplayService.class));
            startActivity(browser);
            finish();
        } catch (SecurityException | ActivityNotFoundException | IllegalStateException e) {
            DisplayService.failed(this);
            stopService(new Intent(this, DisplayService.class));
            refresh();
        }
    }
}
