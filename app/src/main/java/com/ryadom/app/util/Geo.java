package com.ryadom.app.util;

import java.util.Locale;

public final class Geo {

    private static final double EARTH_RADIUS_M = 6_371_000.0;

    private Geo() {
    }

    /** Расстояние по формуле гаверсинусов, в метрах. */
    public static double distanceM(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_M * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** «≈ 40 м», «≈ 350 м», «≈ 1,2 км». */
    public static String formatDistance(double meters) {
        if (Double.isNaN(meters)) {
            return Lang.t("расстояние неизвестно", "аралык белгисиз");
        }
        if (meters < 20) {
            return Lang.t("меньше 20 м", "20 мден аз");
        }
        if (meters < 1000) {
            long rounded = Math.round(meters / 10.0) * 10;
            return "≈ " + rounded + " м";
        }
        return String.format(Lang.locale(), "≈ %.1f км", meters / 1000.0);
    }
}
