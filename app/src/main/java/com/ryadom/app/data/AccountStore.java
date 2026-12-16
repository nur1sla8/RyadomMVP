package com.ryadom.app.data;

import com.ryadom.app.model.User;

/** Что репозиторий хранит между запусками. У каждой роли свой аккаунт, чтобы на одном телефоне проверять обе. */
public interface AccountStore {

    /** Анкета роли, никогда не null. */
    User profile(User.Role role);

    void saveProfile(User user);

    /** null — ещё не зарегистрирован. */
    String token(User.Role role);

    void saveToken(User.Role role, String token);
}
