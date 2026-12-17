package com.ryadom.app;

import android.app.Application;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.ryadom.app.call.CallSession;
import com.ryadom.app.call.IncomingCalls;
import com.ryadom.app.call.RepositoryIncomingCalls;
import com.ryadom.app.data.HelpRepository;
import com.ryadom.app.data.SyncRepository;
import com.ryadom.app.location.LocationTracker;
import com.ryadom.app.location.TripService;
import com.ryadom.app.model.User;
import com.ryadom.app.net.ApiClient;
import com.ryadom.app.net.VolunteerServer;
import com.ryadom.app.ui.PatternBackground;
import com.ryadom.app.ui.SystemBarInsets;
import com.ryadom.app.util.Prefs;

/** Точка доступа к синглтонам приложения. Никакого DI — для MVP этого достаточно. */
public class App extends Application {

    private static App instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private CallSession callSession;
    private VolunteerServer volunteerServer;
    private LocationTracker locationTracker;
    private HelpRepository repository;
    private RepositoryIncomingCalls repositoryCalls;
    private String repositoryAddress;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        callSession = new CallSession(this);
        volunteerServer = new VolunteerServer(this);
        locationTracker = new LocationTracker(this);
        registerActivityLifecycleCallbacks(new SystemBarInsets());
        registerActivityLifecycleCallbacks(new PatternBackground());
    }

    public static App get() {
        return instance;
    }

    public CallSession callSession() {
        return callSession;
    }

    public boolean hasServer() {
        Prefs prefs = new Prefs(this);
        return prefs.mode() == Prefs.Mode.SERVER && !prefs.serverAddress().isEmpty();
    }

    /** Срочные звонки напрямую по Wi-Fi; во всех других режимах они идут через {@link #repository()}. */
    public boolean isDirect() {
        return new Prefs(this).mode() == Prefs.Mode.DIRECT;
    }

    /** Заявки. Вызывать из главного потока: при смене режима или адреса создаётся новый репозиторий. */
    public HelpRepository repository() {
        Prefs prefs = new Prefs(this);
        String address = hasServer() ? prefs.serverAddress() : "";
        if (repository == null || !address.equals(repositoryAddress)) {
            if (repository != null) {
                repositoryCalls.stop();
                stopService(new Intent(this, TripService.class));
                for (User.Role role : User.Role.values()) repository.disconnect(role);
            }
            repository = address.isEmpty()
                    ? SyncRepository.local(prefs, App::runOnUi)
                    : SyncRepository.remote(ApiClient.baseUrl(address), prefs, App::runOnUi);
            repositoryCalls = new RepositoryIncomingCalls(this, repository);
            repositoryAddress = address;
        }
        return repository;
    }

    public IncomingCalls incomingCalls() {
        repository();
        return isDirect() ? volunteerServer : repositoryCalls;
    }

    /** Координаты этого телефона. Экран включает трекер в onStart и выключает в onStop. */
    public LocationTracker locationTracker() {
        return locationTracker;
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
