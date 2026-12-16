package com.ryadom.app.location;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailabilityLight;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.util.Prefs;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Постоянное обновление координат этого телефона. Каждая точка сразу уходит в HelpRepository.
 * Источник: FusedLocationProviderClient, а без сервисов Google — LocationManager.
 * Если задана тестовая точка (настройки), GPS не используется. Работает в главном потоке.
 *
 * Экономия батареи: в ожидании — раз в 30 с с обычной точностью, в пути — раз в 5 с с высокой.
 */
public final class LocationTracker {

    public interface Listener {
        void onLocation(GeoPoint point);
    }

    private static final long PRECISE_MS = 5_000;
    private static final long RELAXED_MS = 30_000;

    private final Context ctx;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** Кому сейчас нужны координаты → нужна ли высокая точность. */
    private final Map<Object, Boolean> owners = new WeakHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private GeoPoint last;
    private Boolean runningPrecise;
    private Runnable stopSource;

    public LocationTracker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Повторный вызов меняет точность. Без разрешения уйдёт тестовая точка с пометкой. */
    public void start(Object owner, boolean precise) {
        owners.put(owner, precise);
        refresh(false);
    }

    public void stop(Object owner) {
        owners.remove(owner);
        refresh(false);
    }

    public void addListener(Listener l) {
        listeners.add(l);
        if (last != null) l.onLocation(last);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Последняя точка или null, если её ещё не было. */
    public GeoPoint last() {
        return last;
    }

    /** Выдали разрешение или изменили тестовую точку — источник нужно выбрать заново. */
    public void restart() {
        refresh(true);
    }

    private void refresh(boolean force) {
        Boolean precise = owners.isEmpty() ? null : owners.containsValue(true);
        if (!force && (precise == null ? runningPrecise == null : precise.equals(runningPrecise))) return;
        if (stopSource != null) stopSource.run();
        stopSource = null;
        handler.removeCallbacksAndMessages(null);
        runningPrecise = precise;
        if (precise == null) return;

        GeoPoint simulated = new Prefs(ctx).simulatedLocation();
        if (simulated != null) {
            publish(simulated);
            return;
        }
        if (last != null && last.isFallback()) last = null;
        if (!LocationProvider.hasPermission(ctx)) {
            publish(LocationProvider.fallback());
            return;
        }
        // В помещении и на эмуляторе сигнала может не быть совсем: сначала честная тестовая точка, потом настоящая.
        handler.postDelayed(() -> {
            if (last == null) publish(LocationProvider.fallback());
        }, Config.LOCATION_TIMEOUT_MS);
        startSource(precise);
    }

    private void startSource(boolean precise) {
        boolean google = GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(ctx)
                == ConnectionResult.SUCCESS;
        if (google) startFused(precise);
        else startPlatform(precise);
    }

    @SuppressLint("MissingPermission") // проверено в refresh()
    private void startFused(boolean precise) {
        FusedLocationProviderClient client = LocationServices.getFusedLocationProviderClient(ctx);
        LocationCallback callback = new LocationCallback() {
            @Override
            public void onLocationResult(@NonNull LocationResult result) {
                if (result.getLastLocation() != null) onFix(result.getLastLocation());
            }
        };
        LocationRequest request = new LocationRequest.Builder(
                precise ? Priority.PRIORITY_HIGH_ACCURACY : Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                precise ? PRECISE_MS : RELAXED_MS).build();
        client.requestLocationUpdates(request, callback, Looper.getMainLooper());
        client.getLastLocation().addOnSuccessListener(l -> {
            if (l != null && System.currentTimeMillis() - l.getTime() < Config.LOCATION_MAX_AGE_MS) onFix(l);
        });
        stopSource = () -> client.removeLocationUpdates(callback);
    }

    @SuppressLint("MissingPermission")
    private void startPlatform(boolean precise) {
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(@NonNull Location location) {
                onFix(location);
            }

            // На API < 30 эти методы абстрактные — обязательно реализуем, иначе AbstractMethodError.
            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(@NonNull String provider) {
            }

            @Override
            public void onProviderDisabled(@NonNull String provider) {
            }
        };
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                lm.requestLocationUpdates(provider, precise ? PRECISE_MS : RELAXED_MS, 0f, listener,
                        Looper.getMainLooper());
            } catch (IllegalArgumentException | SecurityException ignored) {
                // провайдера нет или доступ только приблизительный — пробуем следующий
            }
        }
        stopSource = () -> lm.removeUpdates(listener);
    }

    private void onFix(Location l) {
        // Ответ мог прийти уже после остановки или включения тестовой точки.
        if (runningPrecise == null || new Prefs(ctx).simulatedLocation() != null) return;
        publish(LocationProvider.toPoint(l, GeoPoint.Source.GPS));
    }

    private void publish(GeoPoint point) {
        last = point;
        App.get().repository().updateLocation(point);
        for (Listener l : listeners) l.onLocation(point);
    }
}
