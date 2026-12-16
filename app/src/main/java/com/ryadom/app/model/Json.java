package com.ryadom.app.model;

import org.json.JSONException;
import org.json.JSONObject;

/** Мелочи поверх org.json: null не превращается в строку «null», неизвестное значение enum не роняет приложение. */
public final class Json {

    private Json() {
    }

    public static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "");
    }

    public static <E extends Enum<E>> E value(JSONObject o, String key, E fallback) {
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), text(o, key));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    public static JSONObject put(JSONObject o, String key, Object value) {
        try {
            return o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
