package com.ryadom.app.data;

import com.ryadom.app.Config;
import com.ryadom.app.model.HelpRequest.Attempt.Outcome;
import com.ryadom.app.model.HelpRequest.CallState;
import com.ryadom.app.model.HelpRequest.Status;
import com.ryadom.app.model.HelpRequest.Type;
import com.ryadom.app.model.Json;
import com.ryadom.app.model.User;
import com.ryadom.app.util.Geo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Режим без сервера: один телефон, вторую сторону играют демо-участники. Всё хранится в памяти.
 * Формат ответов тот же, что у сервера, поэтому экраны не замечают разницы.
 *
 * Получатель: Алия отклонит вызов, Дмитрий не ответит, Марат примет; плановую заявку Марат возьмёт сам.
 * Волонтёр: в ленте три заявки, а после выхода на линию поступит один вызов. Код всегда {@link #DEMO_CODE}.
 * Демо-волонтёр постепенно приближается, чтобы карту и расстояние можно было проверить без второго телефона.
 */
final class LocalTransport implements Transport {

    static final String DEMO_CODE = "1234";
    static final long RING_MS = 15_000;
    static final long DEMO_DELAY_MS = 5_000;
    static final long DEMO_HELP_MS = 30_000;
    static final long DEMO_CODE_MS = 30_000;

    private static final double METERS_PER_DEGREE = 111_195;
    private static final String[] BOTS = {"Алия", "Дмитрий", "Марат"};
    private static final Outcome[] BOT_ANSWERS = {Outcome.DECLINED, Outcome.NO_ANSWER, Outcome.ACCEPTED};
    private static final long[] BOT_DELAYS = {4_000, RING_MS, 3_000};
    private static final int[] BOT_DISTANCES = {120, 300, 600};

    /** Заявка в том же виде, в каком её отдаёт сервер, плюс внутренний таймер. */
    private static final class Item {
        final JSONObject json;
        long changedAt;

        Item(JSONObject json, long now) {
            this.json = json;
            this.changedAt = now;
        }

        boolean is(Status s) {
            return s.name().equals(json.optString("status"));
        }

        void set(Status s, long now) {
            Json.put(json, "status", s.name());
            changedAt = now;
        }
    }

    private final LongSupplier clock;
    private final List<Item> mine = new ArrayList<>();
    private final List<Item> feed = new ArrayList<>();
    private User.Role role;
    private Item offered;
    private String offerId;
    private long onlineSince;
    private boolean demoCallDone;
    private double myLat = Config.FALLBACK_LAT;
    private double myLon = Config.FALLBACK_LON;
    private int helped;
    private int minutes;

    LocalTransport(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public String audioHost() {
        return null;
    }

    @Override
    public Response post(String path, String token, JSONObject body) {
        if (path.equals("/register")) {
            reset(Json.value(body, "role", User.Role.REQUESTER));
            return ok(Json.put(new JSONObject(), "token", role.name()));
        }
        // Токен остался от прошлого запуска или другой роли — репозиторий зарегистрируется заново.
        if (role == null || !role.name().equals(token)) return error(401, "UNAUTHORIZED");
        myLat = body.optDouble("lat", myLat);
        myLon = body.optDouble("lon", myLon);
        advance();
        String[] p = path.substring(1).split("/");
        if (path.equals("/sync")) {
            onlineSince = !body.optBoolean("online") ? 0 : onlineSince == 0 ? clock.getAsLong() : onlineSince;
            return ok(snapshot());
        }
        if (path.equals("/voice")) return error(503, "AI_UNAVAILABLE");
        if (path.equals("/profile")) return ok(new JSONObject());
        if (path.equals("/requests")) return create(body);
        if (p[0].equals("offers")) return answerOffer(p[1], p[2].equals("accept"));
        return act(p[1], p[2], body);
    }

    private void reset(User.Role newRole) {
        role = newRole;
        mine.clear();
        feed.clear();
        offered = null;
        onlineSince = 0;
        demoCallDone = false;
        helped = 0;
        minutes = 0;
        if (role == User.Role.VOLUNTEER) {
            long hour = 3_600_000L;
            feed.add(sample("Айгуль", "PHARMACY", "Забрать лекарство по рецепту", 2 * hour, 30, 400));
            feed.add(sample("Виктор", "GROCERIES", "Хлеб, молоко, яблоки", 4 * hour, 60, 900));
            feed.add(sample("Сауле", "ESCORT", "Дойти до поликлиники и обратно", 26 * hour, 90, 1700));
        }
    }

    private Item sample(String name, String category, String text, long inMs, int duration, int distance) {
        long now = clock.getAsLong();
        JSONObject o = new JSONObject();
        Json.put(o, "id", UUID.randomUUID().toString());
        Json.put(o, "type", inMs == 0 ? Type.URGENT.name() : Type.PLANNED.name());
        Json.put(o, "category", category);
        Json.put(o, "description", text);
        Json.put(o, "scheduledAt", inMs == 0 ? 0 : now + inMs);
        Json.put(o, "durationMin", duration);
        Json.put(o, "status", Status.OPEN.name());
        Json.put(o, "callState", CallState.NONE.name());
        Json.put(o, "createdAt", now);
        Json.put(o, "requesterName", name);
        Json.put(o, "distanceM", distance);
        Json.put(o, "locationTest", true);
        return new Item(o, now);
    }

    private Response create(JSONObject body) {
        Item same = find(mine, body.optString("id"));
        if (same != null) return ok(same.json);
        Item item = sample("Вы", body.optString("category"), body.optString("description"), 0,
                body.optInt("durationMin", 30), 0);
        for (String key : new String[]{"id", "type", "scheduledAt"}) {
            if (body.has(key)) Json.put(item.json, key, body.opt(key));
        }
        Json.put(item.json, "requesterLat", body.opt("lat"));
        Json.put(item.json, "requesterLon", body.opt("lon"));
        item.json.remove("distanceM");
        mine.add(0, item);
        if (Type.URGENT.name().equals(body.optString("type"))) {
            item.set(Status.SEARCHING, clock.getAsLong());
            Json.put(item.json, "attempts", new JSONArray());
            ring(item);
        }
        return ok(item.json);
    }

    private Response act(String id, String action, JSONObject body) {
        long now = clock.getAsLong();
        if (action.equals("take")) {
            Item item = find(feed, id);
            if (item == null) return error(409, "ALREADY_TAKEN");
            feed.remove(item);
            accept(item, now);
            return ok(item.json);
        }
        Item item = find(mine, id);
        if (item == null) return error(404, "NOT_FOUND");
        switch (action) {
            case "cancel":
                if (item.is(Status.COMPLETED)) return error(409, "WRONG_STATUS");
                finishRinging(item, Outcome.CANCELLED);
                endCall(item);
                item.set(Status.CANCELLED, now);
                item.json.remove("code");
                return ok(item.json);
            case "publish":
                if (!item.is(Status.UNANSWERED)) return error(409, "WRONG_STATUS");
                item.set(Status.OPEN, now);
                return ok(item.json);
            case "release":
                if (!isActive(item)) return error(409, "WRONG_STATUS");
                endCall(item);
                item.set(Status.OPEN, now);
                mine.remove(item);
                feed.add(item);
                return ok(new JSONObject());
            case "finish":
                if (!isActive(item)) return error(409, "WRONG_STATUS");
                endCall(item);
                item.set(Status.AWAITING_CODE, now);
                return ok(item.json);
            case "confirm":
                if (item.is(Status.COMPLETED)) return ok(item.json);
                if (!item.is(Status.AWAITING_CODE)) return error(409, "WRONG_STATUS");
                if (!DEMO_CODE.equals(body.optString("code"))) return error(400, "WRONG_CODE");
                endCall(item);
                item.set(Status.COMPLETED, now);
                helped++;
                minutes += item.json.optInt("durationMin");
                return ok(item.json);
            case "end-call":
                endCall(item);
                return ok(new JSONObject());
            default:
                return error(404, "NOT_FOUND");
        }
    }

    private Response answerOffer(String id, boolean accept) {
        if (offered == null || !id.equals(offerId)) return error(409, "OFFER_GONE");
        Item item = offered;
        offered = null;
        if (accept) {
            accept(item, clock.getAsLong());
            Json.put(item.json, "callState", CallState.ACTIVE.name());
        }
        return ok(item.json);
    }

    /** Волонтёр (пользователь) взял заявку: открываются контакты. */
    private void accept(Item item, long now) {
        item.set(Status.IN_PROGRESS, now);
        Json.put(item.json, "requesterLat", myLat + item.json.optDouble("distanceM") / METERS_PER_DEGREE);
        Json.put(item.json, "requesterLon", myLon);
        Json.put(item.json, "requesterNeeds", "Коляска, нужен пандус");
        Json.put(item.json, "trustedName", "Данияр");
        Json.put(item.json, "trustedPhone", "+7 700 000 00 01");
        Json.put(item.json, "requesterPhone", "+7 700 000 00 00");
        Json.put(item.json, "requesterAddress", "ул. Примерная, 1");
        mine.add(0, item);
    }

    private void endCall(Item item) {
        if (CallState.ACTIVE.name().equals(item.json.optString("callState"))) {
            item.changedAt = clock.getAsLong(); // демо-волонтёр выезжает после разговора
            Json.put(item.json, "callState", CallState.ENDED.name());
        }
    }

    // ---------- Демо-участники ----------

    private void advance() {
        long now = clock.getAsLong();
        for (Item item : mine) {
            if (role != User.Role.REQUESTER) break;
            if (item.is(Status.SEARCHING)) {
                advanceCascade(item, now);
            } else if (item.is(Status.OPEN) && now - item.changedAt >= DEMO_DELAY_MS) {
                botAccepts(item, now);
            } else if (item.is(Status.IN_PROGRESS) && now - item.changedAt >= DEMO_HELP_MS
                    && !CallState.ACTIVE.name().equals(item.json.optString("callState"))) {
                item.set(Status.AWAITING_CODE, now); // «волонтёр нажал „Работа выполнена“»
                Json.put(item.json, "code", DEMO_CODE);
            } else if (item.is(Status.AWAITING_CODE) && now - item.changedAt >= DEMO_CODE_MS) {
                item.set(Status.COMPLETED, now); // «волонтёр ввёл код»
                item.json.remove("code");
            }
        }
        if (offered != null && now - offered.changedAt >= RING_MS) offered = null;
        if (onlineSince > 0 && !demoCallDone && now - onlineSince >= DEMO_DELAY_MS) {
            demoCallDone = true;
            offered = sample("Нурлан", "HOUSEHOLD", "Помочь подняться на этаж", 0, 30, 250);
            Json.put(offered.json, "requesterNeeds", "Коляска, нужен пандус");
            offerId = UUID.randomUUID().toString();
        }
    }

    private void ring(Item item) {
        JSONArray attempts = item.json.optJSONArray("attempts");
        int i = attempts.length();
        JSONObject a = new JSONObject();
        Json.put(a, "id", UUID.randomUUID().toString());
        Json.put(a, "volunteerId", "bot-" + i);
        Json.put(a, "volunteerName", BOTS[i]);
        Json.put(a, "distanceM", BOT_DISTANCES[i]);
        Json.put(a, "outcome", Outcome.RINGING.name());
        attempts.put(a);
        Json.put(item.json, "candidatesLeft", BOTS.length - i - 1);
    }

    private static int finishRinging(Item item, Outcome outcome) {
        JSONArray attempts = item.json.optJSONArray("attempts");
        int last = attempts == null ? -1 : attempts.length() - 1;
        if (last >= 0 && Outcome.RINGING.name().equals(attempts.optJSONObject(last).optString("outcome"))) {
            Json.put(attempts.optJSONObject(last), "outcome", outcome.name());
        }
        return last;
    }

    private void advanceCascade(Item item, long now) {
        int i = item.json.optJSONArray("attempts").length() - 1;
        if (now - item.changedAt < BOT_DELAYS[i]) return;
        finishRinging(item, BOT_ANSWERS[i]);
        item.changedAt = now;
        if (BOT_ANSWERS[i] == Outcome.ACCEPTED) {
            botAccepts(item, now);
            Json.put(item.json, "callState", CallState.ACTIVE.name());
        } else {
            ring(item);
        }
    }

    private void botAccepts(Item item, long now) {
        item.set(Status.IN_PROGRESS, now);
        Json.put(item.json, "volunteerName", BOTS[2]);
        Json.put(item.json, "volunteerPhone", "+7 700 000 00 00");
        Json.put(item.json, "volunteerOrganization", "Демо-волонтёр");
    }

    private static boolean isActive(Item item) {
        return item.is(Status.IN_PROGRESS) || item.is(Status.AWAITING_CODE);
    }

    /** Координаты обоих: пользователь там, где он есть, демо-участник — рядом. */
    private void locate(Item item) {
        if (!isActive(item)) return;
        boolean iAmRequester = role == User.Role.REQUESTER;
        String mineKey = iAmRequester ? "requester" : "volunteer";
        Json.put(item.json, mineKey + "Lat", myLat);
        Json.put(item.json, mineKey + "Lon", myLon);
        if (iAmRequester) {
            double passed = item.is(Status.AWAITING_CODE) ? 1
                    : Math.min(1, (clock.getAsLong() - item.changedAt) / (double) DEMO_HELP_MS);
            double left = 10 + (BOT_DISTANCES[2] - 10) * (1 - passed);
            Json.put(item.json, "volunteerLat", myLat + left / METERS_PER_DEGREE);
            Json.put(item.json, "volunteerLon", myLon);
        }
        Json.put(item.json, "distanceM", Geo.distanceM(
                item.json.optDouble("requesterLat"), item.json.optDouble("requesterLon"),
                item.json.optDouble("volunteerLat"), item.json.optDouble("volunteerLon")));
    }

    private JSONObject snapshot() {
        for (Item item : mine) locate(item);
        JSONObject o = new JSONObject();
        Json.put(o, "requests", array(mine));
        if (role == User.Role.VOLUNTEER) {
            Json.put(o, "feed", array(feed));
            JSONObject stats = new JSONObject();
            Json.put(stats, "helped", helped);
            Json.put(stats, "minutes", minutes);
            Json.put(stats, "points", minutes / 6);
            Json.put(o, "stats", stats);
            if (offered != null) {
                JSONObject offer = new JSONObject();
                Json.put(offer, "id", offerId);
                Json.put(offer, "leftMs", RING_MS - (clock.getAsLong() - offered.changedAt));
                Json.put(offer, "request", offered.json);
                Json.put(o, "offer", offer);
            }
        }
        return o;
    }

    private static JSONArray array(List<Item> items) {
        JSONArray a = new JSONArray();
        for (Item i : items) a.put(i.json);
        return a;
    }

    private static Item find(List<Item> items, String id) {
        for (Item i : items) {
            if (i.json.optString("id").equals(id)) return i;
        }
        return null;
    }

    private static Response ok(JSONObject body) {
        return new Response(200, body);
    }

    private static Response error(int code, String name) {
        return new Response(code, Json.put(new JSONObject(), "error", name));
    }
}
