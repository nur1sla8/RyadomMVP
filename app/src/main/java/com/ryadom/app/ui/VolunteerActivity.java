package com.ryadom.app.ui;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.databinding.ActivityVolunteerBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.net.ApiClient;
import com.ryadom.app.net.Discovery;
import com.ryadom.app.net.VolunteerServer;
import com.ryadom.app.util.Prefs;

import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;

/** Экран волонтёра: «На линии / Не в сети», адрес в сети, последние события. */
public class VolunteerActivity extends AppCompatActivity implements VolunteerServer.Listener {

    private static final String PREFS_NAME = "ryadom_backend";
    private static final String KEY_VOL_ID = "backend_volunteer_id";
    private static final String KEY_VOL_NAME = "backend_volunteer_name";

    private ActivityVolunteerBinding b;
    private Prefs prefs;
    private VolunteerServer server;
    private boolean starting;
    private boolean ignoreSwitch;
    private int backendVolunteerId = -1;
    private String syncedVolunteerName = "";
    private int helpedCount = 0;
    private GeoPoint lastPoint;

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

        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        backendVolunteerId = sp.getInt(KEY_VOL_ID, -1);
        syncedVolunteerName = sp.getString(KEY_VOL_NAME, "");

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.rowOnline.setOnClickListener(v -> b.switchOnline.toggle());
        b.switchOnline.setOnCheckedChangeListener((v, checked) -> {
            if (ignoreSwitch) return;
            if (checked) goOnline();
            else goOffline();
        });
        b.infoName.setText(getString(R.string.vol_name, volunteerName()));
        render();
        syncVolunteerProfile(null, false);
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
            lastPoint = point;
            showLocation(point);
            if (!b.switchOnline.isChecked()) {
                render();
                return; // пока искали координаты, волонтёр передумал
            }
            server.start(prefs.deviceId(), volunteerName(), point);
            syncVolunteerProfile(point, true);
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
        syncVolunteerStatus(false, lastPoint);
        render();
    }

    private void syncVolunteerProfile(GeoPoint point, boolean online) {
        String currentName = volunteerName();
        GeoPoint activePoint = point != null ? point : lastPoint;

        // Если имя не менялось и профиль уже создан в БД — не создаём дубликат, а обновляем статус и координаты.
        if (backendVolunteerId > 0 && currentName.equals(syncedVolunteerName)) {
            syncVolunteerStatus(online, activePoint);
            return;
        }

        try {
            JSONObject payload = new JSONObject();
            payload.put("name", currentName);
            payload.put("district", formatDistrict(activePoint));
            payload.put("route_note", formatCoords(activePoint));

            ApiClient.postJson("/volunteers", payload.toString(), new ApiClient.Callback() {
                @Override
                public void onSuccess(int code, String body) {
                    if (isFinishing() || isDestroyed() || code < 200 || code >= 300) return;
                    try {
                        JSONObject resp = new JSONObject(body);
                        JSONObject vol = resp.optJSONObject("volunteer");
                        if (vol == null) vol = resp;
                        int id = vol.optInt("id", -1);
                        helpedCount = vol.optInt("helped_count", helpedCount);
                        if (id > 0) {
                            backendVolunteerId = id;
                            syncedVolunteerName = currentName;
                            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                    .edit()
                                    .putInt(KEY_VOL_ID, id)
                                    .putString(KEY_VOL_NAME, currentName)
                                    .apply();
                            syncVolunteerStatus(online, activePoint);
                        }
                        render();
                    } catch (Exception e) {
                        Log.w("RyadomVol", "Parse error: " + e.getMessage());
                    }
                }

                @Override
                public void onError(String error) {
                    Log.w("RyadomVol", "Volunteer sync error: " + error);
                }
            });
        } catch (Exception e) {
            Log.w("RyadomVol", "Payload error: " + e.getMessage());
        }
    }

    private void syncVolunteerStatus(boolean online, GeoPoint point) {
        if (backendVolunteerId <= 0) return;
        try {
            JSONObject payload = new JSONObject();
            payload.put("is_online", online);
            String eventText = online ? "На линии" : "Не в сети";
            if (point != null && !point.isFallback()) {
                eventText = eventText + " (" + formatCoords(point) + ")";
            }
            payload.put("last_event", eventText);

            ApiClient.postJson("/volunteers/" + backendVolunteerId + "/status", payload.toString(),
                    new ApiClient.Callback() {
                        @Override
                        public void onSuccess(int code, String body) {
                            if (isFinishing() || isDestroyed() || code < 200 || code >= 300) return;
                            try {
                                JSONObject resp = new JSONObject(body);
                                JSONObject vol = resp.optJSONObject("volunteer");
                                if (vol == null) vol = resp;
                                helpedCount = vol.optInt("helped_count", helpedCount);
                                render();
                            } catch (Exception ignored) {
                            }
                        }

                        @Override
                        public void onError(String error) {
                            Log.w("RyadomVol", "Status sync error: " + error);
                        }
                    });
        } catch (Exception e) {
            Log.w("RyadomVol", "Status payload error: " + e.getMessage());
        }
    }

    private String formatDistrict(GeoPoint point) {
        if (point == null || point.isFallback()) return "Центр";
        return String.format(Locale.US, "%.3f,%.3f", point.lat, point.lon);
    }

    private String formatCoords(GeoPoint point) {
        if (point == null || point.isFallback()) return "Центр";
        return String.format(Locale.US, "%.5f,%.5f", point.lat, point.lon);
    }

    private void setSwitch(boolean on) {
        ignoreSwitch = true;
        b.switchOnline.setChecked(on);
        ignoreSwitch = false;
    }

    private void render() {
        boolean online = server.isRunning();
        if (!starting) setSwitch(online);
        String statsSuffix = backendVolunteerId > 0
                ? "\nПрофиль #" + backendVolunteerId + " • Помощей оказано: " + helpedCount
                : "";
        if (starting) {
            Ui.tintDot(b.statusDot, R.color.wait);
            b.statusTitle.setText(R.string.vol_starting);
            b.statusDetail.setText("");
        } else if (online) {
            Ui.tintDot(b.statusDot, R.color.ok);
            b.statusTitle.setText(R.string.vol_online);
            b.statusDetail.setText(getString(R.string.vol_online_desc) + statsSuffix);
        } else {
            Ui.tintDot(b.statusDot, R.color.text_secondary);
            b.statusTitle.setText(R.string.vol_offline);
            b.statusDetail.setText(getString(R.string.vol_offline_desc) + statsSuffix);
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
        if (isFinishing()) {
            server.stop();
            syncVolunteerStatus(false, lastPoint);
        }
        super.onDestroy();
    }
}