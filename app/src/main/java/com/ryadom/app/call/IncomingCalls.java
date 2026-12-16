package com.ryadom.app.call;

import com.ryadom.app.model.GeoPoint;

/**
 * Приём срочных вызовов волонтёром. Две реализации: через сервер ({@link RepositoryIncomingCalls})
 * и напрямую по Wi-Fi ({@link com.ryadom.app.net.VolunteerServer}). Какая нужна, решает App.
 */
public interface IncomingCalls {

    /** Все колбэки — в главном потоке. */
    interface Listener {
        void onIncoming(IncomingCall call);

        void onIncomingCancelled(IncomingCall call);

        void onAccepted(IncomingCall call);

        void onError(String message);
    }

    void addListener(Listener l);

    void removeListener(Listener l);

    /** Волонтёр на линии. */
    boolean isRunning();

    void start(String deviceId, String name, GeoPoint location);

    void stop();

    /** Вызов, на который ещё не ответили, или null. */
    IncomingCall pending();

    /** Итог придёт в onAccepted или onError. */
    void accept(IncomingCall call);

    void decline(IncomingCall call);
}
