package com.ryadom.app.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.ryadom.app.data.AccountStore;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.User;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/** Всё, что телефон помнит между запусками: анкеты, режим связи, тестовая точка. */
public final class Prefs implements AccountStore {

    private static final String FILE = "ryadom_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_ROLE = "last_role";
    private static final String KEY_SIM = "sim";
    private static final String KEY_SIM_LAT = "sim_lat";
    private static final String KEY_SIM_LON = "sim_lon";
    private static final String KEY_MANUAL_IP = "manual_ip";
    private static final String KEY_SERVER = "server_address";
    private static final String KEY_DEVICE_ID = "device_id";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Как телефон связывается с остальными. У всех участников проверки режим должен совпадать. */
    public enum Mode {
        /** Один телефон, вторую сторону играют демо-участники. */
        DEMO,
        /** Общие заявки и звонки через сервер. */
        SERVER,
        /** Только срочные звонки напрямую по Wi-Fi, без сервера. */
        DIRECT
    }

    public Mode mode() {
        String saved = sp.getString(KEY_MODE, null);
        if (saved != null) return Mode.valueOf(saved);
        return serverAddress().isEmpty() ? Mode.DEMO : Mode.SERVER;
    }

    public void setMode(Mode mode) {
        sp.edit().putString(KEY_MODE, mode.name()).apply();
    }

    /** Роль, с которой открывать приложение; null — показать выбор. */
    public User.Role lastRole() {
        String saved = sp.getString(KEY_ROLE, null);
        return saved == null ? null : User.Role.valueOf(saved);
    }

    public void setLastRole(User.Role role) {
        sp.edit().putString(KEY_ROLE, role.name()).apply();
    }

    public boolean isRegistered(User.Role role) {
        return sp.contains("profile_" + role);
    }

    /** Точка, заданная вручную вместо GPS, или null. */
    public GeoPoint simulatedLocation() {
        if (!sp.getBoolean(KEY_SIM, false)) return null;
        return new GeoPoint(Double.longBitsToDouble(sp.getLong(KEY_SIM_LAT, 0)),
                Double.longBitsToDouble(sp.getLong(KEY_SIM_LON, 0)), GeoPoint.Source.FALLBACK, 0);
    }

    /** null — вернуться к GPS. */
    public void setSimulatedLocation(GeoPoint p) {
        SharedPreferences.Editor e = sp.edit().putBoolean(KEY_SIM, p != null);
        if (p != null) {
            e.putLong(KEY_SIM_LAT, Double.doubleToLongBits(p.lat)).putLong(KEY_SIM_LON, Double.doubleToLongBits(p.lon));
        }
        e.apply();
    }

    public String manualIp() {
        return sp.getString(KEY_MANUAL_IP, "");
    }

    public void setManualIp(String ip) {
        sp.edit().putString(KEY_MANUAL_IP, ip.trim()).apply();
    }

    /** Адрес сервера, как его ввёл пользователь: «192.168.1.5», «192.168.1.5:8080»; пусто — по умолчанию. */
    public String serverAddress() {
        return sp.getString(KEY_SERVER, "");
    }

    public void setServerAddress(String address) {
        sp.edit().putString(KEY_SERVER, address.trim()).apply();
    }

    /** Анкета из регистрации. Пока её нет, возвращается анкета-заглушка с именем по роли. */
    @Override
    public User profile(User.Role role) {
        String saved = sp.getString("profile_" + role, null);
        if (saved != null) {
            try {
                return User.fromJson(new JSONObject(saved));
            } catch (JSONException ignored) {
                // повреждённая запись — начинаем с чистой анкеты
            }
        }
        return new User(role, role == User.Role.VOLUNTEER ? "Волонтёр" : Lang.t("Пользователь", "Колдонуучу"));
    }

    @Override
    public void saveProfile(User user) {
        sp.edit().putString("profile_" + user.role, user.toJson().toString()).apply();
    }

    @Override
    public String token(User.Role role) {
        return sp.getString("token_" + role, null);
    }

    @Override
    public void saveToken(User.Role role, String token) {
        sp.edit().putString("token_" + role, token).apply();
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
