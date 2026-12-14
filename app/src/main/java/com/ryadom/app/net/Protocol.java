package com.ryadom.app.net;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Протокол сигнализации — одна JSON-строка на сообщение (TCP), JSON-датаграмма (UDP-поиск).
 *
 * UDP:  discover → here {id,name,lat,lon,port}
 * TCP:  call {name,lat,lon,help,audioPort} → accept {audioPort} | decline | busy
 *       в любой момент: cancel (звонящий передумал/таймаут), hangup, mute {on}
 */
public final class Protocol {

    public static final int VERSION = 1;

    public static final String T_DISCOVER = "discover";
    public static final String T_HERE = "here";
    public static final String T_CALL = "call";
    public static final String T_ACCEPT = "accept";
    public static final String T_DECLINE = "decline";
    public static final String T_BUSY = "busy";
    public static final String T_CANCEL = "cancel";
    public static final String T_HANGUP = "hangup";
    public static final String T_MUTE = "mute";

    private Protocol() {
    }

    public static JSONObject msg(String type) {
        JSONObject o = new JSONObject();
        put(o, "t", type);
        put(o, "v", VERSION);
        return o;
    }

    public static JSONObject discover() {
        return msg(T_DISCOVER);
    }

    public static JSONObject here(String id, String name, double lat, double lon, int port) {
        JSONObject o = msg(T_HERE);
        put(o, "id", id);
        put(o, "name", name);
        put(o, "lat", lat);
        put(o, "lon", lon);
        put(o, "port", port);
        return o;
    }

    public static JSONObject call(String name, double lat, double lon, String help, int audioPort) {
        JSONObject o = msg(T_CALL);
        put(o, "name", name);
        put(o, "lat", lat);
        put(o, "lon", lon);
        put(o, "help", help);
        put(o, "audioPort", audioPort);
        return o;
    }

    public static JSONObject accept(int audioPort) {
        JSONObject o = msg(T_ACCEPT);
        put(o, "audioPort", audioPort);
        return o;
    }

    public static JSONObject mute(boolean on) {
        JSONObject o = msg(T_MUTE);
        put(o, "on", on);
        return o;
    }

    /** Разбор строки; null — если это не наш JSON. */
    public static JSONObject parse(String raw) {
        if (raw == null) return null;
        try {
            JSONObject o = new JSONObject(raw);
            return o.has("t") ? o : null;
        } catch (JSONException e) {
            return null;
        }
    }

    public static String type(JSONObject o) {
        return o == null ? "" : o.optString("t", "");
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
