package com.ryadom.app.call;

/** Входящий вызов, ожидающий решения волонтёра. */
public class IncomingCall {
    public final String callerName;
    public final String helpType;
    /** Особенности человека: «коляска», «плохо слышу»; может быть пусто. */
    public final String needs;
    public final double distanceM;
    /** Расстояние посчитано по тестовым координатам. */
    public final boolean locationTest;
    public final long receivedAtMs;
    /** Заявка на другое время, а не срочный вызов. */
    public boolean planned;
    /** После «Принять»: заявка на другое время просто взята, разговора сейчас нет. Иначе null. */
    public String takenRequestId;

    public IncomingCall(String callerName, String helpType, String needs, double distanceM, boolean locationTest, long receivedAtMs) {
        this.callerName = callerName;
        this.helpType = helpType;
        this.needs = needs;
        this.distanceM = distanceM;
        this.locationTest = locationTest;
        this.receivedAtMs = receivedAtMs;
    }
}
