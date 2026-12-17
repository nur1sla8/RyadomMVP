package com.ryadom.app.ui.auth;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.Chip;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.databinding.ActivityRegistrationBinding;
import com.ryadom.app.model.User;
import com.ryadom.app.ui.ArtBackground;
import com.ryadom.app.util.Prefs;

import java.util.ArrayList;
import java.util.List;

/** Анкета: одна форма, набор полей зависит от роли. Она же открывается для правки. */
public class RegistrationActivity extends AppCompatActivity {

    private static final String EXTRA_ROLE = "role";
    private static final String EXTRA_FIRST_TIME = "first";

    private static final int[] NEEDS = {R.string.need_wheelchair, R.string.need_walking,
            R.string.need_vision, R.string.need_hearing, R.string.need_speech};

    private ActivityRegistrationBinding b;
    private User.Role role;
    private View firstError;

    public static Intent intent(Context ctx, User.Role role, boolean firstTime) {
        return new Intent(ctx, RegistrationActivity.class)
                .putExtra(EXTRA_ROLE, role.name()).putExtra(EXTRA_FIRST_TIME, firstTime);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityRegistrationBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        ArtBackground.apply(this);
        role = User.Role.valueOf(getIntent().getStringExtra(EXTRA_ROLE));
        boolean seeker = role == User.Role.REQUESTER;

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.intro.setText(seeker ? R.string.reg_intro_seeker : R.string.reg_intro_volunteer);
        b.privacy.setText(seeker ? R.string.reg_privacy : R.string.reg_privacy_volunteer);
        b.seekerFields.setVisibility(seeker ? View.VISIBLE : View.GONE);
        b.volunteerFields.setVisibility(seeker ? View.GONE : View.VISIBLE);
        for (int need : NEEDS) {
            Chip chip = (Chip) getLayoutInflater().inflate(R.layout.view_choice_chip, b.chipsNeeds, false);
            chip.setId(need); // постоянный id, чтобы выбор пережил поворот экрана
            chip.setText(need);
            b.chipsNeeds.addView(chip);
        }
        b.btnSave.setOnClickListener(v -> save());

        Prefs prefs = new Prefs(this);
        if (state == null && prefs.isRegistered(role)) fill(prefs.profile(role));
    }

    private void fill(User u) {
        b.inputFirstName.setText(u.firstName);
        b.inputLastName.setText(u.lastName);
        b.inputPhone.setText(u.phone);
        b.inputAddress.setText(u.address);
        b.inputTrustedName.setText(u.trustedName);
        b.inputTrustedPhone.setText(u.trustedPhone);
        b.inputOrganization.setText(u.organization);
        List<String> other = new ArrayList<>();
        for (String part : u.needs.split("; ")) {
            boolean known = false;
            for (int need : NEEDS) {
                if (getString(need).equals(part)) {
                    ((Chip) b.chipsNeeds.findViewById(need)).setChecked(true);
                    known = true;
                }
            }
            if (!known && !part.isEmpty()) other.add(part);
        }
        b.inputNeeds.setText(String.join("; ", other));
    }

    private void save() {
        firstError = null;
        User u = new User(role, required(b.boxFirstName, b.inputFirstName));
        u.lastName = required(b.boxLastName, b.inputLastName);
        u.phone = phone(b.boxPhone, b.inputPhone);
        if (role == User.Role.REQUESTER) {
            u.address = required(b.boxAddress, b.inputAddress);
            u.trustedName = required(b.boxTrustedName, b.inputTrustedName);
            u.trustedPhone = phone(b.boxTrustedPhone, b.inputTrustedPhone);
            List<String> needs = new ArrayList<>();
            for (int need : NEEDS) {
                if (((Chip) b.chipsNeeds.findViewById(need)).isChecked()) needs.add(getString(need));
            }
            String other = text(b.inputNeeds);
            if (!other.isEmpty()) needs.add(other);
            u.needs = String.join("; ", needs);
        } else {
            String organization = text(b.inputOrganization);
            u.organization = organization.isEmpty() ? getString(R.string.reg_private_volunteer) : organization;
        }
        if (firstError != null) {
            firstError.requestFocus();
            return;
        }

        new Prefs(this).setLastRole(role);
        // Анкета сохраняется в телефоне сразу, на сервер уходит при подключении: связь для регистрации не нужна.
        App.get().repository().saveProfile(u, new HelpRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
            }

            @Override
            public void onError(RepoError error) {
                // отправится повторно при следующем подключении
            }
        });
        if (getIntent().getBooleanExtra(EXTRA_FIRST_TIME, false)) {
            startActivity(new Intent(this, RoleSelectActivity.homeOf(role))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        }
        finish();
    }

    private String required(TextInputLayout box, TextInputEditText input) {
        String value = text(input);
        check(box, input, value.isEmpty() ? R.string.reg_err_required : 0);
        return value;
    }

    private String phone(TextInputLayout box, TextInputEditText input) {
        String value = text(input);
        int digits = value.replaceAll("[^0-9]", "").length();
        check(box, input, value.isEmpty() ? R.string.reg_err_required
                : digits < 10 || digits > 15 ? R.string.reg_err_phone : 0);
        return value;
    }

    private void check(TextInputLayout box, View input, int error) {
        if (error == 0) box.setErrorEnabled(false); // убирает и пустую строку под полем
        else box.setError(getString(error));
        if (error != 0 && firstError == null) firstError = input;
    }

    private static String text(TextInputEditText input) {
        return String.valueOf(input.getText()).trim();
    }
}
