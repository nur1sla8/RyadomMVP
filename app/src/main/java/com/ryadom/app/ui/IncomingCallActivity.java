package com.ryadom.app.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.WindowManager;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityIncomingBinding;
import com.ryadom.app.net.VolunteerServer;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Haptics;

/** Входящий вызов у волонтёра: кто, что нужно, как далеко; «Принять» / «Отклонить». */
public class IncomingCallActivity extends AppCompatActivity implements VolunteerServer.Listener {

    private ActivityIncomingBinding b;
    private VolunteerServer server;
    private VolunteerServer.IncomingCall call;
    private Ringtone ringtone;
    private CountDownTimer timer;
    private boolean decided;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        b = ActivityIncomingBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        server = App.get().volunteerServer();
        call = server.pending();
        if (call == null) {
            finish();
            return;
        }
        server.addListener(this);

        b.callerName.setText(call.callerName);
        b.helpType.setText(call.helpType.isEmpty() ? getString(R.string.help_unspecified) : call.helpType);
        b.distance.setText(getString(R.string.incoming_distance, Geo.formatDistance(call.distanceM)));

        b.btnAccept.setOnClickListener(v -> accept());
        b.btnDecline.setOnClickListener(v -> decline());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                decline();
            }
        });

        startRinging();
        startCountdown();
    }

    private void startRinging() {
        try {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ringtone.setLooping(true);
                ringtone.play();
            }
        } catch (RuntimeException ignored) {
            // нет мелодии на эмуляторе — достаточно вибрации и экрана
        }
        Haptics.ringPattern(this);
    }

    private void stopRinging() {
        if (ringtone != null && ringtone.isPlaying()) ringtone.stop();
        Haptics.stop(this);
    }

    private void startCountdown() {
        // Чуть дольше, чем ждёт звонящий: он сам пришлёт cancel, а это — страховка.
        long left = Config.RING_TIMEOUT_MS + 1000 - (System.currentTimeMillis() - call.receivedAtMs);
        if (left <= 0) {
            decline();
            return;
        }
        timer = new CountDownTimer(left, 250) {
            @Override
            public void onTick(long ms) {
                int sec = (int) Math.min(Config.RING_TIMEOUT_MS / 1000, Math.ceil(ms / 1000.0));
                b.countdown.setText(getString(R.string.incoming_countdown, sec));
                b.countdownBar.setProgressCompat((int) (1000L * ms / (Config.RING_TIMEOUT_MS + 1000)), false);
            }

            @Override
            public void onFinish() {
                decline();
            }
        }.start();
    }

    private void accept() {
        if (decided) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            b.countdown.setText(R.string.mic_required);
            return;
        }
        decided = true;
        stopRinging();
        if (timer != null) timer.cancel();
        b.btnAccept.setEnabled(false);
        b.btnDecline.setEnabled(false);
        b.countdown.setText(R.string.connecting);
        server.accept(call);
    }

    private void decline() {
        if (decided) return;
        decided = true;
        stopRinging();
        if (timer != null) timer.cancel();
        server.decline(call);
        finish();
    }

    // ---------- VolunteerServer.Listener ----------

    @Override
    public void onIncoming(VolunteerServer.IncomingCall c) {
    }

    @Override
    public void onIncomingCancelled(VolunteerServer.IncomingCall c) {
        if (c != call || decided) return;
        decided = true;
        stopRinging();
        if (timer != null) timer.cancel();
        b.btnAccept.setEnabled(false);
        b.btnDecline.setEnabled(false);
        b.countdown.setText(R.string.incoming_cancelled);
        App.runOnUiDelayed(this::finish, 1200);
    }

    @Override
    public void onAccepted(VolunteerServer.IncomingCall c) {
        if (c != call) return;
        startActivity(new Intent(this, CallActivity.class));
        finish();
    }

    @Override
    public void onError(String message) {
        b.countdown.setText(message);
        App.runOnUiDelayed(this::finish, 2000);
    }

    @Override
    protected void onDestroy() {
        stopRinging();
        if (timer != null) timer.cancel();
        if (server != null) server.removeListener(this);
        if (call != null && !decided) server.decline(call);
        super.onDestroy();
    }
}
