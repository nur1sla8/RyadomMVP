package com.ryadom.app.ui.volunteer;

import android.Manifest;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.snackbar.Snackbar;
import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.call.IncomingCall;
import com.ryadom.app.call.IncomingCalls;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.databinding.ActivityVolunteerHomeBinding;
import com.ryadom.app.databinding.ViewVolunteerHeaderBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.location.TripService;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.User;
import com.ryadom.app.net.Discovery;
import com.ryadom.app.ui.HomeBar;
import com.ryadom.app.ui.HomeTabs;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Prefs;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Главный экран волонтёра: «На линии», часы и баллы, лента открытых заявок. */
public class VolunteerHomeActivity extends AppCompatActivity
        implements IncomingCalls.Listener, HelpRepository.Listener {

    private static final String STATE_FILTER = "filter";

    private ActivityVolunteerHomeBinding b;
    private ViewVolunteerHeaderBinding header;
    private HomeTabs tabs;
    private HelpRequestAdapter adapter;
    private Prefs prefs;
    private HelpRepository repo;
    private IncomingCalls calls;
    private Snapshot snapshot = Snapshot.EMPTY;
    private List<String> shownTasks = new ArrayList<>();
    private boolean starting;
    private boolean ignoreSwitch;

    private final ActivityResultLauncher<String[]> permissions = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), this::onPermissions);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityVolunteerHomeBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        prefs = new Prefs(this);
        // Фоновой службы вызовов нет: если экран погаснет, телефон перестанет их получать.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        HomeBar.attach(this, b.toolbar, User.Role.VOLUNTEER);
        tabs = new HomeTabs(this, b.toolbar, b.tabs, b.list, b.history, b.profile, User.Role.VOLUNTEER);

        header = ViewVolunteerHeaderBinding.inflate(getLayoutInflater(), b.list, false);
        adapter = new HelpRequestAdapter(this::take);
        b.list.setAdapter(new ConcatAdapter(new HeaderAdapter(header.getRoot()), adapter));
        // Иначе карточки мигают при каждом изменении расстояния.
        if (b.list.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) b.list.getItemAnimator()).setSupportsChangeAnimations(false);
        }
        if (state != null) header.filters.check(state.getInt(STATE_FILTER, R.id.filterAll));
        header.filters.setOnCheckedStateChangeListener((g, ids) -> showFeed());
        header.btnFilter.setOnClickListener(this::pickFilter);
        header.rowOnline.setOnClickListener(v -> header.switchOnline.toggle());
        header.switchOnline.setOnCheckedChangeListener((v, checked) -> {
            if (ignoreSwitch) return;
            if (checked) goOnline();
            else goOffline();
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_FILTER, header.filters.getCheckedChipId());
    }

    @Override
    protected void onStart() {
        super.onStart();
        tabs.refresh();
        User me = prefs.profile(User.Role.VOLUNTEER);
        header.meAvatar.setText(Ui.initial(me.firstName));
        header.meName.setText((me.firstName + " " + me.lastName).trim());
        // Режим связи могли сменить в настройках: тогда и заявки, и вызовы приходят из другого места.
        repo = App.get().repository();
        IncomingCalls current = App.get().incomingCalls();
        if (calls != current) {
            if (calls != null) {
                calls.removeListener(this);
                calls.stop();
            }
            calls = current;
            calls.addListener(this);
        }
        repo.connect(User.Role.VOLUNTEER);
        repo.addListener(this);
        App.get().locationTracker().start(this, false);
        renderOnline();
    }

    @Override
    protected void onStop() {
        repo.removeListener(this);
        App.get().locationTracker().stop(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (calls != null) calls.removeListener(this);
        // Ушли с экрана волонтёра — уходим с линии.
        if (isFinishing() && repo != null) {
            calls.stop();
            stopService(new Intent(this, TripService.class));
            repo.disconnect(User.Role.VOLUNTEER);
        }
        super.onDestroy();
    }

    // ---------- На линии ----------

    private void goOnline() {
        // Микрофон нужен сразу: «Принять» должно мгновенно включать голос.
        if (!Ui.hasMic(this) || !LocationProvider.hasPermission(this)) {
            List<String> wanted = new ArrayList<>(List.of(Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION));
            // Уведомление «Вы в пути»; без разрешения координаты всё равно передаются.
            if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS);
            permissions.launch(wanted.toArray(new String[0]));
            return;
        }
        startLine();
    }

    private void onPermissions(Map<String, Boolean> result) {
        App.get().locationTracker().restart();
        if (Ui.hasMic(this)) {
            startLine(); // геолокация не обязательна: будут тестовые координаты с пометкой
        } else {
            renderOnline();
            Snackbar.make(b.getRoot(), R.string.mic_required, Snackbar.LENGTH_LONG)
                    .setAction(R.string.open_settings, v -> Ui.openAppSettings(this)).show();
        }
    }

    private void startLine() {
        starting = true;
        renderOnline();
        LocationProvider.getCurrent(this, point -> {
            if (isFinishing() || isDestroyed()) return;
            starting = false;
            // Пока искали координаты, волонтёр мог передумать.
            if (header.switchOnline.isChecked()) {
                calls.start(prefs.deviceId(), prefs.profile(User.Role.VOLUNTEER).firstName, point);
            }
            renderOnline();
        });
    }

    private void goOffline() {
        starting = false;
        calls.stop();
        renderOnline();
    }

    private void renderOnline() {
        boolean online = calls.isRunning();
        if (!starting) {
            ignoreSwitch = true;
            header.switchOnline.setChecked(online);
            ignoreSwitch = false;
        }
        Ui.tintDot(header.statusDot, starting ? R.color.wait : online ? R.color.ok : R.color.text_secondary);
        Ui.setText(header.statusTitle, getString(starting ? R.string.vol_starting
                : online ? R.string.vol_online : R.string.vol_offline));
        String detail = getString(online ? R.string.vol_online_desc : R.string.vol_offline_desc);
        if (online && App.get().isDirect()) {
            String ip = Discovery.localIpv4(); // его вводят вручную, если автопоиск не сработал
            detail += "\n" + (ip == null ? getString(R.string.vol_ip_none) : getString(R.string.vol_ip, ip));
        }
        Ui.setText(header.statusDetail, starting ? "" : detail);
    }

    // ---------- Заявки ----------

    @Override
    public void onSnapshot(Snapshot s) {
        snapshot = s;
        HomeBar.showMode(b.banner, s);
        // В демо вместо широкого баннера — маленькая метка, как на главной получателя.
        boolean demo = prefs.mode() == Prefs.Mode.DEMO;
        if (demo) Ui.show(b.banner, false);
        Ui.show(header.demoLabel, demo);
        Ui.setText(header.statHours, hours(s.stats.minutes));
        Ui.setText(header.statPoints, String.valueOf(s.stats.points));
        Ui.setText(header.statHelped, String.valueOf(s.stats.helped));
        int level = s.stats.points / 100 + 1;
        Ui.setText(header.meLevel, getString(R.string.level_line, level));
        Ui.setText(header.levelNext, getString(R.string.level_next, level + 1));
        Ui.setText(header.levelValue, getString(R.string.level_progress, s.stats.points % 100));
        header.levelBar.setProgressCompat(s.stats.points % 100, false);
        tabs.showStats(hours(s.stats.minutes), s.stats.points, s.stats.helped, s.stats.minutes);
        showTasks();
        showFeed();
        tabs.showHistory(s.requests, VolunteerActiveTaskActivity::statusText,
                r -> startActivity(VolunteerActiveTaskActivity.intent(this, r.id)));
    }

    /** «1», «1,5»: без лишних нулей. */
    static String hours(int minutes) {
        NumberFormat f = NumberFormat.getInstance(com.ryadom.app.util.Lang.locale());
        f.setMaximumFractionDigits(1);
        return f.format(minutes / 60.0);
    }

    /** Взятые и ещё не завершённые заявки — чтобы к ним можно было вернуться. */
    private void showTasks() {
        List<HelpRequest> active = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (HelpRequest r : snapshot.requests) {
            if (!r.isActive()) continue;
            active.add(r);
            ids.add(r.id);
        }
        if (ids.equals(shownTasks)) return;
        shownTasks = ids;
        header.myTasks.removeAllViews();
        for (HelpRequest r : active) {
            MaterialButton button = (MaterialButton) getLayoutInflater()
                    .inflate(R.layout.view_my_task, header.myTasks, false);
            button.setText(getString(R.string.my_task, r.requesterName, getString(Ui.titleOf(r))));
            button.setOnClickListener(v -> startActivity(VolunteerActiveTaskActivity.intent(this, r.id)));
            header.myTasks.addView(button);
        }
    }

    /** Категории выбираются из списка; выбранную по-прежнему хранит скрытая группа чипов. */
    private void pickFilter(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        for (int i = 0; i < header.filters.getChildCount(); i++) {
            Chip chip = (Chip) header.filters.getChildAt(i);
            menu.getMenu().add(0, chip.getId(), i, chip.getText());
        }
        menu.setOnMenuItemClickListener(item -> {
            header.filters.check(item.getItemId());
            return true;
        });
        menu.show();
    }

    private void showFeed() {
        Chip chosen = header.filters.findViewById(header.filters.getCheckedChipId());
        if (chosen != null) Ui.setText(header.btnFilter, chosen.getText() + "  ▾");
        Category filter = filter();
        List<HelpRequest> visible = new ArrayList<>();
        for (HelpRequest r : snapshot.feed) {
            if (filter == null || r.category == filter) visible.add(r);
        }
        adapter.submitList(visible);
        Ui.show(header.feedEmpty, visible.isEmpty());
        Ui.setText(header.feedEmpty, getString(snapshot.feed.isEmpty()
                ? R.string.feed_empty : R.string.feed_empty_filter));
    }

    /** null — все категории. */
    private Category filter() {
        int id = header.filters.getCheckedChipId();
        if (id == R.id.filterGroceries) return Category.GROCERIES;
        if (id == R.id.filterPharmacy) return Category.PHARMACY;
        if (id == R.id.filterHousehold) return Category.HOUSEHOLD;
        if (id == R.id.filterEscort) return Category.ESCORT;
        return null;
    }

    private void take(HelpRequest r) {
        adapter.setTaking(true);
        repo.take(r.id, new HelpRepository.Callback<HelpRequest>() {
            @Override
            public void onSuccess(HelpRequest taken) {
                if (isDestroyed()) return;
                adapter.setTaking(false);
                startActivity(VolunteerActiveTaskActivity.intent(VolunteerHomeActivity.this, taken.id));
            }

            @Override
            public void onError(RepoError error) {
                if (isDestroyed()) return;
                adapter.setTaking(false);
                Snackbar.make(b.getRoot(), Ui.errorText(error), Snackbar.LENGTH_LONG).show();
            }
        });
    }

    // ---------- IncomingCalls.Listener ----------

    @Override
    public void onIncoming(IncomingCall call) {
        startActivity(new Intent(this, IncomingCallActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    @Override
    public void onIncomingCancelled(IncomingCall call) {
    }

    @Override
    public void onAccepted(IncomingCall call) {
    }

    @Override
    public void onError(String message) {
        Snackbar.make(b.getRoot(), message, Snackbar.LENGTH_LONG).show();
        renderOnline();
    }

    /** Один неизменный блок над лентой, чтобы он прокручивался вместе с ней. */
    private static final class HeaderAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final View view;

        HeaderAdapter(View view) {
            this.view = view;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            RecyclerView.ViewHolder h = new RecyclerView.ViewHolder(view) {
            };
            h.setIsRecyclable(false);
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
        }

        @Override
        public int getItemCount() {
            return 1;
        }
    }
}
