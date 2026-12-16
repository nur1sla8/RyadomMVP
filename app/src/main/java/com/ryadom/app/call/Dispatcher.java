package com.ryadom.app.call;

import android.util.Log;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.model.Volunteer;
import com.ryadom.app.net.CallConnection;
import com.ryadom.app.net.Discovery;
import com.ryadom.app.net.Protocol;
import com.ryadom.app.util.Geo;

import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Каскадный вызов без сервера, напрямую по Wi-Fi (через сервер — {@link RepositoryCascade}): найти волонтёров → отсортировать по расстоянию → звонить по очереди,
 * пока кто-то не примет. Не ответил за {@link Config#RING_TIMEOUT_MS} / отклонил / недоступен → следующий.
 * Один экземпляр = одна попытка вызова. Колбэки — в главном потоке.
 */
public final class Dispatcher implements CallCascade {

    private static final String TAG = "Dispatcher";

    public enum Outcome { ACCEPTED, DECLINED, NO_ANSWER, BUSY, UNREACHABLE, CANCELLED }

    public interface Listener {
        void onSearching();

        void onCandidates(List<Volunteer> candidates);

        void onRinging(Volunteer v, int index, int total);

        void onAttemptFinished(Volunteer v, Outcome outcome);

        void onConnected(Volunteer v);

        void onExhausted(int tried);

        void onCallFailed(String message);
    }

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Listener listener;
    private volatile CallConnection currentConnection;
    private volatile Socket currentSocket;

    public Dispatcher(Listener listener) {
        this.listener = listener;
    }

    public void start(GeoPoint me, String myName, String myId, String helpType, String manualIp) {
        new Thread(() -> run(me, myName, myId, helpType, manualIp), "dispatcher").start();
    }

    /** Отменить вызов: текущему волонтёру уходит cancel, каскад останавливается. */
    @Override
    public void cancel() {
        if (cancelled.getAndSet(true)) return;
        CallConnection c = currentConnection;
        Socket s = currentSocket;
        if (c != null) {
            c.closeAfterSend(Protocol.msg(Protocol.T_CANCEL));
        } else if (s != null) {
            new Thread(() -> {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
            }).start();
        }
    }

    private void run(GeoPoint me, String myName, String myId, String helpType, String manualIp) {
        post(listener::onSearching);

        List<Volunteer> candidates = new ArrayList<>(Discovery.find(manualIp, myId, cancelled));
        for (Volunteer v : candidates) {
            v.distanceM = Geo.distanceM(me.lat, me.lon, v.lat, v.lon);
        }
        candidates.sort(Comparator.comparingDouble(v -> v.distanceM));
        if (cancelled.get()) return;

        final List<Volunteer> snapshot = new ArrayList<>(candidates);
        post(() -> listener.onCandidates(snapshot));

        int tried = 0;
        for (int i = 0; i < candidates.size(); i++) {
            if (cancelled.get()) return;
            Volunteer v = candidates.get(i);
            final int index = i;
            post(() -> listener.onRinging(v, index, snapshot.size()));
            tried++;

            Outcome outcome = ringReal(v, me, myName, helpType);

            if (outcome == Outcome.CANCELLED) return;
            if (outcome == Outcome.ACCEPTED) {
                post(() -> listener.onConnected(v));
                return;
            }
            post(() -> listener.onAttemptFinished(v, outcome));
        }
        final int total = tried;
        post(() -> listener.onExhausted(total));
    }

    private Outcome ringReal(Volunteer v, GeoPoint me, String myName, String helpType) {
        long deadline = System.currentTimeMillis() + Config.RING_TIMEOUT_MS;
        DatagramSocket audioSocket = null;
        CallConnection conn = null;
        boolean handedOver = false;
        try {
            audioSocket = new DatagramSocket();
            Socket s = new Socket();
            currentSocket = s;
            if (cancelled.get()) return Outcome.CANCELLED;
            s.connect(new InetSocketAddress(v.host, v.tcpPort), Config.CONNECT_TIMEOUT_MS);
            conn = new CallConnection(s);
            currentConnection = conn;
            if (cancelled.get()) return Outcome.CANCELLED;

            conn.sendNow(Protocol.call(myName, me.lat, me.lon, helpType, audioSocket.getLocalPort()));

            while (true) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) throw new SocketTimeoutException();
                JSONObject reply = conn.readBlocking((int) remaining);
                String t = Protocol.type(reply);
                if (Protocol.T_ACCEPT.equals(t)) {
                    if (cancelled.get()) return Outcome.CANCELLED;
                    try {
                        App.get().callSession().startReal(conn, v.host, reply.optInt("audioPort"),
                                audioSocket, v.name, v.distanceM, helpType, true);
                    } catch (IOException e) {
                        handedOver = true; // CallSession уже закрыл соединение
                        String msg = e.getMessage();
                        post(() -> listener.onCallFailed(msg == null ? "Ошибка аудио" : msg));
                        return Outcome.CANCELLED;
                    }
                    handedOver = true;
                    return Outcome.ACCEPTED;
                }
                if (Protocol.T_DECLINE.equals(t)) return Outcome.DECLINED;
                if (Protocol.T_BUSY.equals(t)) return Outcome.BUSY;
                // прочие сообщения игнорируем и ждём дальше
            }
        } catch (SocketTimeoutException e) {
            if (conn != null) conn.closeAfterSend(Protocol.msg(Protocol.T_CANCEL));
            handedOver = true;
            return cancelled.get() ? Outcome.CANCELLED : Outcome.NO_ANSWER;
        } catch (IOException e) {
            Log.d(TAG, "ring " + v.host + " failed: " + e.getMessage());
            return cancelled.get() ? Outcome.CANCELLED : Outcome.UNREACHABLE;
        } finally {
            currentConnection = null;
            currentSocket = null;
            if (!handedOver) {
                if (conn != null) {
                    // При отмене cancel() уже поставил в очередь «cancel» — не обрываем сокет раньше отправки.
                    if (cancelled.get()) conn.closeAfterSend(Protocol.msg(Protocol.T_CANCEL));
                    else conn.closeNow();
                }
                if (audioSocket != null) audioSocket.close();
            } else if (audioSocket != null && !App.get().callSession().isActive()) {
                audioSocket.close();
            }
        }
    }

    private static void post(Runnable r) {
        App.runOnUi(r);
    }
}
