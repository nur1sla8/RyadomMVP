package com.ryadom.app.data;

import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.User;

import org.json.JSONObject;

/**
 * Единственная точка доступа экранов к заявкам. Получить: {@code App.get().repository()}.
 * Все методы можно вызывать из главного потока, все колбэки приходят в главный поток.
 */
public interface HelpRepository {

    interface Listener {
        /** Сразу после addListener и затем при каждом обновлении (примерно раз в секунду). */
        void onSnapshot(Snapshot snapshot);
    }

    interface Callback<T> {
        void onSuccess(T result);

        void onError(RepoError error);
    }

    /** Начать работу в роли: аккаунт создаётся сам, дальше идёт синхронизация. Повторный вызов безопасен. */
    void connect(User.Role role);

    /** Остановить синхронизацию, если работа идёт именно в этой роли. Волонтёр при этом уходит с линии. */
    void disconnect(User.Role role);

    /** Анкета из регистрации. Вызывать до connect() или в любой момент после. */
    void saveProfile(User user, Callback<Void> cb);

    void addListener(Listener l);

    void removeListener(Listener l);

    Snapshot snapshot();

    /** Координаты этого устройства; вызывать при каждом обновлении GPS. */
    void updateLocation(GeoPoint point);

    /** Волонтёр готов принимать срочные вызовы. До первого updateLocation сервер звонить не станет. */
    void setOnline(boolean online);

    // Получатель помощи
    void create(NewRequest request, Callback<HelpRequest> cb);

    void cancel(String requestId, Callback<HelpRequest> cb);

    /** UNANSWERED → OPEN: отправить срочную заявку без ответа в общую ленту. */
    void publish(String requestId, Callback<HelpRequest> cb);

    // Волонтёр
    void take(String requestId, Callback<HelpRequest> cb);

    /** Отказаться от взятой заявки, она вернётся в ленту. */
    void release(String requestId, Callback<Void> cb);

    /** IN_PROGRESS → AWAITING_CODE: работа сделана, получателю показывается код. */
    void finish(String requestId, Callback<HelpRequest> cb);

    void confirm(String requestId, String code, Callback<HelpRequest> cb);

    void acceptOffer(String offerId, Callback<HelpRequest> cb);

    void declineOffer(String offerId, Callback<Void> cb);

    // Оба
    void endCall(String requestId, Callback<Void> cb);

    /**
     * Разбор фразы моделью на сервере: {category, when, description, urgent}. Обычно отвечает ошибкой,
     * если на сервере нет ключа ИИ, — тогда остаётся разбор по правилам.
     *
     * @param now местное время телефона, чтобы «завтра» считалось верно в любом часовом поясе
     */
    void interpret(String phrase, String now, Callback<JSONObject> cb);

    /** Узел, через который идёт голос, или null, если голоса нет (режим без сервера). */
    String audioHost();
}
