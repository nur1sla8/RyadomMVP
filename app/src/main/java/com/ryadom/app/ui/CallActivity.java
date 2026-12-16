package com.ryadom.app.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.call.CallSession;
import com.ryadom.app.databinding.ActivityCallBinding;
import com.ryadom.app.util.Geo;

import java.util.Locale;

/** Активный голосовой звонок — одинаковый для обеих ролей. */
public class CallActivity extends AppCompatActivity implements CallSession.Listener {

    private ActivityCallBinding b;
    private CallSession session;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private boolean closing;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ticker.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityCallBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        session = App.get().callSession();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        b.btnMic.setOnClickListener(v -> session.setMuted(!session.isMuted()));
        b.btnSpeaker.setOnClickListener(v -> session.setSpeaker(!session.isSpeakerOn()));
        b.btnHangup.setOnClickListener(v -> session.hangup());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (session.isActive()) {
                    Toast.makeText(CallActivity.this, R.string.call_back_hint, Toast.LENGTH_SHORT).show();
                } else {
                    finish();
                }
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        session.setListener(this);
        ticker.post(tick);
    }

    @Override
    protected void onStop() {
        ticker.removeCallbacks(tick);
        session.setListener(null);
        super.onStop();
    }

    @Override
    public void onCallChanged() {
        render();
    }

    private void render() {
        CallSession.State state = session.state();
        if (state == CallSession.State.IDLE) {
            finish();
            return;
        }

        b.peerName.setText(session.peerName());
        b.avatar.setText(Ui.initial(session.peerName()));
        b.peerRole.setText(session.isCaller()
                ? getString(R.string.call_role_volunteer)
                : getString(R.string.call_role_requester, session.helpType()));
        b.distance.setText(getString(R.string.incoming_distance, Geo.formatDistance(session.distanceM())));

        long sec = (System.currentTimeMillis() - session.startedAtMs()) / 1000;
        if (state == CallSession.State.ACTIVE) {
            b.timer.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
        }

        boolean muted = session.isMuted();
        b.btnMic.setText(muted ? R.string.mic_off : R.string.mic_on);
        styleToggle(b.btnMic, muted);
        boolean speaker = session.isSpeakerOn();
        b.btnSpeaker.setText(speaker ? R.string.speaker_on : R.string.speaker_off);
        styleToggle(b.btnSpeaker, speaker);
        b.peerMuted.setVisibility(session.isPeerMuted() && state == CallSession.State.ACTIVE ? View.VISIBLE : View.GONE);

        if (state == CallSession.State.ACTIVE) {
            switch (session.quality()) {
                case DEMO:
                    b.statusText.setText(R.string.call_demo);
                    Ui.tintDot(b.statusDot, R.color.wait);
                    break;
                case WEAK:
                    b.statusText.setText(R.string.call_weak);
                    Ui.tintDot(b.statusDot, R.color.wait);
                    break;
                default:
                    b.statusText.setText(R.string.call_good);
                    Ui.tintDot(b.statusDot, R.color.ok);
            }
        } else {
            showEnded();
        }
    }

    /** Включённое состояние — тёмная заливка, выключенное — контур. Текст тоже меняется. */
    private void styleToggle(com.google.android.material.button.MaterialButton btn, boolean active) {
        btn.setBackgroundTintList(Ui.csl(this, active ? R.color.ink : R.color.surface));
        btn.setTextColor(ContextCompat.getColor(this, active ? R.color.surface : R.color.text));
    }

    private void showEnded() {
        Ui.tintDot(b.statusDot, R.color.text_secondary);
        CallSession.EndReason reason = session.endReason();
        String text;
        if (reason == CallSession.EndReason.REMOTE_HANGUP) {
            text = getString(R.string.end_remote);
        } else if (reason == CallSession.EndReason.CONNECTION_LOST) {
            text = getString(R.string.end_lost);
        } else if (reason == CallSession.EndReason.AUDIO_ERROR) {
            text = getString(R.string.end_audio, String.valueOf(session.endMessage()));
        } else {
            text = getString(R.string.end_local);
        }
        b.statusText.setText(text);
        b.endedText.setText(text);
        b.endedText.setVisibility(View.VISIBLE);
        b.btnMic.setEnabled(false);
        b.btnSpeaker.setEnabled(false);
        b.btnHangup.setEnabled(false);
        if (!closing) {
            closing = true;
            ticker.removeCallbacks(tick);
            ticker.postDelayed(this::finish, 1800);
        }
    }

    @Override
    protected void onDestroy() {
        ticker.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
