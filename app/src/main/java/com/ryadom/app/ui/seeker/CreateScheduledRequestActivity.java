package com.ryadom.app.ui.seeker;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.NewRequest;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.databinding.ActivityCreateRequestBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.When;

import java.util.Calendar;

/** Плановая заявка: категория, дата и время, описание. Попадает в ленту волонтёров со статусом OPEN. */
public class CreateScheduledRequestActivity extends AppCompatActivity {

    static final int DURATION_MIN = 60;

    private static final String EXTRA_CATEGORY = "category";
    private static final String EXTRA_WHEN = "when";
    private static final String EXTRA_DESCRIPTION = "description";
    private static final String STATE_DATE = "date";
    private static final String STATE_TIME = "time";

    private ActivityCreateRequestBinding b;
    /** Полночь выбранного дня; 0 — не выбран. */
    private long date;
    /** Минуты от полуночи; -1 — не выбрано. */
    private int time = -1;
    /** Черновик одной отправки: повтор после обрыва связи не создаст вторую заявку. */
    private NewRequest draft;
    private String draftKey = "";

    /** Открыть форму с тем, что уже понял голосовой помощник. */
    static Intent prefilled(Context ctx, VoiceRequestParser.Result r) {
        Intent i = new Intent(ctx, CreateScheduledRequestActivity.class)
                .putExtra(EXTRA_WHEN, r.when).putExtra(EXTRA_DESCRIPTION, r.description);
        if (r.category != null) i.putExtra(EXTRA_CATEGORY, r.category.name());
        return i;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityCreateRequestBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        App.get().repository().connect(User.Role.REQUESTER);

        if (state != null) {
            date = state.getLong(STATE_DATE);
            time = state.getInt(STATE_TIME, -1);
        } else {
            prefill(getIntent());
        }
        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.btnDate.setOnClickListener(v -> pickDate());
        b.btnTime.setOnClickListener(v -> pickTime());
        b.btnSend.setOnClickListener(v -> send());
        b.chips.setOnCheckedStateChangeListener((g, ids) -> Ui.show(b.categoryError, false));
        showWhen();
    }

    private void prefill(Intent i) {
        b.inputDescription.setText(i.getStringExtra(EXTRA_DESCRIPTION));
        String category = i.getStringExtra(EXTRA_CATEGORY);
        if (category != null) b.chips.check(chipOf(Category.valueOf(category)));
        long when = i.getLongExtra(EXTRA_WHEN, 0);
        if (when > 0) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(when);
            time = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
            date = midnight(c);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong(STATE_DATE, date);
        out.putInt(STATE_TIME, time);
    }

    private void pickDate() {
        Calendar c = Calendar.getInstance();
        if (date > 0) c.setTimeInMillis(date);
        DatePickerDialog dialog = new DatePickerDialog(this, (view, y, m, d) -> {
            Calendar picked = Calendar.getInstance();
            picked.set(y, m, d);
            date = midnight(picked);
            showWhen();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        dialog.getDatePicker().setMinDate(midnight(Calendar.getInstance()));
        Calendar max = Calendar.getInstance();
        max.add(Calendar.YEAR, 1);
        dialog.getDatePicker().setMaxDate(max.getTimeInMillis());
        dialog.show();
    }

    private void pickTime() {
        int start = time >= 0 ? time : (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 1) % 24 * 60;
        new TimePickerDialog(this, (view, h, m) -> {
            time = h * 60 + m;
            showWhen();
        }, start / 60, start % 60, true).show();
    }

    private void showWhen() {
        b.btnDate.setText(date == 0 ? getString(R.string.plan_pick_date)
                : getString(R.string.plan_date, When.day(this, date)));
        b.btnTime.setText(time < 0 ? getString(R.string.plan_pick_time)
                : getString(R.string.plan_time, When.time(at(midnight(Calendar.getInstance()), time))));
        boolean past = date > 0 && time >= 0 && scheduledAt() <= System.currentTimeMillis();
        b.timeError.setText(R.string.plan_err_past);
        Ui.show(b.timeError, past);
    }

    /** Складываем через Calendar, а не умножением: в день перевода часов в сутках не 24 часа. */
    private static long at(long midnight, int minutes) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(midnight);
        c.set(Calendar.HOUR_OF_DAY, minutes / 60);
        c.set(Calendar.MINUTE, minutes % 60);
        return c.getTimeInMillis();
    }

    private long scheduledAt() {
        return at(date, time);
    }

    private static long midnight(Calendar c) {
        Calendar m = (Calendar) c.clone();
        m.set(Calendar.HOUR_OF_DAY, 0);
        m.set(Calendar.MINUTE, 0);
        m.set(Calendar.SECOND, 0);
        m.set(Calendar.MILLISECOND, 0);
        return m.getTimeInMillis();
    }

    private void send() {
        Category category = categoryOf(b.chips.getCheckedChipId());
        boolean whenMissing = date == 0 || time < 0;
        Ui.show(b.categoryError, category == null);
        showWhen(); // пока форма была открыта, выбранное время могло пройти
        if (whenMissing) {
            b.timeError.setText(R.string.plan_err_when);
            Ui.show(b.timeError, true);
        }
        if (category == null || whenMissing || scheduledAt() <= System.currentTimeMillis()) return;

        b.btnSend.setEnabled(false);
        Ui.show(b.sendError, false);
        String description = String.valueOf(b.inputDescription.getText()).trim();
        long when = scheduledAt();
        LocationProvider.getCurrent(this, point -> {
            String key = category + "|" + when + "|" + description;
            if (draft == null || !key.equals(draftKey)) {
                draft = NewRequest.planned(category, description, when, DURATION_MIN, point);
                draftKey = key;
            }
            App.get().repository().create(draft, new HelpRepository.Callback<HelpRequest>() {
                @Override
                public void onSuccess(HelpRequest r) {
                    Toast.makeText(getApplicationContext(), R.string.plan_sent, Toast.LENGTH_LONG).show();
                    finish();
                }

                @Override
                public void onError(RepoError error) {
                    if (isDestroyed()) return;
                    b.btnSend.setEnabled(true);
                    b.sendError.setText(Ui.errorText(error));
                    Ui.show(b.sendError, true);
                }
            });
        });
    }

    private static Category categoryOf(int chip) {
        if (chip == R.id.chipGroceries) return Category.GROCERIES;
        if (chip == R.id.chipPharmacy) return Category.PHARMACY;
        if (chip == R.id.chipHousehold) return Category.HOUSEHOLD;
        if (chip == R.id.chipEscort) return Category.ESCORT;
        return chip == R.id.chipOther ? Category.OTHER : null;
    }

    private static int chipOf(Category c) {
        switch (c) {
            case GROCERIES:
                return R.id.chipGroceries;
            case PHARMACY:
                return R.id.chipPharmacy;
            case HOUSEHOLD:
                return R.id.chipHousehold;
            case ESCORT:
                return R.id.chipEscort;
            default:
                return R.id.chipOther;
        }
    }
}
