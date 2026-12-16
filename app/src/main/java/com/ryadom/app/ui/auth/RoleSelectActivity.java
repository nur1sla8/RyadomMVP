package com.ryadom.app.ui.auth;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityRoleSelectBinding;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.ui.seeker.SeekerHomeActivity;
import com.ryadom.app.ui.settings.ConnectionSettingsActivity;
import com.ryadom.app.ui.volunteer.VolunteerHomeActivity;
import com.ryadom.app.util.Prefs;

/** Стартовый экран. Если роль уже выбрана и анкета заполнена, сразу открывает главный экран. */
public class RoleSelectActivity extends AppCompatActivity {

    private static final String EXTRA_CHOOSE = "choose";

    private ActivityRoleSelectBinding b;
    private Prefs prefs;

    /** Показать выбор роли, даже если она уже выбрана. */
    public static Intent chooseIntent(Context ctx) {
        return new Intent(ctx, RoleSelectActivity.class).putExtra(EXTRA_CHOOSE, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static Class<?> homeOf(User.Role role) {
        return role == User.Role.VOLUNTEER ? VolunteerHomeActivity.class : SeekerHomeActivity.class;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        User.Role last = prefs.lastRole();
        if (last != null && prefs.isRegistered(last) && !getIntent().getBooleanExtra(EXTRA_CHOOSE, false)) {
            startActivity(new Intent(this, homeOf(last)));
            finish();
            return;
        }
        b = ActivityRoleSelectBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        Ui.tintDot(b.dotHelp, R.color.surface);
        Ui.tintDot(b.dotVolunteer, R.color.surface);
        b.optionHelp.setOnClickListener(v -> choose(User.Role.REQUESTER));
        b.optionVolunteer.setOnClickListener(v -> choose(User.Role.VOLUNTEER));
        b.btnSettings.setOnClickListener(v -> startActivity(new Intent(this, ConnectionSettingsActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (b == null) return;
        switch (prefs.mode()) {
            case SERVER:
                b.modeLine.setText(R.string.mode_server);
                break;
            case DIRECT:
                b.modeLine.setText(R.string.mode_direct);
                break;
            default:
                b.modeLine.setText(R.string.mode_demo);
        }
    }

    private void choose(User.Role role) {
        if (prefs.isRegistered(role)) {
            prefs.setLastRole(role);
            startActivity(new Intent(this, homeOf(role)));
            finish();
        } else {
            startActivity(RegistrationActivity.intent(this, role, true));
        }
    }
}
