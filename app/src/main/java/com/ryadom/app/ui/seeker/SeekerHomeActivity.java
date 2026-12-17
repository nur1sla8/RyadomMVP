package com.ryadom.app.ui.seeker;

import android.Manifest;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.snackbar.Snackbar;
import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.databinding.ActivitySeekerHomeBinding;
import com.ryadom.app.databinding.ItemMyRequestBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Status;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.CallActivity;
import com.ryadom.app.ui.HoldToCallButton;
import com.ryadom.app.ui.HomeBar;
import com.ryadom.app.ui.HomeTabs;
import com.ryadom.app.ui.StatusDialog;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.ui.map.TrackingActivity;
import com.ryadom.app.util.Haptics;
import com.ryadom.app.util.When;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Главный экран получателя: срочный вызов, голосовая и плановая заявка, состояние своих заявок. */
public class SeekerHomeActivity extends AppCompatActivity implements HelpRepository.Listener {

    private ActivitySeekerHomeBinding b;
    private HomeTabs tabs;
    private HelpRepository repo;
    /** Карточки живут между обновлениями, иначе раз в секунду сбивались бы нажатия и фокус TalkBack. */
    private final Map<String, ItemMyRequestBinding> cards = new HashMap<>();
    private List<String> shownIds = new ArrayList<>();

    private final ActivityResultLauncher<String[]> permissions = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(),
            result -> App.get().locationTracker().restart());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivitySeekerHomeBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        HomeBar.attach(this, b.toolbar, User.Role.REQUESTER);
        tabs = new HomeTabs(this, b.toolbar, b.tabs, b.home, b.history, b.profile, User.Role.REQUESTER);

        b.holdButton.setListener(new HoldToCallButton.Listener() {
            @Override
            public void onTrigger() {
                b.holdHint.setText(R.string.hold_hint);
                boolean talking = App.get().callSession().isActive();
                startActivity(new Intent(SeekerHomeActivity.this,
                        talking ? CallActivity.class : UrgentCallActivity.class));
            }

            @Override
            public void onReleasedTooEarly() {
                b.holdHint.setText(R.string.hold_too_short);
            }
        });
        b.btnVoice.setOnClickListener(v -> startActivity(new Intent(this, VoiceAgentActivity.class)));
        b.btnPlan.setOnClickListener(v -> startActivity(new Intent(this, CreateScheduledRequestActivity.class)));

        // Спрашиваем заранее: во время срочного вызова на диалоги не должно уходить время.
        if (state == null && (!Ui.hasMic(this) || !LocationProvider.hasPermission(this))) {
            permissions.launch(new String[]{Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION});
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        tabs.refresh();
        String myName = new com.ryadom.app.util.Prefs(this).profile(User.Role.REQUESTER).firstName.trim();
        b.greeting.setText(myName.isEmpty() ? getString(R.string.greeting_empty) : getString(R.string.greeting, myName));
        repo = App.get().repository(); // режим связи могли сменить в настройках
        repo.connect(User.Role.REQUESTER);
        repo.addListener(this);
        App.get().locationTracker().start(this, false);
    }

    @Override
    protected void onStop() {
        repo.removeListener(this);
        App.get().locationTracker().stop(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && repo != null) repo.disconnect(User.Role.REQUESTER);
        super.onDestroy();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        HomeBar.showMode(b.banner, s);
        // В демо вместо полосы маленькая метка; предупреждения о связи остаются полосой.
        boolean demo = new com.ryadom.app.util.Prefs(this).mode() == com.ryadom.app.util.Prefs.Mode.DEMO;
        if (demo) Ui.show(b.banner, false);
        Ui.show(b.demoLabel, demo);
        boolean onTheWay = false;
        List<HelpRequest> visible = new ArrayList<>();
        HelpRequest lastDone = null;
        for (HelpRequest r : s.requests) {
            if (!r.isClosed()) visible.add(r);
            else if (r.status == Status.COMPLETED && lastDone == null) lastDone = r;
            onTheWay |= r.isActive();
        }
        // Завершённую показываем, только когда других нет: человек увидит, что код принят.
        if (visible.isEmpty() && lastDone != null) visible.add(lastDone);
        App.get().locationTracker().start(this, onTheWay);

        List<String> ids = new ArrayList<>();
        for (HelpRequest r : visible) ids.add(r.id);
        if (!ids.equals(shownIds)) {
            shownIds = ids;
            b.requests.removeAllViews();
            cards.keySet().retainAll(ids);
            for (String id : ids) {
                ItemMyRequestBinding card = cards.get(id);
                if (card == null) {
                    card = ItemMyRequestBinding.inflate(getLayoutInflater(), b.requests, false);
                    cards.put(id, card);
                }
                b.requests.addView(card.getRoot());
            }
        }
        Ui.show(b.requestsLabel, !ids.isEmpty());
        for (HelpRequest r : visible) bind(cards.get(r.id), r);
        tabs.showHistory(s.requests, SeekerHomeActivity::statusText, r -> tabs.openHome());
    }

    private void bind(ItemMyRequestBinding c, HelpRequest r) {
        Ui.setText(c.status, getString(statusText(r.status)));
        Ui.tintDot(c.statusDot, statusColor(r.status));
        Ui.setText(c.title, getString(Ui.titleOf(r)));
        Ui.setText(c.details, When.details(this, r));
        bindDispatch(c, r);

        boolean codeVisible = r.status == Status.AWAITING_CODE && !r.code.isEmpty();
        if (codeVisible && c.codeBox.getVisibility() != View.VISIBLE) {
            Haptics.confirm(this);
            tabs.openHome(); // код нужен прямо сейчас, какая бы вкладка ни была открыта
            c.codeBox.post(() -> c.codeBox.requestRectangleOnScreen(
                    new Rect(0, 0, c.codeBox.getWidth(), c.codeBox.getHeight()), false));
        }
        if (codeVisible) {
            Ui.setText(c.code, r.code);
            // По одной цифре: иначе TalkBack прочтёт «тысяча двести тридцать четыре».
            c.code.setContentDescription(getString(R.string.seeker_code_cd, String.join(" ", r.code.split(""))));
        }
        Ui.show(c.codeBox, codeVisible);

        boolean helper = r.isActive() && !r.volunteerName.isEmpty();
        Ui.show(c.helper, helper);
        if (helper) {
            Ui.setText(c.helper, r.volunteerOrganization.isEmpty() ? r.volunteerName
                    : getString(R.string.seeker_helper, r.volunteerName, r.volunteerOrganization));
        }
        Ui.show(c.btnCall, helper && !r.volunteerPhone.isEmpty());
        c.btnCall.setOnClickListener(v -> Ui.dial(this, r.volunteerPhone));
        Ui.show(c.btnMap, r.status == Status.IN_PROGRESS);
        c.btnMap.setOnClickListener(v -> startActivity(TrackingActivity.intent(this, r.id, false)));
        Ui.show(c.btnPublish, r.status == Status.UNANSWERED);
        c.btnPublish.setOnClickListener(v -> repo.publish(r.id, result()));
        Ui.show(c.btnCancel, !r.isClosed() && r.status != Status.AWAITING_CODE);
        c.btnCancel.setOnClickListener(v -> askCancel(r));
    }

    /** Заявка на другое время: когда диспетчер начнёт звонить и кому звонит сейчас. Нажатие открывает очередь. */
    private void bindDispatch(ItemMyRequestBinding c, HelpRequest r) {
        boolean queue = r.type == HelpRequest.Type.PLANNED && r.status == Status.OPEN && r.dispatchInMs < 0;
        c.getRoot().setOnClickListener(queue ? v -> startActivity(PlannedQueueActivity.intent(this, r.id)) : null);
        c.getRoot().setClickable(queue);
        if (queue) {
            HelpRequest.Attempt a = r.ringing();
            if (a != null) Ui.setText(c.status, getString(R.string.st_ringing, a.volunteerName));
            Ui.setText(c.details, When.details(this, r) + "\n" + getString(R.string.planned_open_queue));
        } else if (r.status == Status.OPEN && r.dispatchInMs >= 0) {
            long min = (r.dispatchInMs + 59_999) / 60_000;
            Ui.setText(c.details, When.details(this, r) + "\n" + (min > 1
                    ? getString(R.string.planned_wait, min) : getString(R.string.planned_wait_soon)));
        }
    }

    private void askCancel(HelpRequest r) {
        StatusDialog.warning(this, R.string.cancel_title,
                        r.isActive() ? R.string.cancel_question_active : R.string.cancel_question)
                .primary(R.string.cancel_yes, () -> repo.cancel(r.id, result()))
                .secondary(R.string.cancel_no)
                .show();
    }

    private HelpRepository.Callback<HelpRequest> result() {
        return new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest r) {
                // карточка обновится сама из Snapshot
            }

            @Override
            public void onError(RepoError error) {
                if (!isDestroyed()) Snackbar.make(b.getRoot(), Ui.errorText(error), Snackbar.LENGTH_LONG).show();
            }
        };
    }

    private static int statusText(Status s) {
        switch (s) {
            case SEARCHING:
                return R.string.rs_searching;
            case UNANSWERED:
                return R.string.rs_unanswered;
            case OPEN:
                return R.string.rs_open;
            case IN_PROGRESS:
                return R.string.rs_in_progress;
            case AWAITING_CODE:
                return R.string.rs_awaiting;
            case COMPLETED:
                return R.string.rs_completed;
            default:
                return R.string.rs_cancelled;
        }
    }

    private static int statusColor(Status s) {
        switch (s) {
            case UNANSWERED:
                return R.color.alert;
            case SEARCHING:
            case OPEN:
                return R.color.wait;
            case IN_PROGRESS:
            case AWAITING_CODE:
                return R.color.ok;
            default:
                return R.color.text_secondary;
        }
    }
}
