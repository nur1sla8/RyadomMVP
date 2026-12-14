package com.ryadom.app.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityVolunteerBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.net.Discovery;
import com.ryadom.app.net.VolunteerServer;
import com.ryadom.app.util.Prefs;

import java.util.Map;

/** Экран волонтёра: «На линии / Не в сети», адрес в сети, последние события. */
public class VolunteerActivity extends AppCompatActivity implements VolunteerServer.Listener {

    private ActivityVolunteerBinding b;
    private Prefs prefs;
    private VolunteerServer server;
    private boolean starting;
    private boolean ignoreSwitch;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), this::onPermissions);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityVolunteerBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        prefs = new Prefs(this);
        server = App.get().volunteerServer();
        server.addListener(this);

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.rowOnline.setOnClickListener(v -> b.switchOnline.toggle());
        b.switchOnline.setOnCheckedChangeListener((v, checked) -> {
            if (ignoreSwitch) return;
            if (checked) goOnline();
            else goOffline();
        });
        b.infoName.setText(getString(R.string.vol_name, volunteerName()));
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String ip = Discovery.localIpv4();
        b.infoIp.setText(ip == null ? getString(R.string.vol_ip_none) : getString(R.string.vol_ip, ip));
        render();
    }

    private String volunteerName() {
        return prefs.displayName("Волонтёр");
    }

    private boolean hasMic() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void goOnline() {
        // Микрофон нужен сразу: «Принять» должно мгновенно включать голос.
        if (!hasMic() || !LocationProvider.hasPermission(this)) {
            permissionLauncher.launch(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
            return;
        }
        starting = true;
        render();
        LocationProvider.getCurrent(this, point -> {
            if (isFinishing() || isDestroyed()) return;
            starting = false;
            showLocation(point);
            if (!b.switchOnline.isChecked()) {
                render();
                return; // пока искали координаты, волонтёр передумал
            }
            server.start(prefs.deviceId(), volunteerName(), point);
            render();
        });
    }

    private void onPermissions(Map<String, Boolean> result) {
        if (hasMic()) {
            goOnline(); // геолокация не обязательна — будут тестовые координаты
        } else {
            setSwitch(false);
            b.lastEvent.setText(getString(R.string.ev_error, Ui.now(), getString(R.string.mic_required)));
        }
    }

    private void goOffline() {
        starting = false;
        server.stop();
        render();
    }

    private void setSwitch(boolean on) {
        ignoreSwitch = true;
        b.switchOnline.setChecked(on);
        ignoreSwitch = false;
    }

    private void render() {
        boolean online = server.isRunning();
        if (!starting) setSwitch(online);
        if (starting) {
            Ui.tintDot(b.statusDot, R.color.wait);
            b.statusTitle.setText(R.string.vol_starting);
            b.statusDetail.setText("");
        } else if (online) {
            Ui.tintDot(b.statusDot, R.color.ok);
            b.statusTitle.setText(R.string.vol_online);
            b.statusDetail.setText(R.string.vol_online_desc);
        } else {
            Ui.tintDot(b.statusDot, R.color.text_secondary);
            b.statusTitle.setText(R.string.vol_offline);
            b.statusDetail.setText(R.string.vol_offline_desc);
        }
    }

    private void showLocation(GeoPoint p) {
        b.infoLocation.setText(p.isFallback() ? getString(R.string.loc_fallback)
                : (p.source == GeoPoint.Source.LAST_KNOWN ? getString(R.string.loc_last)
                : getString(R.string.loc_gps, Math.round(p.accuracyM))));
    }

    // ---------- VolunteerServer.Listener ----------

    @Override
    public void onIncoming(VolunteerServer.IncomingCall call) {
        b.lastEvent.setText(getString(R.string.ev_incoming, Ui.now(), call.callerName));
        Intent i = new Intent(this, IncomingCallActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
    }

    @Override
    public void onIncomingCancelled(VolunteerServer.IncomingCall call) {
        b.lastEvent.setText(getString(R.string.ev_cancelled, Ui.now()));
    }

    @Override
    public void onAccepted(VolunteerServer.IncomingCall call) {
        b.lastEvent.setText(getString(R.string.ev_accepted, Ui.now()));
    }

    @Override
    public void onError(String message) {
        b.lastEvent.setText(getString(R.string.ev_error, Ui.now(), message));
        render();
    }

    @Override
    protected void onDestroy() {
        server.removeListener(this);
        // Ушли с экрана волонтёра — уходим с линии (в MVP нет фоновой службы).
        if (isFinishing()) server.stop();
        super.onDestroy();
    }
}
