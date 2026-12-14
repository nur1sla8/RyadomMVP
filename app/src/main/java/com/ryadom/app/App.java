package com.ryadom.app;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.ryadom.app.call.CallSession;
import com.ryadom.app.net.VolunteerServer;

/** Точка доступа к синглтонам приложения. Никакого DI — для MVP этого достаточно. */
public class App extends Application {

    private static App instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private CallSession callSession;
    private VolunteerServer volunteerServer;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        callSession = new CallSession(this);
        volunteerServer = new VolunteerServer(this);
    }

    public static App get() {
        return instance;
    }

    public CallSession callSession() {
        return callSession;
    }

    public VolunteerServer volunteerServer() {
        return volunteerServer;
    }

    public static void runOnUi(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            MAIN.post(r);
        }
    }

    public static void runOnUiDelayed(Runnable r, long delayMs) {
        MAIN.postDelayed(r, delayMs);
    }
}
