package com.ryadom.app.model;

import org.json.JSONObject;

/** Итоги волонтёра. Считает сервер по завершённым заявкам, приложение только показывает. */
public final class VolunteerStats {

    public static final VolunteerStats EMPTY = new VolunteerStats(0, 0, 0);

    public final int helped;
    public final int minutes;
    public final int points;

    public VolunteerStats(int helped, int minutes, int points) {
        this.helped = helped;
        this.minutes = minutes;
        this.points = points;
    }

    public double hours() {
        return minutes / 60.0;
    }

    public static VolunteerStats fromJson(JSONObject o) {
        return o == null ? EMPTY
                : new VolunteerStats(o.optInt("helped"), o.optInt("minutes"), o.optInt("points"));
    }
}
