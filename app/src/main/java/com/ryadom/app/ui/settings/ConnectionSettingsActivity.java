package com.ryadom.app.ui.settings;

import android.os.Bundle;
import android.util.Log;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityConnectionSettingsBinding;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.net.ApiClient;
import com.ryadom.app.util.Prefs;
import com.ryadom.app.util.Prefs.Mode;

import java.util.Locale;

/** Режим связи между телефонами и тестовые координаты. Сохраняется при выходе с экрана. */
public class ConnectionSettingsActivity extends AppCompatActivity {

    private ActivityConnectionSettingsBinding b;
    private Prefs prefs;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        b = ActivityConnectionSettingsBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        prefs = new Prefs(this);

        if (state == null) {
            Mode mode = prefs.mode();
            b.modeGroup.check(mode == Mode.SERVER ? R.id.modeServer
                    : mode == Mode.DIRECT ? R.id.modeDirect : R.id.modeDemo);
            b.inputServer.setText(prefs.serverAddress());
            b.inputIp.setText(prefs.manualIp());
            GeoPoint sim = prefs.simulatedLocation();
            b.switchSim.setChecked(sim != null);
            b.inputLat.setText(coordinate(sim == null ? Config.FALLBACK_LAT : sim.lat));
            b.inputLon.setText(coordinate(sim == null ? Config.FALLBACK_LON : sim.lon));
        }
        b.modeGroup.setOnCheckedChangeListener((g, id) -> showFields());
        b.switchSim.setOnCheckedChangeListener((v, on) -> showFields());
        b.btnCheckServer.setOnClickListener(v -> checkServer());
        b.toolbar.setNavigationOnClickListener(v -> close());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                close();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        showFields();
    }

    private void showFields() {
        b.serverFields.setVisibility(selectedMode() == Mode.SERVER ? View.VISIBLE : View.GONE);
        b.directFields.setVisibility(selectedMode() == Mode.DIRECT ? View.VISIBLE : View.GONE);
        b.simFields.setVisibility(b.switchSim.isChecked() ? View.VISIBLE : View.GONE);
    }

    private Mode selectedMode() {
        int id = b.modeGroup.getCheckedRadioButtonId();
        return id == R.id.modeServer ? Mode.SERVER : id == R.id.modeDirect ? Mode.DIRECT : Mode.DEMO;
    }

    private void close() {
        GeoPoint sim = null;
        if (b.switchSim.isChecked()) {
            sim = parse(String.valueOf(b.inputLat.getText()), String.valueOf(b.inputLon.getText()));
            b.boxLon.setError(sim == null ? getString(R.string.sim_bad) : null);
            if (sim == null) return;
        }
        if (selectedMode() == Mode.SERVER && String.valueOf(b.inputServer.getText()).trim().isEmpty()) {
            b.boxServer.setError(getString(R.string.reg_err_required));
            return;
        }
        prefs.setSimulatedLocation(sim);
        prefs.setMode(selectedMode());
        prefs.setServerAddress(String.valueOf(b.inputServer.getText()));
        prefs.setManualIp(String.valueOf(b.inputIp.getText()));
        App.get().locationTracker().restart();
        finish();
    }

    private static GeoPoint parse(String lat, String lon) {
        try {
            double la = Double.parseDouble(lat.trim().replace(',', '.'));
            double lo = Double.parseDouble(lon.trim().replace(',', '.'));
            return Math.abs(la) <= 90 && Math.abs(lo) <= 180
                    ? new GeoPoint(la, lo, GeoPoint.Source.FALLBACK, 0) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String coordinate(double value) {
        return String.format(Locale.US, "%.6f", value);
    }

    private void checkServer() {
        prefs.setServerAddress(String.valueOf(b.inputServer.getText()));
        b.btnCheckServer.setEnabled(false);
        b.serverStatus.setText(R.string.server_checking);
        ApiClient.get("/health", new ApiClient.Callback() {
            @Override
            public void onSuccess(int code, String body) {
                showResult(code == 200 && body.contains("ml_metrics")
                        ? R.string.server_ok : R.string.server_wrong);
            }

            @Override
            public void onError(String error) {
                Log.w("RyadomApi", "Health check failed: " + error);
                showResult(R.string.server_unreachable);
            }

            private void showResult(int text) {
                if (isFinishing() || isDestroyed()) return;
                b.btnCheckServer.setEnabled(true);
                b.serverStatus.setText(text);
            }
        });
    }
}
