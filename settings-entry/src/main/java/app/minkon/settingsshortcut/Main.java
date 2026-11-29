package app.minkon.settingsshortcut;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

public class Main extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        View content = findViewById(R.id.content);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) content.getLayoutParams();
        params.width = Math.min(getResources().getDisplayMetrics().widthPixels,
                Math.round(576 * getResources().getDisplayMetrics().density));
        content.setLayoutParams(params);

        TextView device = findViewById(R.id.device);
        device.setText(Build.MODEL + "  ·  Android " + Build.VERSION.RELEASE);
        bind(R.id.system, R.string.system_page, Settings.ACTION_SETTINGS);
    }

    @Override protected void onResume() {
        super.onResume();
        int dev = stateOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED);
        int usb = stateOf(Settings.Global.ADB_ENABLED);
        showState(R.id.dev_state, dev);
        showState(R.id.usb_state, usb);
        TextView hint = findViewById(R.id.hint);
        hint.setVisibility(dev == 1 && usb == 1 ? View.GONE : View.VISIBLE);
        hint.setText(dev == 1 ? R.string.usb_hint : R.string.build_hint);
        bind(dev == 1 ? R.id.primary : R.id.secondary, R.string.developer_page,
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        bind(dev == 1 ? R.id.secondary : R.id.primary, R.string.device_page, Settings.ACTION_DEVICE_INFO_SETTINGS);
    }

    private int stateOf(String key) {
        try {
            return Settings.Global.getInt(getContentResolver(), key, -1);
        } catch (SecurityException unavailable) {
            return -1;
        }
    }

    private void showState(int id, int value) {
        TextView view = findViewById(id);
        view.setText(value == 1 ? R.string.enabled : value == 0 ? R.string.disabled : R.string.unknown);
    }

    private void bind(int id, int label, String action) {
        Button button = findViewById(id);
        button.setText(label);
        button.setOnClickListener(ignored -> {
            TextView message = findViewById(R.id.message);
            try {
                startActivity(new Intent(action));
                message.setVisibility(View.GONE);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                message.setText(action.equals(Settings.ACTION_SETTINGS) ? getString(R.string.missing_settings)
                        : getString(R.string.missing_page, getString(label)));
                message.setVisibility(View.VISIBLE);
            }
        });
    }
}
