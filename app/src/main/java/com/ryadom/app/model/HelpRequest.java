package com.ryadom.app.model;

import com.ryadom.app.dispatch.QueueEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Заявка глазами текущего пользователя. Неизменяемая: новое состояние приходит новым объектом в Snapshot.
 * Пустые строки и NaN означают, что сервер это поле не раскрывает (например, адрес до принятия заявки).
 */
public final class HelpRequest {

    public enum Type { URGENT, PLANNED }

    public enum Category { GROCERIES, PHARMACY, HOUSEHOLD, ESCORT, OTHER }

    public enum Status {
        /** Диспетчер обзванивает волонтёров по очереди. */
        SEARCHING,
        /** Никто не ответил. Можно отправить в ленту (publish) или отменить. */
        UNANSWERED,
        /** В ленте, ждёт волонтёра. Плановой заявке диспетчер через время помогает звонками, статус тот же. */
        OPEN,
        /** Волонтёр назначен: открыты контакты и координаты обоих. */
        IN_PROGRESS,
        /** Волонтёр сделал работу: получатель видит код и называет его. */
        AWAITING_CODE,
        COMPLETED,
        CANCELLED
    }

    /** Отдельно от статуса: разговор закончился, а помощь ещё впереди. */
    public enum CallState { NONE, ACTIVE, ENDED }

    /** Одна попытка каскада, видна только тому, кто вызывает. */
    public static final class Attempt {

        public enum Outcome { RINGING, ACCEPTED, DECLINED, NO_ANSWER, UNREACHABLE, CANCELLED }

        public final String id;
        public final String volunteerId;
        public final String volunteerName;
        public final double distanceM;
        public final Outcome outcome;

        Attempt(JSONObject o) {
            id = Json.text(o, "id");
            volunteerId = Json.text(o, "volunteerId");
            volunteerName = Json.text(o, "volunteerName");
            distanceM = o.optDouble("distanceM");
            outcome = Json.value(o, "outcome", Outcome.CANCELLED);
        }
    }

    public final String id;
    public final Type type;
    public final Category category;
    public final String description;
    /** Миллисекунды с 1970 года; 0 — «сейчас». */
    public final long scheduledAt;
    public final int durationMin;
    public final Status status;
    public final CallState callState;
    public final long createdAt;

    public final String requesterName;
    public final String requesterPhone;
    public final String requesterAddress;
    public final String requesterNeeds;
    public final String trustedName;
    public final String trustedPhone;
    public final double requesterLat;
    public final double requesterLon;

    public final String volunteerName;
    public final String volunteerPhone;
    public final String volunteerOrganization;
    public final double volunteerLat;
    public final double volunteerLon;

    /** Расстояние между участниками; NaN — неизвестно. В ленте округлено до 100 м. */
    public final double distanceM;
    /** Хотя бы одна точка тестовая, а не с GPS: расстоянию верить нельзя, в UI это нужно подписать. */
    public final boolean locationTest;
    /** Сколько второй участник не выходит на связь: его точка на карте могла устареть. */
    public final long peerSilentMs;

    /** Код подтверждения. Непустой только у получателя помощи и только в статусе AWAITING_CODE. */
    public final String code;

    /** Данные голосового канала; заполнены, пока callState == ACTIVE. */
    public final String roomId;
    public final String audioKey;
    public final int audioPort;

    public final List<Attempt> attempts;
    public final int candidatesLeft;
    /** Через сколько диспетчер начнёт звонить, если заявку не возьмут из ленты; -1 — уже звонит или не будет. */
    public final long dispatchInMs;
    /** Вся очередь обзвона: кому уже звонили, затем следующие. Пусто, если заявку не обзванивали. */
    public final List<QueueEntry> queue;

    private HelpRequest(JSONObject o) {
        id = Json.text(o, "id");
        type = Json.value(o, "type", Type.PLANNED);
        category = Json.value(o, "category", Category.OTHER);
        description = Json.text(o, "description");
        scheduledAt = o.optLong("scheduledAt");
        durationMin = o.optInt("durationMin");
        status = Json.value(o, "status", Status.CANCELLED);
        callState = Json.value(o, "callState", CallState.NONE);
        createdAt = o.optLong("createdAt");
        requesterName = Json.text(o, "requesterName");
        requesterPhone = Json.text(o, "requesterPhone");
        requesterAddress = Json.text(o, "requesterAddress");
        requesterNeeds = Json.text(o, "requesterNeeds");
        trustedName = Json.text(o, "trustedName");
        trustedPhone = Json.text(o, "trustedPhone");
        peerSilentMs = o.optLong("peerSilentMs");
        requesterLat = o.optDouble("requesterLat");
        requesterLon = o.optDouble("requesterLon");
        volunteerName = Json.text(o, "volunteerName");
        volunteerPhone = Json.text(o, "volunteerPhone");
        volunteerOrganization = Json.text(o, "volunteerOrganization");
        volunteerLat = o.optDouble("volunteerLat");
        volunteerLon = o.optDouble("volunteerLon");
        distanceM = o.optDouble("distanceM");
        locationTest = o.optBoolean("locationTest");
        code = Json.text(o, "code");
        roomId = Json.text(o, "roomId");
        audioKey = Json.text(o, "audioKey");
        audioPort = o.optInt("audioPort");
        candidatesLeft = o.optInt("candidatesLeft");
        dispatchInMs = o.optLong("dispatchInMs", -1);
        List<Attempt> list = new ArrayList<>();
        JSONArray a = o.optJSONArray("attempts");
        for (int i = 0; a != null && i < a.length(); i++) list.add(new Attempt(a.optJSONObject(i)));
        attempts = Collections.unmodifiableList(list);
        List<QueueEntry> entries = new ArrayList<>();
        JSONArray q = o.optJSONArray("queue");
        for (int i = 0; q != null && i < q.length(); i++) entries.add(QueueEntry.fromJson(q.optJSONObject(i)));
        queue = Collections.unmodifiableList(entries);
    }

    public static HelpRequest fromJson(JSONObject o) {
        return new HelpRequest(o);
    }

    /** Волонтёр назначен, помощь ещё не завершена. */
    public boolean isActive() {
        return status == Status.IN_PROGRESS || status == Status.AWAITING_CODE;
    }

    /** Заявка закрыта, больше с ней ничего не произойдёт. */
    public boolean isClosed() {
        return status == Status.COMPLETED || status == Status.CANCELLED;
    }

    /** Волонтёр, которому сервер звонит прямо сейчас, или null. */
    public Attempt ringing() {
        for (Attempt a : attempts) {
            if (a.outcome == Attempt.Outcome.RINGING) return a;
        }
        return null;
    }
}
