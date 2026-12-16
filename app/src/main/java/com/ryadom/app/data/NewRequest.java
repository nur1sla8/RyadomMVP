package com.ryadom.app.data;

import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.HelpRequest.Type;
import com.ryadom.app.model.Json;

import org.json.JSONObject;

import java.util.UUID;

/**
 * Черновик заявки: его заполняет форма или голосовой помощник, после подтверждения он уходит в create().
 * id создаётся вместе с черновиком, поэтому повторная отправка того же объекта не создаёт вторую заявку.
 */
public final class NewRequest {

    public final String id = UUID.randomUUID().toString();
    final Type type;
    final Category category;
    final String description;
    final long scheduledAt;
    final int durationMin;
    final GeoPoint location;

    private NewRequest(Type type, Category category, String description, long scheduledAt,
                       int durationMin, GeoPoint location) {
        this.type = type;
        this.category = category;
        this.description = description;
        this.scheduledAt = scheduledAt;
        this.durationMin = durationMin;
        this.location = location;
    }

    /** Срочный вызов: сразу начинается каскад. */
    public static NewRequest urgent(Category category, String description, GeoPoint location) {
        return new NewRequest(Type.URGENT, category, description, 0, 0, location);
    }

    /** Плановая помощь: заявка попадает в ленту. durationMin — сколько времени засчитается волонтёру (5–480). */
    public static NewRequest planned(Category category, String description, long scheduledAt,
                                     int durationMin, GeoPoint location) {
        return new NewRequest(Type.PLANNED, category, description, scheduledAt, durationMin, location);
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "id", id);
        Json.put(o, "type", type.name());
        Json.put(o, "category", category.name());
        Json.put(o, "description", description);
        if (type == Type.PLANNED) {
            Json.put(o, "scheduledAt", scheduledAt);
            Json.put(o, "durationMin", durationMin);
        }
        putLocation(o, location);
        return o;
    }

    static void putLocation(JSONObject o, GeoPoint p) {
        if (p == null) return;
        Json.put(o, "lat", p.lat);
        Json.put(o, "lon", p.lon);
        Json.put(o, "locationTest", p.isFallback());
    }
}
