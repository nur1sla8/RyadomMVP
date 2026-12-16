package com.ryadom.app.call;

/** Идущий поиск волонтёра. Ход поиска приходит в {@link Dispatcher.Listener}. */
public interface CallCascade {
    void cancel();
}
