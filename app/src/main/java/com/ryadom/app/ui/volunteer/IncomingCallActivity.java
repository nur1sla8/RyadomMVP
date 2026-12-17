package com.ryadom.app.ui.volunteer;

import android.Manifest;
import android.content.Context;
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
import com.ryadom.app.call.IncomingCall;
import com.ryadom.app.call.IncomingCalls;
import com.ryadom.app.databinding.ActivityIncomingBinding;
import com.ryadom.app.ui.CallActivity;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Haptics;

/** Входящий вызов у волонтёра: кто, что нужно, как далеко; «Принять» / «Отклонить». */
public class IncomingCallActivity extends AppCompatActivity implements IncomingCalls.Listener {

    private ActivityIncomingBinding b;
    private IncomingCalls server;
    private IncomingCall call;
    private final Object ringLock = new Object();
    private Ringtone ringtone;
    private boolean ringStopped;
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

        server = App.get().incomingCalls();
        call = server.pending();
        if (call == null) {
            finish();
            return;
        }
        server.addListener(this);

        if (call.planned) {
            b.callKind.setText(R.string.incoming_planned_label);
            b.callKind.setTextColor(ContextCompat.getColor(this, R.color.wait));
            b.callKind.setBackgroundResource(R.drawable.bg_pill_gold);
        }
        b.callerName.setText(call.callerName);
        b.avatar.setText(Ui.initial(call.callerName));
        b.helpType.setText(call.helpType.isEmpty() ? getString(R.string.help_unspecified) : call.helpType);
        Ui.show(b.needs, !call.needs.isEmpty());
        b.needs.setText(getString(R.string.task_needs, call.needs));
        String distance = getString(R.string.incoming_distance, Geo.formatDistance(call.distanceM));
        b.distance.setText(call.locationTest ? distance + getString(R.string.distance_test_suffix) : distance);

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

    /** Мелодия готовится в фоне: на слабом телефоне это секунды, а экран вызова должен открыться сразу. */
    private void startRinging() {
        Haptics.ringPattern(this);
        Context app = getApplicationContext();
        new Thread(() -> {
            try {
                Ringtone r = RingtoneManager.getRingtone(app,
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
                if (r == null) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) r.setLooping(true);
                synchronized (ringLock) {
                    if (ringStopped) return; // ответили раньше, чем мелодия загрузилась
                    ringtone = r;
                    r.play();
                }
            } catch (RuntimeException ignored) {
                // нет мелодии на эмуляторе — достаточно вибрации и экрана
            }
        }, "ringtone").start();
    }

    private void stopRinging() {
        Haptics.stop(this);
        // Тоже в фоне: иначе кнопка «Принять» ждала бы, пока мелодия начнёт играть.
        new Thread(() -> {
            synchronized (ringLock) {
                ringStopped = true;
                if (ringtone != null) ringtone.stop();
                ringtone = null;
            }
        }, "ringtone-stop").start();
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

    // ---------- IncomingCalls.Listener ----------

    @Override
    public void onIncoming(IncomingCall c) {
    }

    @Override
    public void onIncomingCancelled(IncomingCall c) {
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
    public void onAccepted(IncomingCall c) {
        if (c != call) return;
        if (c.takenRequestId != null) {
            startActivity(VolunteerActiveTaskActivity.intent(this, c.takenRequestId));
            finish();
            return;
        }
        Intent talk = new Intent(this, CallActivity.class);
        String requestId = App.get().callSession().requestId();
        // Под звонком лежит экран помощи: после разговора волонтёр сразу видит адрес и контакты.
        if (requestId == null) startActivity(talk);
        else startActivities(new Intent[]{VolunteerActiveTaskActivity.intent(this, requestId), talk});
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
