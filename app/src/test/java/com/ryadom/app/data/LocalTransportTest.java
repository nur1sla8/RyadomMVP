package com.ryadom.app.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.HelpRequest.Attempt.Outcome;
import com.ryadom.app.model.HelpRequest.CallState;
import com.ryadom.app.model.HelpRequest.Category;
import com.ryadom.app.model.HelpRequest.Status;
import com.ryadom.app.model.Json;
import com.ryadom.app.model.User;

import org.json.JSONObject;
import org.junit.Test;

/** Режим без сервера: каскад, лента, код. Время подставное, поэтому тесты не ждут. */
public class LocalTransportTest {

    private static final GeoPoint HERE = new GeoPoint(43.2, 76.9, GeoPoint.Source.GPS, 5);

    private long now = 1_800_000_000_000L;
    private final LocalTransport transport = new LocalTransport(() -> now);
    private String token;

    private void register(User.Role role) {
        token = transport.post("/register", null, new User(role, "Тест").toJson()).body.optString("token");
    }

    private Snapshot sync(boolean online) {
        return new Snapshot(true, transport.post("/sync", token, Json.put(new JSONObject(), "online", online)).body);
    }

    private Transport.Response post(String path, JSONObject body) {
        return transport.post(path, token, body);
    }

    @Test
    public void cascadeGoesThroughAllOutcomes() {
        register(User.Role.REQUESTER);
        post("/requests", NewRequest.urgent(Category.ESCORT, "", HERE).toJson());
        assertEquals("Алия", sync(false).requests.get(0).ringing().volunteerName);
        now += 4_000;
        assertEquals("Дмитрий", sync(false).requests.get(0).ringing().volunteerName);
        now += LocalTransport.RING_MS;
        assertEquals("Марат", sync(false).requests.get(0).ringing().volunteerName);
        now += 3_000;
        HelpRequest r = sync(false).requests.get(0);
        assertEquals(Status.IN_PROGRESS, r.status);
        assertEquals(CallState.ACTIVE, r.callState);
        assertEquals("", r.code); // помощь ещё не закончена
        assertEquals(Outcome.DECLINED, r.attempts.get(0).outcome);
        assertEquals(Outcome.NO_ANSWER, r.attempts.get(1).outcome);
        assertEquals(Outcome.ACCEPTED, r.attempts.get(2).outcome);
        assertNull(r.ringing());
    }

    @Test
    public void plannedRequestIsTakenAndCompletedByDemoVolunteer() {
        register(User.Role.REQUESTER);
        post("/requests", NewRequest.planned(Category.PHARMACY, "Бинт", now + 1000, 60, HERE).toJson());
        assertEquals(Status.OPEN, sync(false).requests.get(0).status);
        now += LocalTransport.DEMO_DELAY_MS;
        assertEquals(Status.IN_PROGRESS, sync(false).requests.get(0).status);
        double far = sync(false).requests.get(0).distanceM;
        now += LocalTransport.DEMO_HELP_MS / 2;
        assertTrue(sync(false).requests.get(0).distanceM < far); // волонтёр приближается
        now += LocalTransport.DEMO_HELP_MS / 2;
        HelpRequest r = sync(false).requests.get(0);
        assertEquals(Status.AWAITING_CODE, r.status);
        assertEquals(LocalTransport.DEMO_CODE, r.code);
        now += LocalTransport.DEMO_CODE_MS;
        assertEquals(Status.COMPLETED, sync(false).requests.get(0).status);
    }

    @Test
    public void volunteerTakesConfirmsOnceAndGetsDemoCall() {
        register(User.Role.VOLUNTEER);
        HelpRequest first = sync(true).feed.get(0);
        post("/requests/" + first.id + "/take", new JSONObject());
        assertEquals(409, post("/requests/" + first.id + "/take", new JSONObject()).code);
        String confirm = "/requests/" + first.id + "/confirm";
        assertEquals(409, post(confirm, Json.put(new JSONObject(), "code", LocalTransport.DEMO_CODE)).code);
        post("/requests/" + first.id + "/finish", new JSONObject());
        assertEquals("", sync(true).find(first.id).code); // код знает только получатель
        assertFalse(sync(true).find(first.id).trustedPhone.isEmpty());
        assertEquals(400, post(confirm, Json.put(new JSONObject(), "code", "0000")).code);
        for (int i = 0; i < 2; i++) {
            assertEquals(200, post(confirm, Json.put(new JSONObject(), "code", LocalTransport.DEMO_CODE)).code);
        }
        assertEquals(1, sync(true).stats.helped);
        assertEquals(30, sync(true).stats.minutes);

        now += LocalTransport.DEMO_DELAY_MS;
        Snapshot.Offer offer = sync(true).offer;
        assertNotNull(offer);
        post("/offers/" + offer.id + "/accept", new JSONObject());
        Snapshot s = sync(true);
        assertNull(s.offer);
        assertEquals(CallState.ACTIVE, s.find(offer.request.id).callState);
    }

    @Test
    public void tokenFromPreviousRunIsRejected() {
        assertEquals(401, transport.post("/sync", "VOLUNTEER", new JSONObject()).code);
        register(User.Role.REQUESTER);
        assertTrue(sync(false).feed.isEmpty());
    }
}
