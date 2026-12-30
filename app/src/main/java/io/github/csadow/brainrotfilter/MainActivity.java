package io.github.csadow.brainrotfilter;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private TextView status;
    private Button youtube;
    private Button instagram;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        scroll.addView(body);
        setContentView(scroll);

        TextView intro = new TextView(this);
        intro.setText("Brainrot Probe — diagnostics only\n\n"
                + "Nothing is blocked. A timed sample reads visible resource IDs, UI structure, and bounds "
                + "in the app you select and reports experimental viewer matches. "
                + "It does not read messages, post text, or screenshots. Results stay in memory until cleared, "
                + "replaced, or the service stops. Nothing is uploaded.\n\n"
                + "Start a sample, switch to the target screen within 12 seconds, wait for the timer, "
                + "then return here to see the result.");
        body.addView(intro);
        button(body, "Open Accessibility settings", () ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        youtube = button(body, "Sample YouTube in 12 seconds", () -> arm(ProbePolicy.YOUTUBE));
        instagram = button(body, "Sample Instagram in 12 seconds", () -> arm(ProbePolicy.INSTAGRAM));
        button(body, "Refresh result", this::refresh);
        button(body, "Clear / cancel sample", () -> { ProbeService.discard(); refresh(); });
        status = new TextView(this);
        status.setTextIsSelectable(true);
        status.setSaveEnabled(false);
        body.addView(status);
    }

    private Button button(LinearLayout body, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        body.addView(button);
        return button;
    }

    private void arm(String target) {
        ProbeService.arm(target);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean enabled = ProbeService.isConnected();
        youtube.setEnabled(enabled);
        instagram.setEnabled(enabled);
        status.setText(ProbeService.status());
    }
}
