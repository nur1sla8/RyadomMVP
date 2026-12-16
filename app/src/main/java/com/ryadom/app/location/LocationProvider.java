package com.ryadom.app.location;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import com.ryadom.app.Config;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.util.Prefs;

/**
 * Получение текущих координат без Google Play Services (работает и на эмуляторах без GMS).
 * Порядок: свежая последняя точка → одно обновление от GPS/сети → любая последняя точка → тестовые координаты.
 * Вызывать из главного потока; колбэк тоже приходит в главный поток, ровно один раз.
 */
public final class LocationProvider {

    public interface Callback {
        void onLocation(GeoPoint point);
    }

    private LocationProvider() {
    }

    public static boolean hasPermission(Context ctx) {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static GeoPoint fallback() {
        return new GeoPoint(Config.FALLBACK_LAT, Config.FALLBACK_LON, GeoPoint.Source.FALLBACK, 0);
    }

    @SuppressLint("MissingPermission")
    public static void getCurrent(Context ctx, Callback cb) {
        GeoPoint simulated = new Prefs(ctx).simulatedLocation();
        if (simulated != null) {
            cb.onLocation(simulated);
            return;
        }
        if (!hasPermission(ctx)) {
            cb.onLocation(fallback());
            return;
        }
        LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            cb.onLocation(fallback());
            return;
        }

        Location last = bestLastKnown(lm);
        if (last != null && System.currentTimeMillis() - last.getTime() < Config.LOCATION_MAX_AGE_MS) {
            cb.onLocation(toPoint(last, GeoPoint.Source.LAST_KNOWN));
            return;
        }

        final Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] done = {false};

        final LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (done[0]) return;
                done[0] = true;
                lm.removeUpdates(this);
                handler.removeCallbacksAndMessages(null);
                GeoPoint.Source src = LocationManager.GPS_PROVIDER.equals(location.getProvider())
                        ? GeoPoint.Source.GPS : GeoPoint.Source.NETWORK;
                cb.onLocation(toPoint(location, src));
            }

            // На API < 30 эти методы абстрактные — обязательно реализуем, иначе AbstractMethodError.
            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };

        boolean requested = false;
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper());
                    requested = true;
                }
            } catch (IllegalArgumentException | SecurityException ignored) {
                // провайдера нет на устройстве — пробуем следующий
            }
        }

        final Location lastAnyAge = last;
        Runnable giveUp = () -> {
            if (done[0]) return;
            done[0] = true;
            lm.removeUpdates(listener);
            cb.onLocation(lastAnyAge != null ? toPoint(lastAnyAge, GeoPoint.Source.LAST_KNOWN) : fallback());
        };

        if (requested) {
            handler.postDelayed(giveUp, Config.LOCATION_TIMEOUT_MS);
        } else {
            giveUp.run();
        }
    }

    @SuppressLint("MissingPermission")
    private static Location bestLastKnown(LocationManager lm) {
        Location best = null;
        for (String provider : lm.getProviders(true)) {
            try {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) {
                    best = l;
                }
            } catch (SecurityException ignored) {
            }
        }
        return best;
    }

    static GeoPoint toPoint(Location l, GeoPoint.Source src) {
        return new GeoPoint(l.getLatitude(), l.getLongitude(), src, l.hasAccuracy() ? l.getAccuracy() : 0);
    }
}
