package com.ryadom.app.data;

import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.model.Json;
import com.ryadom.app.model.User;

import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Рабочая реализация: раз в секунду отправляет свои координаты и получает новое состояние.
 * Все запросы идут строго по очереди в одном потоке, поэтому старый ответ не перезапишет новый.
 * Android-классов здесь нет, чтобы логика проверялась обычными тестами на компьютере.
 */
public final class SyncRepository implements HelpRepository {

    static final long SYNC_PERIOD_MS = 1000;
    private static final int FAILURES_TO_DISCONNECT = 3;

    private final Transport transport;
    private final AccountStore accounts;
    private final Executor ui;
    private final ScheduledExecutorService worker;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile Snapshot snapshot = Snapshot.EMPTY;
    private volatile GeoPoint location;
    private volatile boolean online;
    private volatile User.Role role;
    private ScheduledFuture<?> syncTask;
    private int failures;

    /** Через сервер. baseUrl — «http://192.168.1.5:8080». */
    public static SyncRepository remote(String baseUrl, AccountStore accounts, Executor ui) {
        return new SyncRepository(new HttpTransport(baseUrl), accounts, ui);
    }

    /** Без сервера: ответы придумывает {@link LocalTransport}. */
    public static SyncRepository local(AccountStore accounts, Executor ui) {
        return new SyncRepository(new LocalTransport(System::currentTimeMillis), accounts, ui);
    }

    SyncRepository(Transport transport, AccountStore accounts, Executor ui) {
        this.transport = transport;
        this.accounts = accounts;
        this.ui = ui;
        ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "help-repository");
            t.setDaemon(true);
            return t;
        });
        pool.setRemoveOnCancelPolicy(true);
        worker = pool;
    }

    // ---------- Синхронизация ----------

    @Override
    public synchronized void connect(User.Role newRole) {
        if (syncTask != null && role == newRole) return;
        stopSync();
        role = newRole;
        online = false;
        worker.execute(() -> {
            failures = 0;
            publishSnapshot(Snapshot.EMPTY);
            sendProfile(newRole);
        });
        syncTask = worker.scheduleWithFixedDelay(this::syncOnce, 0, SYNC_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void disconnect(User.Role oldRole) {
        // Старый экран может закрыться уже после открытия нового, в другой роли.
        if (syncTask == null || role != oldRole) return;
        stopSync();
        if (online) {
            online = false;
            worker.execute(this::syncOnce); // сразу сообщаем, что волонтёр ушёл с линии
        }
    }

    /** Анкету могли изменить без связи, поэтому отправляем её при каждом подключении. */
    private void sendProfile(User.Role as) {
        if (accounts.token(as) == null) return; // уйдёт вместе с регистрацией
        try {
            postAuthorized("/profile", accounts.profile(as).toJson());
        } catch (IOException | RuntimeException ignored) {
            // не критично: вызов важнее свежей анкеты
        }
    }

    private void stopSync() {
        if (syncTask != null) syncTask.cancel(false);
        syncTask = null;
    }

    private void syncOnce() {
        try {
            JSONObject body = new JSONObject();
            Json.put(body, "online", online);
            NewRequest.putLocation(body, location);
            Transport.Response r = postAuthorized("/sync", body);
            if (r.code != 200) throw new IOException("sync: " + r.code);
            failures = 0;
            publishSnapshot(new Snapshot(true, r.body));
        } catch (IOException | RuntimeException e) {
            // RuntimeException тоже ловим: иначе планировщик молча прекратит синхронизацию.
            if (++failures == FAILURES_TO_DISCONNECT) publishSnapshot(snapshot.disconnected());
        }
    }

    private void publishSnapshot(Snapshot s) {
        snapshot = s;
        ui.execute(() -> {
            for (Listener l : listeners) l.onSnapshot(s);
        });
    }

    /** Запрос от имени аккаунта. Аккаунта нет или сервер его не знает (база очищена) — регистрируем заново. */
    private Transport.Response postAuthorized(String path, JSONObject body) throws IOException {
        User.Role as = role;
        if (as == null) throw new IllegalStateException("Сначала вызовите connect(role)");
        String token = accounts.token(as);
        if (token != null) {
            Transport.Response r = transport.post(path, token, body);
            if (r.code != 401) return r;
        }
        Transport.Response reg = transport.post("/register", null, accounts.profile(as).toJson());
        if (reg.code != 200) return reg;
        token = Json.text(reg.body, "token");
        accounts.saveToken(as, token);
        return transport.post(path, token, body);
    }

    private <T> void call(String path, JSONObject body, Function<JSONObject, T> parse, Callback<T> cb) {
        worker.execute(() -> {
            T result = null;
            RepoError error = null;
            try {
                Transport.Response r = postAuthorized(path, body);
                if (r.code == 200) result = parse.apply(r.body);
                else error = RepoError.of(Json.text(r.body, "error"));
            } catch (IOException e) {
                error = RepoError.NETWORK;
            } catch (RuntimeException e) {
                error = RepoError.UNKNOWN;
            }
            if (error == null) syncOnce(); // экран видит результат сразу, а не через секунду
            final T value = result;
            final RepoError failure = error;
            ui.execute(() -> {
                if (failure == null) cb.onSuccess(value);
                else cb.onError(failure);
            });
        });
    }

    private void callRequest(String requestId, String action, JSONObject body, Callback<HelpRequest> cb) {
        call("/requests/" + requestId + action, body, HelpRequest::fromJson, cb);
    }

    private void callVoid(String path, Callback<Void> cb) {
        call(path, new JSONObject(), o -> null, cb);
    }

    // ---------- HelpRepository ----------

    @Override
    public void saveProfile(User user, Callback<Void> cb) {
        accounts.saveProfile(user);
        if (role == user.role && accounts.token(user.role) != null) {
            call("/profile", user.toJson(), o -> null, cb);
        } else {
            ui.execute(() -> cb.onSuccess(null)); // уйдёт на сервер при регистрации в connect()
        }
    }

    @Override
    public void addListener(Listener l) {
        listeners.add(l);
        ui.execute(() -> {
            if (listeners.contains(l)) l.onSnapshot(snapshot);
        });
    }

    @Override
    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    @Override
    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public void updateLocation(GeoPoint point) {
        location = point;
    }

    @Override
    public void setOnline(boolean value) {
        if (online == value) return;
        online = value;
        worker.execute(this::syncOnce);
    }

    @Override
    public void create(NewRequest request, Callback<HelpRequest> cb) {
        call("/requests", request.toJson(), HelpRequest::fromJson, cb);
    }

    @Override
    public void cancel(String requestId, Callback<HelpRequest> cb) {
        callRequest(requestId, "/cancel", new JSONObject(), cb);
    }

    @Override
    public void publish(String requestId, Callback<HelpRequest> cb) {
        callRequest(requestId, "/publish", new JSONObject(), cb);
    }

    @Override
    public void take(String requestId, Callback<HelpRequest> cb) {
        callRequest(requestId, "/take", new JSONObject(), cb);
    }

    @Override
    public void release(String requestId, Callback<Void> cb) {
        callVoid("/requests/" + requestId + "/release", cb);
    }

    @Override
    public void finish(String requestId, Callback<HelpRequest> cb) {
        callRequest(requestId, "/finish", new JSONObject(), cb);
    }

    @Override
    public void interpret(String phrase, String now, Callback<JSONObject> cb) {
        User.Role as = role;
        // Отдельный поток: ответ ИИ идёт секунды и не должен задерживать синхронизацию.
        Thread t = new Thread(() -> {
            JSONObject result = null;
            try {
                JSONObject body = Json.put(Json.put(new JSONObject(), "phrase", phrase), "now", now);
                Transport.Response r = transport.post("/voice", as == null ? null : accounts.token(as), body);
                if (r.code == 200) result = r.body;
            } catch (IOException | RuntimeException ignored) {
                // разбор по правилам справится и без сервера
            }
            final JSONObject parsed = result;
            ui.execute(() -> {
                if (parsed != null) cb.onSuccess(parsed);
                else cb.onError(RepoError.NETWORK);
            });
        }, "voice-ai");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void confirm(String requestId, String code, Callback<HelpRequest> cb) {
        callRequest(requestId, "/confirm", Json.put(new JSONObject(), "code", code.trim()), cb);
    }

    @Override
    public void acceptOffer(String offerId, Callback<HelpRequest> cb) {
        call("/offers/" + offerId + "/accept", new JSONObject(), HelpRequest::fromJson, cb);
    }

    @Override
    public void declineOffer(String offerId, Callback<Void> cb) {
        callVoid("/offers/" + offerId + "/decline", cb);
    }

    @Override
    public void endCall(String requestId, Callback<Void> cb) {
        callVoid("/requests/" + requestId + "/end-call", cb);
    }

    @Override
    public String audioHost() {
        return transport.audioHost();
    }
}
