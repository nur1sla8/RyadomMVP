package com.ryadom.app.model;

/** Координата и её происхождение — чтобы честно показывать в UI, откуда она. */
public final class GeoPoint {

    public enum Source { GPS, NETWORK, LAST_KNOWN, FALLBACK }

    public final double lat;
    public final double lon;
    public final Source source;
    /** Точность в метрах, 0 — неизвестно. */
    public final float accuracyM;

    public GeoPoint(double lat, double lon, Source source, float accuracyM) {
        this.lat = lat;
        this.lon = lon;
        this.source = source;
        this.accuracyM = accuracyM;
    }

    public boolean isFallback() {
        return source == Source.FALLBACK;
    }
}
