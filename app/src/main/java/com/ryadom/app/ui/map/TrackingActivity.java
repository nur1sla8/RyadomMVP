package com.ryadom.app.ui.map;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.ryadom.app.App;
import com.ryadom.app.R;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.Snapshot;
import com.ryadom.app.databinding.ActivityTrackingBinding;
import com.ryadom.app.location.LocationProvider;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.User;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.Prefs;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.Arrays;
import java.util.Locale;

/**
 * Где сейчас оба участника заявки. Карта OpenStreetMap не требует ключа; без интернета
 * фон будет пустым, но точки и расстояние останутся.
 */
public class TrackingActivity extends AppCompatActivity implements HelpRepository.Listener {

    private static final String EXTRA_REQUEST = "request";
    private static final String EXTRA_VOLUNTEER = "volunteer";
    private static final long SILENT_MS = 15_000;

    private ActivityTrackingBinding b;
    private HelpRepository repo;
    private Marker requester;
    private Marker volunteer;
    private Polyline line;
    private HelpRequest current;
    private boolean iAmVolunteer;
    private boolean framed;

    public static Intent intent(Context ctx, String requestId, boolean asVolunteer) {
        return new Intent(ctx, TrackingActivity.class)
                .putExtra(EXTRA_REQUEST, requestId).putExtra(EXTRA_VOLUNTEER, asVolunteer);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Серверы OpenStreetMap просят называть приложение; личных данных здесь нет.
        Configuration.getInstance().setUserAgentValue(getPackageName());
        b = ActivityTrackingBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        iAmVolunteer = getIntent().getBooleanExtra(EXTRA_VOLUNTEER, false);
        repo = App.get().repository();

        b.toolbar.setNavigationOnClickListener(v -> finish());
        b.map.setTileSource(TileSourceFactory.MAPNIK);
        b.map.setMultiTouchControls(true);
        b.map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.ALWAYS);
        b.map.getController().setZoom(16.0);
        // Иначе карта сначала загрузит океан в точке 0,0.
        GeoPoint start = App.get().locationTracker().last();
        if (start == null) start = LocationProvider.fallback();
        b.map.getController().setCenter(new org.osmdroid.util.GeoPoint(start.lat, start.lon));
        line = new Polyline(b.map);
        line.getOutlinePaint().setColor(ContextCompat.getColor(this, R.color.ink));
        line.getOutlinePaint().setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        line.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        requester = marker(R.drawable.pin_requester);
        volunteer = marker(R.drawable.pin_volunteer);

        b.btnNavigate.setVisibility(iAmVolunteer ? View.VISIBLE : View.GONE);
        b.btnNavigate.setOnClickListener(v -> navigate());
        b.btnStep.setOnClickListener(v -> stepCloser());
    }

    private Marker marker(int icon) {
        Marker m = new Marker(b.map);
        m.setIcon(ContextCompat.getDrawable(this, icon));
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        return m;
    }

    @Override
    protected void onStart() {
        super.onStart();
        repo.connect(iAmVolunteer ? User.Role.VOLUNTEER : User.Role.REQUESTER);
        App.get().locationTracker().start(this, true);
        repo.addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        b.map.onResume();
    }

    @Override
    protected void onPause() {
        b.map.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        repo.removeListener(this);
        App.get().locationTracker().stop(this);
        super.onStop();
    }

    @Override
    public void onSnapshot(Snapshot s) {
        HelpRequest r = s.find(getIntent().getStringExtra(EXTRA_REQUEST));
        current = r != null && r.isActive() ? r : null;
        boolean canStep = current != null && new Prefs(this).simulatedLocation() != null;
        b.btnStep.setVisibility(canStep ? View.VISIBLE : View.GONE);
        b.btnNavigate.setEnabled(current != null);
        if (current == null) {
            if (!s.connected && r == null) return; // ещё загружаемся
            b.distance.setText(R.string.map_closed);
            b.details.setText("");
            b.map.getOverlays().clear();
            b.map.invalidate();
            return;
        }
        show(current);
    }

    private void show(HelpRequest r) {
        boolean both = !Double.isNaN(r.volunteerLat) && !Double.isNaN(r.requesterLat);
        b.distance.setText(both ? Geo.formatDistance(r.distanceM) : getString(R.string.map_wait));
        String names = getString(R.string.map_requester, r.requesterName)
                + (r.volunteerName.isEmpty() ? "" : "\n" + getString(R.string.map_volunteer, r.volunteerName)) + "\n";
        if (r.peerSilentMs > SILENT_MS) {
            names += getString(R.string.map_silent, r.peerSilentMs / 1000);
        } else {
            names += getString(r.locationTest ? R.string.map_test : R.string.map_updated);
        }
        if (!names.contentEquals(b.details.getText())) b.details.setText(names);

        b.map.getOverlays().clear();
        org.osmdroid.util.GeoPoint human = place(requester, r.requesterLat, r.requesterLon, r.requesterName);
        org.osmdroid.util.GeoPoint helper = place(volunteer, r.volunteerLat, r.volunteerLon, r.volunteerName);
        if (both) {
            line.setPoints(Arrays.asList(human, helper));
            b.map.getOverlays().add(0, line);
        }
        b.map.invalidate();
        // Камеру ставим один раз, дальше не мешаем человеку двигать карту.
        if (!framed && human != null) {
            framed = true;
            b.map.post(() -> frame(human, helper == null ? human : helper));
        }
    }

    private org.osmdroid.util.GeoPoint place(Marker m, double lat, double lon, String name) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
        org.osmdroid.util.GeoPoint p = new org.osmdroid.util.GeoPoint(lat, lon);
        m.setPosition(p);
        m.setTitle(name);
        b.map.getOverlays().add(m);
        return p;
    }

    private void frame(org.osmdroid.util.GeoPoint a, org.osmdroid.util.GeoPoint c) {
        if (a.distanceToAsDouble(c) < 80) {
            b.map.getController().setZoom(18.0);
            b.map.getController().setCenter(a);
            return;
        }
        int border = Math.round(64 * getResources().getDisplayMetrics().density);
        b.map.zoomToBoundingBox(BoundingBox.fromGeoPoints(Arrays.asList(a, c)), false, border);
    }

    private void navigate() {
        if (current != null) openNavigator(this, current);
    }

    /** Открывает любое приложение с картами на точке получателя помощи. */
    public static void openNavigator(Context ctx, HelpRequest r) {
        String point = String.format(Locale.US, "%.6f,%.6f", r.requesterLat, r.requesterLon);
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + point + "?q=" + point)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, R.string.map_no_app, Toast.LENGTH_LONG).show();
        }
    }

    /** Тестовый режим: приближает мою точку к собеседнику на четверть расстояния. */
    private void stepCloser() {
        GeoPoint me = new Prefs(this).simulatedLocation();
        if (me == null || current == null) return;
        double lat = iAmVolunteer ? current.requesterLat : current.volunteerLat;
        double lon = iAmVolunteer ? current.requesterLon : current.volunteerLon;
        if (Double.isNaN(lat)) return;
        new Prefs(this).setSimulatedLocation(new GeoPoint(me.lat + (lat - me.lat) / 4,
                me.lon + (lon - me.lon) / 4, GeoPoint.Source.FALLBACK, 0));
        App.get().locationTracker().restart();
    }
}
