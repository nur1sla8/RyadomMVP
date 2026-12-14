package com.ryadom.app.model;

/**
 * Кандидат для вызова. Либо реальное устройство в сети (host != null),
 * либо демо-волонтёр с заранее заданным поведением (mockBehavior != null).
 */
public final class Volunteer {

    /** Поведение симулированного волонтёра — нужно, чтобы показать каскад на одном устройстве. */
    public enum MockBehavior { DECLINE, NO_ANSWER, ACCEPT }

    public final String id;
    public final String name;
    public final double lat;
    public final double lon;
    public final String host;
    public final int tcpPort;
    public final MockBehavior mockBehavior;

    /** Заполняется диспетчером после расчёта. */
    public double distanceM;

    private Volunteer(String id, String name, double lat, double lon,
                      String host, int tcpPort, MockBehavior mockBehavior) {
        this.id = id;
        this.name = name;
        this.lat = lat;
        this.lon = lon;
        this.host = host;
        this.tcpPort = tcpPort;
        this.mockBehavior = mockBehavior;
    }

    public static Volunteer real(String id, String name, double lat, double lon, String host, int tcpPort) {
        return new Volunteer(id, name, lat, lon, host, tcpPort, null);
    }

    public static Volunteer mock(String id, String name, double lat, double lon, MockBehavior behavior) {
        return new Volunteer(id, name, lat, lon, null, 0, behavior);
    }

    public boolean isMock() {
        return mockBehavior != null;
    }
}
