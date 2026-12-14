package com.ryadom.app.ui;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityRoleBinding;
import com.ryadom.app.util.Prefs;

/** Стартовый экран: выбор роли для теста + настройки демо. */
public class RoleActivity extends AppCompatActivity {

    private ActivityRoleBinding b;
    private Prefs prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityRoleBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        prefs = new Prefs(this);

        Ui.tintDot(b.dotHelp, R.color.alert);
        Ui.tintDot(b.dotVolunteer, R.color.ok);

        b.inputName.setText(prefs.name());
        b.inputIp.setText(prefs.manualIp());
        b.switchDemo.setChecked(prefs.demoVolunteers());
        b.rowDemo.setOnClickListener(v -> b.switchDemo.toggle());

        b.optionHelp.setOnClickListener(v -> open(RequesterActivity.class));
        b.optionVolunteer.setOnClickListener(v -> open(VolunteerActivity.class));
    }

    private void open(Class<?> screen) {
        saveSettings();
        startActivity(new Intent(this, screen));
    }

    private void saveSettings() {
        prefs.setName(String.valueOf(b.inputName.getText()));
        prefs.setManualIp(String.valueOf(b.inputIp.getText()));
        prefs.setDemoVolunteers(b.switchDemo.isChecked());
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveSettings();
    }
}
