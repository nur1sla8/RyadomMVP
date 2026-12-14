package com.ryadom.app.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.call.Dispatcher;
import com.ryadom.app.databinding.ActivityRequesterBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.Volunteer;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Prefs;

import java.util.List;
import java.util.Map;

/** Экран человека, которому нужна помощь: выбор типа помощи, кнопка вызова, ход каскада. */
public class RequesterActivity extends AppCompatActivity implements Dispatcher.Listener {

    private ActivityRequesterBinding b;
    private Prefs prefs;
    private Dispatcher dispatcher;
    private CountDownTimer ringTimer;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), this::onPermissions);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityRequesterBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        prefs = new Prefs(this);

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.holdButton.setListener(new HoldToCallButton.Listener() {
            @Override
            public void onTrigger() {
                startCall();
            }

            @Override
            public void onReleasedTooEarly() {
                b.holdHint.setText(R.string.hold_too_short);
            }
        });
        b.btnCancel.setOnClickListener(v -> cancelCall());
        b.btnSettings.setOnClickListener(v -> Ui.openAppSettings(this));

        if (!hasMic() || !LocationProvider.hasPermission(this)) {
            permissionLauncher.launch(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
        } else {
            warmUpLocation();
        }
    }

    private void onPermissions(Map<String, Boolean> result) {
        if (!hasMic()) showMicProblem();
        warmUpLocation();
    }

    /** Заранее «будим» геолокацию, чтобы при вызове координаты были быстрее. */
    private void warmUpLocation() {
        LocationProvider.getCurrent(this, this::showLocation);
    }

    private boolean hasMic() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- Вызов ----------

    private void startCall() {
        if (dispatcher != null) return;
        if (App.get().callSession().isActive()) {
            startActivity(new Intent(this, CallActivity.class));
            return;
        }
        if (!hasMic()) {
            showMicProblem();
            permissionLauncher.launch(new String[]{Manifest.permission.RECORD_AUDIO});
            return;
        }

        b.attemptsList.removeAllViews();
        b.attemptsLabel.setVisibility(View.GONE);
        b.holdHint.setText(R.string.hold_hint);
        setBusy(true);
        showStatus(getString(R.string.st_locating), null);

        final String help = selectedHelp();
        LocationProvider.getCurrent(this, point -> {
            if (isFinishing() || isDestroyed()) return;
            showLocation(point);
            dispatcher = new Dispatcher(this);
            dispatcher.start(point,
                    prefs.displayName("Пользователь"),
                    prefs.deviceId(),
                    help,
                    prefs.demoVolunteers(),
                    prefs.manualIp());
        });
    }

    private void cancelCall() {
        if (dispatcher != null) dispatcher.cancel();
        dispatcher = null;
        stopRingTimer();
        setBusy(false);
        showStatus(getString(R.string.st_cancelled), null);
        b.progress.setVisibility(View.GONE);
    }

    private String selectedHelp() {
        int id = b.chipsHelp.getCheckedChipId();
        if (id == R.id.chipHousehold) return getString(R.string.help_household);
        if (id == R.id.chipRead) return getString(R.string.help_read);
        if (id == R.id.chipOther) return getString(R.string.help_other);
        return getString(R.string.help_escort);
    }

    // ---------- Dispatcher.Listener (главный поток) ----------

    @Override
    public void onSearching() {
        if (dispatcher == null) return; // вызов уже отменён
        showStatus(getString(R.string.st_searching), null);
    }

    @Override
    public void onCandidates(List<Volunteer> candidates) {
        if (dispatcher == null) return; // вызов уже отменён
        if (!candidates.isEmpty()) {
            b.statusDetail.setText(getString(R.string.st_found, candidates.size()));
            b.statusDetail.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onRinging(Volunteer v, int index, int total) {
        if (dispatcher == null) return; // вызов уже отменён
        showStatus(getString(R.string.st_ringing, v.name),
                getString(R.string.st_ringing_detail, Geo.formatDistance(v.distanceM), index + 1, total));
        startRingTimer();
    }

    @Override
    public void onAttemptFinished(Volunteer v, Dispatcher.Outcome outcome) {
        if (dispatcher == null) return; // вызов уже отменён
        stopRingTimer();
        int reason;
        switch (outcome) {
            case DECLINED:
                reason = R.string.outcome_declined;
                break;
            case NO_ANSWER:
                reason = R.string.outcome_no_answer;
                break;
            case BUSY:
                reason = R.string.outcome_busy;
                break;
            default:
                reason = R.string.outcome_unreachable;
        }
        addAttemptLine(getString(R.string.attempt_line, v.name, Geo.formatDistance(v.distanceM), getString(reason)));
    }

    @Override
    public void onConnected(Volunteer v) {
        if (dispatcher == null) return; // вызов уже отменён
        stopRingTimer();
        dispatcher = null;
        setBusy(false);
        b.statusPanel.setVisibility(View.GONE);
        startActivity(new Intent(this, CallActivity.class));
    }

    @Override
    public void onExhausted(int tried) {
        if (dispatcher == null) return; // вызов уже отменён
        stopRingTimer();
        dispatcher = null;
        setBusy(false);
        b.progress.setVisibility(View.GONE);
        if (tried == 0) {
            showStatus(getString(R.string.st_none_found), getString(R.string.st_none_found_detail));
        } else {
            showStatus(getString(R.string.st_exhausted), getString(R.string.st_exhausted_detail, tried));
        }
    }

    @Override
    public void onCallFailed(String message) {
        if (dispatcher == null) return; // вызов уже отменён
        stopRingTimer();
        dispatcher = null;
        setBusy(false);
        b.progress.setVisibility(View.GONE);
        showStatus(getString(R.string.st_call_failed), message);
    }

    // ---------- Отрисовка ----------

    private void setBusy(boolean busy) {
        b.holdButton.setEnabled(!busy);
        b.btnCancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        b.btnSettings.setVisibility(View.GONE);
        b.progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showStatus(String title, String detail) {
        b.statusPanel.setVisibility(View.VISIBLE);
        b.statusTitle.setText(title);
        b.statusDetail.setText(detail);
        b.statusDetail.setVisibility(detail == null ? View.GONE : View.VISIBLE);
        b.statusCountdown.setVisibility(View.GONE);
    }

    private void showMicProblem() {
        showStatus(getString(R.string.st_call_failed), getString(R.string.mic_required));
        b.progress.setVisibility(View.GONE);
        b.btnCancel.setVisibility(View.GONE);
        b.btnSettings.setVisibility(View.VISIBLE);
    }

    private void showLocation(GeoPoint p) {
        String text;
        switch (p.source) {
            case GPS:
                text = getString(R.string.loc_gps, Math.round(p.accuracyM));
                break;
            case NETWORK:
                text = getString(R.string.loc_network, Math.round(p.accuracyM));
                break;
            case LAST_KNOWN:
                text = getString(R.string.loc_last);
                break;
            default:
                text = getString(R.string.loc_fallback);
        }
        b.locationLine.setText(text);
    }

    private void addAttemptLine(String text) {
        b.attemptsLabel.setVisibility(View.VISIBLE);
        TextView tv = new TextView(this);
        tv.setTextAppearance(R.style.Text_Body);
        tv.setText(text);
        int pad = Math.round(10 * getResources().getDisplayMetrics().density);
        tv.setPadding(0, pad, 0, pad);
        b.attemptsList.addView(tv);
    }

    private void startRingTimer() {
        stopRingTimer();
        b.statusCountdown.setVisibility(View.VISIBLE);
        // Два индикатора вместо переключения режима одного — Material не любит смену режима на видимом индикаторе.
        b.progress.setVisibility(View.GONE);
        b.ringProgress.setVisibility(View.VISIBLE);
        b.ringProgress.setMax(Config.RING_TIMEOUT_MS);
        b.ringProgress.setProgressCompat(Config.RING_TIMEOUT_MS, false);
        ringTimer = new CountDownTimer(Config.RING_TIMEOUT_MS, 250) {
            @Override
            public void onTick(long left) {
                b.statusCountdown.setText(getString(R.string.st_waiting, (int) Math.ceil(left / 1000.0)));
                b.ringProgress.setProgressCompat((int) left, true);
            }

            @Override
            public void onFinish() {
                b.ringProgress.setProgressCompat(0, true);
            }
        }.start();
    }

    private void stopRingTimer() {
        if (ringTimer != null) ringTimer.cancel();
        ringTimer = null;
        b.statusCountdown.setVisibility(View.GONE);
        b.ringProgress.setVisibility(View.GONE);
        if (dispatcher != null) b.progress.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        stopRingTimer();
        if (dispatcher != null) dispatcher.cancel();
        super.onDestroy();
    }
}
