package com.ryadom.app.data;

import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.Json;
import com.ryadom.app.model.VolunteerStats;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Всё, что знает приложение о заявках в этот момент. Экран просто рисует последний Snapshot. */
public final class Snapshot {

    /** Входящий срочный вызов этому волонтёру. */
    public static final class Offer {
        public final String id;
        /** Сколько осталось до перехода к следующему. Остаток, а не время: часы телефонов расходятся. */
        public final long leftMs;
        public final HelpRequest request;

        private Offer(JSONObject o) {
            id = Json.text(o, "id");
            leftMs = o.optLong("leftMs");
            request = HelpRequest.fromJson(o.optJSONObject("request"));
        }
    }

    public static final Snapshot EMPTY = new Snapshot(false, new JSONObject());

    /** false — несколько обращений к серверу подряд не удались, данные могли устареть. */
    public final boolean connected;
    /** Мои заявки (созданные или взятые), новые сверху. */
    public final List<HelpRequest> requests;
    /** Лента открытых заявок, только у волонтёра: срочные, затем ближайшие. */
    public final List<HelpRequest> feed;
    /** null — сейчас никто не звонит. */
    public final Offer offer;
    public final VolunteerStats stats;

    private final JSONObject raw;

    Snapshot(boolean connected, JSONObject o) {
        this.connected = connected;
        this.raw = o;
        requests = list(o.optJSONArray("requests"));
        feed = list(o.optJSONArray("feed"));
        offer = o.optJSONObject("offer") == null ? null : new Offer(o.optJSONObject("offer"));
        stats = VolunteerStats.fromJson(o.optJSONObject("stats"));
    }

    Snapshot disconnected() {
        return new Snapshot(false, raw);
    }

    /** Моя заявка по id или null. */
    public HelpRequest find(String id) {
        for (HelpRequest r : requests) {
            if (r.id.equals(id)) return r;
        }
        return null;
    }

    private static List<HelpRequest> list(JSONArray a) {
        List<HelpRequest> result = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) result.add(HelpRequest.fromJson(a.optJSONObject(i)));
        return Collections.unmodifiableList(result);
    }
}
