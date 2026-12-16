package com.ryadom.app.data;

/** Почему действие не выполнено. Тексты для экрана берём из strings.xml, а не отсюда. */
public enum RepoError {
    /** Сервер недоступен. */
    NETWORK,
    /** Заявку уже взял другой волонтёр или её отменили. */
    ALREADY_TAKEN,
    /** Входящий вызов уже неактуален: вышло время или его отменили. */
    OFFER_GONE,
    WRONG_CODE,
    /** Слишком много неверных кодов, ввод закрыт на минуту. */
    CODE_LOCKED,
    /** Действие не подходит к текущему статусу заявки. */
    WRONG_STATUS,
    BAD_TIME,
    NAME_REQUIRED,
    NOT_FOUND,
    UNKNOWN;

    static RepoError of(String serverCode) {
        for (RepoError e : values()) {
            if (e.name().equals(serverCode)) return e;
        }
        return UNKNOWN;
    }
}
