package com.ryadom.app.ui;

import android.content.Intent;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.ryadom.app.R;
import com.ryadom.app.databinding.ItemHistoryBinding;
import com.ryadom.app.databinding.ViewHistoryBinding;
import com.ryadom.app.databinding.ViewProfileBinding;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.auth.RegistrationActivity;
import com.ryadom.app.ui.auth.RoleSelectActivity;
import com.ryadom.app.ui.settings.ConnectionSettingsActivity;
import com.ryadom.app.util.Lang;
import com.ryadom.app.util.Prefs;
import com.ryadom.app.util.When;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Нижняя навигация главных экранов: рабочая вкладка, свои заявки, профиль. */
public final class HomeTabs {

    private final AppCompatActivity activity;
    private final MaterialToolbar toolbar;
    private final BottomNavigationView tabs;
    private final View home;
    private final ViewHistoryBinding history;
    private final ViewProfileBinding profile;
    private final User.Role role;
    private final CharSequence homeTitle;
    private final OnBackPressedCallback backToHome;
    private String shown;

    public HomeTabs(AppCompatActivity activity, MaterialToolbar toolbar, BottomNavigationView tabs, View home,
                    ViewHistoryBinding history, ViewProfileBinding profile, User.Role role) {
        this.activity = activity;
        this.toolbar = toolbar;
        this.tabs = tabs;
        this.home = home;
        this.history = history;
        this.profile = profile;
        this.role = role;
        homeTitle = toolbar.getTitle();
        history.empty.setText(role == User.Role.REQUESTER
                ? R.string.history_empty : R.string.history_empty_volunteer);
        profile.btnEdit.setOnClickListener(v ->
                activity.startActivity(RegistrationActivity.intent(activity, role, false)));
        profile.btnRole.setOnClickListener(v -> activity.startActivity(RoleSelectActivity.chooseIntent(activity)));
        profile.btnSettings.setOnClickListener(v ->
                activity.startActivity(new Intent(activity, ConnectionSettingsActivity.class)));
        profile.btnLanguage.setOnClickListener(v -> Lang.showPicker(activity));
        backToHome = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                openHome();
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, backToHome);
        tabs.setOnItemSelectedListener(item -> {
            open(item.getItemId());
            return true;
        });
    }

    /** Вызывать в onStart: анкету могли изменить, а выбранную вкладку — восстановить после поворота. */
    public void refresh() {
        User u = new Prefs(activity).profile(role);
        profile.avatar.setText(Ui.initial(u.firstName));
        profile.name.setText((u.firstName + " " + u.lastName).trim());
        String detail = role == User.Role.REQUESTER ? u.address : u.organization;
        profile.info.setText((u.phone + "\n" + detail).trim());
        open(tabs.getSelectedItemId());
        // После смены языка вкладку восстанавливает система, и делает это уже после onStart.
        tabs.post(() -> open(tabs.getSelectedItemId()));
    }

    /** Статистика и награды волонтёра в профиле. Награды считаются из тех же данных. */
    public void showStats(String hours, int points, int helped, int minutes) {
        Ui.show(profile.volunteerBlock, true);
        Ui.setText(profile.statHours, hours);
        Ui.setText(profile.statPoints, String.valueOf(points));
        Ui.setText(profile.statHelped, String.valueOf(helped));
        profile.awardFirst.setAlpha(helped >= 1 ? 1f : 0.4f);
        profile.awardFive.setAlpha(helped >= 5 ? 1f : 0.4f);
        profile.awardHours.setAlpha(minutes >= 600 ? 1f : 0.4f);
    }

    public void openHome() {
        tabs.setSelectedItemId(R.id.tabHome);
    }

    private void open(int id) {
        Ui.show(home, id == R.id.tabHome);
        Ui.show(history.getRoot(), id == R.id.tabHistory);
        Ui.show(profile.getRoot(), id == R.id.tabProfile);
        toolbar.setTitle(id == R.id.tabHome ? homeTitle
                : activity.getString(id == R.id.tabProfile ? R.string.tab_profile : R.string.seeker_requests));
        // Главная начинается с приветствия, профиль — с аватара. Заголовок нужен только списку заявок.
        Ui.show(toolbar, id == R.id.tabHistory);
        backToHome.setEnabled(id != R.id.tabHome);
    }

    /** Список перерисовывается, только когда изменился: снимок приходит каждую секунду. */
    public void showHistory(List<HelpRequest> requests, Function<HelpRequest.Status, Integer> statusText,
                            Consumer<HelpRequest> onOpen) {
        StringBuilder key = new StringBuilder();
        for (HelpRequest r : requests) key.append(r.id).append(r.status).append(peer(r)).append(';');
        if (key.toString().equals(shown)) return;
        shown = key.toString();
        Ui.show(history.empty, requests.isEmpty());
        history.rows.removeAllViews();
        for (HelpRequest r : requests) {
            ItemHistoryBinding row = ItemHistoryBinding.inflate(activity.getLayoutInflater(), history.rows, true);
            row.icon.setImageResource(Ui.iconOf(r));
            row.title.setText(Ui.titleOf(r));
            String when = When.format(activity, r.scheduledAt > 0 ? r.scheduledAt : r.createdAt);
            row.line.setText(peer(r).isEmpty() ? when : when + "\n" + peer(r));
            row.status.setText(statusText.apply(r.status));
            row.status.setTextColor(ContextCompat.getColor(activity,
                    r.isActive() || r.status == HelpRequest.Status.COMPLETED ? R.color.ok : R.color.text_secondary));
            boolean canOpen = !r.isClosed();
            Ui.show(row.open, canOpen);
            if (canOpen) row.getRoot().setOnClickListener(v -> onOpen.accept(r));
        }
    }

    private String peer(HelpRequest r) {
        return role == User.Role.REQUESTER ? r.volunteerName : r.requesterName;
    }
}
