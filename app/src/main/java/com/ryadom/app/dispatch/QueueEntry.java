package com.ryadom.app.dispatch;

import com.ryadom.app.model.Json;

import org.json.JSONObject;

/** Строка очереди диспетчера: кто, почему на этом месте и что с вызовом. Видна только тому, кто вызывает. */
public final class QueueEntry {

    public enum State { WAITING, RINGING, ACCEPTED, DECLINED, NO_ANSWER, BUSY, UNREACHABLE, CANCELLED }

    public final CandidateRanker.Ranked ranked;
    public final State state;

    public QueueEntry(CandidateRanker.Ranked ranked, State state) {
        this.ranked = ranked;
        this.state = state;
    }

    public JSONObject toJson() {
        CandidateRanker.Candidate c = ranked.candidate;
        JSONObject o = new JSONObject();
        Json.put(o, "volunteerId", c.id);
        Json.put(o, "volunteerName", c.name);
        Json.put(o, "helped", c.helped);
        Json.put(o, "helpedInCategory", c.helpedInCategory);
        if (!Double.isNaN(c.distanceM)) Json.put(o, "distanceM", c.distanceM);
        Json.put(o, "busy", c.busy);
        Json.put(o, "state", state.name());
        return o;
    }

    /** Сервер присылает исходные данные, а не баллы: формула в приложении та же самая. */
    public static QueueEntry fromJson(JSONObject o) {
        return new QueueEntry(CandidateRanker.score(new CandidateRanker.Candidate(
                Json.text(o, "volunteerId"), Json.text(o, "volunteerName"), o.optInt("helped"),
                o.optInt("helpedInCategory"), o.optDouble("distanceM"), o.optBoolean("busy"))),
                Json.value(o, "state", State.WAITING));
    }
}
