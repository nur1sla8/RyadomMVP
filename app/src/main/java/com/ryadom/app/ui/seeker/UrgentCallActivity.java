package com.ryadom.app.ui.seeker;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.call.CallCascade;
import com.ryadom.app.call.Dispatcher;
import com.ryadom.app.call.RepositoryCascade;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.databinding.ActivityUrgentCallBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.User;
import com.ryadom.app.model.Volunteer;
import com.ryadom.app.ui.CallActivity;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Prefs;

import java.util.List;

/**
 * Срочный вызов: звоним волонтёрам по очереди, начиная с ближайшего. Вызов начинается сразу при открытии,
 * потому что удержание кнопки или «Подтвердить» голосом уже были осознанным действием.
 */
public class UrgentCallActivity extends AppCompatActivity implements Dispatcher.Listener {

    private static final String EXTRA_CATEGORY = "category";
    private static final String EXTRA_DESCRIPTION = "description";

    private ActivityUrgentCallBinding b;
    private Prefs prefs;
    private CallCascade dispatcher;
    private CountDownTimer ringTimer;
    /** Заявка, на которую никто не ответил: её можно отправить в общую ленту. */
    private String unansweredId;
    private String requestId;
    /** Ждём координаты: вызов ещё можно отменить, хотя каскада пока нет. */
    private boolean preparing;

    private final ActivityResultLauncher<String> micPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) startCall();
                else showMicProblem();
            });

    static Intent intent(Context ctx, HelpRequest.Category category, String description) {
        return new Intent(ctx, UrgentCallActivity.class)
                .putExtra(EXTRA_CATEGORY, category.name()).putExtra(EXTRA_DESCRIPTION, description);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            // Система пересоздала экран: повторно обзванивать людей без спроса нельзя.
            finish();
            return;
        }
        b = ActivityUrgentCallBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = new Prefs(this);
        App.get().repository().connect(User.Role.REQUESTER);

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.btnCancel.setOnClickListener(v -> cancelCall());
        b.btnSettings.setOnClickListener(v -> Ui.openAppSettings(this));
        b.btnRetry.setOnClickListener(v -> retry());
        b.btnPublish.setOnClickListener(v -> publish());
        User me = prefs.profile(User.Role.REQUESTER);
        Ui.show(b.btnTrusted, !me.trustedPhone.isEmpty());
        b.btnTrusted.setText(getString(R.string.urgent_trusted, me.trustedName));
        b.btnTrusted.setOnClickListener(v -> Ui.dial(this, me.trustedPhone));
        b.btnEmergency.setOnClickListener(v -> Ui.dial(this, "112"));
        startCall();
    }

    // ---------- Вызов ----------

    private void startCall() {
        if (dispatcher != null || preparing) return;
        if (!Ui.hasMic(this)) {
            showMicProblem();
            micPermission.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        preparing = true;
        b.attemptsList.removeAllViews();
        Ui.show(b.attemptsList, false);
        Ui.show(b.attemptsLabel, false);
        Ui.show(b.nextSteps, false);
        setBusy(true);
        showStatus(getString(R.string.st_locating), null);

        LocationProvider.getCurrent(this, point -> {
            if (!preparing || isFinishing() || isDestroyed()) return;
            preparing = false;
            showLocation(point);
            String description = description();
            if (App.get().isDirect()) {
                Dispatcher direct = new Dispatcher(this);
                dispatcher = direct;
                direct.start(point, prefs.profile(User.Role.REQUESTER).firstName, prefs.deviceId(),
                        description, prefs.manualIp());
            } else {
                RepositoryCascade cascade = new RepositoryCascade(App.get().repository(), this);
                dispatcher = cascade;
                cascade.start(category(), description, point);
                requestId = cascade.requestId();
            }
        });
    }

    private HelpRequest.Category category() {
        String name = getIntent().getStringExtra(EXTRA_CATEGORY);
        return name == null ? HelpRequest.Category.OTHER : HelpRequest.Category.valueOf(name);
    }

    private String description() {
        String text = getIntent().getStringExtra(EXTRA_DESCRIPTION);
        if (text != null && !text.isEmpty()) return text;
        return category() == HelpRequest.Category.OTHER
                ? getString(R.string.urgent_description) : getString(Ui.categoryLabel(category()));
    }

    private void retry() {
        if (unansweredId != null) App.get().repository().cancel(unansweredId, ignore());
        unansweredId = null;
        startCall();
    }

    private void publish() {
        b.btnPublish.setEnabled(false);
        App.get().repository().publish(unansweredId, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
                Toast.makeText(getApplicationContext(), R.string.urgent_published, Toast.LENGTH_LONG).show();
                finish();
            }

            @Override
            public void onError(RepoError error) {
                if (isDestroyed()) return;
                b.btnPublish.setEnabled(true);
                Toast.makeText(getApplicationContext(), Ui.errorText(error), Toast.LENGTH_LONG).show();
            }
        });
    }

    private static HelpRepository.Callback<HelpRequest> ignore() {
        return new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
            }

            @Override
            public void onError(RepoError error) {
                // старая заявка останется на главном экране, её можно отменить там
            }
        };
    }

    /** Вызов закончился без разговора: предлагаем, что делать дальше. */
    private void showNextSteps() {
        Ui.show(b.btnPublish, unansweredId != null);
        b.btnPublish.setEnabled(true);
        Ui.show(b.nextSteps, true);
    }

    private void cancelCall() {
        if (dispatcher != null) dispatcher.cancel();
        dispatcher = null;
        stopRingTimer();
        setBusy(false);
        preparing = false;
        showStatus(getString(R.string.st_cancelled), null);
        showNextSteps();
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
        startActivity(new Intent(this, CallActivity.class));
        finish(); // после разговора человек увидит карточку заявки на главном экране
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
        unansweredId = requestId;
        showNextSteps();
    }

    @Override
    public void onCallFailed(String message) {
        if (dispatcher == null) return; // вызов уже отменён
        stopRingTimer();
        dispatcher = null;
        setBusy(false);
        b.progress.setVisibility(View.GONE);
        showStatus(getString(R.string.st_call_failed), message);
        showNextSteps();
    }

    // ---------- Отрисовка ----------

    private void setBusy(boolean busy) {
        b.btnCancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        b.btnSettings.setVisibility(View.GONE);
        b.progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showStatus(String title, String detail) {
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
        showNextSteps();
    }

    private void showLocation(GeoPoint p) {
        App.get().repository().updateLocation(p);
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
        Ui.show(b.attemptsLabel, true);
        Ui.show(b.attemptsList, true);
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
        if (ringTimer != null) ringTimer.cancel();
        if (dispatcher != null) dispatcher.cancel();
        super.onDestroy();
    }
}
