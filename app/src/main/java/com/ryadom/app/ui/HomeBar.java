package com.ryadom.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.widget.TextView;

import com.google.android.material.appbar.MaterialToolbar;
import com.ryadom.app.R;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.auth.RegistrationActivity;
import com.ryadom.app.ui.auth.RoleSelectActivity;
import com.ryadom.app.ui.settings.ConnectionSettingsActivity;
import com.ryadom.app.util.Prefs;

/** Общая шапка главных экранов: меню и строка о режиме связи. */
public final class HomeBar {

    private HomeBar() {
    }

    public static void attach(Activity activity, MaterialToolbar toolbar, User.Role role) {
        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.menuProfile) {
                activity.startActivity(RegistrationActivity.intent(activity, role, false));
            } else if (id == R.id.menuRole) {
                activity.startActivity(RoleSelectActivity.chooseIntent(activity));
            } else {
                activity.startActivity(new Intent(activity, ConnectionSettingsActivity.class));
            }
            return true;
        });
    }

    /** Человек должен понимать, дойдёт ли его вызов до живых людей. */
    public static void showMode(TextView banner, Snapshot s) {
        Prefs.Mode mode = new Prefs(banner.getContext()).mode();
        int text = mode == Prefs.Mode.DEMO ? R.string.banner_demo
                : mode == Prefs.Mode.DIRECT ? R.string.banner_direct
                : s == Snapshot.EMPTY ? R.string.banner_connecting
                : s.connected ? 0 : R.string.banner_offline;
        Ui.show(banner, text != 0);
        if (text != 0) Ui.setText(banner, banner.getContext().getString(text));
    }
}
