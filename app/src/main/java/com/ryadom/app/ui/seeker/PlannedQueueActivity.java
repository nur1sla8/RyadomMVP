package com.ryadom.app.ui.seeker;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.databinding.ActivityUrgentCallBinding;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Geo;

/**
 * Кому и почему диспетчер звонит по заявке на другое время, которую не взяли из ленты.
 * Только показывает: звонит сервер, поэтому экран можно закрыть в любой момент.
 */
public class PlannedQueueActivity extends AppCompatActivity implements HelpRepository.Listener {

    private static final String EXTRA_ID = "id";

    private ActivityUrgentCallBinding b;
    private DispatchQueueView queue;
    private HelpRepository repo;

    static Intent intent(Context ctx, String requestId) {
        return new Intent(ctx, PlannedQueueActivity.class).putExtra(EXTRA_ID, requestId);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityUrgentCallBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        queue = new DispatchQueueView(this, b.attemptsLabel, b.attemptsList);
        b.toolbar.setTitle(R.string.planned_call_title);
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.btnCancel.setText(R.string.planned_close);
        b.btnCancel.setOnClickListener(v -> finish());
        Ui.show(b.btnCancel, true);
        Ui.show(b.btnSettings, false);
        Ui.show(b.nextSteps, false);
        Ui.show(b.statusCountdown, false);
        Ui.show(b.ringProgress, false);
        Ui.show(b.locationLine, false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        repo = App.get().repository();
        repo.addListener(this);
    }

    @Override
    protected void onStop() {
        repo.removeListener(this);
        super.onStop();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        HelpRequest r = s.find(getIntent().getStringExtra(EXTRA_ID));
        if (r == null || r.isClosed()) {
            if (s.connected) finish();
            return;
        }
        queue.show(r.queue);
        HelpRequest.Attempt a = r.isActive() ? null : r.ringing();
        Ui.show(b.progress, a != null);
        Ui.show(b.radar, a != null);
        if (r.isActive()) {
            show(getString(R.string.planned_taken, r.volunteerName), getString(R.string.planned_taken_detail));
        } else if (a != null) {
            show(getString(R.string.st_ringing, a.volunteerName), getString(R.string.st_ringing_detail,
                    Geo.formatDistance(a.distanceM), r.attempts.size(), r.attempts.size() + r.candidatesLeft));
        } else {
            show(getString(R.string.planned_in_feed), r.attempts.isEmpty() ? getString(R.string.planned_in_feed_none)
                    : getString(R.string.planned_in_feed_tried, r.attempts.size()));
        }
    }

    private void show(String title, String detail) {
        Ui.setText(b.statusTitle, title);
        Ui.setText(b.statusDetail, detail);
        Ui.show(b.statusDetail, true);
    }
}
