package com.ryadom.app.model;

import org.json.JSONObject;

/**
 * Анкета участника. Поля, не относящиеся к роли, остаются пустыми.
 * Экран регистрации заполняет объект и передаёт его в HelpRepository.saveProfile().
 */
public final class User {

    public enum Role { REQUESTER, VOLUNTEER }

    public final Role role;
    public String firstName = "";
    public String lastName = "";
    public String phone = "";

    // Только REQUESTER
    public String address = "";
    /** Особенности: «коляска», «плохо слышу», «открываю дверь не сразу». */
    public String needs = "";
    public String trustedName = "";
    public String trustedPhone = "";

    // Только VOLUNTEER
    public String organization = "";

    public User(Role role, String firstName) {
        this.role = role;
        this.firstName = firstName;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "role", role.name());
        Json.put(o, "firstName", firstName);
        Json.put(o, "lastName", lastName);
        Json.put(o, "phone", phone);
        Json.put(o, "address", address);
        Json.put(o, "needs", needs);
        Json.put(o, "trustedName", trustedName);
        Json.put(o, "trustedPhone", trustedPhone);
        Json.put(o, "organization", organization);
        return o;
    }

    public static User fromJson(JSONObject o) {
        User u = new User(Json.value(o, "role", Role.REQUESTER), Json.text(o, "firstName"));
        u.lastName = Json.text(o, "lastName");
        u.phone = Json.text(o, "phone");
        u.address = Json.text(o, "address");
        u.needs = Json.text(o, "needs");
        u.trustedName = Json.text(o, "trustedName");
        u.trustedPhone = Json.text(o, "trustedPhone");
        u.organization = Json.text(o, "organization");
        return u;
    }
}
