package com.ryadom.app.model;

/** Кандидат срочного вызова. host есть только при прямом соединении по Wi-Fi. */
public final class Volunteer {

    public final String id;
    public final String name;
    public final double lat;
    public final double lon;
    public final String host;
    public final int tcpPort;

    /** Заполняется после расчёта. */
    public double distanceM;

    private Volunteer(String id, String name, double lat, double lon, String host, int tcpPort) {
        this.id = id;
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.host = host;
        this.tcpPort = tcpPort;
    }

    public static Volunteer real(String id, String name, double lat, double lon, String host, int tcpPort) {
        return new Volunteer(id, name, lat, lon, host, tcpPort);
    }
}
