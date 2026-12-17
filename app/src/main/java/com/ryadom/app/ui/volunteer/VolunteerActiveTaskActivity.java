package com.ryadom.app.ui.volunteer;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.snackbar.Snackbar;
import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.databinding.ActivityActiveTaskBinding;
import com.ryadom.app.location.TripService;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Status;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.StatusDialog;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.ui.map.TrackingActivity;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Haptics;
import com.ryadom.app.util.When;

/**
 * Помощь, которую волонтёр взял на себя: контакты, адрес, карта и ввод кода.
 * Часы и баллы считает сервер по завершённым заявкам, поэтому повторный ввод кода их не удвоит.
 */
public class VolunteerActiveTaskActivity extends AppCompatActivity implements HelpRepository.Listener {

    private static final String EXTRA_REQUEST = "request";

    private ActivityActiveTaskBinding b;
    private HelpRepository repo;
    private String requestId;
    private HelpRequest current;
    private boolean busy;
    private boolean tripStarted;

    public static Intent intent(Context ctx, String requestId) {
        return new Intent(ctx, VolunteerActiveTaskActivity.class).putExtra(EXTRA_REQUEST, requestId);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityActiveTaskBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        requestId = getIntent().getStringExtra(EXTRA_REQUEST);

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.btnCall.setOnClickListener(v -> Ui.dial(this, current.requesterPhone));
        b.btnTrusted.setOnClickListener(v -> Ui.dial(this, current.trustedPhone));
        b.btnMap.setOnClickListener(v -> startActivity(TrackingActivity.intent(this, requestId, true)));
        b.btnNavigate.setOnClickListener(v -> TrackingActivity.openNavigator(this, current));
        b.btnFinish.setOnClickListener(v -> {
            setBusy(true);
            repo.finish(requestId, callback());
        });
        b.btnRelease.setOnClickListener(v -> askRelease());
        b.btnConfirm.setOnClickListener(v -> confirm());
        b.inputCode.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            confirm();
            return true;
        });
        b.btnDone.setOnClickListener(v -> finish());
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        requestId = intent.getStringExtra(EXTRA_REQUEST);
        tripStarted = false;
        current = null;
        onSnapshot(repo.snapshot());
    }

    @Override
    protected void onStart() {
        super.onStart();
        repo = App.get().repository();
        repo.connect(User.Role.VOLUNTEER);
        repo.addListener(this);
        App.get().locationTracker().start(this, true);
    }

    @Override
    protected void onStop() {
        repo.removeListener(this);
        App.get().locationTracker().stop(this);
        super.onStop();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        HelpRequest r = s.find(requestId);
        if (r == null) {
            // Пока нет ответа сервера, список пуст; если ответ есть, а заявки нет — она больше не наша.
            if (s.connected) finish();
            return;
        }
        boolean cancelledNow = r.status == Status.CANCELLED && (current == null || current.isActive());
        current = r;
        if (cancelledNow) {
            Haptics.confirm(this);
            Toast.makeText(androidx.core.content.ContextCompat.getContextForLanguage(getApplicationContext()), R.string.task_cancelled, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (r.isActive() && !tripStarted) {
            tripStarted = true;
            TripService.start(this, requestId);
        }
        render(s, r);
    }

    private void render(Snapshot s, HelpRequest r) {
        boolean inProgress = r.status == Status.IN_PROGRESS;
        boolean awaiting = r.status == Status.AWAITING_CODE;
        boolean done = r.status == Status.COMPLETED;

        Ui.setText(b.status, getString(statusText(r.status)));
        Ui.tintDot(b.statusDot, done ? R.color.text_secondary : awaiting ? R.color.wait : R.color.ok);
        Ui.setText(b.category, getString(Ui.titleOf(r)));
        Ui.setText(b.details, When.details(this, r));

        Ui.show(b.personPanel, r.isActive());
        Ui.setText(b.personName, r.requesterName);
        Ui.setText(b.avatar, Ui.initial(r.requesterName));
        Ui.show(b.needs, !r.requesterNeeds.isEmpty());
        Ui.setText(b.needs, getString(R.string.task_needs, r.requesterNeeds));
        Ui.show(b.address, true);
        Ui.setText(b.address, r.requesterAddress.isEmpty() ? getString(R.string.task_no_address)
                : getString(R.string.task_address, r.requesterAddress));
        String distance = getString(R.string.task_distance, Geo.formatDistance(r.distanceM));
        Ui.setText(b.distance, r.locationTest ? distance + getString(R.string.distance_test_suffix) : distance);
        Ui.show(b.btnCall, !r.requesterPhone.isEmpty());
        Ui.setText(b.btnCall, getString(R.string.task_call, r.requesterPhone));
        Ui.show(b.btnNavigate, !Double.isNaN(r.requesterLat));

        Ui.show(b.trustedPanel, r.isActive() && !r.trustedPhone.isEmpty());
        Ui.setText(b.trustedName, r.trustedName);
        Ui.setText(b.btnTrusted, getString(R.string.task_call, r.trustedPhone));

        Ui.show(b.btnFinish, inProgress);
        Ui.show(b.btnRelease, r.isActive());
        boolean codeAppeared = awaiting && b.codePanel.getVisibility() != View.VISIBLE;
        Ui.show(b.codePanel, awaiting);
        if (codeAppeared) b.inputCode.post(b.inputCode::requestFocus);

        Ui.show(b.donePanel, done);
        if (done) {
            Ui.setText(b.credit, getString(R.string.task_credit,
                    VolunteerHomeActivity.hours(r.durationMin), r.durationMin / 6));
            Ui.setText(b.total, getString(R.string.task_total,
                    VolunteerHomeActivity.hours(s.stats.minutes), s.stats.points));
        }
    }

    static int statusText(Status s) {
        return s == Status.IN_PROGRESS ? R.string.vs_in_progress : s == Status.AWAITING_CODE ? R.string.vs_awaiting
                : s == Status.COMPLETED ? R.string.vs_completed : R.string.vs_cancelled;
    }

    private void confirm() {
        if (busy) return;
        String code = String.valueOf(b.inputCode.getText());
        if (code.length() != 4) {
            b.boxCode.setError(getString(R.string.task_code_short));
            return;
        }
        b.boxCode.setError(null);
        setBusy(true);
        repo.confirm(requestId, code, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
                if (isDestroyed()) return;
                setBusy(false);
                Haptics.confirm(VolunteerActiveTaskActivity.this);
            }

            @Override
            public void onError(RepoError error) {
                if (isDestroyed()) return;
                setBusy(false);
                b.boxCode.setError(getString(Ui.errorText(error)));
                if (error == RepoError.WRONG_CODE) b.inputCode.setText("");
            }
        });
    }

    private void askRelease() {
        StatusDialog.warning(this, R.string.task_release_title, R.string.task_release_question)
                .primary(R.string.task_release_yes, () -> {
                    setBusy(true);
                    repo.release(requestId, callback()); // экран закроется, когда заявка пропадёт из Snapshot
                })
                .secondary(R.string.task_release_no)
                .show();
    }

    private <T> HelpRepository.Callback<T> callback() {
        return new HelpRepository.Callback<T>() {
            @Override
            public void onSuccess(T result) {
                if (!isDestroyed()) setBusy(false);
            }

            @Override
            public void onError(RepoError error) {
                if (isDestroyed()) return;
                setBusy(false);
                Snackbar.make(b.getRoot(), Ui.errorText(error), Snackbar.LENGTH_LONG).show();
            }
        };
    }

    private void setBusy(boolean value) {
        busy = value;
        b.btnFinish.setEnabled(!value);
        b.btnRelease.setEnabled(!value);
        b.btnConfirm.setEnabled(!value);
    }
}
