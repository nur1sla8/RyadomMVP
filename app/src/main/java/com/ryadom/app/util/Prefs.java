package com.ryadom.app.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/** Настройки демо: имя, демо-волонтёры, ручной IP, идентификатор устройства. */
public final class Prefs {

    private static final String FILE = "ryadom_prefs";
    private static final String KEY_NAME = "name";
    private static final String KEY_DEMO = "demo_volunteers";
    private static final String KEY_MANUAL_IP = "manual_ip";
    private static final String KEY_DEVICE_ID = "device_id";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String name() {
        return sp.getString(KEY_NAME, "");
    }

    public void setName(String name) {
        sp.edit().putString(KEY_NAME, name.trim()).apply();
    }

    /** Имя для показа собеседнику, никогда не пустое. */
    public String displayName(String fallback) {
        String n = name();
        return n.isEmpty() ? fallback : n;
    }

    public boolean demoVolunteers() {
        return sp.getBoolean(KEY_DEMO, true);
    }

    public void setDemoVolunteers(boolean on) {
        sp.edit().putBoolean(KEY_DEMO, on).apply();
    }

    public String manualIp() {
        return sp.getString(KEY_MANUAL_IP, "");
    }

    public void setManualIp(String ip) {
        sp.edit().putString(KEY_MANUAL_IP, ip.trim()).apply();
    }

    public String deviceId() {
        String id = sp.getString(KEY_DEVICE_ID, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            sp.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }
}
