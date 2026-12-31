package io.github.csadow.brainrotfilter;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private TextView status;
    private TextView blockingStatus;
    private Button youtube;
    private Button instagram;
    private Button blocking;
    private Button pause;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable updateControls = new Runnable() {
        @Override public void run() {
            refreshControls();
            handler.postDelayed(this, 500);
        }
    };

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
        intro.setText("Brainrot Probe — viewer-blocking prototype\n\n"
                + "Blocking starts off. If you turn it on, Brainrot Probe checks visible resource IDs "
                + "in YouTube and Instagram and presses Back on confirmed Shorts and Reels viewers. "
                + "It does not hide tabs or feed previews. Your opt-in and pause timing are saved "
                + "on this device. Blocking requires Android Accessibility permission. "
                + "No screen data is saved or uploaded.");
        body.addView(intro);
        button(body, "Open Accessibility settings", () ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        blockingStatus = new TextView(this);
        body.addView(blockingStatus);
        blocking = button(body, "Turn on viewer blocking", () -> {
            ProbeService.toggleBlocking();
            refreshControls();
        });
        pause = button(body, "Request 5-minute pause (30-second wait)", () -> {
            ProbeService.togglePause();
            refreshControls();
        });
        TextView diagnostic = new TextView(this);
        diagnostic.setText("\nManual diagnostic\nA sample temporarily suspends blocking and reads "
                + "visible resource IDs, structure, and bounds, not screen text, descriptions, "
                + "or screenshots. Switch to the selected app within 12 seconds, leave the test "
                + "screen open, then return here for the result.");
        body.addView(diagnostic);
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
        handler.post(updateControls);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(updateControls);
        super.onPause();
    }

    private void refresh() {
        refreshControls();
        status.setText(ProbeService.status());
    }

    private void refreshControls() {
        boolean enabled = ProbeService.isConnected();
        youtube.setEnabled(enabled);
        instagram.setEnabled(enabled);
        boolean blockingEnabled = ProbeService.blockingEnabled();
        blocking.setEnabled(enabled);
        String blockingLabel = ProbeService.blockingOptedIn()
                ? "Turn off viewer blocking" : "Turn on viewer blocking";
        if (!blockingLabel.contentEquals(blocking.getText())) blocking.setText(blockingLabel);
        pause.setEnabled(blockingEnabled);
        long seconds = (ProbeService.pauseRemaining() + 999) / 1_000;
        String label = seconds == 0 ? "Request 5-minute pause (30-second wait)"
                : (ProbeService.isPaused() ? "Resume now (" + seconds + "s left)"
                : "Cancel pause request (starts in " + seconds + "s)");
        if (!label.contentEquals(pause.getText())) pause.setText(label);
        String liveStatus = ProbeService.blockingStatus();
        if (!liveStatus.contentEquals(blockingStatus.getText())) blockingStatus.setText(liveStatus);
    }
}
